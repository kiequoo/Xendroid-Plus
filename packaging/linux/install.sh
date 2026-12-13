#!/usr/bin/env bash
# Install Xenia360 for the current user (no root needed):
#   ~/.local/bin/xenia360, its icon, and an "Xenia360" application-menu entry.
# Run it from the unpacked release folder:  ./install.sh
# Uninstall:                                ./install.sh --uninstall
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
data="${XDG_DATA_HOME:-$HOME/.local/share}"
bin="$HOME/.local/bin/xenia360"
svg="$data/icons/hicolor/scalable/apps/xenia360.svg"
png="$data/icons/hicolor/256x256/apps/xenia360.png"
desktop="$data/applications/xenia360.desktop"

if [ "${1:-}" = "--uninstall" ]; then
    rm -f "$bin" "$svg" "$png" "$desktop"
    echo "Xenia360 removed. Your library and settings stay in $data/xenia360."
    exit 0
fi

install -D -m 755 "$here/xenia360" "$bin"
install -D -m 644 "$here/xenia360.svg" "$svg"
install -D -m 644 "$here/xenia360.png" "$png"
mkdir -p "$(dirname "$desktop")"
cat > "$desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=Xenia360
Comment=Xbox 360 dashboard for the Xenia emulator
Exec=$bin
Icon=xenia360
Terminal=false
Categories=Game;Emulator;
DESKTOP
command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$data/applications" >/dev/null 2>&1 || true
echo "Installed $bin — open Xenia360 from your application menu."
