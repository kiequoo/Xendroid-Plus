#!/usr/bin/env bash
# Build + run Xenia360 on Linux (Bazzite/Fedora dev hosts).
#
# Usage:
#   ./run-linux.sh              # debug build, then run
#   ./run-linux.sh --release    # release build, then run
#
# Why this script exists: Slint's Linux backend links Fontconfig through
# pkg-config at build time. Hosts without fontconfig-devel (Bazzite) get a
# generated pkg-config file in ~/.cache/xenia360-build (linux-build-env.sh).
# For a standalone binary and an app-menu entry, use ./package-linux.sh.
#
# Linux notes:
#   - The dashboard, library scanning, metadata fetch, and all settings work.
#   - Use an Xbox controller, keyboard, or mouse to navigate on Linux.
#   - Choose or install the Xenia Canary AppImage in Settings to launch games.
set -euo pipefail
cd "$(dirname "$0")"

PROFILE=dev
OUTPUT=debug
if [[ "${1:-}" == "--release" ]]; then
    PROFILE=release
    OUTPUT=release
fi
BIN="${CARGO_TARGET_DIR:-target}/$OUTPUT/xenia360"

source ./linux-build-env.sh
xenia360_fontconfig_env || exit 1
xenia360_alsa_env || exit 1

if ! cargo build --locked --profile "$PROFILE"; then
    echo "error: the build failed; see the messages above." >&2
    exit 1
fi
echo "==> Running $BIN (Ctrl+Q to quit)"
exec "$BIN"
