# Engineering staging area

此目录用于存放尚未集成进主程序的工程起点/实验性源码，**不影响主分支的编译与发布**。

## v2.5.0-starter

来源：`LAN-Touchpad-v2.5.0-Engineering-Starter.zip`（原始内容未经修改，见 `v2.5.0-starter/README_2.5.0_ENGINEERING.md`）。

状态：**工程起点（starter），未集成，非可运行版本**。

- 包内 5 个 Android 类与 5 个 Windows 模块均为孤立文件，尚未接入 `MainActivity`、`WebSocketManager`、`ScreenView`、`server.py`、`gui.py`、构建脚本、CI workflow 与 XML 布局。
- 因此它**无法**编译出带 2.5.0 新功能的 APK/EXE。当前正式发布版本仍以仓库主分支为准。
- 原生触摸注入 DLL 需要 Windows + MSVC 构建；H.264 编码/解码需要真机验证，均未在 starter 环境中完成。

完整集成步骤见 `v2.5.0-starter/docs/ANDROID-FIRST-INTEGRATION-MAP.md` 与 `v2.5.0-starter/docs/CROSS-PLATFORM-CHECKLIST.md`。
