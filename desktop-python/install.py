#!/usr/bin/env python3
"""Cross-platform installer for Crusher Bass Control (Desktop).

Creates `.venv`, upgrades pip/setuptools/wheel, installs requirements.txt,
and generates ready-to-use launcher scripts for Windows, Linux, and macOS.
"""

from __future__ import annotations

import os
import platform
import stat
import subprocess
import sys
import venv
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
VENV_DIR = BASE_DIR / ".venv"
REQUIREMENTS_FILE = BASE_DIR / "requirements.txt"


def _venv_python() -> Path:
    if os.name == "nt":
        return VENV_DIR / "Scripts" / "python.exe"
    return VENV_DIR / "bin" / "python"


def _run(cmd: list[str], title: str) -> None:
    print(f"\n==> {title}")
    print("    " + " ".join(str(c) for c in cmd))
    subprocess.run(cmd, check=True)


def ensure_venv() -> Path:
    py = _venv_python()
    if not py.exists():
        print(f"\n==> Erstelle virtuelle Umgebung in: {VENV_DIR}")
        builder = venv.EnvBuilder(with_pip=True, clear=VENV_DIR.exists())
        builder.create(VENV_DIR)
    else:
        print(f"\n==> Vorhandene virtuelle Umgebung gefunden: {VENV_DIR}")

    if not py.exists():
        raise RuntimeError(f"Virtuelle Umgebung konnte nicht erstellt werden ({py} fehlt).")
    return py


def upgrade_pip_and_install_packages(venv_py: Path) -> None:
    _run(
        [str(venv_py), "-m", "pip", "install", "--upgrade", "pip", "setuptools", "wheel"],
        "Aktualisiere pip, setuptools & wheel",
    )
    if not REQUIREMENTS_FILE.exists():
        raise FileNotFoundError(f"requirements.txt nicht gefunden: {REQUIREMENTS_FILE}")
    _run(
        [str(venv_py), "-m", "pip", "install", "-r", str(REQUIREMENTS_FILE)],
        "Installiere benoetigte Pakete aus requirements.txt",
    )


