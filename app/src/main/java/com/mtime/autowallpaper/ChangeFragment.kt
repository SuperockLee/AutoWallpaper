package com.mtime.autowallpaper

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import java.util.concurrent.Executors

/**
 * “更改”页：看一眼上一张、设间隔、开关自动更换、随时手动换一张。
 * 布局照着截图那张“更改”页做，但去掉了需要动态壁纸才能实现的选项。
 */
class ChangeFragment : Fragment(R.layout.fragment_change) {

    private lateinit var prefs: Prefs
    private lateinit var store: AlbumStore
    private val io = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private var preview: ImageView? = null
    private var caption: TextView? = null
    private var autoSwitch: MaterialSwitch? = null
    private var intervalInput: TextInputEditText? = null
    private var unitSpinner: Spinner? = null
    private var unlockSwitch: MaterialSwitch? = null
    private var changeNowButton: MaterialButton? = null

    /** 回填界面时置为 true，避免把“程序设置的值”当成“用户操作”。 */
    private var binding = false
    private var previewToken = 0
    private var previewKey: String? = null
    private var previewBitmap: android.graphics.Bitmap? = null

    /** 安卓 13 起前台服务那行常驻通知需要通知权限；拒了服务照样跑，只是看不见通知。 */
    private val notifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { startUnlockService() }

    override fun onViewCreated(view: View, savedInstanceState: android.os.Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())
        store = AlbumStore(requireContext())

        preview = view.findViewById(R.id.previewImage)
        caption = view.findViewById(R.id.previewCaption)
        autoSwitch = view.findViewById(R.id.autoSwitch)
        intervalInput = view.findViewById(R.id.intervalInput)
        unitSpinner = view.findViewById(R.id.unitSpinner)
        unlockSwitch = view.findViewById(R.id.unlockSwitch)
        changeNowButton = view.findViewById(R.id.changeNowButton)

