#!/usr/bin/env bash
# Local verification: check native target + Windows cross target.
#
# Dev-host prerequisites (all user-local, no root needed):
#  - Rust toolchain at ~/.cargo/bin; rustup target x86_64-pc-windows-gnu
#  - Fontconfig: handled by linux-build-env.sh (generated in ~/.cache)
#  - MinGW cross toolchain for the Windows check, extracted from Fedora mingw64
#    RPMs into ~/.cache/xenia360-build/mcross (see PROGRESS.md "Toolchain
#    bootstrap"). Without it the Windows check is skipped with a notice.
set -euo pipefail
cd "$(dirname "$0")"
source ./linux-build-env.sh
xenia360_fontconfig_env || exit 1
xenia360_alsa_env || exit 1

MCROSS="$XENIA360_BUILD_CACHE/mcross/usr/bin"

echo "== cargo check (native) =="
cargo check --workspace

echo "== cargo check (x86_64-pc-windows-gnu) =="
if [ -x "$MCROSS/x86_64-w64-mingw32-gcc" ]; then
    export CC_x86_64_pc_windows_gnu="$MCROSS/x86_64-w64-mingw32-gcc"
    export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER="$MCROSS/x86_64-w64-mingw32-gcc"
    cargo check --workspace --target x86_64-pc-windows-gnu
else
    echo "SKIP: cross toolchain missing at $MCROSS (see PROGRESS.md)"
fi

echo "== tests =="
cargo test --workspace 2>&1 | tail -25
echo "VERIFY OK"