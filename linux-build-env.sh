# Shared Linux build environment for Xenia360. Source it; do not run it.
#
#   source linux-build-env.sh
#
# Slint's Linux text stack links Fontconfig through pkg-config at build time.
# Bazzite (and other image-based Fedora hosts) ship the runtime library but not
# fontconfig-devel. When the system has no fontconfig.pc, this generates one,
# plus the libfontconfig.so link the linker needs, pointing at the installed
# runtime library. They live in the user's cache, not /tmp (which is cleared
# on every boot), and are rebuilt whenever they are missing.
#
# Permanent alternative: rpm-ostree install fontconfig-devel, then reboot.

export PATH="$HOME/.cargo/bin:$PATH"
XENIA360_BUILD_CACHE="${XDG_CACHE_HOME:-$HOME/.cache}/xenia360-build"

xenia360_fontconfig_env() {
    if pkg-config --exists fontconfig 2>/dev/null; then
        echo "==> Using the system Fontconfig development files"
        return 0
    fi
    local runtime="" candidate
    for candidate in /usr/lib64/libfontconfig.so.1 \
                     /usr/lib/x86_64-linux-gnu/libfontconfig.so.1 \
                     /usr/lib/libfontconfig.so.1; do
        if [[ -e "$candidate" ]]; then
            runtime="$candidate"
            break
        fi
    done
    if [[ -z "$runtime" ]]; then
        echo "error: the Fontconfig library is not installed." >&2
        echo "Install fontconfig (Bazzite: rpm-ostree install fontconfig-devel, then reboot)." >&2
        return 1
    fi
    local stub="$XENIA360_BUILD_CACHE/fontconfig" version
    mkdir -p "$stub"
    ln -sfn "$runtime" "$stub/libfontconfig.so"
    version=$(fc-cache --version 2>&1 | grep -oE '[0-9]+(\.[0-9]+)+' | head -1)
    cat > "$stub/fontconfig.pc" <<PC
Name: Fontconfig
Description: Font configuration and customization library (runtime library $runtime)
Version: ${version:-2.0.0}
Libs: -L$stub -lfontconfig
Cflags:
PC
    echo "==> Using the installed Fontconfig library ($runtime)"
    export PKG_CONFIG_PATH="$stub${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}"
}

# Interface sounds use cpal, whose ALSA bindings ship pre-generated and only
# need pkg-config to find libasound at link time. Hosts without
# alsa-lib-devel (Bazzite) get the same kind of stub as Fontconfig above.
#
# Permanent alternative: rpm-ostree install alsa-lib-devel, then reboot.
xenia360_alsa_env() {
    if pkg-config --exists alsa 2>/dev/null; then
        echo "==> Using the system ALSA development files"
        return 0
    fi
    local runtime="" candidate
    for candidate in /usr/lib64/libasound.so.2 \
                     /usr/lib/x86_64-linux-gnu/libasound.so.2 \
                     /usr/lib/libasound.so.2; do
        if [[ -e "$candidate" ]]; then
            runtime="$candidate"
            break
        fi
    done
    if [[ -z "$runtime" ]]; then
        echo "error: the ALSA library (libasound) is not installed." >&2
        echo "Install alsa-lib (Bazzite: rpm-ostree install alsa-lib-devel, then reboot)." >&2
        return 1
    fi
    local stub="$XENIA360_BUILD_CACHE/alsa"
    mkdir -p "$stub"
    ln -sfn "$runtime" "$stub/libasound.so"
    cat > "$stub/alsa.pc" <<PC
Name: alsa
Description: ALSA library (runtime library $runtime)
Version: 1.2.0
Libs: -L$stub -lasound
Cflags:
PC
    echo "==> Using the installed ALSA library ($runtime)"
    export PKG_CONFIG_PATH="$stub${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}"
}
