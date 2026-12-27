package com.mtime.autowallpaper

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator

/**
 * 三个页签：更改 / 相册 / 设置。
 * 结构照着原来那个 Wallpaper Changer 的样子做，但底层是自己的实现：
 * 系统静态壁纸 + WorkManager 定时，不依赖动态壁纸，也不需要额外权限。
 */
class MainActivity : AppCompatActivity() {

    /** 从“电池优化”确认框回来后，接着把用户送到自启动页；用单调时间防重入。 */
    private var chainAutoStartAt = 0L

    private val batteryRequest = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // 系统对话框关掉了，继续第二步
        if (chainAutoStartAt > 0L) {
            chainAutoStartAt = 0L
            KeepAlive.openAutoStart(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyWindowInsets()
        Migration.run(this)

        val pager = findViewById<ViewPager2>(R.id.pager)
        val tabs = findViewById<TabLayout>(R.id.tabs)

        pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 3

            override fun createFragment(position: Int): Fragment = when (position) {
                0 -> ChangeFragment()
                1 -> AlbumsFragment()
                else -> SettingsFragment()
            }
        }
        pager.offscreenPageLimit = 2

        val titles = arrayOf(
            getString(R.string.tab_change),
            getString(R.string.tab_albums),
            getString(R.string.tab_settings)
        )
        TabLayoutMediator(tabs, pager) { tab, position ->
            tab.text = titles[position]
        }.attach()

        maybePromptKeepAlive()
    }

    override fun onResume() {
        super.onResume()
        // 有的系统把电池优化做成透明页，launcher 回调不一定触发，这里兜一层
        if (chainAutoStartAt > 0L && SystemClock.elapsedRealtime() - chainAutoStartAt > 1500L) {
            chainAutoStartAt = 0L
            KeepAlive.openAutoStart(this)
        }
    }

    /** 装完第一次打开时弹一次，把两件事一次性讲清楚。 */
    private fun maybePromptKeepAlive() {
        val prefs = Prefs(this)
        if (prefs.keepAlivePrompted) return
        prefs.keepAlivePrompted = true
        window.decorView.post { showKeepAliveDialog() }
    }

    /** “设置”页那个按钮也走这里，随时可以再来一遍。 */
    fun showKeepAliveDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.keepalive_prompt_title)
            .setMessage(R.string.keepalive_prompt_body)
            .setPositiveButton(R.string.keepalive_prompt_ok) { _, _ ->
                if (KeepAlive.isBatteryExempt(this)) {
                    KeepAlive.openAutoStart(this)
                } else {
                    chainAutoStartAt = SystemClock.elapsedRealtime()
                    batteryRequest.launch(
                        android.content.Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:$packageName")
                        )
                    )
                }
            }
            .setNegativeButton(R.string.keepalive_prompt_later, null)
            .show()
    }

    /** 安卓 15 起强制全面屏，把状态栏/导航栏高度补成内边距，免得标题顶到时间下面。 */
    private fun applyWindowInsets() {
        val root = findViewById<android.view.View>(R.id.rootLayout)
        val baseTop = root.paddingTop
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(view.paddingLeft, baseTop + bars.top, view.paddingRight, bars.bottom)
            insets
        }
    }
}
