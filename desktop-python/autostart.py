"""Cross-platform Start-at-Launch (Autostart) helper for Crusher Bass Control Desktop.

Supports:
- Windows: HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run (no admin required)
- Linux:   XDG Autostart (~/.config/autostart/crusher-bass-control.desktop)
- macOS:   LaunchAgent (~/Library/LaunchAgents/com.crusher.basscontrol.plist)
"""

from __future__ import annotations

import logging
import os
import plistlib
import sys
from pathlib import Path
from typing import List, Optional

logger = logging.getLogger(__name__)

APP_REG_NAME = "CrusherBassControl"
LINUX_DESKTOP_FILENAME = "crusher-bass-control.desktop"
MACOS_PLIST_LABEL = "com.crusher.basscontrol"
MACOS_PLIST_FILENAME = f"{MACOS_PLIST_LABEL}.plist"


def get_app_dir() -> Path:
    return Path(__file__).resolve().parent


def _resolve_python_executable(app_dir: Path, platform: Optional[str] = None) -> str:
    plat = platform or sys.platform
    if plat == "win32":
        venv_pyw = app_dir / ".venv" / "Scripts" / "pythonw.exe"
        if venv_pyw.exists():
            return str(venv_pyw)
        venv_py = app_dir / ".venv" / "Scripts" / "python.exe"
        if venv_py.exists():
            return str(venv_py)
        return sys.executable
    venv_py = app_dir / ".venv" / "bin" / "python"
    if venv_py.exists():
        return str(venv_py)
    return sys.executable


def build_windows_run_command(app_dir: Path, minimized: bool = False) -> str:
    vbs = app_dir / "launch_windows_silent.vbs"
    if vbs.exists():
        args = " --minimized" if minimized else ""
        return f'wscript.exe "{vbs}"{args}'
    py = _resolve_python_executable(app_dir, "win32")
    main_py = app_dir / "main.py"
    args = " --minimized" if minimized else ""
    return f'"{py}" "{main_py}"{args}'


def build_linux_desktop_entry(app_dir: Path, minimized: bool = False) -> str:
    launcher = app_dir / "launch_linux.sh"
    if launcher.exists():
        exec_cmd = f'"{launcher}"' + (" --minimized" if minimized else "")
    else:
        py = _resolve_python_executable(app_dir, "linux")
        exec_cmd = f'"{py}" "{app_dir / "main.py"}"' + (" --minimized" if minimized else "")
    icon_line = ""
    icon_png = app_dir / "crusher_icon.png"
    if icon_png.exists():
        icon_line = f"Icon={icon_png}\n"
    return (
        "[Desktop Entry]\n"
        "Type=Application\n"
        "Name=Crusher Bass Control\n"
        "Comment=Real-Time Haptic Bass Companion for Skullcandy Crusher ANC 2\n"
        f"Exec={exec_cmd}\n"
        f"Path={app_dir}\n"
        f"{icon_line}"
        "Terminal=false\n"
        "Categories=AudioVideo;Audio;\n"
        "X-GNOME-Autostart-enabled=true\n"
    )


def build_macos_launch_agent_plist(app_dir: Path, minimized: bool = False) -> bytes:
    py = _resolve_python_executable(app_dir, "darwin")
    program_args: List[str] = [py, str(app_dir / "main.py")]
    if minimized:
        program_args.append("--minimized")
    payload = {
        "Label": MACOS_PLIST_LABEL,
        "ProgramArguments": program_args,
        "WorkingDirectory": str(app_dir),
        "RunAtLoad": True,
        "KeepAlive": False,
        "ProcessType": "Interactive",
    }
    return plistlib.dumps(payload, fmt=plistlib.FMT_XML)


def _linux_autostart_path(xdg_config_home: Optional[Path] = None) -> Path:
    if xdg_config_home is not None:
        base = xdg_config_home
    else:
        env_xdg = os.environ.get("XDG_CONFIG_HOME")
        base = Path(env_xdg) if env_xdg else (Path.home() / ".config")
    return base / "autostart" / LINUX_DESKTOP_FILENAME


def _macos_plist_path(home_dir: Optional[Path] = None) -> Path:
    base = home_dir or Path.home()
    return base / "Library" / "LaunchAgents" / MACOS_PLIST_FILENAME


def is_autostart_enabled(
    platform: Optional[str] = None,
    xdg_config_home: Optional[Path] = None,
    home_dir: Optional[Path] = None,
) -> bool:
    plat = platform or sys.platform
    try:
        if plat == "win32":
            import winreg  # type: ignore

            with winreg.OpenKey(
                winreg.HKEY_CURRENT_USER,
                r"Software\Microsoft\Windows\CurrentVersion\Run",
                0,
                winreg.KEY_READ,
            ) as key:
                val, _ = winreg.QueryValueEx(key, APP_REG_NAME)
                return bool(val)
        if plat.startswith("linux"):
            return _linux_autostart_path(xdg_config_home).exists()
        if plat == "darwin":
            return _macos_plist_path(home_dir).exists()
    except FileNotFoundError:
        return False
    except Exception as exc:
        logger.debug("Autostart status check failed: %s", exc)
    return False


def set_autostart(
    enabled: bool,
    minimized: bool = False,
    app_dir: Optional[Path] = None,
    platform: Optional[str] = None,
    xdg_config_home: Optional[Path] = None,
    home_dir: Optional[Path] = None,
) -> bool:
    """Enables or disables Start-at-Launch for the current OS. Returns True on success."""
    plat = platform or sys.platform
    target_dir = app_dir or get_app_dir()
    try:
        if plat == "win32":
            import winreg  # type: ignore

            with winreg.OpenKey(
                winreg.HKEY_CURRENT_USER,
                r"Software\Microsoft\Windows\CurrentVersion\Run",
                0,
                winreg.KEY_SET_VALUE,
            ) as key:
                if enabled:
                    cmd = build_windows_run_command(target_dir, minimized=minimized)
                    winreg.SetValueEx(key, APP_REG_NAME, 0, winreg.REG_SZ, cmd)
                else:
                    try:
                        winreg.DeleteValue(key, APP_REG_NAME)
                    except FileNotFoundError:
                        pass
            return True

        if plat.startswith("linux"):
            desktop_file = _linux_autostart_path(xdg_config_home)
            if enabled:
                desktop_file.parent.mkdir(parents=True, exist_ok=True)
                desktop_file.write_text(
                    build_linux_desktop_entry(target_dir, minimized=minimized),
                    encoding="utf-8",
                )
            elif desktop_file.exists():
                desktop_file.unlink()
            return True

        if plat == "darwin":
            plist_file = _macos_plist_path(home_dir)
            if enabled:
                plist_file.parent.mkdir(parents=True, exist_ok=True)
                plist_file.write_bytes(build_macos_launch_agent_plist(target_dir, minimized=minimized))
            elif plist_file.exists():
                plist_file.unlink()
            return True
    except Exception as exc:
        logger.warning("Failed to update autostart (%s): %s", plat, exc)
        return False
    return False
