package com.example.lantouchpad

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import android.database.Cursor
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ThreadLocalRandom

class MainActivity : Activity(), WebSocketManager.Listener {
    private lateinit var ws: ConnectionProvider
    private lateinit var screenView: ScreenView
    private lateinit var cropOverlay: CropOverlayView
    private lateinit var touchpadView: TouchpadView
    private lateinit var joystickView: JoystickView
    private lateinit var tvConnection: TextView
    private lateinit var tvScreenStatus: TextView
    private lateinit var tvFileStatus: TextView
    private lateinit var fileProgress: ProgressBar
    private lateinit var etHost: EditText
    private lateinit var etText: EditText
    private lateinit var spQuality: Spinner
    private lateinit var spFps: Spinner
    private lateinit var spMonitor: Spinner
    private lateinit var keyboardPanel: View
    private lateinit var keyboardContainer: LinearLayout

    private var pendingUploadUri: Uri? = null
    private var pendingUploadId = -1L
    private var pendingUploadSize = -1L
    private var pendingDownloadId = -1L
    private var pendingDownloadName = "received_file"
    private var pendingDownloadSize = -1L
    private var pendingDownloadHash = ""
    private var pendingScreenshot: Bitmap? = null
    private var lastUploadUri: Uri? = null
    private var lastUploadName = "upload_file"
    private var lastUploadSize = -1L
    private var activeFileId = -1L
    private var activeFileDirection = ""
    private var filePaused = false
    private var qualityValue = "hd8"
    private var fpsValue = 30
    private var bitrateValue = 8
    private var watchMode = false
    private var remoteChrome: RemoteControlChrome? = null
    private var monitorValue = 1
    private var monitorIndices = mutableListOf(1)
    private var seenFirstFrame = false
    private var currentScaleMode = ScreenView.ScaleMode.FIT
    private var isRemoteFullscreen = false
    private var suppressScreenSpinnerEvents = false
    private var lastInputSendWarningAt = 0L
    private var inputMode = InputMode.RELATIVE
    private var directTouchDown = false
    private var directScrollMode = false
    private var directLastCentroidY = 0f
    private var directPendingScrollPx = 0f
    private var lanDiscoveryClient: LanDiscoveryClient? = null
    private val discoveredDevices = LinkedHashMap<String, LanDiscoveryClient.Device>()
    private val discoveryHandler = Handler(Looper.getMainLooper())
    private var discoverySelectionPending = false
    private var lastAutoConnectUrl = ""

