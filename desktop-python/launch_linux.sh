#!/usr/bin/env bash
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"
if [ ! -x ".venv/bin/python" ]; then
    echo "[INFO] Virtuelle Umgebung fehlt - starte install.sh ..."
    bash "$SCRIPT_DIR/install.sh"
fi
exec "$SCRIPT_DIR/.venv/bin/python" "$SCRIPT_DIR/main.py" "$@"
