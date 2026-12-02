package com.example.lantouchpad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.text.InputType
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

/**
 * Reusable remote-desktop navigation rail and glass settings panels.
 * Presentation lives here; MainActivity owns connection and protocol behavior.
 */
class RemoteControlChrome(
    private val activity: Activity,
    private val host: FrameLayout,
    private val dispatch: (action: String, value: String?, enabled: Boolean?) -> Unit
) {
    private val prefs = activity.getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE)
    private val overlay = FrameLayout(activity)
    private val railScroll = ScrollView(activity)
    private val rail = LinearLayout(activity)
    private val panel = LinearLayout(activity)
    private val panelBack = TextView(activity)
    private val panelTitle = TextView(activity)
    private val body = LinearLayout(activity)
    private val floatingMousePad = TouchpadView(activity)
    private val chromeHandle = TextView(activity)
    private val imeBar = LinearLayout(activity)
    private val imeInput = EditText(activity)
    private val imeSendButton = TextView(activity)
    private val chromeHandle = TextView(activity)
    private val imeBar = LinearLayout(activity)
    private val imeInput = EditText(activity)
    private val imeSendButton = TextView(activity)
    private var keyboardPanelView: View? = null
    private var gamepadPanelView: View? = null
    private var keyboardVisible = false
    private var gamepadMode = false
    private var chromeExpanded = false
    private var systemImeRequested = false
    private var chromeExpanded = false
    private var systemImeRequested = false

    private var connected = false
    private var activePanel: String? = null
    private var watchMode = false
    private var muteHost = prefs.getBoolean("mute_host", true)
    private var privacyScreenEnabled = prefs.getBoolean("privacy_screen", false)
    private var fps = prefs.getInt("fps", 30)
    private var quality = prefs.getString("quality", "hd8") ?: "hd8"
    private var bitrate = prefs.getInt("custom_bitrate", 8)
    private var monitor = prefs.getInt("monitor", 1)
    private var streamStatsLabel = "实际输出：等待 Windows 统计"
    private var monitorOptions: List<Pair<Int, String>> = listOf(1 to "显示器 1 · 等待 Windows 信息")

    init {
        overlay.visibility = View.GONE
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        buildPanel()
        buildRail()
        overlay.addView(panel)
        overlay.addView(railScroll)
        chromeHandle.apply {
            text = "☰"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = shape(Color.argb(220, 25, 35, 49), 18, 1)
            elevation = dp(22).toFloat()
            contentDescription = "展开远控工具栏"
            setOnClickListener { setChromeExpanded(!chromeExpanded) }
        }
        overlay.addView(chromeHandle)
        imeBar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = shape(Color.argb(230, 24, 34, 48), 14, 1)
            setPadding(dp(8), dp(4), dp(6), dp(4))
            elevation = dp(15).toFloat()
            visibility = View.GONE
        }
        imeInput.apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            isSingleLine = true
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF9AA8BA.toInt())
            hint = "使用手机输入法输入文字"
            background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            setPadding(dp(7), 0, dp(7), 0)
            isFocusableInTouchMode = true
            setOnEditorActionListener { _, actionId, event ->
                val sendAction = actionId == EditorInfo.IME_ACTION_SEND ||
                    (event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER && event.action == android.view.KeyEvent.ACTION_DOWN)
                if (sendAction) {
                    submitSystemInput()
                    true
                } else false
            }
        }
        imeSendButton.apply {
            text = "发送"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = shape(0xFF2563EB.toInt(), 10)
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { submitSystemInput() }
        }
        imeBar.addView(imeInput, LinearLayout.LayoutParams(0, -1, 1f))
        imeBar.addView(imeSendButton, LinearLayout.LayoutParams(-2, -1))
        overlay.addView(imeBar)
        floatingMousePad.onMouseEvent = { event -> dispatch("mouse", event.toString(), null) }
        floatingMousePad.elevation = dp(7).toFloat()
        floatingMousePad.visibility = View.GONE
        overlay.addView(floatingMousePad)
        updateMousePadVisibility()
        updateLayout()
        host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateLayout() }
        host.viewTreeObserver.addOnGlobalLayoutListener {
            if (systemImeRequested) {
                val visibleFrame = Rect()
                host.rootView.getWindowVisibleDisplayFrame(visibleFrame)
                val keyboardNowVisible = host.rootView.height - visibleFrame.bottom > dp(140)
                if (keyboardVisible != keyboardNowVisible) {
                    keyboardVisible = keyboardNowVisible
                    updateGamepadVisibility()
                    updateMousePadVisibility()
                }
            }
        }
    }

    fun setConnected(value: Boolean) {
        connected = value
        overlay.visibility = if (value) View.VISIBLE else View.GONE
        if (value) setChromeExpanded(false)
        if (!value) {
            hideSystemKeyboard()
            closePanel()
            keyboardVisible = false
            privacyScreenEnabled = false
            prefs.edit().putBoolean("privacy_screen", false).apply()
            keyboardPanelView?.visibility = View.GONE
            gamepadPanelView?.visibility = View.GONE
        } else {
            updateGamepadVisibility()
            updateMousePadVisibility()
        }
    }

    fun setWatchMode(value: Boolean) {
        watchMode = value
        rebuildRail()
        updateGamepadVisibility()
        updateMousePadVisibility()
    }

    fun setPrivacyScreenEnabled(value: Boolean) {
        privacyScreenEnabled = value
        prefs.edit().putBoolean("privacy_screen", value).apply()
        if (activePanel == "security") buildSecurityPanel()
    }

    fun setHostMuteEnabled(value: Boolean) {
        muteHost = value
        prefs.edit().putBoolean("mute_host", value).apply()
        rebuildRail()
        if (activePanel == "security") buildSecurityPanel()
    }

    fun attachKeyboardPanel(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
        keyboardPanelView = view
        view.visibility = View.GONE
        view.elevation = dp(14).toFloat()
        overlay.addView(view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            leftMargin = dp(8)
            rightMargin = dp(76)
            bottomMargin = dp(8)
        })
        railScroll.bringToFront()
        floatingMousePad.bringToFront()
    }

    fun attachGamepadPanel(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
        gamepadPanelView = view
        view.elevation = dp(12).toFloat()
        gamepadMode = view.visibility == View.VISIBLE
        overlay.addView(view, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(290),
            Gravity.BOTTOM
        ).apply {
            leftMargin = dp(8)
            rightMargin = dp(76)
            bottomMargin = dp(8)
        })
        updateGamepadVisibility()
        view.bringToFront()
        railScroll.bringToFront()
    }

    fun setGamepadMode(value: Boolean) {
        gamepadMode = value
        updateGamepadVisibility()
        updateMousePadVisibility()
    }

    fun setKeyboardVisible(value: Boolean) {
        keyboardVisible = value
        updateGamepadVisibility()
        updateMousePadVisibility()
        if (value) chromeHandle.bringToFront()
    }

    fun updateMonitors(items: List<Pair<Int, String>>, selected: Int) {
        monitorOptions = items.ifEmpty { listOf(1 to "显示器 1 · 暂无显示器信息") }
        monitor = selected
        prefs.edit().putInt("monitor", selected).apply()
        if (activePanel == "display") buildDisplayPanel()
    }

    fun updateStreamStats(width: Int, height: Int, actualFps: Double, bitrateMbps: Double, targetFps: Int = fps) {
        streamStatsLabel = "${width}×${height} · 目标 ${targetFps} FPS / 实际 ${"%.1f".format(actualFps)} FPS · ${"%.2f".format(bitrateMbps)} Mbps"
        if (activePanel == "display") buildDisplayPanel()
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density + 0.5f).toInt()

    private fun shape(color: Int, radius: Int = 16, stroke: Int = 0): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (stroke > 0) setStroke(dp(stroke), Color.argb(55, 255, 255, 255))
        }

    private fun text(value: String, size: Float = 13f, color: Int = 0xFFF4F7FC.toInt(), bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun buildPanel() {
        panel.orientation = LinearLayout.VERTICAL
        panel.background = shape(Color.argb(217, 40, 40, 45), 22, 1)
        panel.elevation = dp(18).toFloat()
        panel.clipToOutline = true
        panel.visibility = View.GONE
        panel.setPadding(dp(14), dp(10), dp(14), dp(12))

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        panelBack.apply {
            text = "‹"
            textSize = 27f
            setTextColor(0xFFE6EDF7.toInt())
            gravity = Gravity.CENTER
            background = shape(Color.argb(36, 255, 255, 255), 11)
            visibility = View.GONE
            setOnClickListener { closePanel() }
        }
        header.addView(panelBack, LinearLayout.LayoutParams(dp(34), dp(38)).apply {
            marginEnd = dp(8)
        })
        panelTitle.textSize = 17f
        panelTitle.setTextColor(Color.WHITE)
        panelTitle.setTypeface(null, android.graphics.Typeface.BOLD)
        header.addView(panelTitle, LinearLayout.LayoutParams(0, dp(46), 1f))
        val close = text("×", 24f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = shape(Color.argb(40, 255, 255, 255), 12)
            setOnClickListener { closePanel() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(38), dp(38)))
        panel.addView(header)
        panel.addView(View(activity).apply { setBackgroundColor(Color.argb(36, 255, 255, 255)) },
            LinearLayout.LayoutParams(-1, dp(1)))

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(4))
        }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        panel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun buildRail() {
        railScroll.isVerticalScrollBarEnabled = false
        railScroll.background = shape(Color.argb(224, 18, 21, 28), 18, 1)
        railScroll.setPadding(dp(4), dp(7), dp(4), dp(7))
        rail.orientation = LinearLayout.VERTICAL
        rail.gravity = Gravity.CENTER_HORIZONTAL
        railScroll.addView(rail, FrameLayout.LayoutParams(-1, -2))
        rebuildRail()
    }

    private fun rebuildRail() {
        rail.removeAllViews()
        nav("↗", "退出远控", "disconnect")
        nav("⟳", "旋转屏幕", "rotate")
        nav(if (muteHost) "◖" else "♫", if (muteHost) "静音" else "声音", "sound")
        nav(if (watchMode) "◉" else "◎", if (watchMode) "仅观看中" else "仅观看", "watch")
        nav("⌖", "操作", "operation")
        nav("⌨", "键盘", "keyboard")
        nav("▣", "显示", "display")
        nav("◇", "安全", "security")
        nav("✂", "截图", "screenshot")
        nav("⋯", "更多", "more")
    }

    private fun nav(glyph: String, label: String, action: String) {
        val item = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = shape(Color.TRANSPARENT, 13)
            setOnClickListener { onNavigation(action) }
            contentDescription = label
        }
        item.addView(text(glyph, 20f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, dp(27)))
        item.addView(text(label, 9f, 0xFFD2D8E2.toInt()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, dp(19)))
        rail.addView(item, LinearLayout.LayoutParams(-1, dp(51)).apply { bottomMargin = dp(2) })
    }

    private fun onNavigation(action: String) {
        when (action) {
            "disconnect" -> AlertDialog.Builder(activity)
                .setTitle("退出远程控制")
                .setMessage("确定结束当前远程会话吗？")
                .setNegativeButton("继续控制", null)
                .setPositiveButton("退出") { _, _ -> dispatch("disconnect", null, null) }
                .show()
            "rotate" -> dispatch("rotate", null, null)
            "sound" -> {
                muteHost = !muteHost
                prefs.edit().putBoolean("mute_host", muteHost).apply()
                dispatch("setting", "mute_host", muteHost)
                rebuildRail()
            }
            "watch" -> {
                watchMode = !watchMode
                dispatch("watch", null, watchMode)
                rebuildRail()
                toast(if (watchMode) "已切换为仅观看模式" else "已恢复远程操作")
            }
            "operation", "display", "security", "more" -> openPanel(action)
            "keyboard" -> dispatch("keyboard", null, null)
            "screenshot" -> dispatch("screenshot", null, null)
        }
    }

    private fun updateLayout() {
        val density = activity.resources.displayMetrics.density
        val widthPx = host.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val screenDp = (widthPx / density).toInt()
        val panelWidth = dp(min(360, max(246, screenDp - 88)))
        panel.layoutParams = FrameLayout.LayoutParams(panelWidth, -1, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(76)
            topMargin = dp(8)
            bottomMargin = dp(8)
        }
        railScroll.layoutParams = FrameLayout.LayoutParams(dp(68), -1, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(4)
            topMargin = dp(8)
            bottomMargin = dp(8)
        }
        chromeHandle.layoutParams = FrameLayout.LayoutParams(dp(48), dp(28), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(5)
        }
        imeBar.layoutParams = FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM).apply {
            leftMargin = dp(10)
            rightMargin = dp(82)
            bottomMargin = dp(8)
        }
        chromeHandle.layoutParams = FrameLayout.LayoutParams(dp(48), dp(28), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(5)
        }
        imeBar.layoutParams = FrameLayout.LayoutParams(-1, dp(48), Gravity.BOTTOM).apply {
            leftMargin = dp(10)
            rightMargin = dp(82)
            bottomMargin = dp(8)
        }
        val padWidth = if (screenDp >= 600) 250 else 214
        floatingMousePad.layoutParams = FrameLayout.LayoutParams(dp(padWidth), dp(116), Gravity.START or Gravity.BOTTOM).apply {
            marginStart = dp(12)
            bottomMargin = dp(12)
        }
    }

    private fun updateGamepadVisibility() {
        gamepadPanelView?.visibility = if (connected && chromeExpanded && activePanel == null && gamepadMode && !keyboardVisible && !watchMode) View.VISIBLE else View.GONE
    }

    private fun setChromeExpanded(expanded: Boolean) {
        chromeExpanded = expanded
        if (!expanded) {
            closePanel()
            keyboardVisible = false
            keyboardPanelView?.visibility = View.GONE
            gamepadPanelView?.visibility = View.GONE
            hideSystemKeyboard()
        }
        railScroll.visibility = if (connected && expanded) View.VISIBLE else View.GONE
        chromeHandle.visibility = if (connected) View.VISIBLE else View.GONE
        chromeHandle.text = if (expanded) "×" else "☰"
        chromeHandle.contentDescription = if (expanded) "隐藏远控工具栏" else "展开远控工具栏"
        updateGamepadVisibility()
        updateMousePadVisibility()
        if (expanded) railScroll.bringToFront()
        chromeHandle.bringToFront()
    }

    fun openSystemKeyboard() {
        systemImeRequested = true
        keyboardVisible = true
        keyboardPanelView?.visibility = View.GONE
        gamepadPanelView?.visibility = View.GONE
        closePanel()
        updateGamepadVisibility()
        updateMousePadVisibility()
        imeBar.visibility = View.VISIBLE
        imeBar.bringToFront()
        imeInput.isFocusableInTouchMode = true
        imeInput.requestFocus()
        imeInput.post {
            val manager = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            manager.showSoftInput(imeInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun submitSystemInput() {
        val content = imeInput.text?.toString().orEmpty()
        if (content.isNotBlank()) dispatch("keyboard_text", content, null)
        imeInput.text?.clear()
        imeInput.requestFocus()
    }

    fun hideSystemKeyboard() {
        systemImeRequested = false
        keyboardVisible = false
        imeBar.visibility = View.GONE
        try {
            val manager = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            manager.hideSoftInputFromWindow(imeInput.windowToken, 0)
        } catch (_: Exception) { }
        updateGamepadVisibility()
        updateMousePadVisibility()
    }

    fun syncScreenSettings(qualityName: String, fpsValue: Int, bitrateValue: Int, monitorValue: Int) {
        quality = qualityName
        fps = fpsValue
        bitrate = bitrateValue
        monitor = monitorValue
        prefs.edit().putString("quality", quality).putInt("fps", fps)
            .putInt("custom_bitrate", bitrate).putInt("monitor", monitor).apply()
        if (activePanel == "display") buildDisplayPanel()
    }

    private fun updateMousePadVisibility() {
        val relativePointerMode = prefs.getString("input_mode", "direct") == "relative"
        val gamepadVisible = gamepadPanelView?.visibility == View.VISIBLE
        val shouldShow = connected && chromeExpanded && activePanel == null && !keyboardVisible && !gamepadVisible && !watchMode && relativePointerMode &&
            prefs.getBoolean("virtual_mouse", true)
        floatingMousePad.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    private fun blurBackdrop(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) Api31Blur.apply(host, dp(8).toFloat(), enabled)
    }

    /** Isolated so Android 7-11 never need to load API-31 RenderEffect classes. */
    private object Api31Blur {
        fun apply(host: FrameLayout, radius: Float, enabled: Boolean) {
            val screen = host.findViewById<ScreenView>(R.id.screenView)
            screen?.setRenderEffect(
                if (enabled) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
                else null
            )
        }
    }

    private fun openPanel(name: String) {
        setChromeExpanded(true)
        keyboardVisible = false
        keyboardPanelView?.visibility = View.GONE
        hideSystemKeyboard()
        activePanel = name
        panelTitle.text = when (name) {
            "operation" -> "操作"
            "display" -> "显示"
            "security" -> "安全"
            else -> "更多工具"
        }
        panelBack.visibility = if (name == "display" || name == "security") View.VISIBLE else View.GONE
        when (name) {
            "operation" -> buildOperationPanel()
            "display" -> buildDisplayPanel()
            "security" -> buildSecurityPanel()
            else -> buildMorePanel()
        }
        panel.visibility = View.VISIBLE
        keyboardPanelView?.bringToFront()
        panel.bringToFront()
        chromeHandle.bringToFront()
        updateMousePadVisibility()
        blurBackdrop(true)
        panel.alpha = 0f
        panel.animate().alpha(1f).setDuration(150).start()
        updateGamepadVisibility()
    }

    private fun closePanel() {
        activePanel = null
        panel.visibility = View.GONE
        blurBackdrop(false)
        updateGamepadVisibility()
        updateMousePadVisibility()
    }

    private fun resetBody() {
        body.removeAllViews()
        body.orientation = LinearLayout.VERTICAL
    }

    private fun section(title: String) {
        body.addView(text(title, 12f, 0xFF9EABBD.toInt(), true),
            LinearLayout.LayoutParams(-1, dp(30)).apply { topMargin = dp(3) })
    }

    private fun card(title: String, subtitle: String? = null, glyph: String? = null): LinearLayout {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(Color.argb(66, 255, 255, 255), 15, 1)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (glyph != null) line.addView(text(glyph, 18f, 0xFFDCE6F4.toInt(), true),
            LinearLayout.LayoutParams(dp(28), dp(30)))
        line.addView(text(title, 13f, Color.WHITE, true).apply {
            maxLines = 2
        }, LinearLayout.LayoutParams(0, -2, 1f))
        container.addView(line)
        if (!subtitle.isNullOrBlank()) container.addView(text(subtitle, 11f, 0xFFADB8C8.toInt()),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        body.addView(container, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        return container
    }

    private fun toggle(
        title: String,
        subtitle: String?,
        key: String,
        defaultValue: Boolean,
        glyph: String? = null,
        supported: Boolean = true
    ) {
        val item = card(title, subtitle, glyph)
        if (key == "lock_after_session") {
            item.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.argb(66, 255, 255, 255))
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), Color.argb(125, 245, 158, 11))
            }
        }
        val control = Switch(activity).apply {
            // Unsupported controls must not look active even when the intended default is ON.
            isChecked = supported && prefs.getBoolean(key, defaultValue)
            isEnabled = supported
            thumbTintList = ColorStateList.valueOf(if (isChecked) 0xFF3B82F6.toInt() else 0xFF9AA4B2.toInt())
            trackTintList = ColorStateList.valueOf(if (isChecked) 0x883B82F6.toInt() else 0x55717D8E.toInt())
            setOnCheckedChangeListener { _, checked ->
                if (!supported) {
                    isChecked = defaultValue
                    toast("该功能尚未接入当前服务端")
                } else {
                    prefs.edit().putBoolean(key, checked).apply()
                    when (key) {
                        "virtual_mouse" -> updateMousePadVisibility()
                        "clipboard_sync" -> toast(if (checked) "已启用手动剪贴板同步入口" else "已关闭剪贴板同步入口")
                        else -> dispatch("setting", key, checked)
                    }
                    if (key == "mute_host") {
                        muteHost = checked
                        rebuildRail()
                    }
                }
            }
        }
        val heading = item.getChildAt(0) as? LinearLayout
        heading?.addView(control, LinearLayout.LayoutParams(-2, dp(38)).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = dp(8)
        })
        if (!supported) {
            val intended = if (defaultValue) "设计默认：开启" else "设计默认：关闭"
            item.addView(text("当前版本暂不可用（$intended），未发送设置请求", 10f, 0xFFF4B96A.toInt()),
                LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun segmented(options: List<Pair<String, String>>, selected: String, callback: (String) -> Unit) {
        val strip = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = shape(Color.argb(105, 8, 11, 17), 13)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        options.forEach { (label, value) ->
            val active = selected == value
            val button = text(label, 11f, if (active) Color.WHITE else 0xFFB5C0CF.toInt(), active).apply {
                gravity = Gravity.CENTER
                background = shape(if (active) 0xFF3B82F6.toInt() else Color.TRANSPARENT, 10)
                minHeight = dp(36)
                setOnClickListener { callback(value) }
            }
            strip.addView(button, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(2) })
        }
        body.addView(strip, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(10) })
    }

    private fun buildOperationPanel() {
        resetBody()
        section("操作模式")
        section("键盘输入方式")
        segmented(listOf("手机系统输入法" to "system", "软件虚拟键盘" to "virtual"),
            prefs.getString("remote_keyboard_mode", "system") ?: "system") { value ->
            prefs.edit().putString("remote_keyboard_mode", value).apply()
            toast(if (value == "system") "键盘将调用手机当前默认输入法" else "键盘将使用 LAN Touchpad 功能键盘")
            buildOperationPanel()
        }
        section("键盘输入方式")
        segmented(listOf("手机系统输入法" to "system", "软件虚拟键盘" to "virtual"),
            prefs.getString("remote_keyboard_mode", "system") ?: "system") { value ->
            prefs.edit().putString("remote_keyboard_mode", value).apply()
            toast(if (value == "system") "键盘将调用手机当前默认输入法" else "键盘将使用 LAN Touchpad 功能键盘")
            buildOperationPanel()
        }
        toggle("启用按键映射", null, "key_mapping", false, "⌘", supported = false)
        segmented(listOf("屏幕触控" to "direct", "鼠标指针" to "relative"),
            prefs.getString("input_mode", "direct") ?: "direct") { value ->
            prefs.edit().putString("input_mode", value).apply()
            dispatch("input_mode", value, null)
            updateMousePadVisibility()
            buildOperationPanel()
        }
        toggle("平板触控模式", "支持多点触控，建议玩原神、杀戮尖塔等游戏触屏版时开启",
            "tablet_touch", false, "✣", supported = false)
        toggle("虚拟鼠标", null, "virtual_mouse", true, "⌖")
    }

    private fun buildDisplayPanel() {
        resetBody()
        section("帧率与画面")
        body.addView(text(streamStatsLabel, 10f, 0xFF8F9CAF.toInt()),
            LinearLayout.LayoutParams(-1, dp(24)))
        segmented(listOf("30帧" to "30", "60帧" to "60", "90帧" to "90", "144帧" to "144"), fps.toString()) { value ->
            fps = value.toIntOrNull() ?: 30
            prefs.edit().putInt("fps", fps).apply()
            dispatch("fps", value, null)
            buildDisplayPanel()
        }
        section("画质")
        val mode = prefs.getString("quality_mode", "preset") ?: "preset"
        segmented(listOf("预设画质" to "preset", "自定义码率" to "custom"), mode) { value ->
            prefs.edit().putString("quality_mode", value).apply()
            dispatch("quality", if (value == "custom") "custom" else quality, null)
            buildDisplayPanel()
        }
        if (mode == "preset") {
            segmented(listOf("自动" to "adaptive", "高清 8M" to "hd8", "超清 14M" to "uhd14", "原画 30M" to "original30"), quality) { value ->
                quality = value
                prefs.edit().putString("quality", quality).apply()
                dispatch("quality", value, null)
                buildDisplayPanel()
            }
            body.addView(text(if (quality == "hd8") "使用流量时，预估消耗：57 MB/分钟"
                else "流量消耗取决于画面内容、帧率和压缩质量", 10f, 0xFF8F9CAF.toInt()),
                LinearLayout.LayoutParams(-1, dp(25)))
        } else {
            val valueLabel = text("目标码率：$bitrate Mbps", 12f, Color.WHITE, true)
            body.addView(valueLabel)
            body.addView(SeekBar(activity).apply {
                max = 28
                progress = (bitrate - 2).coerceIn(0, 28)
                progressTintList = ColorStateList.valueOf(0xFF3B82F6.toInt())
                thumbTintList = ColorStateList.valueOf(0xFF60A5FA.toInt())
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                        bitrate = progress + 2
                        valueLabel.text = "目标码率：$bitrate Mbps"
                        if (fromUser) {
                            prefs.edit().putInt("custom_bitrate", bitrate).apply()
                            dispatch("bitrate", bitrate.toString(), null)
                        }
                    }
                    override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(bar: SeekBar?) = Unit
                })
            }, LinearLayout.LayoutParams(-1, dp(42)))
        }
        section("多显示屏管理")
        monitorOptions.forEach { (index, label) ->
            val option = RadioButton(activity).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                buttonTintList = ColorStateList.valueOf(0xFF3B82F6.toInt())
                isChecked = monitor == index
                setOnClickListener {
                    monitor = index
                    prefs.edit().putInt("monitor", index).apply()
                    dispatch("monitor", index.toString(), null)
                    buildDisplayPanel()
                }
            }
            body.addView(option, LinearLayout.LayoutParams(-1, dp(42)))
        }
        val virtualCard = card("虚拟屏1", "当前 Windows 服务端尚未创建虚拟显示设备，此项暂不可用", "▣")
        virtualCard.alpha = 0.72f
        virtualCard.isEnabled = false
        val selectedMonitor = monitorOptions.firstOrNull { it.first == monitor }?.second ?: "由被控端报告"
        body.addView(text("分辨率：$selectedMonitor　·　缩放：100%（推荐）", 11f, 0xFFCAD4E2.toInt()),
            LinearLayout.LayoutParams(-1, dp(34)))
    }

    private fun buildSecurityPanel() {
        resetBody()
        section("安全与隐私")
        toggle("手机辅助电脑解锁（暂未启用）", "需要独立的 Windows Credential Provider 与开机前认证服务。此版本不会保存、读取或发送 Windows 密码。",
            "auto_unlock", false, "▣", supported = false)
        toggle("手机指纹验证（暂未启用）", "仅在 Windows 登录认证组件完成安全验证后才能开放；没有设置 Windows 登录凭据时必须禁用。",
            "fingerprint", false, "◎", supported = false)
        toggle("远程结束后，被控端锁屏", null, "lock_after_session", false, "▣")
        toggle("被控端静音运行", "被控端已静音。关闭后恢复被控端声音设置",
            "mute_host", true, "◖")
        toggle("远程结束后，恢复被控端声音设置", null, "restore_audio", true, "♫")
        val privacy = card("被控端防窥模式", "远程控制时关闭本地显示器，断开时尝试恢复", "◉")
        privacy.addView(text(
            if (privacyScreenEnabled) "恢复显示屏     ›" else "关闭显示屏     ›",
            12f, 0xFF60A5FA.toInt(), true
        ).apply {
            gravity = Gravity.END
            setOnClickListener {
                val next = !privacyScreenEnabled
                AlertDialog.Builder(activity)
                    .setTitle(if (next) "开启被控端防窥模式？" else "恢复被控端显示屏？")
                    .setMessage(if (next)
                        "Windows 本地显示器将关闭。远程会话结束时程序会尝试恢复显示；异常断电或系统故障时可能需要本地操作唤醒显示器。"
                    else "立即请求 Windows 恢复本地显示器。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认") { _, _ -> dispatch("setting", "privacy_screen", next) }
                    .show()
            }
        }, LinearLayout.LayoutParams(-1, dp(36)))
        toggle("同步剪贴板", "开启后可与被控端互相复制粘贴文字；通过更多工具手动同步",
            "clipboard_sync", false, "▢")
    }

    private fun buildMorePanel() {
        resetBody()
        section("常用工具")
        actionCard("发送文件到电脑", "选择手机文件并传输到 Windows", "↑") { dispatch("upload", null, null) }
        actionCard("获取电脑文件", "在 Windows 端选择文件并发送到手机", "↓") { dispatch("download", null, null) }
        actionCard("区域截图", "框选远程桌面中的区域并保存 PNG", "✂") { dispatch("screenshot", null, null) }
        actionCard("缩放模式", "切换远程画面的适配方式", "⤢") { dispatch("scale", null, null) }
        actionCard("发送手机剪贴板", "将手机剪贴板文本写入 Windows 剪贴板", "▢") {
            if (prefs.getBoolean("clipboard_sync", false)) dispatch("clipboard_send", null, null)
            else toast("请先在安全面板开启同步剪贴板")
        }
        actionCard("读取电脑剪贴板", "将 Windows 纯文本剪贴板复制到手机", "▣") {
            if (prefs.getBoolean("clipboard_sync", false)) dispatch("clipboard_get", null, null)
            else toast("请先在安全面板开启同步剪贴板")
        }
        actionCard("游戏手柄", "打开虚拟摇杆与 ABXY 控制面板", "✣") {
            dispatch("gamepad", null, null)
        }
        actionCard("切换全屏", "在沉浸式远程画面与普通布局之间切换", "⛶") {
            dispatch("fullscreen", null, null)
        }
        actionCard("切换全屏", "在沉浸式远程画面与普通布局之间切换", "⛶") {
            dispatch("fullscreen", null, null)
        }
    }

    private fun actionCard(title: String, subtitle: String, glyph: String, action: () -> Unit) {
        val item = card(title, subtitle, glyph)
        item.isClickable = true
        item.setOnClickListener { action(); closePanel() }
    }

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
}