        unitSpinner?.adapter = ArrayAdapter.createFromResource(
            requireContext(), R.array.interval_units, android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        autoSwitch?.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (checked) startRunning() else stopRunning()
        }
        unlockSwitch?.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            prefs.changeOnUnlock = checked
            if (checked) startUnlockService() else stopUnlockService()
        }
        intervalInput?.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveInterval()
        }
        intervalInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                saveInterval()
                true
            } else false
        }
        unitSpinner?.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) {
                if (!binding) saveInterval()
            }

            override fun onNothingSelected(p: AdapterView<*>?) = Unit
        }
        // 点一下就直接换，成功不出任何提示
        changeNowButton?.setOnClickListener { changeOne(reportResult = false, stopOnFailure = false) }

        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        // 服务可能被系统清掉过，回到界面就补一次
        if (prefs.changeOnUnlock) UnlockService.start(requireContext())
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        ui.removeCallbacksAndMessages(null)
        preview = null
        caption = null
        autoSwitch = null
        intervalInput = null
        unitSpinner = null
        unlockSwitch = null
        changeNowButton = null
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    // ---------------------------------------------------------------- 交互

    private fun startRunning() {
        if (store.load().isEmpty()) {
            toast(getString(R.string.need_album))
            setSwitchSilently(false)
            return
        }
        prefs.running = true
        prefs.intervalUnit = currentUnit()
        prefs.intervalValue = currentValue()
        Scheduler.start(requireContext(), prefs.intervalMinutes())
        toast(getString(R.string.running_on))
        changeOne(reportResult = true, stopOnFailure = true)
    }

    private fun stopRunning() {
        prefs.running = false
        Scheduler.stop(requireContext())
        toast(getString(R.string.running_off))
        refreshAll()
    }

    /**
     * 解锁广播只能由常驻进程里的动态接收器收到，所以开这个开关等于常驻一个前台服务。
     * 安卓 13 起先问一下通知权限（只为让那行常驻通知可见），拒了也照开。
     */
    private fun startUnlockService() {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        UnlockService.start(ctx)
        toast(getString(R.string.unlock_on))
    }

    private fun stopUnlockService() {
        UnlockService.stop(requireContext())
        toast(getString(R.string.unlock_off))
    }

    private fun setSwitchSilently(checked: Boolean) {
        binding = true
        autoSwitch?.isChecked = checked
        binding = false
    }

    private fun currentValue(): Int =
        intervalInput?.text?.toString()?.toIntOrNull()?.coerceIn(1, 999) ?: prefs.intervalValue

    private fun currentUnit(): String = when (unitSpinner?.selectedItemPosition) {
        1 -> "hour"
        2 -> "day"
        else -> "min"
    }

    private fun saveInterval() {
        if (binding) return
        val value = currentValue()
        prefs.intervalValue = value
        prefs.intervalUnit = currentUnit()
        intervalInput?.setText(value.toString())
        intervalInput?.clearFocus()
        if (prefs.running) {
            // 接着上次换图的时间往下排，不从“现在”重新等一整个间隔
            Scheduler.start(requireContext(), prefs.intervalMinutes(), prefs.lastAppliedAt)
        }
        refreshAll()
    }

    private fun changeOne(reportResult: Boolean, stopOnFailure: Boolean) {
        changeNowButton?.isEnabled = false
        val appContext = requireContext().applicationContext
        io.execute {
            val result = Rotation.changeOne(appContext)
            ui.post {
                if (!isAdded) return@post
                changeNowButton?.isEnabled = true
                // 换成功了不吭声；失败了才提示一句，免得以为点了没反应
                result.onFailure { toast(getString(R.string.failed, it.message ?: "未知错误")) }
                // 当前时段那本没图、临时借了别的相册：说一句，免得以为是按时间走错了
                Rotation.borrowedFrom?.let { name ->
                    if (result.isSuccess) toast(getString(R.string.borrowed_album, name))
                }
                if (reportResult) {
                    result.onSuccess { toast(getString(R.string.changed)) }
                }
                if (result.isFailure && stopOnFailure) {
                    prefs.running = false
                    Scheduler.stop(requireContext())
                    setSwitchSilently(false)
                }
                refreshAll()
            }
        }
    }

    // ---------------------------------------------------------------- 界面刷新

    private fun refreshAll() {
        if (!isAdded) return
        binding = true
        autoSwitch?.isChecked = prefs.running
        intervalInput?.setText(prefs.intervalValue.toString())
        unlockSwitch?.isChecked = prefs.changeOnUnlock
        unitSpinner?.setSelection(
            when (prefs.intervalUnit) {
                "hour" -> 1
                "day" -> 2
                else -> 0
            }, false
        )
        binding = false
        loadPreview()
    }

    private fun loadPreview() {
        val uri = prefs.lastAppliedUri
        if (uri.isBlank()) {
            preview?.setImageDrawable(null)
            previewKey = null
            caption?.text = getString(R.string.preview_none)
            return
        }
        caption?.text = getString(
            R.string.preview_caption,
            timeAgo(System.currentTimeMillis(), prefs.lastAppliedAt)
        )

        // 图没换过就直接用手里这张，别每次都重新解码再淡入（不然来回滑页会闪）
        if (uri == previewKey && previewBitmap != null) {
            preview?.setImageBitmap(previewBitmap)
            return
        }

        val token = ++previewToken
        val appContext = requireContext().applicationContext
        io.execute {
            val bitmap = WallpaperEngine.loadPreview(appContext, uri, 720)
            ui.post {
                if (!isAdded || token != previewToken) return@post
                val image = preview ?: return@post
                if (bitmap == null) return@post
                previewKey = uri
                previewBitmap = bitmap
                // 换图时淡入，别硬切，看着更顺
                image.setImageBitmap(bitmap)
                image.alpha = 0.2f
                image.animate().alpha(1f).setDuration(320L).start()
            }
        }
    }
}



