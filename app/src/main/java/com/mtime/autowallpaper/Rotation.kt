package com.mtime.autowallpaper

import android.content.Context
import java.util.Calendar

/**
 * “换一张”这件事的完整流程：挑相册 → 挑图片 → 设壁纸 → 记账。
 *
 * 挑图分三种情况：
 * A. 只有一本相册：就在这一本里挑，顺序模式走游标、随机模式走洗牌袋，一轮之内不重复。
 * B. 几本相册的时段接得上、彼此不重叠（白天 06-18 配晚上 18-06 这种）：
 *    按“现在几点”走，只从当前时段那本里挑，别的本不掺和。
 * C. 时段有重叠（两本都设成 6-18，或者其中夹了“全天”）：就当作你想把所有图混着放，
 *    不管时段了，把所有相册里的图混成一副牌，一张张抽，抽完一轮再重新洗。
 *    没在设置里勾“随机”就是按顺序一本接一本地走，勾了才洗乱。
 *
 * 不管哪种情况，都会避开屏幕上正在显示的那张，免得点完“换一张”看着没变。
 */
object Rotation {

    /** 同一本相册里最多连着试这么多张，免得一整本都是坏图时卡太久。 */
    private const val MAX_TRIES_PER_ALBUM = 8

    /** 混池里一次最多连着试这么多张。 */
    private const val MAX_TRIES_PER_POOL = 12

    /**
     * 换图、重扫都排在这一把锁里。
     *
     * 点“换一张”、定时任务、解锁、桌面小组件是四个不同的入口，谁也拦不住谁来第二次，
     * 以前两路撞一起会同时抽同一副牌（有一张就白丢了，还可能连着出两张一样的）。
     * 现在谁先来谁先换，后来的在外头等它换完再进去。
     */
    private val lock = Any()

    /**
     * 上一次是不是“当前时段那本实在换不出来，临时借了别的相册的图”。
     * 借的时候记下“没换成的那本”的名字，界面就提示「某本暂时换不了」；正常换图时是 null。
     */
    @Volatile
    var borrowedFrom: String? = null
        private set

    fun changeOne(context: Context): Result<String> = synchronized(lock) {
        borrowedFrom = null
        changeOneLocked(context)
    }

    private fun changeOneLocked(context: Context): Result<String> {
        val prefs = Prefs(context)
        val store = AlbumStore(context)
        val indexStore = IndexStore(context)

        val albums = store.load().filter { it.enabled }
        if (albums.isEmpty()) {
            return Result.failure(IllegalStateException("还没有可用的相册，先去“相册”页添加"))
        }

        // 一张图都没有的相册（文件夹清空了、还是刚加进来还没扫）不参与判断：
        // 以前它照样参与“时段有没有重叠”，一本空相册就能把整个 App 带进混牌模式。
        val withImages = albums.filter { it.count > 0 }
        val usable = if (withImages.isNotEmpty()) withImages else albums

        // 时段能不能“排开”决定走哪条路：
        // 各本时段接得上、互不重叠 → 按“现在几点”用对应那本；
        // 只要有两本时段撞上了（包括夹了“全天”的）→ 不看时段，所有图合成一副牌轮着抽。
        if (!windowsDoNotOverlap(usable)) {
            return if (usable.size == 1) {
                changeFromOneAlbum(context, prefs, store, indexStore, usable[0])
            } else {
                changeFromPool(context, prefs, store, indexStore, usable)
            }
        }

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val primary = usable.filter { it.coversHour(hour) }
        // 先按时间走；当前时段那本真的换不出来（图全坏了、权限丢了），
        // 就顺着往后借用别的有图的相册——总比点了没反应强，界面上会提示一句。
        val order = if (primary.isEmpty()) usable else primary + usable.filter { it !in primary }

        var failedPrimary: String? = null
        for (album in order) {
            val result = changeFromOneAlbum(context, prefs, store, indexStore, album)
            if (result.isSuccess) {
                // 借用了别的相册：记下“本该用却没换出来”的那本，界面据此提示一句。
                borrowedFrom = if (primary.isNotEmpty() && album !in primary) failedPrimary else null
                return result
            }
            if (album in primary && failedPrimary == null) failedPrimary = album.name
        }
        return Result.failure(IllegalStateException("相册里没有能用的图片，试试重新扫描"))
    }

    /**
     * 检查这几本相册的时段会不会“打架”。
     *
     * 做法：把一天 24 个小时排成一排，逐本把它的时段所占的小时记上，
     * 某个小时被第二本又占了一次，说明这两本重叠（比如两本都是 6-18，
     * 或者夹了一本“全天”），就让所有图混着放。
     * 谁也没和谁撞上（白天 06-18 配晚上 18-06，或者各本时段中间还留着空档），
     * 就按时间走。
     */
    private fun windowsDoNotOverlap(albums: List<Album>): Boolean {
        if (albums.size <= 1) return true
        val takenBy = IntArray(24)
        for (album in albums) {
            for (hour in 0..23) {
                if (!album.coversHour(hour)) continue
                if (takenBy[hour] > 0) return false
                takenBy[hour]++
            }
        }
        return true
    }