    private enum class InputMode { RELATIVE, DIRECT, GAMEPAD }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        ws = WebSocketConnectionProvider(WebSocketManager(this))
        val uiPrefs = getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE)
        qualityValue = uiPrefs.getString("quality", "hd8") ?: "hd8"
        fpsValue = uiPrefs.getInt("fps", 30)
        bitrateValue = uiPrefs.getInt("custom_bitrate", 8)
        monitorValue = uiPrefs.getInt("monitor", 1)
        inputMode = when (savedInstanceState?.getString("inputMode")) {
            "DIRECT" -> InputMode.DIRECT
            "GAMEPAD" -> InputMode.GAMEPAD
            else -> when (uiPrefs.getString("input_mode", "relative")) {
                "direct" -> InputMode.DIRECT
                "gamepad" -> InputMode.GAMEPAD
                else -> InputMode.RELATIVE
            }
        }
        bindLayout(savedInstanceState?.getString("host") ?: getPreferences(Context.MODE_PRIVATE).getString("last_host", "") ?: "")
        startLanDiscovery()
    }

    private fun bindLayout(hostValue: String = "") {
        setContentView(R.layout.activity_main)
        screenView = findViewById(R.id.screenView)
        cropOverlay = findViewById(R.id.cropOverlay)
        cropOverlay.onSelectionFinished = { selection -> finishRegionScreenshot(selection) }
        screenView.setScaleMode(currentScaleMode)
        touchpadView = findViewById(R.id.touchpadView)
        joystickView = findViewById(R.id.joystickView)
        tvConnection = findViewById(R.id.tvConnection)
        tvScreenStatus = findViewById(R.id.tvScreenStatus)
        tvFileStatus = findViewById(R.id.tvFileStatus)
        fileProgress = findViewById(R.id.fileProgress)
        etHost = findViewById(R.id.etHost)
        etText = findViewById(R.id.etText)
        spQuality = findViewById(R.id.spQuality)
        spFps = findViewById(R.id.spFps)
        spMonitor = findViewById(R.id.spMonitor)
        keyboardPanel = findViewById(R.id.keyboardPanel)
        keyboardContainer = findViewById(R.id.keyboardContainer)
        etHost.setText(hostValue)
        etHost.visibility = View.GONE
        findViewById<Button>(R.id.btnConnect).apply {
            text = "搜索局域网"
            layoutParams = layoutParams.apply { width = android.view.ViewGroup.LayoutParams.MATCH_PARENT }
        }
        setupSpinners()
        setupControls()
        buildKeyboard()
        applyInputMode(sendReset = false)
        installRemoteChrome()
        applyRemoteSessionChrome(ws.isConnected())
        GlassTheme.apply(findViewById(R.id.root))
        applyAdaptiveMetrics()
        findViewById<Button>(R.id.btnConnect).setOnLongClickListener {
            showManualAddressDialog()
            true
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // A finger or key may still be held when Android swaps the qualified layout.
        if (::ws.isInitialized && ws.isConnected()) sendStateReset()
        val host = if (::etHost.isInitialized) etHost.text.toString() else ""
        val keepFullscreen = isRemoteFullscreen
        isRemoteFullscreen = false
        bindLayout(host)
        if (ws.isConnected()) {
            if (keepFullscreen) toggleRemoteFullscreen()
            ws.sendScreenControl(qualityValue, fpsValue, monitorValue, bitrateValue)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::etHost.isInitialized) outState.putString("host", etHost.text.toString())
        outState.putString("inputMode", inputMode.name)
        super.onSaveInstanceState(outState)
    }

    private fun setupSpinners() {
        val qualityLabels = listOf("自动", "高清 8M", "超清 14M", "原画 30M", "自定义码率")
        val qualityValues = listOf("adaptive", "hd8", "uhd14", "original30", "custom")
        spQuality.adapter = spinnerAdapter(qualityLabels)
        spQuality.setSelection(qualityValues.indexOf(qualityValue).coerceAtLeast(0))
        spQuality.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressScreenSpinnerEvents) return
                qualityValue = qualityValues.getOrElse(position) { "hd8" }
                sendScreenSettings()
            }
        }
        val fpsValues = listOf(30, 60, 90, 144)
        spFps.adapter = spinnerAdapter(fpsValues.map { "$it FPS" })
        spFps.setSelection(fpsValues.indexOf(fpsValue).coerceAtLeast(0))
        spFps.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressScreenSpinnerEvents) return
                fpsValue = fpsValues.getOrElse(position) { 30 }
                sendScreenSettings()
            }
        }
        spMonitor.adapter = spinnerAdapter(listOf("主显示器"))
        spMonitor.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressScreenSpinnerEvents) return
                monitorValue = monitorIndices.getOrElse(position) { 1 }
                sendScreenSettings()
            }
        }
    }

    private fun spinnerAdapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, items).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

    private fun sendScreenSettings() {
        getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE).edit()
            .putString("quality", qualityValue).putInt("fps", fpsValue)
            .putInt("custom_bitrate", bitrateValue).putInt("monitor", monitorValue).apply()
        remoteChrome?.syncScreenSettings(qualityValue, fpsValue, bitrateValue, monitorValue)
        if (ws.isConnected()) ws.sendScreenControl(qualityValue, fpsValue, monitorValue, bitrateValue)
        if (::tvScreenStatus.isInitialized) {
            tvScreenStatus.text = "画面：${qualityLabel()} · $fpsValue FPS · 显示器 $monitorValue"
        }
    }

    private fun setupControls() {
        findViewById<Button>(R.id.btnConnect).setOnClickListener {
            if (ws.isConnected()) {
                sendStateReset()
                ws.disconnect()
                return@setOnClickListener
            }
            lastAutoConnectUrl = ""
            tvConnection.text = "● 搜索中"
            tvConnection.setTextColor(0xFFFFC66D.toInt())
            tvScreenStatus.text = "正在搜索同一局域网中的 Windows 电脑…"
            toast("正在自动搜索局域网设备")
        }

        findViewById<Button>(R.id.btnTouchMode).setOnClickListener { setInputMode(InputMode.RELATIVE) }
        findViewById<Button>(R.id.btnDirectMode).setOnClickListener { setInputMode(InputMode.DIRECT) }
        findViewById<Button>(R.id.btnGamepadMode).setOnClickListener { setInputMode(InputMode.GAMEPAD) }
        findViewById<Button>(R.id.menuTouch).setOnClickListener { setInputMode(InputMode.RELATIVE); hideMenus() }
        findViewById<Button>(R.id.menuDirect).setOnClickListener { setInputMode(InputMode.DIRECT); hideMenus() }
        findViewById<Button>(R.id.menuGamepad).setOnClickListener { setInputMode(InputMode.GAMEPAD); hideMenus() }

        touchpadView.onMouseEvent = { sendJson(it) }
        joystickView.onAxisChange = { stick, x, y ->
            val json = JSONObject().put("type", "gamepad").put("action", "axis")
            if (stick == "L") json.put("axis", "LX").put("lx", x).put("ly", y)
            else json.put("axis", "RX").put("rx", x).put("ry", y)
            sendJson(json)
        }
        screenView.setOnTouchListener { _, event ->
            if (inputMode == InputMode.DIRECT) handleDirectTouch(event) else false
        }

        bindGamepadButton(R.id.gpA, "A")
        bindGamepadButton(R.id.gpB, "B")
        bindGamepadButton(R.id.gpX, "X")
        bindGamepadButton(R.id.gpY, "Y")
        bindGamepadButton(R.id.gpLB, "LB")
        bindGamepadButton(R.id.gpRB, "RB")
        bindGamepadButton(R.id.gpBACK, "BACK")
        bindGamepadButton(R.id.gpSTART, "START")
        bindGamepadButton(R.id.gpL3, "L3")
        bindGamepadButton(R.id.gpR3, "R3")
        bindGamepadButtonIfPresent(R.id.gpDpadUp, "DPAD_UP")
        bindGamepadButtonIfPresent(R.id.gpDpadDown, "DPAD_DOWN")
        bindGamepadButtonIfPresent(R.id.gpDpadLeft, "DPAD_LEFT")
        bindGamepadButtonIfPresent(R.id.gpDpadRight, "DPAD_RIGHT")
        bindTrigger(R.id.gpLT, "LT")
        bindTrigger(R.id.gpRT, "RT")

        findViewById<Button>(R.id.btnQuick).setOnClickListener { toggleVisibility(R.id.quickPanel) }
        findViewById<Button>(R.id.quickAltTab).setOnClickListener { sendHotkey("ALT", "TAB") }
        findViewById<Button>(R.id.quickCtrlShiftEsc).setOnClickListener { sendHotkey("CTRL", "SHIFT", "ESC") }
        findViewById<Button>(R.id.quickWinD).setOnClickListener { sendHotkey("WIN", "D") }
        findViewById<Button>(R.id.quickEsc).setOnClickListener { sendKey("ESC") }
        findViewById<Button>(R.id.quickEnter).setOnClickListener { sendKey("ENTER") }

        findViewById<Button>(R.id.btnSendText).setOnClickListener { sendText() }
        etText.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                sendText(); true
            } else false
        }
        findViewById<Button>(R.id.btnSendFile).setOnClickListener { chooseUploadFile() }
        findViewById<Button>(R.id.btnPcFileHint).setOnClickListener { requestPcFilePicker() }
        findViewById<Button>(R.id.btnPauseFile).setOnClickListener { toggleFilePause() }
        findViewById<Button>(R.id.btnRetryFile).setOnClickListener { retryLastTransfer() }
        findViewById<Button>(R.id.btnCancelFile).setOnClickListener { cancelCurrentTransfer() }
        findViewById<Button>(R.id.btnKeyboard).setOnClickListener { showKeyboard(true) }
        findViewById<Button>(R.id.btnKeyboardClose).setOnClickListener { showKeyboard(false) }
        findViewById<Button>(R.id.menuKeyboard).setOnClickListener { showKeyboard(true); hideMenus() }
        findViewById<Button>(R.id.btnScreenshot).setOnClickListener { beginRegionScreenshot() }
        findViewById<Button>(R.id.btnScale).setOnClickListener { cycleScale() }
        findViewById<Button>(R.id.btnFullscreen).setOnClickListener { toggleRemoteFullscreen() }
        findViewById<Button>(R.id.btnFullscreenSnip).setOnClickListener { beginRegionScreenshot() }
        findViewById<Button>(R.id.menuQuick).setOnClickListener { toggleVisibility(R.id.quickPanel); hideMenus() }
        findViewById<Button>(R.id.menuScreenshot).setOnClickListener { beginRegionScreenshot(); hideMenus() }
        findViewById<Button>(R.id.menuScale).setOnClickListener { cycleScale(); hideMenus() }
        findViewById<Button>(R.id.menuUpload).setOnClickListener { chooseUploadFile(); hideMenus() }
        findViewById<Button>(R.id.menuDownload).setOnClickListener { requestPcFilePicker(); hideMenus() }
        findViewById<Button>(R.id.menuGetPcClipboard).setOnClickListener {
            sendJson(JSONObject().put("type", "clipboard_get")); hideMenus()
        }
        findViewById<Button>(R.id.menuSendPhoneClipboard).setOnClickListener {
            sendPhoneClipboard(); hideMenus()
        }

        findViewById<Button>(R.id.btnLeftMenu).setOnClickListener {
            val panel = findViewById<View>(R.id.leftMenuPanel)
            panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            findViewById<View>(R.id.rightMenuPanel).visibility = View.GONE
        }
        findViewById<Button>(R.id.btnRightMenu).setOnClickListener {
            val panel = findViewById<View>(R.id.rightMenuPanel)
            panel.visibility = if (panel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            findViewById<View>(R.id.leftMenuPanel).visibility = View.GONE
        }

        val sensitivity = findViewById<SeekBar>(R.id.seekSensitivity)
        touchpadView.sensitivity = 0.35f + (sensitivity.progress / 100f) * 3.65f
        sensitivity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                touchpadView.sensitivity = 0.35f + (progress / 100f) * 3.65f
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun connectWithToken(url: String, requireToken: Boolean = false) {
        if (!requireToken) {
            tvConnection.text = "● 自动连接中"
            tvConnection.setTextColor(0xFFFFC66D.toInt())
            tvScreenStatus.text = "正在建立局域网连接…"
            ws.connect(url, "")
            return
        }
        val tokenInput = EditText(this).apply {
            hint = "Windows 连接令牌（公共网络备用）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(ConnectionTokenStore.load(this@MainActivity).orEmpty())
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("手动连接验证")
            .setMessage("可信私人网络会自动免令牌连接；其他网络需要输入 Windows 连接令牌。")
            .setView(tokenInput)
            .setNegativeButton("取消", null)
            .setPositiveButton("连接") { _, _ ->
                val token = tokenInput.text.toString().trim()
                if (token.isBlank()) {
                    toast("连接令牌不能为空")
                } else {
                    try { ConnectionTokenStore.save(this, token) } catch (_: Exception) { }
                    ws.connect(url, token)
                }
            }
            .show()
    }

    private fun startLanDiscovery() {
        if (lanDiscoveryClient != null) return
        lanDiscoveryClient = LanDiscoveryClient(applicationContext) { device ->
            runOnUiThread {
                val key = "${device.address}:${device.port}"
                discoveredDevices[key] = device
                if (ws.isConnected() || discoverySelectionPending) return@runOnUiThread
                discoverySelectionPending = true
                discoveryHandler.postDelayed({
                    discoverySelectionPending = false
                    if (ws.isConnected()) return@postDelayed
                    val fresh = discoveredDevices.values
                        .filter { SystemClock.elapsedRealtime() - it.lastSeenMillis < 6000L }
                        .distinctBy { "${it.address}:${it.port}" }
                    when (fresh.size) {
                        0 -> tvScreenStatus.text = "未发现电脑 · 请确认两端连接同一私人 Wi-Fi"
                        1 -> connectToDiscoveredDevice(fresh[0])
                        else -> AlertDialog.Builder(this)
                            .setTitle("发现多台 Windows 电脑")
                            .setItems(fresh.map { "${it.name}  ·  ${it.address}" }.toTypedArray()) { _, index ->
                                connectToDiscoveredDevice(fresh[index])
                            }
                            .setNegativeButton("稍后", null)
                            .show()
                    }
                }, 2200L)
            }
        }
        lanDiscoveryClient?.start()
        tvScreenStatus.text = "局域网自动发现已启动 · 等待 Windows 电脑…"
    }

    private fun connectToDiscoveredDevice(device: LanDiscoveryClient.Device) {
        val url = "ws://${device.address}:${device.port}"
        if (url == lastAutoConnectUrl && ws.isConnected()) return
        lastAutoConnectUrl = url
        tvScreenStatus.text = "已发现 ${device.name} · 正在自动连接…"
        connectWithToken(url)
    }

    private fun showManualAddressDialog() {
        val input = EditText(this).apply {
            hint = "例如 192.168.1.10 或 ws://192.168.1.10:8765"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(etHost.text)
        }
        AlertDialog.Builder(this)
            .setTitle("手动添加 Windows 电脑")
            .setMessage("正常情况下会自动发现设备。手动地址仅作为网络隔离或广播受限时的备用方式。")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("连接") { _, _ ->
                val value = input.text.toString().trim()
                val url = normalizeWebSocketUrl(value)
                if (url == null) toast("地址格式无效") else {
                    etHost.setText(value)
                    connectWithToken(url, requireToken = true)
                }
            }
            .show()
    }

    private fun applyAdaptiveMetrics() {
        val root = findViewById<android.view.ViewGroup>(R.id.root)
        val fontScale = resources.configuration.fontScale.coerceIn(1.0f, 2.2f)
        val tablet = resources.configuration.smallestScreenWidthDp >= 600
        root.setPadding(dp(if (tablet) 8 else 4), dp(if (tablet) 8 else 4), dp(if (tablet) 8 else 4), dp(4))

        fun scaleFixedHeight(view: View) {
            val params = view.layoutParams ?: return
            if (params.height <= 0 || fontScale <= 1.05f) return
            val heightDp = (params.height / resources.displayMetrics.density).toInt()
            if (heightDp in 12..110) {
                val extra = dp((heightDp * (fontScale - 1f) * 0.85f).toInt())
                if (extra > 0) {
                    params.height += extra
                    view.layoutParams = params
                }
            }
        }

        fun visit(group: android.view.ViewGroup) {
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child is Button) {
                    child.isAllCaps = false
                    child.maxLines = 2
                    child.ellipsize = android.text.TextUtils.TruncateAt.END
                    child.gravity = android.view.Gravity.CENTER
                    child.setPadding(dp(8), dp(4), dp(8), dp(4))
                    scaleFixedHeight(child)
                } else if (child is TextView) {
                    child.isSingleLine = false
                    child.maxLines = 3
                    child.ellipsize = android.text.TextUtils.TruncateAt.END
                    scaleFixedHeight(child)
                }
                if (child is GridLayout) scaleFixedHeight(child)
                if (child is LinearLayout && child.orientation == LinearLayout.HORIZONTAL) scaleFixedHeight(child)
                if (child is android.view.ViewGroup) visit(child)
            }
        }
        visit(root)

        val sidePanel = findViewById<View>(R.id.sidePanel)
        if (sidePanel != null && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            val widthDp = resources.configuration.screenWidthDp
            val ratio = if (tablet) 0.40f else 0.44f
            val target = (widthDp * ratio).toInt().coerceIn(250, 500)
            sidePanel.layoutParams = sidePanel.layoutParams.apply { width = dp(target) }
        }
    }

    private fun installRemoteChrome() {
        remoteChrome = RemoteControlChrome(this, findViewById(R.id.screenFrame)) { action, value, enabled ->
            when (action) {
                "disconnect" -> {
                    sendStateReset()
                    ws.disconnect()
                    watchMode = false
                }
                "rotate" -> {
                    requestedOrientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    }
                }
                "watch" -> {
                    watchMode = enabled == true
                    if (watchMode) sendStateReset()
                }
                "input_mode" -> setInputMode(if (value == "direct") InputMode.DIRECT else InputMode.RELATIVE)
                "fps" -> {
                    fpsValue = value?.toIntOrNull()?.coerceIn(15, 144) ?: 30
                    sendScreenSettings()
                }
                "quality" -> {
                    qualityValue = value ?: "hd8"
                    sendScreenSettings()
                }
                "bitrate" -> {
                    bitrateValue = value?.toIntOrNull()?.coerceIn(2, 30) ?: 8
                    qualityValue = "custom"
                    sendScreenSettings()
                }
                "monitor" -> {
                    monitorValue = value?.toIntOrNull() ?: 1
                    sendScreenSettings()
                }
                "setting" -> {
                    if (value == "virtual_mouse") {
                        setInputMode(if (enabled == true) InputMode.RELATIVE else InputMode.DIRECT)
                    } else {
                        sendJson(JSONObject().put("type", "remote_setting")
                            .put("key", value).put("enabled", enabled == true))
                    }
                }
                "mouse" -> value?.let { sendJson(JSONObject(it)) }
                "keyboard" -> {
                    val mode = getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE)
                        .getString("remote_keyboard_mode", "system") ?: "system"
                    if (mode == "virtual") showKeyboard(true) else remoteChrome?.openSystemKeyboard()
                }
                "keyboard_text" -> value?.let { sendJson(JSONObject().put("type", "key").put("action", "text").put("text", it)) }
                "fullscreen" -> toggleRemoteFullscreen()
                "gamepad" -> {
                    showKeyboard(false)
                    setInputMode(InputMode.GAMEPAD)
                }
                "screenshot" -> beginRegionScreenshot()
                "scale" -> cycleScale()
                "upload" -> chooseUploadFile()
                "download" -> requestPcFilePicker()
                "clipboard_send" -> sendPhoneClipboard()
                "clipboard_get" -> sendJson(JSONObject().put("type", "clipboard_get"))
            }
        }
        remoteChrome?.attachKeyboardPanel(findViewById(R.id.keyboardPanel))
        remoteChrome?.attachGamepadPanel(findViewById(R.id.gamepadPanel))
        remoteChrome?.setGamepadMode(inputMode == InputMode.GAMEPAD)
        remoteChrome?.setConnected(ws.isConnected())
    }

    private fun normalizeWebSocketUrl(raw: String): String? {
        if (raw.isBlank()) return null
        var value = raw.trim().removeSuffix("/")
        if (!value.startsWith("ws://", true) && !value.startsWith("wss://", true)) {
            value = "ws://$value"
        }
        val schemeEnd = value.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = value.substring(0, schemeEnd + 3)
        val remainder = value.substring(schemeEnd + 3)
        val authorityEnd = listOf(remainder.indexOf('/'), remainder.indexOf('?'), remainder.indexOf('#'))
            .filter { it >= 0 }.minOrNull() ?: remainder.length
        val authority = remainder.substring(0, authorityEnd)
        val suffix = remainder.substring(authorityEnd)
        if (authority.isBlank() || authority.contains(' ')) return null

        val hasPort = if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return null
            val tail = authority.substring(close + 1)
            when {
                tail.isEmpty() -> false
                tail.startsWith(":") -> {
                    val port = tail.drop(1).toIntOrNull() ?: return null
                    if (port in 1..65535) true else return null
                }
                else -> return null
            }
        } else {
            val colonCount = authority.count { it == ':' }
            when (colonCount) {
                0 -> false
                1 -> {
                    val port = authority.substringAfterLast(':').toIntOrNull() ?: return null
                    if (port in 1..65535) true else return null
                }
                else -> return null // IPv6 literals must use [address] notation.
            }
        }
        return if (hasPort) value else "$scheme$authority:8765$suffix"
    }

    private fun applyInputMode(sendReset: Boolean) {
        // The old small touchpad widget is intentionally retired. Relative mode now
        // captures gestures across the entire remote screen in RemoteControlChrome.
        findViewById<View>(R.id.touchpadView).visibility = View.GONE
        findViewById<View>(R.id.gamepadPanel).visibility = if (inputMode == InputMode.GAMEPAD) View.VISIBLE else View.GONE
        if (sendReset) {
            sendStateReset()
            joystickView.resetAll()
            directTouchDown = false
            directScrollMode = false
            directPendingScrollPx = 0f
        }
        findViewById<Button>(R.id.btnTouchMode).isEnabled = inputMode != InputMode.RELATIVE
        findViewById<Button>(R.id.btnDirectMode).isEnabled = inputMode != InputMode.DIRECT
        findViewById<Button>(R.id.btnGamepadMode).isEnabled = inputMode != InputMode.GAMEPAD
        tvScreenStatus.text = when (inputMode) {
            InputMode.RELATIVE -> "相对触控板模式"
            InputMode.DIRECT -> "直接触控模式 · 点击/拖动映射到电脑屏幕"
            InputMode.GAMEPAD -> "虚拟手柄模式"
        }
    }

    private fun setInputMode(mode: InputMode) {
        if (inputMode == mode) return
        inputMode = mode
        getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE).edit()
            .putString("input_mode", when (mode) {
                InputMode.DIRECT -> "direct"
                InputMode.RELATIVE -> "relative"
                InputMode.GAMEPAD -> "gamepad"
            }).apply()
        applyInputMode(sendReset = true)
        remoteChrome?.setGamepadMode(mode == InputMode.GAMEPAD)
    }

    private fun handleDirectTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val point = screenView.mapToNormalized(event.x, event.y) ?: return true
                directScrollMode = false
                directPendingScrollPx = 0f
                directTouchDown = true
                sendAbsoluteMove(point.first, point.second)
                sendJson(JSONObject().put("type", "mouse").put("action", "down").put("button", "left"))
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (directTouchDown) sendJson(JSONObject().put("type", "mouse").put("action", "up").put("button", "left"))
                directTouchDown = false
                directScrollMode = true
                directPendingScrollPx = 0f
                if (event.pointerCount >= 2) directLastCentroidY = (event.getY(0) + event.getY(1)) / 2f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (directScrollMode && event.pointerCount >= 2) {
                    val center = (event.getY(0) + event.getY(1)) / 2f
                    val delta = directLastCentroidY - center
                    directLastCentroidY = center
                    directPendingScrollPx += delta
                    val unit = 42f * resources.displayMetrics.density
                    val steps = (directPendingScrollPx / unit).toInt()
                    if (steps != 0) {
                        val sent = steps.coerceIn(-12, 12)
                        sendJson(JSONObject().put("type", "mouse").put("action", "scroll").put("amount", sent))
                        directPendingScrollPx -= sent * unit
                    }
                } else if (directTouchDown) {
                    screenView.mapToNormalized(event.x, event.y)?.let { sendAbsoluteMove(it.first, it.second) }
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> return true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (directTouchDown) sendJson(JSONObject().put("type", "mouse").put("action", "up").put("button", "left"))
                directTouchDown = false
                directScrollMode = false
                directPendingScrollPx = 0f
                return true
            }
        }
        return true
    }

    private fun sendAbsoluteMove(x: Float, y: Float) {
        sendJson(JSONObject().put("type", "mouse").put("action", "absolute_move").put("x", x).put("y", y))
    }

    private fun bindGamepadButton(viewId: Int, buttonName: String) {
        bindGamepadButtonIfPresent(viewId, buttonName)
    }

    private fun bindGamepadButtonIfPresent(viewId: Int, buttonName: String) {
        val button = findViewById<Button>(viewId) ?: return
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sendGamepadButton(buttonName, true); view.isPressed = true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    sendGamepadButton(buttonName, false); view.isPressed = false; view.performClick()
                }
            }
            true
        }
    }

    private fun bindTrigger(viewId: Int, triggerName: String) {
        val button = findViewById<Button>(viewId) ?: return
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sendTrigger(triggerName, 1f); view.isPressed = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { sendTrigger(triggerName, 0f); view.isPressed = false; view.performClick() }
            }
            true
        }
    }

    private fun bindKeyboardKey(button: Button, key: String) {
        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sendKeyState(key, true)
                    view.isPressed = true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    sendKeyState(key, false)
                    view.isPressed = false
                    view.performClick()
                }
            }
            true
        }
    }

    private fun buildKeyboard() {
        keyboardContainer.removeAllViews()
        val rows = listOf(
            listOf("ESC", "F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9", "F10", "F11", "F12", "PRINTSCREEN"),
            listOf("`", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "=", "BACKSPACE"),
            listOf("TAB", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P", "[", "]", "\\"),
            listOf("CAPSLOCK", "A", "S", "D", "F", "G", "H", "J", "K", "L", ";", "'", "ENTER"),
            listOf("LSHIFT", "Z", "X", "C", "V", "B", "N", "M", ",", ".", "/", "RSHIFT"),
            listOf("LCTRL", "WIN", "LALT", "SPACE", "RALT", "RCTRL", "LEFT", "DOWN", "UP", "RIGHT", "HOME", "END", "PAGEUP", "PAGEDOWN", "INSERT", "DELETE")
        )
        rows.forEach { keys ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            keys.forEach { key ->
                val button = Button(this).apply {
                    text = when (key) {
                        "BACKSPACE" -> "⌫"; "SPACE" -> "空格"; "PRINTSCREEN" -> "PrtSc"
                        "PAGEUP" -> "PgUp"; "PAGEDOWN" -> "PgDn"; "CAPSLOCK" -> "Caps"
                        "LSHIFT", "RSHIFT" -> "Shift"
                        "LCTRL", "RCTRL" -> "Ctrl"
                        "LALT", "RALT" -> "Alt"
                        else -> key
                    }
                    setAllCaps(false)
                    textSize = 9f
                    minWidth = dp(if (key in listOf("SPACE", "BACKSPACE", "ENTER", "SHIFT", "LSHIFT", "RSHIFT", "CTRL", "LCTRL", "RCTRL", "PRINTSCREEN")) 56 else 38)
                    minHeight = dp(38)
                    setPadding(dp(3), 0, dp(3), 0)
                }
                bindKeyboardKey(button, key)
                row.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply {
                    marginEnd = dp(2); bottomMargin = dp(2)
                })
            }
            keyboardContainer.addView(row)
        }
    }

    private fun sendKeyState(key: String, down: Boolean) {
        sendJson(JSONObject().put("type", "key").put("action", if (down) "down" else "up").put("key", key))
    }

    private fun sendGamepadButton(name: String, pressed: Boolean) {
        sendJson(JSONObject().put("type", "gamepad").put("action", "button").put("button", name).put("pressed", pressed))
    }

    private fun sendTrigger(name: String, value: Float) {
        sendJson(JSONObject().put("type", "gamepad").put("action", "trigger").put("trigger", name).put("value", value))
    }

    private fun sendHotkey(vararg keys: String) {
        val array = JSONArray(); keys.forEach { array.put(it) }
        sendJson(JSONObject().put("type", "key").put("action", "hotkey").put("keys", array))
    }

    private fun sendKey(key: String) {
        sendJson(JSONObject().put("type", "key").put("action", "press").put("key", key))
    }

    private fun sendPhoneClipboard() {
        if (!ws.isConnected()) { toast("请先连接电脑"); return }
        val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip
        if (clip == null || clip.itemCount == 0) { toast("手机剪贴板为空"); return }
        val text = clip.getItemAt(0).coerceToText(this).toString()
        if (text.isBlank()) { toast("手机剪贴板没有文本内容"); return }
        sendJson(JSONObject().put("type", "clipboard_set").put("text", text.take(16000)))
        toast("手机文本已写入电脑剪贴板")
    }

    private fun sendText() {
        val value = etText.text.toString()
        if (value.isBlank()) return
        if (!ws.isConnected()) { toast("请先连接电脑"); return }
        sendJson(JSONObject().put("type", "key").put("action", "text").put("text", value))
        etText.text.clear()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(etText.windowToken, 0)
    }

    private fun sendJson(json: JSONObject) {
        val isInput = json.optString("type") in setOf("mouse", "key", "gamepad")
        if (watchMode && isInput) return
        val sent = ws.sendJson(json)
        if (!isInput) return
        if (sent) return
        val now = SystemClock.uptimeMillis()
        if (now - lastInputSendWarningAt >= 1500L) {
            lastInputSendWarningAt = now
            runOnUiThread {
                val message = if (!ws.isConnected()) "连接已中断，正在恢复控制通道…" else "控制数据暂未发送，连接缓冲区可能繁忙，请稍后再试"
                tvScreenStatus.text = message
                toast(message)
            }
        }
    }

    private fun sendStateReset() {
        sendJson(JSONObject().put("type", "state_reset"))
        if (::joystickView.isInitialized) joystickView.resetAll()
        if (::touchpadView.isInitialized) touchpadView.cancelActiveGesture()
        directTouchDown = false
        directScrollMode = false
        directPendingScrollPx = 0f
    }

    private fun updateFileButtons() {
        if (!::tvFileStatus.isInitialized) return
        findViewById<Button>(R.id.btnPauseFile).isEnabled = activeFileId >= 0
        findViewById<Button>(R.id.btnPauseFile).text = if (filePaused) "继续传输" else "暂停传输"
        findViewById<Button>(R.id.btnCancelFile).isEnabled = activeFileId >= 0
        findViewById<Button>(R.id.btnRetryFile).isEnabled = activeFileId < 0 && (lastUploadUri != null || ws.isConnected())
    }

    private fun toggleFilePause() {
        if (activeFileId < 0) return
        filePaused = !filePaused
        ws.pauseFile(activeFileId, filePaused, activeFileDirection)
        updateFileButtons()
        tvFileStatus.text = if (filePaused) "传输已暂停" else "继续传输中…"
    }

    private fun cancelCurrentTransfer() {
        if (activeFileId < 0) return
        ws.cancelFile(activeFileId)
        activeFileId = -1L; activeFileDirection = ""; filePaused = false
        pendingUploadId = -1L; pendingUploadUri = null
        updateFileButtons()
        fileProgress.visibility = View.GONE
        tvFileStatus.text = "传输已取消"
    }

    private fun retryLastTransfer() {
        val uri = lastUploadUri
        if (uri == null) {
            requestPcFilePicker()
            return
        }
        if (!ws.isConnected()) { toast("等待重新连接电脑后再重试"); return }
        val id = ThreadLocalRandom.current().nextInt(1, Int.MAX_VALUE).toLong()
        pendingUploadUri = uri; pendingUploadId = id; pendingUploadSize = lastUploadSize
        activeFileId = id; activeFileDirection = "to_server"; filePaused = false
        updateFileButtons()
        tvFileStatus.text = "重新发送：$lastUploadName"
        fileProgress.visibility = View.VISIBLE; fileProgress.progress = 0
        ws.beginUpload(id, lastUploadName, lastUploadSize)
    }

    private fun chooseUploadFile() {
        if (!ws.isConnected()) { toast("请先连接电脑"); return }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
        }
        startActivityForResult(intent, REQUEST_UPLOAD)
    }

    private fun requestPcFilePicker() {
        if (!ws.isConnected()) toast("请先连接电脑") else {
            ws.requestPcFilePicker()
            toast("请在 Windows 电脑弹出的文件选择框中选择文件")
        }
    }

    private fun chooseDownloadTarget(fileId: Long, name: String, size: Long, sha256: String) {
        pendingDownloadId = fileId
        pendingDownloadName = name
        pendingDownloadSize = size
        pendingDownloadHash = sha256
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        startActivityForResult(intent, REQUEST_DOWNLOAD)
    }

    /**
     * Keep the pre-session XML controls for discovery/idle mode only.
     * During a remote session RemoteControlChrome is the single source of navigation.
     */
    private fun applyRemoteSessionChrome(active: Boolean) {
        val legacyMenuIds = intArrayOf(
            R.id.btnLeftMenu, R.id.leftMenuPanel,
            R.id.btnRightMenu, R.id.rightMenuPanel,
            R.id.btnQuick, R.id.quickPanel,
            R.id.btnFullscreen, R.id.btnFullscreenSnip
        )
        legacyMenuIds.forEach { id ->
            findViewById<View>(id)?.visibility = if (active) View.GONE else View.VISIBLE
        }
        // The old side-column touchpad card is removed during remote operation.
        // Gamepad controls are detached into RemoteControlChrome before this method runs.
        findViewById<View>(R.id.controlContainer)?.visibility = if (active) View.GONE else View.VISIBLE
        if (active) {
            hideMenus()
            findViewById<View>(R.id.quickPanel)?.visibility = View.GONE
            findViewById<View>(R.id.btnFullscreenSnip)?.visibility = View.GONE
        } else {
            // These are pop-up panels, not persistent controls: never restore them open.
            findViewById<View>(R.id.leftMenuPanel)?.visibility = View.GONE
            findViewById<View>(R.id.rightMenuPanel)?.visibility = View.GONE
            findViewById<View>(R.id.quickPanel)?.visibility = View.GONE
            findViewById<View>(R.id.btnFullscreenSnip)?.visibility = View.GONE
        }
    }

    private fun toggleRemoteFullscreen() {
        val screenFrame = findViewById<View>(R.id.screenFrame)
        val parent = screenFrame.parent as? android.view.ViewGroup ?: return
        isRemoteFullscreen = !isRemoteFullscreen
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            if (child !== screenFrame) child.visibility = if (isRemoteFullscreen) View.GONE else View.VISIBLE
        }
        findViewById<View>(R.id.tvScreenStatus).visibility = if (isRemoteFullscreen) View.GONE else View.VISIBLE
        findViewById<View>(R.id.quickPanel).visibility = View.GONE
        hideMenus()
        // The legacy XML quick/fullscreen buttons are never shown during a remote session.
        applyRemoteSessionChrome(ws.isConnected())
        cropOverlay.visibility = View.GONE
        cropOverlay.reset()
    }

    private fun beginRegionScreenshot() {
        val probe = screenView.snapshotBitmap()
        if (probe == null) { toast("目前还没有可截图的远程画面"); return }
        probe.recycle()
        cropOverlay.reset()
        remoteChrome?.setTouchSurfaceEnabled(false)
        cropOverlay.visibility = View.VISIBLE
        cropOverlay.bringToFront()
        toast("请在远程画面上拖动，框选需要保存的区域")
    }

    private fun finishRegionScreenshot(selection: android.graphics.RectF) {
        val cropped = screenView.cropSnapshot(selection)
        cropOverlay.visibility = View.GONE
        cropOverlay.reset()
        remoteChrome?.setTouchSurfaceEnabled(true)
        if (cropped == null) { toast("选区没有覆盖有效画面"); return }
        pendingScreenshot?.recycle()
        pendingScreenshot = cropped
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/png"
            putExtra(Intent.EXTRA_TITLE, "LAN-Touchpad-Clip-${System.currentTimeMillis()}.png")
        }
        startActivityForResult(intent, REQUEST_SCREENSHOT)
    }

    private fun createScreenshot() {
        val snapshot = screenView.snapshotBitmap()
        if (snapshot == null) { toast("目前还没有可保存的远程画面"); return }
        pendingScreenshot = snapshot
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/png"
            putExtra(Intent.EXTRA_TITLE, "LAN-Touchpad-${System.currentTimeMillis()}.png")
        }
        startActivityForResult(intent, REQUEST_SCREENSHOT)
    }

    private fun saveScreenshot(uri: Uri) {
        val image = pendingScreenshot ?: return
        try {
            contentResolver.openOutputStream(uri, "w")?.use { output ->
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, output)) throw IllegalStateException("PNG 编码失败")
            } ?: throw IllegalStateException("无法创建截图文件")
            toast("截图已保存")
        } catch (e: Exception) {
            toast("截图保存失败：${e.message}")
        } finally {
            image.recycle(); pendingScreenshot = null
        }
    }

    private fun cycleScale() {
        currentScaleMode = when (currentScaleMode) {
            ScreenView.ScaleMode.FIT -> ScreenView.ScaleMode.FILL
            ScreenView.ScaleMode.FILL -> ScreenView.ScaleMode.STRETCH
            ScreenView.ScaleMode.STRETCH -> ScreenView.ScaleMode.FIT
        }
        screenView.setScaleMode(currentScaleMode)
        toast("画面缩放：$currentScaleMode")
    }

    private fun showKeyboard(show: Boolean) {
        remoteChrome?.hideSystemKeyboard()
        keyboardPanel.visibility = if (show) View.VISIBLE else View.GONE
        remoteChrome?.setKeyboardVisible(show)
        if (show) {
            findViewById<View>(R.id.leftMenuPanel).visibility = View.GONE
            findViewById<View>(R.id.rightMenuPanel).visibility = View.GONE
        }
    }

    private fun hideMenus() {
        findViewById<View>(R.id.leftMenuPanel).visibility = View.GONE
        findViewById<View>(R.id.rightMenuPanel).visibility = View.GONE
    }

    private fun toggleVisibility(viewId: Int) {
        val target = findViewById<View>(viewId)
        target.visibility = if (target.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    @Deprecated("Retained for minSdk 24 compatibility and SAF integration")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SCREENSHOT) {
            remoteChrome?.setTouchSurfaceEnabled(true)
            if (resultCode == Activity.RESULT_OK && data?.data != null) saveScreenshot(data.data!!)
            else { pendingScreenshot?.recycle(); pendingScreenshot = null }
            return
        }
        if (resultCode != Activity.RESULT_OK || data?.data == null) {
            if (requestCode == REQUEST_DOWNLOAD && pendingDownloadId >= 0) {
                ws.cancelFile(pendingDownloadId); pendingDownloadId = -1L; pendingDownloadHash = ""
                activeFileId = -1L; activeFileDirection = ""; filePaused = false; updateFileButtons()
            }
            if (requestCode == REQUEST_UPLOAD) toast("未选择文件")
            return
        }
        val uri = data.data!!
        when (requestCode) {
            REQUEST_UPLOAD -> {
                try {
                    val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    if (flags != 0) contentResolver.takePersistableUriPermission(uri, flags)
                } catch (_: Exception) { }
                val (name, size) = queryFileInfo(uri)
                val id = ThreadLocalRandom.current().nextInt(1, Int.MAX_VALUE).toLong()
                pendingUploadUri = uri; pendingUploadId = id; pendingUploadSize = size
                lastUploadUri = uri; lastUploadName = name; lastUploadSize = size
                activeFileId = id; activeFileDirection = "to_server"; filePaused = false
                updateFileButtons()
                tvFileStatus.text = "等待电脑接收：$name"
                fileProgress.visibility = View.VISIBLE; fileProgress.progress = 0
                ws.beginUpload(id, name, size)
            }
            REQUEST_DOWNLOAD -> {
                val output = try { contentResolver.openOutputStream(uri, "w") } catch (_: Exception) { null }
                if (output == null) {
                    if (pendingDownloadId >= 0) ws.cancelFile(pendingDownloadId)
                    toast("无法创建目标文件")
                    activeFileId = -1L; activeFileDirection = ""; updateFileButtons()
                } else if (pendingDownloadId < 0 || !ws.isConnected()) {
                    try { output.close() } catch (_: Exception) { }
                    toast("连接已中断，本次接收已取消")
                    activeFileId = -1L; activeFileDirection = ""; updateFileButtons()
                } else {
                    ws.attachDownloadSink(pendingDownloadId, output, pendingDownloadSize, pendingDownloadHash)
                    tvFileStatus.text = "正在接收：$pendingDownloadName"
                    fileProgress.visibility = View.VISIBLE; fileProgress.progress = 0
                }
                pendingDownloadId = -1L; pendingDownloadHash = ""
            }
        }
    }

    private fun queryFileInfo(uri: Uri): Pair<String, Long> {
        var name = "upload_file"; var size = -1L; var cursor: Cursor? = null
        try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            if (cursor != null && cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0) name = cursor.getString(nameColumn) ?: name
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
            }
        } catch (_: Exception) { } finally { cursor?.close() }
        return name to size
    }

    override fun onConnectionChanged(connected: Boolean, detail: String) {
        runOnUiThread {
            if (!connected) watchMode = false
            if (!connected) screenView.clearRemoteCursor()
            remoteChrome?.setConnected(connected)
            remoteChrome?.setWatchMode(watchMode)
            if (connected && !isRemoteFullscreen) toggleRemoteFullscreen()
            if (!connected && isRemoteFullscreen) toggleRemoteFullscreen()
            // The connected session has one navigation layer: RemoteControlChrome.
            // Hide legacy XML menus and in-screen shortcuts to prevent duplicate controls.
            applyRemoteSessionChrome(connected)
            tvConnection.text = if (connected) "● 在线" else "● 离线"
            tvConnection.setTextColor(if (connected) 0xFF55D6BE.toInt() else 0xFFF0B45A.toInt())
            findViewById<Button>(R.id.btnConnect).text = if (connected) "断开" else "重新搜索局域网"
            if (connected) {
                seenFirstFrame = false
                tvScreenStatus.text = "已连接 · 协议协商中"
                updateFileButtons()
                ws.sendScreenControl(qualityValue, fpsValue, monitorValue, bitrateValue)
                val securityPrefs = getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE)
                if (securityPrefs.getBoolean("mute_host", true)) {
                    ws.sendJson(JSONObject().put("type", "remote_setting").put("key", "mute_host").put("enabled", true))
                }
                ws.sendJson(JSONObject().put("type", "remote_setting").put("key", "restore_audio").put("enabled", securityPrefs.getBoolean("restore_audio", true)))
                ws.sendJson(JSONObject().put("type", "remote_setting").put("key", "lock_after_session").put("enabled", securityPrefs.getBoolean("lock_after_session", false)))
                ws.sendJson(JSONObject().put("type", "remote_setting").put("key", "privacy_screen").put("enabled", securityPrefs.getBoolean("privacy_screen", false)))
            } else {
                seenFirstFrame = false
                tvScreenStatus.text = detail
                fileProgress.visibility = View.GONE
                if (pendingUploadId >= 0) {
                    pendingUploadId = -1L; pendingUploadUri = null
                }
                pendingDownloadId = -1L; pendingDownloadHash = ""
                activeFileId = -1L; activeFileDirection = ""; filePaused = false; updateFileButtons()
            }
        }
    }

    override fun onScreenFrame(jpeg: ByteArray) {
        if (::screenView.isInitialized) screenView.submitFrame(jpeg)
        if (!seenFirstFrame) {
            seenFirstFrame = true
            runOnUiThread { tvScreenStatus.text = "实时画面 · ${qualityLabel()} · $fpsValue FPS" }
        }
    }

    override fun onFileStart(fileId: Long, name: String, size: Long, direction: String, sha256: String) {
        if (direction == "to_client") runOnUiThread {
            activeFileId = fileId; activeFileDirection = direction; filePaused = false; updateFileButtons()
            tvFileStatus.text = "电脑发送：$name (${formatBytes(size)})"
            chooseDownloadTarget(fileId, name, size, sha256)
        }
    }

    override fun onFileReady(fileId: Long, direction: String) {
        if (direction == "to_server") runOnUiThread {
            if (fileId == pendingUploadId) {
                val uri = pendingUploadUri
                if (uri != null) {
                    tvFileStatus.text = "正在发送到电脑…"
                    ws.sendDocument(contentResolver, uri, fileId, pendingUploadSize)
                    pendingUploadUri = null; pendingUploadId = -1L
                }
            }
        }
    }

    override fun onFileProgress(fileId: Long, done: Long, total: Long) {
        runOnUiThread {
            fileProgress.visibility = View.VISIBLE
            fileProgress.progress = if (total > 0) ((done * 100L / total).coerceIn(0, 100)).toInt() else 0
            tvFileStatus.text = "文件传输：${formatBytes(done)} / ${if (total >= 0) formatBytes(total) else "未知"}"
        }
    }

    override fun onFileEnd(fileId: Long, direction: String) {
        runOnUiThread {
            fileProgress.progress = 100
            activeFileId = -1L; activeFileDirection = ""; filePaused = false; updateFileButtons()
            tvFileStatus.text = "电脑文件已保存并通过完整性校验"
            toast("文件接收完成")
        }
    }

    override fun onFileComplete(fileId: Long, name: String, size: Long) {
        runOnUiThread {
            fileProgress.progress = 100
            activeFileId = -1L; activeFileDirection = ""; filePaused = false; updateFileButtons()
            tvFileStatus.text = "已发送到电脑：$name (${formatBytes(size)}) · 校验成功"
            toast("文件已发送到电脑")
        }
    }

    override fun onFileError(fileId: Long, message: String) {
        runOnUiThread {
            activeFileId = -1L; activeFileDirection = ""; filePaused = false; updateFileButtons()
            tvFileStatus.text = "文件错误：$message"
            fileProgress.visibility = View.GONE
            toast(message)
        }
    }

    override fun onServerMessage(type: String, payload: JSONObject) {
        when (type) {
            "hello" -> runOnUiThread { tvScreenStatus.text = "服务端可用 · 正在协商协议" }
            "hello_ack" -> {
                val items = payload.optJSONArray("monitors") ?: JSONArray()
                val labels = mutableListOf<String>()
                val indices = mutableListOf<Int>()
                for (i in 0 until items.length()) {
                    val monitor = items.optJSONObject(i) ?: continue
                    val index = monitor.optInt("index", i + 1)
                    val label = monitor.optString("name", "显示器 $index") +
                        " ${monitor.optInt("width")}×${monitor.optInt("height")}"
                    indices.add(index); labels.add(label)
                }
                runOnUiThread {
                    monitorIndices = if (indices.isEmpty()) mutableListOf(1) else indices
                    spMonitor.adapter = spinnerAdapter(if (labels.isEmpty()) listOf("主显示器") else labels)
                    monitorValue = payload.optInt("selected_monitor", monitorValue)
                    val selected = monitorIndices.indexOf(monitorValue).coerceAtLeast(0)
                    suppressScreenSpinnerEvents = true
                    spMonitor.setSelection(selected)
                    suppressScreenSpinnerEvents = false
                    remoteChrome?.syncScreenSettings(qualityValue, fpsValue, bitrateValue, monitorValue)
                    remoteChrome?.updateMonitors(labels.mapIndexed { index, label ->
                        (indices.getOrElse(index) { index + 1 }) to label
                    }, payload.optInt("selected_monitor", 1))
                    tvScreenStatus.text = "协议 v${payload.optInt("protocol_version", 1)} · 服务端已就绪"
                }
            }
            "monitors" -> {
                val items = payload.optJSONArray("items") ?: JSONArray()
                val labels = mutableListOf<String>(); val indices = mutableListOf<Int>()
                for (i in 0 until items.length()) {
                    val monitor = items.optJSONObject(i) ?: continue
                    val index = monitor.optInt("index", i + 1)
                    labels.add("显示器 $index · ${monitor.optInt("width")}×${monitor.optInt("height")}")
                    indices.add(index)
                }
                runOnUiThread {
                    monitorIndices = if (indices.isEmpty()) mutableListOf(1) else indices
                    spMonitor.adapter = spinnerAdapter(if (labels.isEmpty()) listOf("主显示器") else labels)
                    val selected = monitorIndices.indexOf(monitorValue).coerceAtLeast(0)
                    suppressScreenSpinnerEvents = true
                    spMonitor.setSelection(selected)
                    suppressScreenSpinnerEvents = false
                }
            }
            "screen_stats" -> runOnUiThread {
                tvScreenStatus.text = "${payload.optInt("width")}×${payload.optInt("height")} · " +
                    "目标 ${payload.optInt("fps_target", fpsValue)} / 实际 ${payload.optDouble("fps_actual", 0.0)} FPS · 队列 ${payload.optInt("queue_depth")}"
                remoteChrome?.updateStreamStats(
                    payload.optInt("width"), payload.optInt("height"),
                    payload.optDouble("fps_actual", 0.0), payload.optDouble("bitrate_mbps", 0.0),
                    payload.optInt("fps_target", fpsValue)
                )
            }
            "clipboard_text" -> {
                val text = payload.optString("text", "")
                runOnUiThread {
                    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    manager.setPrimaryClip(ClipData.newPlainText("Windows 剪贴板", text))
                    toast(if (text.isEmpty()) "电脑剪贴板没有文本" else "已复制电脑剪贴板文本到手机")
                }
            }
            "cursor_pos" -> runOnUiThread {
                screenView.setRemoteCursor(payload.optDouble("x", 0.5).toFloat(), payload.optDouble("y", 0.5).toFloat())
            }
            "input_error" -> runOnUiThread {
                toast(payload.optString("message", "远程输入失败"))
            }
            "screen_ctrl_ack" -> runOnUiThread {
                qualityValue = payload.optString("quality", qualityValue)
                fpsValue = payload.optInt("fps", fpsValue)
                bitrateValue = payload.optInt("bitrate_mbps", bitrateValue)
                monitorValue = payload.optInt("monitor", monitorValue)
                syncScreenSettingsWidgets()
                tvScreenStatus.text = "画面设置已确认 · ${qualityLabel()} · 目标 $fpsValue FPS"
            }
            "remote_setting_ack" -> runOnUiThread {
                val key = payload.optString("key", "")
                val supported = payload.optBoolean("supported", false)
                if (key == "privacy_screen" && supported) {
                    remoteChrome?.setPrivacyScreenEnabled(payload.optBoolean("enabled", false))
                }
                if (key == "mute_host" && !supported) remoteChrome?.setHostMuteEnabled(false)
                if (!supported) toast(payload.optString("message", "该设置暂不可用"))
            }
            "clipboard_set_ack" -> runOnUiThread {
                toast(if (payload.optBoolean("ok", false)) "已写入 Windows 剪贴板" else payload.optString("message", "写入电脑剪贴板失败"))
            }
            "error" -> runOnUiThread { toast(payload.optString("message", "服务端错误")) }
        }
    }

    private fun syncScreenSettingsWidgets() {
        val prefs = getSharedPreferences("remote_control_ui", Context.MODE_PRIVATE)
        prefs.edit().putString("quality", qualityValue).putInt("fps", fpsValue)
            .putInt("custom_bitrate", bitrateValue).putInt("monitor", monitorValue).apply()
        remoteChrome?.syncScreenSettings(qualityValue, fpsValue, bitrateValue, monitorValue)
        if (::spQuality.isInitialized && ::spFps.isInitialized) {
            suppressScreenSpinnerEvents = true
            val qualities = listOf("adaptive", "hd8", "uhd14", "original30", "custom")
            val fpsOptions = listOf(30, 60, 90, 144)
            spQuality.setSelection(qualities.indexOf(qualityValue).coerceAtLeast(0))
            spFps.setSelection(fpsOptions.indexOf(fpsValue).coerceAtLeast(0))
            if (::spMonitor.isInitialized) {
                val monitorPosition = monitorIndices.indexOf(monitorValue).coerceAtLeast(0)
                if (spMonitor.adapter != null && monitorPosition < spMonitor.adapter.count) {
                    spMonitor.setSelection(monitorPosition)
                }
            }
            suppressScreenSpinnerEvents = false
        }
        if (::tvScreenStatus.isInitialized) {
            tvScreenStatus.text = "画面：${qualityLabel()} · 目标 $fpsValue FPS · 显示器 $monitorValue"
        }
    }

    private fun qualityLabel(): String = when (qualityValue) {
        "adaptive" -> "自动"
        "hd8" -> "高清 8M"
        "uhd14" -> "超清 14M"
        "original30" -> "原画 30M"
        "custom" -> "自定义码率 $bitrateValue M"
        "standard" -> "标清"
        "hd" -> "高清"
        else -> "省流"
    }

    private fun formatBytes(value: Long): String {
        if (value < 0) return "未知大小"
        if (value < 1024) return "$value B"
        if (value < 1024 * 1024) return "%.1f KB".format(value / 1024.0)
        if (value < 1024L * 1024L * 1024L) return "%.1f MB".format(value / (1024.0 * 1024.0))
        return "%.2f GB".format(value / (1024.0 * 1024.0 * 1024.0))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onPause() {
        if (::ws.isInitialized && ws.isConnected()) sendStateReset()
        super.onPause()
    }

    override fun onDestroy() {
        discoveryHandler.removeCallbacksAndMessages(null)
        lanDiscoveryClient?.close()
        lanDiscoveryClient = null
        if (::ws.isInitialized) ws.close()
        pendingScreenshot?.recycle()
        pendingScreenshot = null
        super.onDestroy()
    }

    companion object {
        private const val REQUEST_UPLOAD = 1001
        private const val REQUEST_DOWNLOAD = 1002
        private const val REQUEST_SCREENSHOT = 1003
    }
}
