import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "example" / "lantouchpad"


class Version250FeatureTests(unittest.TestCase):
    def test_android_version_bumped(self):
        gradle = (ROOT / "android" / "app" / "build.gradle").read_text(encoding="utf-8")
        # 2.5.x 系列后续小版本（如 2.5.1 / versionCode 11）也应通过，避免硬编码版本号
        self.assertRegex(gradle, r"versionCode\s+1[0-9]")
        self.assertRegex(gradle, r"versionName\s+'2\.5\.\d+'")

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
        notes = (ROOT / "RELEASE_2.5.0_NOTES.md").read_text(encoding="utf-8")
        self.assertIn("Credential Provider", notes)
        self.assertIn("不会保存、读取或发送 Windows 密码", notes)


if __name__ == "__main__":
    unittest.main(verbosity=2)