    /** A：只用这一本相册。 */
    private fun changeFromOneAlbum(
        context: Context,
        prefs: Prefs,
        store: AlbumStore,
        indexStore: IndexStore,
        album: Album
    ): Result<String> {
        val list = indexStore.load(album.id).toMutableList()
        if (list.isEmpty()) return Result.failure(IllegalStateException("相册里没有图"))

        // 最近换过的那几十张，不管走哪套进度都先躲开，免得跨模式时马上又撞上刚看过的那张。
        val recent = RecentStore(context).load().toSet()

        // 一张读不出来（被删了、改名了、格式不支持）就换这张相册里的下一张，
        // 同时把这条失效记录从索引里剔掉，省得下回又撞上同一张。
        var tries = 0
        while (list.isNotEmpty() && tries < MAX_TRIES_PER_ALBUM) {
            tries++
            val index = pickIndex(list, album, prefs.shuffle, prefs.lastAppliedUri, recent)
            val uri = list[index]
            val result = WallpaperEngine.apply(context, uri, prefs.cropMode, prefs.sizeMode)

            if (result.isSuccess) {
                album.lastAppliedAt = System.currentTimeMillis()
                album.lastAppliedUri = uri
                store.update(album)
                RecentStore(context).remember(uri)

                prefs.lastAppliedAt = album.lastAppliedAt
                prefs.lastAppliedUri = uri
                prefs.appliedCount = prefs.appliedCount + 1
                return Result.success(uri)
            }

            list.removeAt(index)
            album.count = list.size
            album.cursor = if (list.isEmpty()) 0 else album.cursor % list.size
            album.bag = ""
            if (list.isEmpty()) {
                store.update(album)
            }
            indexStore.save(album.id, list)
        }
        return Result.failure(IllegalStateException("相册里没有能用的图片"))
    }

    /**
     * 混着抽：把这几本相册里的图合成一副牌。
     *
     * 这副牌存在文件里，抽一张少一张，抽完一轮才重新洗，
     * 所以“轮换的时候不重复”是跨相册算的，而不是各本算各的。
     * 相册增删（或牌的 key 对不上）时，牌会重新洗。
     */
    private fun changeFromPool(
        context: Context,
        prefs: Prefs,
        store: AlbumStore,
        indexStore: IndexStore,
        albums: List<Album>
    ): Result<String> {
        // 牌的 key 里带两样东西：
        // 1) 每本相册图清单的指纹——图有增删（重扫过、删过图、加了新图）就换一副新牌，
        //    这样新加的图不用等一整轮才出现，删掉的图也不会留在牌里白占位置；
        // 2) 你选的“随机还是顺序”——切换时牌会按新方式重排。
        val key = albums.sortedBy { it.id }
            .joinToString(",") { it.id + ":" + indexStore.stamp(it.id) } +
                if (prefs.shuffle) "|rand" else "|order"
        val bagStore = PoolBagStore(context)
        val remaining = bagStore.load(key) ?: buildBag(albums, indexStore, prefs.shuffle)
        if (remaining.isEmpty()) {
            remaining.addAll(buildBag(albums, indexStore, prefs.shuffle))
        }

        val byId = albums.associateBy { it.id }
        val current = prefs.lastAppliedUri

        // 最近换过的那些挪到牌堆最前面（最后才抽到），这一轮就自然躲开了它们，
        // 跨模式时也不会马上又撞上刚看过的那张。
        // 整副牌都在名单里（相册图太少）就不折腾了，不然会抽不出东西。
        val recent = RecentStore(context).load().toSet()
        val deferred = remaining.filter { it.substringAfter('\t', "") in recent }
        if (deferred.isNotEmpty() && deferred.size < remaining.size) {
            val rest = remaining.filterNot { it in deferred }
            remaining.clear()
            remaining.addAll(deferred)
            remaining.addAll(rest)
        }

        var tries = 0
        while (remaining.isNotEmpty() && tries < MAX_TRIES_PER_POOL) {
            tries++
            val entry = remaining.removeAt(remaining.size - 1)
            val album = byId[entry.substringBefore('\t')]
            val uri = entry.substringAfter('\t', "")
            if (album == null || uri.isEmpty()) continue
            // 抽到的正好是屏幕上这张：扔回牌堆尾部换个位置，本轮先不用它。
            if (uri == current && remaining.isNotEmpty()) {
                remaining.add(0, entry)
                continue
            }
            if (!indexStore.load(album.id).contains(uri)) continue

            val result = WallpaperEngine.apply(context, uri, prefs.cropMode, prefs.sizeMode)
            if (result.isSuccess) {
                album.lastAppliedAt = System.currentTimeMillis()
                album.lastAppliedUri = uri
                store.update(album)
                RecentStore(context).remember(uri)

                prefs.lastAppliedAt = album.lastAppliedAt
                prefs.lastAppliedUri = uri
                prefs.appliedCount = prefs.appliedCount + 1
                bagStore.save(key, remaining)
                return Result.success(uri)
            }
        }
        bagStore.save(key, remaining)
        return Result.failure(IllegalStateException("相册里没有能用的图片"))
    }

