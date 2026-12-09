#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

OS_NAME="$(uname -s)"
echo "============================================================"
echo "  Crusher Bass Control - $OS_NAME Installer"
echo "============================================================"

has_valid_python() {
    command -v python3 >/dev/null 2>&1 && \
        python3 -c 'import sys, venv; raise SystemExit(0 if sys.version_info >= (3, 10) else 1)' >/dev/null 2>&1
}

install_system_deps_and_python() {
    if [ "$OS_NAME" = "Darwin" ]; then
        echo "[INFO] Installiere Python & Audio-Bibliotheken ueber Homebrew (macOS)..."
        if ! command -v brew >/dev/null 2>&1; then
            echo "[INFO] Homebrew nicht gefunden - installiere Homebrew..."
            /bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"
            eval "$(/opt/homebrew/bin/brew shellenv 2>/dev/null || /usr/local/bin/brew shellenv 2>/dev/null || true)"
        fi
        brew install python@3.12 portaudio opus
        brew install blackhole-2ch || true
        echo ""
        echo "[macOS Hinweis] Fuer System-Audio-Loopback in 'Audio-MIDI-Setup' ein"
        echo "  'Geraet mit mehreren Ausgaengen' (Crusher ANC 2 + BlackHole 2ch) erstellen."
        echo "  Und in Systemeinstellungen -> Datenschutz -> Bluetooth dem Terminal/Python erlauben."
        return
    fi

    echo "[INFO] Installiere Python 3 (inkl. venv/pip) & Systembibliotheken (Linux)..."
    if command -v apt-get >/dev/null 2>&1; then
        sudo apt-get update
        sudo apt-get install -y python3 python3-venv python3-pip libportaudio2 libopus0 playerctl espeak-ng
    elif command -v dnf >/dev/null 2>&1; then
        sudo dnf install -y python3 python3-pip portaudio opus playerctl espeak-ng
    elif command -v pacman >/dev/null 2>&1; then
        sudo pacman -Sy --noconfirm --needed python python-pip portaudio opus playerctl espeak-ng
    elif command -v zypper >/dev/null 2>&1; then
        sudo zypper --non-interactive install python3 python3-pip libportaudio2 libopus0 playerctl espeak-ng
    else
        echo "[FEHLER] Kein unterstuetzter Paketmanager gefunden (apt/dnf/pacman/zypper)." >&2
        echo "Bitte installiere Python 3.10+ (mit venv & pip) manuell und starte ./install.sh erneut." >&2
        exit 1
    fi
}

if ! has_valid_python; then
    install_system_deps_and_python
fi

if ! has_valid_python; then
    echo "[FEHLER] Python 3.10+ mit venv-Modul konnte nicht gefunden werden." >&2
    exit 1
fi

echo "[OK] Verwende Python: $(python3 --version)"
python3 "$SCRIPT_DIR/install.py"