def _make_executable(path: Path) -> None:
    try:
        mode = path.stat().st_mode
        path.chmod(mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
    except OSError:
        pass


def create_launchers() -> list[Path]:
    print("\n==> Erstelle Launcher-Skripte fuer Windows, Linux & macOS")
    created: list[Path] = []

    # 1. Windows Batch Launcher (shows errors if something fails)
    win_bat = BASE_DIR / "launch_windows.bat"
    win_bat.write_text(
        "@echo off\r\n"
        "setlocal\r\n"
        "cd /d \"%~dp0\"\r\n"
        "if not exist \".venv\\Scripts\\python.exe\" (\r\n"
        "    echo [INFO] Virtuelle Umgebung fehlt - starte install.bat ...\r\n"
        "    call \"%~dp0install.bat\"\r\n"
        "    if errorlevel 1 (\r\n"
        "        pause\r\n"
        "        exit /b 1\r\n"
        "    )\r\n"
        ")\r\n"
        "\".venv\\Scripts\\python.exe\" \"%~dp0main.py\" %*\r\n"
        "if errorlevel 1 (\r\n"
        "    echo.\r\n"
        "    echo [FEHLER] Crusher Bass Control wurde mit einem Fehler beendet.\r\n"
        "    pause\r\n"
        ")\r\n",
        encoding="utf-8",
    )
    created.append(win_bat)

    # 2. Windows Silent Launcher (no console window via pythonw.exe)
    win_vbs = BASE_DIR / "launch_windows_silent.vbs"
    win_vbs.write_text(
        "Set fso = CreateObject(\"Scripting.FileSystemObject\")\r\n"
        "Set shell = CreateObject(\"WScript.Shell\")\r\n"
        "baseDir = fso.GetParentFolderName(WScript.ScriptFullName)\r\n"
        "pyw = baseDir & \"\\.venv\\Scripts\\pythonw.exe\"\r\n"
        "mainPy = baseDir & \"\\main.py\"\r\n"
        "If Not fso.FileExists(pyw) Then\r\n"
        "    shell.Run \"cmd /c \"\"\" & baseDir & \"\\install.bat\"\"\", 1, True\r\n"
        "End If\r\n"
        "If fso.FileExists(pyw) Then\r\n"
        "    shell.CurrentDirectory = baseDir\r\n"
        "    shell.Run \"\"\"\" & pyw & \"\"\" \"\"\" & mainPy & \"\"\"\", 0, False\r\n"
        "End If\r\n",
        encoding="utf-8",
    )
    created.append(win_vbs)

    # 3. Linux Shell Launcher
    linux_sh = BASE_DIR / "launch_linux.sh"
    linux_sh.write_text(
        "#!/usr/bin/env bash\n"
        "set -euo pipefail\n"
        "SCRIPT_DIR=\"$(cd \"$(dirname \"${BASH_SOURCE[0]}\")\" && pwd)\"\n"
        "cd \"$SCRIPT_DIR\"\n"
        "if [ ! -x \".venv/bin/python\" ]; then\n"
        "    echo \"[INFO] Virtuelle Umgebung fehlt - starte install.sh ...\"\n"
        "    bash \"$SCRIPT_DIR/install.sh\"\n"
        "fi\n"
        "exec \"$SCRIPT_DIR/.venv/bin/python\" \"$SCRIPT_DIR/main.py\" \"$@\"\n",
        encoding="utf-8",
        newline="\n",
    )
    _make_executable(linux_sh)
    created.append(linux_sh)

    # 4. Linux Desktop Entry (.desktop)
    linux_desktop = BASE_DIR / "CrusherBassControl.desktop"
    linux_desktop.write_text(
        "[Desktop Entry]\n"
        "Type=Application\n"
        "Name=Crusher Bass Control\n"
        "Comment=Dynamic Haptic Bass Control for Skullcandy Crusher ANC 2\n"
        f"Path={BASE_DIR.as_posix()}\n"
        f"Exec=\"{(BASE_DIR / 'launch_linux.sh').as_posix()}\"\n"
        "Terminal=false\n"
        "Categories=AudioVideo;Audio;\n",
        encoding="utf-8",
        newline="\n",
    )
    _make_executable(linux_desktop)
    created.append(linux_desktop)

    # 5. macOS Finder Double-Click Launcher (.command)
    macos_cmd = BASE_DIR / "launch_macos.command"
    macos_cmd.write_text(
        "#!/usr/bin/env bash\n"
        "set -euo pipefail\n"
        "SCRIPT_DIR=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\n"
        "cd \"$SCRIPT_DIR\"\n"
        "if [ ! -x \".venv/bin/python\" ]; then\n"
        "    echo \"[INFO] Virtuelle Umgebung fehlt - starte install.sh ...\"\n"
        "    bash \"$SCRIPT_DIR/install.sh\"\n"
        "fi\n"
        "exec \"$SCRIPT_DIR/.venv/bin/python\" \"$SCRIPT_DIR/main.py\" \"$@\"\n",
        encoding="utf-8",
        newline="\n",
    )
    _make_executable(macos_cmd)
    created.append(macos_cmd)

    for path in created:
        print(f"    [OK] {path.name}")
    return created


def main() -> int:
    print("============================================================")
    print("  Crusher Bass Control — Desktop Installer")
    print(f"  OS: {platform.system()} ({platform.machine()}) | Python {sys.version.split()[0]}")
    print("============================================================")

    if sys.version_info < (3, 10):
        print(
            f"[FEHLER] Python 3.10 oder neuer wird benoetigt (gefunden: {sys.version.split()[0]}).",
            file=sys.stderr,
        )
        return 1

    launchers_only = "--launchers-only" in sys.argv
    if not launchers_only:
        venv_py = ensure_venv()
        upgrade_pip_and_install_packages(venv_py)

    create_launchers()

    print("\n============================================================")
    print("  Installation erfolgreich abgeschlossen!")
    system = platform.system()
    if system == "Windows":
        print("  Starten: Doppelklick auf 'launch_windows.bat'")
        print("           oder ohne Konsole: 'launch_windows_silent.vbs'")
    elif system == "Darwin":
        print("  Starten: Doppelklick auf 'launch_macos.command'")
    else:
        print("  Starten: ./launch_linux.sh oder 'CrusherBassControl.desktop'")
    print("============================================================")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