    /**
     * 把这几本相册里的所有图凑成一副牌，每张记成“相册id<TAB>图片uri”。
     *
     * 你在设置页选了“随机”就把牌洗乱；没选随机就按相册顺序、每本里再按图片顺序排好，
     * 这样“顺序”模式下就是老老实实一本接一本地往下走。
     * 牌是从末尾往外抽的，所以顺序模式下先把它倒过来放，抽出来才是正的顺序。
     */
    private fun buildBag(albums: List<Album>, indexStore: IndexStore, shuffle: Boolean): MutableList<String> {
        val out = mutableListOf<String>()
        for (album in albums) {
            for (uri in indexStore.load(album.id)) {
                out.add(album.id + "\t" + uri)
            }
        }
        if (shuffle) out.shuffle() else out.reverse()
        return out
    }

    /**
     * 在一本相册里挑一张：
     * 顺序模式走游标，随机模式走“洗牌袋”，一轮之内保证不重复；
     * 两种模式都会避开 excludeUri（屏幕上正在显示的那张）和 recent（最近换过的那几十张）。
     * 要是整本都在 recent 里（图太少），就只能退回去照常挑，不然永远挑不出来。
     */
    private fun pickIndex(
        list: List<String>,
        album: Album,
        shuffle: Boolean,
        excludeUri: String,
        recent: Set<String>
    ): Int {
        val size = list.size
        if (size <= 1) return 0
        val banned = if (excludeUri.isEmpty()) -1 else list.indexOf(excludeUri)

        fun blocked(i: Int) = i == banned || list[i] in recent

        if (!shuffle) {
            var current = ((album.cursor % size) + size) % size
            var guard = 0
            while (guard < size && blocked(current)) {
                current = (current + 1) % size
                guard++
            }
            album.cursor = (current + 1) % size
            return current
        }

        var bag = album.bag
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 0 until size }

        // 这一轮挑完了就重新洗一副，保证一轮之内不重复。
        if (bag.isEmpty()) bag = (0 until size).shuffled()

        var allowed = bag.filter { !blocked(it) }
        // 袋里剩下的全在“最近看过”里，就退一步只避开屏幕上这张。
        if (allowed.isEmpty()) allowed = bag.filter { it != banned }
        if (allowed.isEmpty()) allowed = bag

        val index = allowed.random()
        album.bag = bag.filter { it != index }.joinToString(",")
        return index
    }

    /** 按现在的“图片位置/大小”把当前这张重画一遍，不动轮换进度、也不算换了一张。 */
    fun reapplyCurrent(context: Context): Result<String> = synchronized(lock) {
        val prefs = Prefs(context)
        val uri = prefs.lastAppliedUri
        if (uri.isEmpty()) return Result.failure(IllegalStateException("还没有换过壁纸"))
        WallpaperEngine.apply(context, uri, prefs.cropMode, prefs.sizeMode).map { uri }
    }

    /**
     * 把某个相册重新扫一遍，返回图片数量。
     *
     * 重点是“重扫不等于重来”：以前一重扫就把顺序进度清零，每天定时扫一次，
     * 顺序模式下天天从头开始、刚看过的一批图又挨个重放一遍。
     * 现在按三种情况接：
     * - 图一点没变 → 进度原样留着，明天扫完接着往下走；
     * - 图有增删 → 顺着“上次换的那张”往后接（找不到就按旧位置折算），不从头来；
     * - 扫出来是空的 → 进度清零。
     * 洗牌袋里存的是旧位置编号，图一动就对不上号了，所以图一变就清掉重洗。
     */
    fun rescanAlbum(context: Context, album: Album): Int = synchronized(lock) {
        val indexStore = IndexStore(context)
        val before = indexStore.load(album.id)
        val list = runCatching {
            ImageIndexer.scan(context, android.net.Uri.parse(album.uri))
        }.getOrDefault(emptyList())
        // 图没变就别重写清单：重写了指纹就会变，混着换的那副牌会被迫重洗，等于每天白丢一轮。
        if (list != before) indexStore.save(album.id, list)

        val updated = AlbumStore(context).load().firstOrNull { it.id == album.id } ?: album
        updated.count = list.size
        when {
            list.isEmpty() -> {
                updated.cursor = 0
                updated.bag = ""
            }
            list == before -> {
                // 图没变，进度留着，只是防一手图变少了位置越界。
                updated.cursor = updated.cursor % list.size
            }
            else -> {
                val last = updated.lastAppliedUri
                val at = if (last.isEmpty()) -1 else list.indexOf(last)
                updated.cursor = when {
                    at >= 0 -> (at + 1) % list.size
                    before.isEmpty() -> 0
                    // 上次那张被删了：按原来的相对位置折到新清单上，别跳太多。
                    else -> ((updated.cursor.toLong() * list.size) / before.size).toInt() % list.size
                }
                updated.bag = ""
            }
        }
        AlbumStore(context).update(updated)
        list.size
    }
}
