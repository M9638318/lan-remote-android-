# 将 LAN Touchpad 2.5.0 源码更新到 GitHub 开发分支

这个 ZIP 是完整项目源码快照，不包含 `.git` 历史目录。不要直接覆盖 `main`。

## 推荐操作

1. 在电脑上克隆现有开发分支：
   `git clone -b v2-development https://github.com/M9638318/lan-remote-android-.git`
2. 进入克隆目录，创建新分支：
   `git switch -c feature/lan-touchpad-2.5.0`
3. 解压 `LAN-Touchpad-v2.5.0-source.zip` 到临时目录。
4. 把解压后的项目内容复制到克隆目录，遇到同名文件时选择覆盖；不要删除克隆目录中的 `.git` 文件夹。
5. 检查变更：
   `git status --short`
   `git diff --check`
6. 运行测试：
   `python -m unittest discover -s tests -v`
7. 提交并推送：
   `git add -A`
   `git commit -m "Prepare LAN Touchpad 2.5.0"`
   `git push -u origin feature/lan-touchpad-2.5.0`

推送后 GitHub Actions 会按仓库工作流构建 Android APK 与 Windows EXE/安装包。若工作流失败，先查看对应日志，不要把源码版本号改回旧版本来绕过错误。

## 版本与实现范围

- Android：2.5.0 / versionCode 10。
- Windows server/gui：2.5.0。
- 本次代码包含顶部折叠悬浮球、键盘模式切换、画质/FPS 设置状态回写，以及 JPEG 采集链路减负。
- 本次仍不包含 Windows 登录前系统服务和完整 Credential Provider。手机辅助解锁相关 UI 保持关闭；不得将其描述成已经实现。
