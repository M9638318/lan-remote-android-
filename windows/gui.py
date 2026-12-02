from __future__ import annotations

import os
import ctypes
import queue
import subprocess
import sys
import threading
import tkinter as tk
from tkinter import filedialog, messagebox, ttk
from pathlib import Path

import server

BG = "#0b1018"
CARD = "#18212d"
TEXT = "#f3f6fb"
MUTED = "#a6b2c4"
BLUE = "#55D6BE"
GREEN = "#34d399"
AMBER = "#fbbf24"
RED = "#fb7185"
PORT = server.PORT


def apply_windows_acrylic(root: tk.Tk) -> None:
    """Enable the optional Windows DWM acrylic backdrop for the main window."""
    if os.name != "nt":
        return
    try:
        from ctypes import wintypes

        class AccentPolicy(ctypes.Structure):
            _fields_ = [
                ("AccentState", wintypes.DWORD),
                ("AccentFlags", wintypes.DWORD),
                ("GradientColor", wintypes.DWORD),
                ("AnimationId", wintypes.DWORD),
            ]

        class CompositionData(ctypes.Structure):
            _fields_ = [
                ("Attribute", ctypes.c_int),
                ("Data", ctypes.POINTER(AccentPolicy)),
                ("SizeOfData", ctypes.c_size_t),
            ]

        root.update_idletasks()
        hwnd = root.winfo_id()
        policy = AccentPolicy(4, 2, 0xCC202A38, 0)  # ACCENT_ENABLE_ACRYLICBLURBEHIND
        data = CompositionData(19, ctypes.pointer(policy), ctypes.sizeof(policy))
        setter = ctypes.windll.user32.SetWindowCompositionAttribute
        setter.argtypes = [wintypes.HWND, ctypes.POINTER(CompositionData)]
        setter.restype = ctypes.c_int
        setter(hwnd, ctypes.byref(data))
    except Exception:
        # Dark solid surfaces remain readable if DWM acrylic is unavailable.
        return


def worker_command() -> list[str]:
    if getattr(sys, "frozen", False):
        return [sys.executable, "--worker"]
    return [sys.executable, "-u", str(Path(__file__).with_name("server.py")), "--worker"]


