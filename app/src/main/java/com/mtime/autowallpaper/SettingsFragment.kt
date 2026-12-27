package com.mtime.autowallpaper

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import java.util.concurrent.Executors

/**
 * “设置”页：图片怎么放、放多大、多久重扫、随机还是顺序，以及让它别被系统杀掉。
 */
class SettingsFragment : Fragment(R.layout.fragment_settings) {

    private lateinit var prefs: Prefs
    private var binding = false
    private val io = Executors.newSingleThreadExecutor()

    private var cropButtons: List<RadioButton> = emptyList()
    private var sizeButtons: List<RadioButton> = emptyList()
    private var rescanSwitch: MaterialSwitch? = null
    private var rescanInput: TextInputEditText? = null
    private var rescanRow: LinearLayout? = null
    private var shuffleSwitch: MaterialSwitch? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        prefs = Prefs(requireContext())

        rescanSwitch = view.findViewById(R.id.rescanSwitch)
        rescanInput = view.findViewById(R.id.rescanInput)
        rescanRow = view.findViewById(R.id.rescanRow)
        shuffleSwitch = view.findViewById(R.id.shuffleSwitch)

        // 二选一：自己管互斥，保证任何时刻只有一个被选中
        cropButtons = listOf(
            view.findViewById(R.id.cropFill),
            view.findViewById(R.id.cropFit)
        )
        sizeButtons = listOf(
            view.findViewById(R.id.sizeDisplay),
            view.findViewById(R.id.sizeLauncher)
        )
        applyOrangeTint(cropButtons + sizeButtons)
        setupSingleChoice(cropButtons) { index ->
            prefs.cropMode = when (index) {
                1 -> WallpaperEngine.CROP_FIT
                else -> WallpaperEngine.CROP_FILL
            }
            reapplyCurrentWallpaper()
        }
        setupSingleChoice(sizeButtons) { index ->
            prefs.sizeMode = if (index == 1) {
                WallpaperEngine.SIZE_LAUNCHER
            } else {
                WallpaperEngine.SIZE_DISPLAY
            }
            reapplyCurrentWallpaper()
        }
        rescanSwitch?.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            val hours = if (checked) {
                rescanInput?.text?.toString()?.toIntOrNull()?.coerceIn(1, 168) ?: 12
            } else 0
            prefs.rescanHours = hours
            if (checked) rescanInput?.setText(hours.toString())
            updateRescanRow()
            Scheduler.scheduleRescan(requireContext(), hours)
        }
        rescanInput?.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveRescanHours()
        }
        rescanInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                saveRescanHours()
                true
            } else false
        }
        shuffleSwitch?.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            prefs.shuffle = checked
        }

        // 说明文字现在和选项同一排，点说明也等于点这个选项
        val descToButton = mapOf(
            R.id.cropFillDesc to cropButtons[0],
            R.id.cropFitDesc to cropButtons[1],
            R.id.sizeDisplayDesc to sizeButtons[0],
            R.id.sizeLauncherDesc to sizeButtons[1]
        )
        descToButton.forEach { (descId, button) ->
            view.findViewById<TextView>(descId).setOnClickListener { button.performClick() }
        }

        view.findViewById<MaterialButton>(R.id.keepaliveButton).setOnClickListener {
            (activity as? MainActivity)?.showKeepAliveDialog()
        }
        view.findViewById<MaterialButton>(R.id.helpButton).setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.help_title)
                .setMessage(R.string.help_body)
                .setPositiveButton(R.string.dialog_ok, null)
                .show()
        }

        bindValues()
    }

    override fun onResume() {
        super.onResume()
        bindValues()
        LiveWallpaperService.ensureImage(requireContext())
    }
    override fun onDestroy() {
        super.onDestroy()
        io.shutdownNow()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        cropButtons = emptyList()
        sizeButtons = emptyList()
        rescanSwitch = null
        rescanInput = null
        rescanRow = null
        shuffleSwitch = null
    }

    /** 改了“图片位置/大小”就立刻把桌面上这张重画一遍，不用等下一次换图。 */
    private fun reapplyCurrentWallpaper() {
        val appContext = context?.applicationContext ?: return
        io.execute { runCatching { Rotation.reapplyCurrent(appContext) } }
    }

    /** 选中是橙色，没选中是灰色（默认是主题那种蓝紫色，这里统一换成橙色）。 */
    private fun applyOrangeTint(buttons: List<RadioButton>) {
        val checked = ContextCompat.getColor(requireContext(), R.color.select_orange)
        val normal = ContextCompat.getColor(requireContext(), R.color.select_normal)
        val tint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(checked, normal)
        )
        buttons.forEach { it.buttonTintList = tint }
    }

    /**
     * 让一组单选按钮真正“只能选一个”。     * （这几个按钮外面套了一层横排布局，安卓自带的 RadioGroup 管不到里面的按钮，
     *  会出现好几个同时亮着的情况，所以这里自己管互斥。）
     */
    private fun setupSingleChoice(buttons: List<RadioButton>, onPick: (Int) -> Unit) {
        buttons.forEachIndexed { index, button ->
            button.setOnClickListener {
                if (binding) return@setOnClickListener
                buttons.forEachIndexed { i, other ->
                    if (i != index) other.isChecked = false
                }
                button.isChecked = true
                onPick(index)
            }
        }
    }

    private fun bindValues() {
        if (!isAdded) return
        binding = true
        // “拉伸”已经去掉了：以前选过拉伸的，自动回到“填满”
        if (prefs.cropMode == WallpaperEngine.CROP_STRETCH) {
            prefs.cropMode = WallpaperEngine.CROP_FILL
        }
        val cropIndex = if (prefs.cropMode == WallpaperEngine.CROP_FIT) 1 else 0
        cropButtons.forEachIndexed { i, button -> button.isChecked = i == cropIndex }
        val sizeIndex = if (prefs.sizeMode == WallpaperEngine.SIZE_LAUNCHER) 1 else 0
        sizeButtons.forEachIndexed { i, button -> button.isChecked = i == sizeIndex }
        rescanSwitch?.isChecked = prefs.rescanHours > 0
        rescanInput?.setText((if (prefs.rescanHours > 0) prefs.rescanHours else 12).toString())
        shuffleSwitch?.isChecked = prefs.shuffle
        binding = false
        updateRescanRow()
    }

    private fun updateRescanRow() {
        rescanRow?.visibility = if (prefs.rescanHours > 0) View.VISIBLE else View.GONE
    }

    private fun saveRescanHours() {
        if (binding) return
        if (prefs.rescanHours <= 0) return
        val hours = rescanInput?.text?.toString()?.toIntOrNull()?.coerceIn(1, 168) ?: prefs.rescanHours
        prefs.rescanHours = hours
        rescanInput?.setText(hours.toString())
        rescanInput?.clearFocus()
        Scheduler.scheduleRescan(requireContext(), hours)
    }

    // ---------------------------------------------------------------- 系统设置跳转

}
