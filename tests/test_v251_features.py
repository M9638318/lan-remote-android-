import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "example" / "lantouchpad"


class Version251FeatureTests(unittest.TestCase):
    def test_android_version_bumped(self):
        gradle = (ROOT / "android" / "app" / "build.gradle").read_text(encoding="utf-8")
        self.assertRegex(gradle, r"versionCode\s+11")
        self.assertIn("versionName '2.5.1'", gradle)

    def test_remote_toolbar_uses_one_top_handle(self):
        activity = (MAIN / "MainActivity.kt").read_text(encoding="utf-8")
        chrome = (MAIN / "RemoteControlChrome.kt").read_text(encoding="utf-8")
        self.assertIn("applyRemoteSessionChrome(ws.isConnected())", activity)
        self.assertIn("R.id.btnLeftMenu, R.id.leftMenuPanel", activity)
        self.assertIn("R.id.btnRightMenu, R.id.rightMenuPanel", activity)
        self.assertIn("private val chromeHandle = TextView(activity)", chrome)
        self.assertIn("setOnClickListener { setChromeExpanded(!chromeExpanded) }", chrome)
        self.assertIn("if (value) setChromeExpanded(false)", chrome)

    def test_keyboard_modes_and_system_ime_route_exist(self):
        activity = (MAIN / "MainActivity.kt").read_text(encoding="utf-8")
        chrome = (MAIN / "RemoteControlChrome.kt").read_text(encoding="utf-8")
        self.assertIn('getString("remote_keyboard_mode", "system")', activity)
        self.assertIn('"virtual"', chrome)
        self.assertIn("private val imeBar = LinearLayout(activity)", chrome)
        self.assertIn("fun openSystemKeyboard()", chrome)
        self.assertIn("InputMethodManager.SHOW_IMPLICIT", chrome)
        self.assertIn('dispatch("keyboard_text", content, null)', chrome)

    def test_screen_settings_ack_updates_shared_widgets(self):
        activity = (MAIN / "MainActivity.kt").read_text(encoding="utf-8")
        chrome = (MAIN / "RemoteControlChrome.kt").read_text(encoding="utf-8")
        self.assertEqual(activity.count("private fun syncScreenSettingsWidgets()"), 1)
        self.assertIn('"screen_ctrl_ack" -> runOnUiThread', activity)
        self.assertIn("syncScreenSettingsWidgets()", activity)
        self.assertIn("fun syncScreenSettings(", chrome)
        self.assertIn('"fps_target"', (ROOT / "windows" / "server.py").read_text(encoding="utf-8"))

    def test_remote_unlock_is_not_advertised_as_implemented(self):
        chrome = (MAIN / "RemoteControlChrome.kt").read_text(encoding="utf-8")
        self.assertIn("手机辅助电脑解锁（暂未启用）", chrome)
        self.assertIn("supported = false", chrome)
        notes = (ROOT / "RELEASE_2.5.1_NOTES.md").read_text(encoding="utf-8")
        self.assertIn("Credential Provider", notes)
        self.assertIn("不会保存、读取或发送 Windows 密码", notes)

    def test_full_screen_trackpad_replaces_small_pad_and_cursor_feedback_exists(self):
        touchpad = (MAIN / "TouchpadView.kt").read_text(encoding="utf-8")
        chrome = (MAIN / "RemoteControlChrome.kt").read_text(encoding="utf-8")
        activity = (MAIN / "MainActivity.kt").read_text(encoding="utf-8")
        screen = (MAIN / "ScreenView.kt").read_text(encoding="utf-8")
        server = (ROOT / "windows" / "server.py").read_text(encoding="utf-8")
        self.assertIn("fullScreenTouchSurface", chrome)
        self.assertNotIn("floatingMousePad", chrome)
        self.assertIn("showDecoration = false", chrome)
        self.assertIn("fun cancelActiveGesture()", touchpad)
        self.assertIn("activePanel == null", chrome)
        self.assertIn("R.id.controlContainer", activity)
        self.assertIn("fun setRemoteCursor", screen)
        self.assertIn('"type": "cursor_pos"', server)
        self.assertIn('"input_error"', activity)


if __name__ == "__main__":
    unittest.main(verbosity=2)