class LanTouchpadApp:
    def __init__(self, start_hidden: bool = False) -> None:
        self.root = tk.Tk()
        self.root.title("LAN Touchpad 2.5.1 · Windows 控制中心")
        self.root.geometry("1120x780")
        self.root.minsize(920, 680)
        self.root.configure(bg=BG)
        self.root.after(100, lambda: apply_windows_acrylic(self.root))
        self.process: subprocess.Popen[str] | None = None
        self.events: queue.Queue[str] = queue.Queue()
        self.tray_icon = None
        self.tray_available = False
        self._shutting_down = False
        self.log_file_path = server.USER_DATA_DIR / "logs" / "server.log"
        self.log_file_offset = 0
        self.running = False
        self.connected = False
        self.addresses = server.private_ipv4_addresses()
        self._style()
        self._build()
        self.root.protocol("WM_DELETE_WINDOW", self.close)
        self.tray_available = self._start_tray_icon()
        if start_hidden and self.tray_available:
            self.root.withdraw()
        elif start_hidden:
            self._append_log("[托盘] 托盘初始化失败，已显示主窗口，避免后台启动后无法操作。")
        self.root.after(120, self._poll)
        self.root.after(350, self.start_server)

    def _style(self) -> None:
        style = ttk.Style()
        try:
            style.theme_use("clam")
        except tk.TclError:
            pass
        style.configure("TFrame", background=BG)
        style.configure("Card.TFrame", background="#142033", relief="flat", borderwidth=1)
        style.configure("TLabel", background=BG, foreground=TEXT, font=("Segoe UI", 10))
        style.configure("Title.TLabel", background=BG, foreground=TEXT, font=("Segoe UI Variable Display", 25, "bold"))
        style.configure("Sub.TLabel", background=BG, foreground=MUTED, font=("Segoe UI", 10))
        style.configure("CardTitle.TLabel", background=CARD, foreground=TEXT, font=("Segoe UI", 11, "bold"))
        style.configure("CardText.TLabel", background=CARD, foreground=MUTED, font=("Segoe UI", 9))
        style.configure("Accent.TButton", background=BLUE, foreground="#07131C", font=("Segoe UI", 10, "bold"), padding=(16, 10), borderwidth=0)
        style.map("Accent.TButton", background=[("active", "#2563eb"), ("disabled", "#34445c")])
        style.configure("TButton", background="#273446", foreground=TEXT, padding=(10, 7), borderwidth=0)
        style.map("TButton", background=[("active", "#34445c")])
        style.configure("TCheckbutton", background=BG, foreground=TEXT)
        style.configure("Treeview", background=CARD, fieldbackground=CARD, foreground=TEXT, font=("Segoe UI", 9), rowheight=28)
        style.configure("Treeview.Heading", background="#202b3b", foreground=TEXT)

    def _card(self, parent: ttk.Frame, title: str, subtitle: str | None = None) -> ttk.Frame:
        frame = ttk.Frame(parent, style="Card.TFrame", padding=16)
        frame.pack(fill="x", pady=(0, 12))
        ttk.Label(frame, text=title, style="CardTitle.TLabel").pack(anchor="w")
        if subtitle:
            ttk.Label(frame, text=subtitle, style="CardText.TLabel").pack(anchor="w", pady=(4, 10))
        return frame

    def _build(self) -> None:
        shell = ttk.Frame(self.root)
        shell.pack(fill="both", expand=True)

        # Narrow global navigation rail.
        rail = tk.Frame(shell, bg="#080E18", width=72, highlightthickness=1, highlightbackground="#24364A")
        rail.pack(side="left", fill="y")
        rail.pack_propagate(False)
        tk.Label(rail, text="LT", bg="#080E18", fg="#55D6BE", font=("Segoe UI Variable Display", 18, "bold")).pack(pady=(22, 28))
        # Every navigation item is a real button with an explicit action.
        self.nav_buttons: dict[str, tk.Button] = {}
        for glyph, label in (("⌂", "主页"), ("▣", "设备"), ("⇄", "传输"), ("⚙", "设置")):
            button = tk.Button(
                rail, text=f"{glyph}\n{label}", command=lambda page=label: self.open_navigation_page(page),
                bg="#101B2A", fg="#D7E5F5", activebackground="#173149", activeforeground="#55D6BE",
                relief="flat", bd=0, font=("Segoe UI", 9), cursor="hand2", justify="center",
                wraplength=58, height=3, highlightthickness=1, highlightbackground="#26384B",
            )
            button.pack(padx=8, pady=5, fill="x")
            self.nav_buttons[label] = button

        content = ttk.Frame(shell, padding=(24, 20, 24, 18))
        content.pack(side="left", fill="both", expand=True)
        header = ttk.Frame(content)
        header.pack(fill="x", pady=(0, 16))
        title_box = ttk.Frame(header)
        title_box.pack(side="left", fill="x", expand=True)
        ttk.Label(title_box, text="LAN Touchpad", style="Title.TLabel").pack(anchor="w")
        ttk.Label(title_box, text="LOCAL CONTROL WORKSPACE  /  WINDOWS HOST", style="Sub.TLabel").pack(anchor="w", pady=(3, 0))

        status = self._card(content, "主机运行状态", "自动发现仅在 Windows 网络配置为“专用网络”时广播")
        line = ttk.Frame(status, style="Card.TFrame")
        line.pack(fill="x")
        self.dot = tk.Label(line, text="●", bg="#142033", fg=AMBER, font=("Segoe UI", 18))
        self.dot.pack(side="left", padx=(0, 10))
        self.status_var = tk.StringVar(value="正在初始化服务…")
        ttk.Label(line, textvariable=self.status_var, style="CardTitle.TLabel").pack(side="left", fill="x", expand=True)
        self.server_btn = ttk.Button(line, text="停止服务", style="Accent.TButton", command=self.toggle_server)
        self.server_btn.pack(side="right")

        details = ttk.Frame(content)
        details.pack(fill="x")
        left = self._card(details, "局域网设备", "Android 手机和平板将在同一私人网络中自动发现本机")
        left.pack(side="left", fill="both", expand=True, padx=(0, 7))
        self.device_var = tk.StringVar(value="等待 Android 设备连接")
        ttk.Label(left, textvariable=self.device_var, style="CardText.TLabel", wraplength=420).pack(anchor="w", pady=(8, 0))
        right = self._card(details, "文件工作区", "电脑接收 Android 上传的文件")
        right.pack(side="left", fill="both", expand=True, padx=(7, 0))
        self.receive_var = tk.StringVar(value=str(server.RECEIVED_DIR))
        ttk.Label(right, textvariable=self.receive_var, style="CardText.TLabel", wraplength=420).pack(anchor="w", pady=(8, 8))
        ttk.Button(right, text="打开接收目录", command=self.open_received).pack(anchor="e")

        network = self._card(content, "网络与备用地址", "默认无需输入 IP；如自动发现被路由器隔离，可在 Android 长按“搜索局域网”输入地址")
        self.address_box = tk.Listbox(network, height=1, font=("Cascadia Mono", 10), relief="flat", bg="#0B1422", fg=TEXT, activestyle="none", highlightthickness=1, highlightbackground="#2A4057")
        self.address_box.pack(fill="x", pady=(0, 8))
        self._refresh_addresses()
        footer = ttk.Frame(network, style="Card.TFrame")
        footer.pack(fill="x")
        ttk.Button(footer, text="复制选中的地址", command=self.copy_address).pack(side="right")
        ttk.Label(footer, text="TCP 8765  ·  UDP 8766  ·  Private / LocalSubnet", style="CardText.TLabel").pack(side="left")

        log_card = self._card(content, "运行日志", "服务启动、局域网发现、连接握手与异常都会写入日志文件")
        log_frame = ttk.Frame(log_card, style="Card.TFrame")
        log_frame.pack(fill="both", expand=True, pady=(8, 0))
        self.log = tk.Text(log_frame, height=12, wrap="word", bg="#080F1A", fg="#DDE8F5", insertbackground="white", relief="flat", font=("Cascadia Mono", 9), state="disabled", padx=10, pady=8)
        scroll = ttk.Scrollbar(log_frame, orient="vertical", command=self.log.yview)
        self.log.configure(yscrollcommand=scroll.set)
        self.log.pack(side="left", fill="both", expand=True)
        scroll.pack(side="right", fill="y")

        actions = ttk.Frame(content)
        actions.pack(fill="x", pady=(3, 0))
        ttk.Button(actions, text="发送文件到 Android", command=self.send_file, style="Accent.TButton").pack(side="left")
        ttk.Button(actions, text="刷新网络地址", command=self.refresh_addresses).pack(side="left", padx=8)
        self.autostart_var = tk.BooleanVar(value=self._autostart_enabled())
        ttk.Checkbutton(actions, text="登录 Windows 时自动启动", variable=self.autostart_var, command=self.toggle_autostart).pack(side="left", padx=8)
    def open_navigation_page(self, page: str) -> None:
        """Open a working page for Devices, Transfers or Settings; Home returns to dashboard."""
        if page == "主页":
            existing_window = getattr(self, "nav_window", None)
            if existing_window is not None and existing_window.winfo_exists():
                existing_window.destroy()
            self._append_log("[导航] 已返回主页")
            self.root.lift()
            return

        existing_window = getattr(self, "nav_window", None)
        if existing_window is not None and existing_window.winfo_exists():
            existing_window.destroy()
        window = tk.Toplevel(self.root)
        self.nav_window = window
        window.title(f"LAN Touchpad · {page}")
        window.geometry("640x500")
        window.minsize(520, 400)
        window.configure(bg=BG)
        window.transient(self.root)

        shell = ttk.Frame(window, padding=22)
        shell.pack(fill="both", expand=True)
        ttk.Label(shell, text=page, style="Title.TLabel").pack(anchor="w")
        descriptions = {
            "设备": "查看当前远程控制连接和本机可用的局域网地址。当前服务端一次只接受一个 Android 控制端。",
            "传输": "发送文件到已连接的 Android 设备，或打开电脑接收文件目录。未连接时发送操作会明确提示。",
            "设置": "管理 Windows 启动、局域网防火墙和诊断日志。需要管理员权限的操作会请求 UAC 确认。",
        }
        ttk.Label(shell, text=descriptions.get(page, ""), style="Sub.TLabel", wraplength=560).pack(anchor="w", pady=(8, 18))

        if page == "设备":
            status = ttk.LabelFrame(shell, text="连接状态", padding=14)
            status.pack(fill="x", pady=(0, 12))
            ttk.Label(status, textvariable=self.status_var, style="CardTitle.TLabel").pack(anchor="w")
            ttk.Label(status, textvariable=self.device_var, style="CardText.TLabel", wraplength=520).pack(anchor="w", pady=(8, 0))

            address_frame = ttk.LabelFrame(shell, text="本机局域网地址", padding=12)
            address_frame.pack(fill="both", expand=True)
            addresses = tk.Listbox(address_frame, height=5, font=("Cascadia Mono", 10), bg="#0B1422", fg=TEXT,
                                   relief="flat", activestyle="none", selectbackground="#24566B")
            addresses.pack(fill="both", expand=True, pady=(0, 10))

            def refresh_device_addresses() -> None:
                self._refresh_addresses()
                addresses.delete(0, tk.END)
                for ip in self.addresses:
                    addresses.insert(tk.END, f"ws://{ip}:{PORT}")
                if not self.addresses:
                    addresses.insert(tk.END, "未检测到 IPv4 地址")

            def copy_device_address() -> None:
                selection = addresses.curselection()
                if not selection or not self.addresses:
                    messagebox.showinfo("LAN Touchpad", "请先选择一个有效地址。", parent=window)
                    return
                self.root.clipboard_clear()
                self.root.clipboard_append(f"ws://{self.addresses[selection[0]]}:{PORT}")
                self._append_log("[网络] 已复制所选设备地址")

            row = ttk.Frame(address_frame)
            row.pack(fill="x")
            ttk.Button(row, text="刷新地址", command=refresh_device_addresses).pack(side="left")
            ttk.Button(row, text="复制所选地址", command=copy_device_address).pack(side="left", padx=8)
            refresh_device_addresses()

        elif page == "传输":
            status_text = "已连接 Android：可以发送文件" if self.connected else "当前没有 Android 连接；请先从 Android 搜索并连接本机。"
            ttk.Label(shell, text=status_text, style="CardTitle.TLabel", wraplength=560).pack(anchor="w", pady=(0, 16))
            actions = ttk.LabelFrame(shell, text="真实可用的传输操作", padding=14)
            actions.pack(fill="x")
            ttk.Button(actions, text="选择文件并发送到 Android", style="Accent.TButton",
                       command=self.send_file, state=("normal" if self.connected else "disabled")).pack(fill="x", pady=5)
            ttk.Button(actions, text="打开电脑接收目录", command=self.open_received).pack(fill="x", pady=5)
            ttk.Label(shell, text=f"电脑接收位置：{server.RECEIVED_DIR}", style="CardText.TLabel", wraplength=560).pack(anchor="w", pady=12)
            if not self.connected:
                ttk.Label(shell, text="提示：连接后重新打开此页，发送按钮会自动启用。", style="Sub.TLabel").pack(anchor="w")

        elif page == "设置":
            startup = ttk.LabelFrame(shell, text="Windows 启动", padding=14)
            startup.pack(fill="x", pady=(0, 12))
            ttk.Checkbutton(startup, text="登录 Windows 时自动启动 LAN Touchpad",
                            variable=self.autostart_var, command=self.toggle_autostart).pack(anchor="w")

            network = ttk.LabelFrame(shell, text="局域网连接", padding=14)
            network.pack(fill="x", pady=(0, 12))
            ttk.Label(network, text=f"WebSocket TCP：{PORT}    自动发现 UDP：8766", style="CardText.TLabel").pack(anchor="w")
            ttk.Button(network, text="刷新本机网络地址", command=self.refresh_addresses).pack(anchor="w", pady=(8, 0))
            ttk.Button(network, text="配置专用网络防火墙（需要管理员确认）",
                       command=self.configure_firewall).pack(anchor="w", pady=(8, 0))

            diagnostics = ttk.LabelFrame(shell, text="诊断与数据", padding=14)
            diagnostics.pack(fill="x")
            ttk.Button(diagnostics, text="打开服务日志目录", command=self.open_log_folder).pack(anchor="w")
            ttk.Button(diagnostics, text="打开文件接收目录", command=self.open_received).pack(anchor="w", pady=(8, 0))
            ttk.Label(diagnostics, text=str(self.log_file_path), style="CardText.TLabel", wraplength=540).pack(anchor="w", pady=(8, 0))

    def open_log_folder(self) -> None:
        folder = self.log_file_path.parent
        folder.mkdir(parents=True, exist_ok=True)
        try:
            os.startfile(str(folder))  # type: ignore[attr-defined]
        except Exception as exc:
            messagebox.showerror("LAN Touchpad", f"无法打开日志目录：\n{exc}")

    def configure_firewall(self) -> None:
        app_dir = Path(sys.executable).resolve().parent if getattr(sys, "frozen", False) else Path(__file__).resolve().parent
        script = app_dir / "configure_firewall.ps1"
        if not script.is_file():
            messagebox.showwarning("LAN Touchpad", "找不到 configure_firewall.ps1。请重新安装完整版本。")
            return
        if not messagebox.askyesno(
            "配置局域网防火墙",
            "将请求 Windows 管理员权限，并仅为专用网络 / LocalSubnet 配置 TCP 8765 与 UDP 8766 入站规则。\n\n不创建公网端口映射。是否继续？",
        ):
            return
        try:
            args = f'-NoProfile -ExecutionPolicy Bypass -File "{script}"'
            result = ctypes.windll.shell32.ShellExecuteW(None, "runas", "powershell.exe", args, str(script.parent), 1)
            if int(result) <= 32:
                raise OSError(f"ShellExecuteW 返回 {result}")
            self._append_log("[设置] 已请求管理员权限配置专用网络防火墙")
        except Exception as exc:
            messagebox.showerror("LAN Touchpad", f"启动防火墙配置失败：\n{exc}")

    def _refresh_addresses(self) -> None:
        self.address_box.delete(0, tk.END)
        self.addresses = server.private_ipv4_addresses()
        for address in self.addresses:
            self.address_box.insert(tk.END, f"ws://{address}:{PORT}")
        if not self.addresses:
            self.address_box.insert(tk.END, "未检测到 IPv4 地址，请检查网络连接")

    def refresh_addresses(self) -> None:
        self._refresh_addresses()
        self._append_log("[网络] 已刷新本机 IPv4 地址")

    def copy_address(self) -> None:
        selected = self.address_box.curselection()
        if not selected or not self.addresses:
            messagebox.showinfo("LAN Touchpad", "请先选择一个有效的连接地址。")
            return
        value = f"ws://{self.addresses[selected[0]]}:{PORT}"
        self.root.clipboard_clear()
        self.root.clipboard_append(value)
        self.status_var.set("连接地址已复制")

    def _append_log(self, line: str) -> None:
        self.log.configure(state="normal")
        self.log.insert(tk.END, line.rstrip() + "\n")
        self.log.see(tk.END)
        self.log.configure(state="disabled")

    def start_server(self) -> None:
        if self.process and self.process.poll() is None:
            return
        try:
            self.log_file_path.parent.mkdir(parents=True, exist_ok=True)
            self.log_file_path.write_text("", encoding="utf-8")
            self.log_file_offset = 0
            env = os.environ.copy()
            env["PYTHONIOENCODING"] = "utf-8"
            env["PYTHONUNBUFFERED"] = "1"
            creationflags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
            self.process = subprocess.Popen(
                worker_command(), stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace",
                bufsize=1, creationflags=creationflags, cwd=str(server.APP_DIR), env=env,
            )
            self.running = True
            self.connected = False
            self.status_var.set("服务启动中…")
            self.dot.configure(fg=AMBER)
            self.server_btn.configure(text="停止服务")
            threading.Thread(target=self._read_output, args=(self.process,), daemon=True).start()
            self._append_log("[GUI] 正在启动 Windows 远程控制服务")
        except Exception as exc:
            self.running = False
            self.status_var.set("服务启动失败")
            self.dot.configure(fg=RED)
            messagebox.showerror("LAN Touchpad", f"无法启动服务：\n{exc}")

    def _read_output(self, process: subprocess.Popen[str]) -> None:
        assert process.stdout is not None
        for line in process.stdout:
            self.events.put(line.rstrip())
        code = process.wait()
        self.events.put(f"[GUI] 服务进程已退出，退出代码：{code}")
        self.events.put("__PROCESS_EXITED__")

    def _send_command(self, command: str) -> None:
        if not self.process or self.process.poll() is not None or not self.process.stdin:
            return
        try:
            self.process.stdin.write(command + "\n")
            self.process.stdin.flush()
        except (BrokenPipeError, OSError) as exc:
            self._append_log(f"[错误] 无法向服务进程发送命令：{exc}")

    def stop_server(self) -> None:
        if self.process and self.process.poll() is None:
            self._send_command("quit")
            self.status_var.set("正在停止服务…")
            self.dot.configure(fg=AMBER)

    def toggle_server(self) -> None:
        if self.process and self.process.poll() is None:
            self.stop_server()
            self.server_btn.configure(text="启动服务")
        else:
            self.start_server()

    def send_file(self) -> None:
        path = filedialog.askopenfilename(title="选择要发送到 Android 的文件")
        if not path:
            return
        if not self.connected:
            messagebox.showinfo("LAN Touchpad", "请先让 Android 设备连接到本机，再发送文件。")
            return
        safe = path.replace('"', '')
        self._send_command(f'send "{safe}"')
        self._append_log(f"[文件] 已提交发送任务：{Path(path).name}")

    def _autostart_enabled(self) -> bool:
        if os.name != "nt":
            return False
        try:
            import winreg
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Run", 0, winreg.KEY_READ) as key:
                winreg.QueryValueEx(key, "LAN Touchpad")
            return True
        except OSError:
            return False

    def toggle_autostart(self) -> None:
        if os.name != "nt":
            return
        try:
            import winreg
            key_path = r"Software\Microsoft\Windows\CurrentVersion\Run"
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, key_path, 0, winreg.KEY_SET_VALUE) as key:
                if self.autostart_var.get():
                    if getattr(sys, "frozen", False):
                        command = f'"{sys.executable}" --background'
                    else:
                        python_exe = Path(sys.executable)
                        if python_exe.name.lower() == "python.exe":
                            pythonw = python_exe.with_name("pythonw.exe")
                            if pythonw.is_file():
                                python_exe = pythonw
                        command = f'"{python_exe}" "{Path(__file__).resolve()}" --background'
                    winreg.SetValueEx(key, "LAN Touchpad", 0, winreg.REG_SZ, command)
                    self._append_log("[设置] 已启用登录 Windows 自动启动")
                else:
                    try:
                        winreg.DeleteValue(key, "LAN Touchpad")
                    except FileNotFoundError:
                        pass
                    self._append_log("[设置] 已关闭登录 Windows 自动启动")
        except OSError as exc:
            self.autostart_var.set(not self.autostart_var.get())
            messagebox.showerror("LAN Touchpad", f"修改开机启动设置失败：\n{exc}")

    def open_received(self) -> None:
        server.RECEIVED_DIR.mkdir(parents=True, exist_ok=True)
        try:
            os.startfile(str(server.RECEIVED_DIR))  # type: ignore[attr-defined]
        except Exception as exc:
            messagebox.showerror("LAN Touchpad", f"无法打开文件夹：\n{exc}")

    def _read_log_file(self) -> None:
        try:
            if not self.log_file_path.is_file():
                return
            with self.log_file_path.open("r", encoding="utf-8", errors="replace") as stream:
                stream.seek(self.log_file_offset)
                chunk = stream.read()
                self.log_file_offset = stream.tell()
            for line in chunk.splitlines():
                if line.strip():
                    self.events.put(line.rstrip())
        except OSError as exc:
            self.events.put(f"[日志] 读取服务日志失败：{exc}")

    def _poll(self) -> None:
        self._read_log_file()
        try:
            while True:
                line = self.events.get_nowait()
                if line == "__TRAY_OPEN__":
                    self.show_window()
                    continue
                if line == "__APP_EXIT__":
                    self.exit_app()
                    return
                if line == "__PROCESS_EXITED__":
                    self.running = False
                    self.connected = False
                    self.status_var.set("服务已停止")
                    self.dot.configure(fg="#98a2b3")
                    self.device_var.set("尚无设备连接")
                    self.server_btn.configure(text="启动服务")
                    continue
                self._append_log(line)
                if "WebSocket 已启动" in line or "监听：ws://" in line:
                    self.status_var.set("服务运行中 · 等待 Android 连接")
                    self.dot.configure(fg=GREEN)
                    self.running = True
                if "Android 已连接" in line:
                    self.connected = True
                    self.status_var.set("已连接 · 远程控制就绪")
                    self.dot.configure(fg=GREEN)
                    self.device_var.set(line)
                if "Android 已断开" in line:
                    self.connected = False
                    self.status_var.set("服务运行中 · 等待 Android 连接")
                    self.dot.configure(fg=AMBER)
                    self.device_var.set("尚无设备连接")
                if "Address already in use" in line or "WinError 10048" in line:
                    self.status_var.set("端口 8765 已被占用")
                    self.dot.configure(fg=RED)
        except queue.Empty:
            pass
        if self.root.winfo_exists():
            self.root.after(120, self._poll)

    def _start_tray_icon(self) -> bool:
        """Create a Windows notification-area icon; Tk remains on the main thread."""
        try:
            import pystray
            from PIL import Image, ImageDraw

            image = Image.new("RGBA", (64, 64), (9, 16, 27, 255))
            draw = ImageDraw.Draw(image)
            draw.rounded_rectangle((4, 4, 60, 60), radius=13, fill=(85, 214, 190, 255))
            draw.text((13, 20), "LT", fill=(7, 19, 28, 255))
            menu = pystray.Menu(
                pystray.MenuItem("打开控制中心", self._tray_open, default=True),
                pystray.MenuItem("退出并停止服务", self._tray_exit),
            )
            self.tray_icon = pystray.Icon(
                "lan_touchpad", image, "LAN Touchpad · 后台运行中", menu=menu
            )
            # Windows supports the pystray message loop on a dedicated thread.
            self._tray_thread = threading.Thread(
                target=self.tray_icon.run, name="LAN-Touchpad-Tray", daemon=True
            )
            self._tray_thread.start()
            return True
        except Exception as exc:
            self.tray_icon = None
            self._append_log(f"[托盘] 初始化失败：{exc}")
            return False

    def _tray_open(self, icon, item) -> None:
        self.events.put("__TRAY_OPEN__")

    def _tray_exit(self, icon, item) -> None:
        self.events.put("__APP_EXIT__")

    def show_window(self) -> None:
        if self._shutting_down:
            return
        self.root.deiconify()
        self.root.lift()
        try:
            self.root.focus_force()
        except tk.TclError:
            pass

    def close(self) -> None:
        """Hide the window; do not stop the background server worker."""
        if self.tray_available and self.tray_icon is not None:
            self.root.withdraw()
            self._append_log("[托盘] 控制中心已隐藏，后台服务继续运行。可从系统托盘重新打开。")
            return
        # If tray support is unavailable, minimize rather than terminating service.
        self.root.iconify()
        messagebox.showwarning(
            "LAN Touchpad",
            "系统托盘组件不可用，窗口已最小化到任务栏。后台服务不会因此停止。\n"
            "请重新安装包含托盘组件的完整版本。",
            parent=self.root,
        )

    def exit_app(self) -> None:
        """Explicit exit action: stop the worker and remove the tray icon."""
        if self._shutting_down:
            return
        self._shutting_down = True
        if self.process and self.process.poll() is None:
            self._send_command("quit")
            try:
                self.process.wait(timeout=4.0)
            except subprocess.TimeoutExpired:
                self.process.terminate()
                try:
                    self.process.wait(timeout=2.0)
                except subprocess.TimeoutExpired:
                    self.process.kill()
        if self.tray_icon is not None:
            try:
                self.tray_icon.stop()
            except Exception:
                pass
        self.root.destroy()

    def run(self) -> None:
        self.root.mainloop()


def configure_worker_logging() -> None:
    """Write worker output to a persistent file; windowed PyInstaller builds have no console."""
    path = server.USER_DATA_DIR / "logs" / "server.log"
    path.parent.mkdir(parents=True, exist_ok=True)
    stream = path.open("a", encoding="utf-8", buffering=1)
    sys.stdout = stream
    sys.stderr = stream
    if sys.stdin is None:
        try:
            sys.stdin = os.fdopen(0, "r", encoding="utf-8", errors="replace", closefd=False)
        except OSError:
            import io
            sys.stdin = io.StringIO()


if __name__ == "__main__":
    if "--worker" in sys.argv:
        configure_worker_logging()
        import asyncio
        try:
            asyncio.run(server.main())
        except KeyboardInterrupt:
            pass
    else:
        LanTouchpadApp(start_hidden="--background" in sys.argv[1:]).run()
