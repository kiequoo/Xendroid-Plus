#!/usr/bin/env bash
# Build a standalone Xenia360 release for Linux.
#
# Usage:
#   ./package-linux.sh             # release build + bundle in dist/
#   ./package-linux.sh --install   # ...and install it for the current user
#
# The binary is self-contained: the UI and its images are compiled in, and it
# needs only libraries every Linux desktop has (Fontconfig, FreeType, libc).
# Settings, the game library and downloaded emulators live in
# ~/.local/share/xenia360 and ~/.config, not next to the binary, so the bundle
# can be moved or copied anywhere.
#
# --install puts the binary in ~/.local/bin/xenia360, its icon in
# ~/.local/share/icons, and an "Xenia360" entry in the application menu.
# To remove it again, delete those three files:
#   ~/.local/bin/xenia360
#   ~/.local/share/icons/hicolor/scalable/apps/xenia360.svg
#   ~/.local/share/applications/xenia360.desktop
set -euo pipefail
cd "$(dirname "$0")"

INSTALL=0
for arg in "$@"; do
    case "$arg" in
        --install) INSTALL=1 ;;
        *) echo "usage: $0 [--install]" >&2; exit 2 ;;
    esac
done

source ./linux-build-env.sh
xenia360_fontconfig_env || exit 1
xenia360_alsa_env || exit 1

if ! cargo build --locked --release; then
    echo "error: the build failed; see the messages above." >&2
    exit 1
fi

VERSION=$(sed -n 's/^version = "\(.*\)"/\1/p' Cargo.toml | head -1)
NAME="xenia360-${VERSION}-linux-x86_64"
BIN="${CARGO_TARGET_DIR:-target}/release/xenia360"
STAGE="dist/$NAME"

mkdir -p "$STAGE"
install -m 755 "$BIN" "$STAGE/xenia360"
install -m 644 ui/assets/app-icon.svg "$STAGE/xenia360.svg"
magick -background none -density 1200 ui/assets/app-icon.svg -resize 256x256 PNG32:"$STAGE/xenia360.png"
install -m 755 packaging/linux/install.sh "$STAGE/install.sh"
install -m 644 LICENSE "$STAGE/LICENSE"
tar -C dist -czf "dist/$NAME.tar.gz" "$NAME"
echo "==> Bundle: $STAGE/xenia360"
echo "==> Archive: dist/$NAME.tar.gz"

if [[ "$INSTALL" == 1 ]]; then
    data="${XDG_DATA_HOME:-$HOME/.local/share}"
    install -D -m 755 "$BIN" "$HOME/.local/bin/xenia360"
    install -D -m 644 ui/assets/app-icon.svg "$data/icons/hicolor/scalable/apps/xenia360.svg"
    # A PNG too: Steam shows PNG icons for non-Steam shortcuts, not SVG.
    png="$data/icons/hicolor/256x256/apps/xenia360.png"
    mkdir -p "$(dirname "$png")"
    if command -v rsvg-convert >/dev/null; then
        rsvg-convert -w 256 -h 256 ui/assets/app-icon.svg -o "$png"
    elif command -v magick >/dev/null; then
        magick -background none -density 384 ui/assets/app-icon.svg -resize 256x256 "$png"
    fi
    mkdir -p "$data/applications"
    cat > "$data/applications/xenia360.desktop" <<DESKTOP
[Desktop Entry]
Type=Application
Name=Xenia360
Comment=Xbox 360 dashboard for the Xenia emulator
Exec=$HOME/.local/bin/xenia360
Icon=xenia360
Terminal=false
Categories=Game;Emulator;
DESKTOP
    if command -v update-desktop-database >/dev/null 2>&1; then
        update-desktop-database "$data/applications" >/dev/null 2>&1 || true
    fi
    echo "==> Installed: $HOME/.local/bin/xenia360 (menu entry: Xenia360)"
fi
