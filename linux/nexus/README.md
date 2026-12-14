# Xenia Nexus

**The Xenia360 dashboard for arm64 handhelds, bundled with a native arm64 xenia build from this tree.**

Boot into an Xbox 360 NXE-style library on your AYN Odin 3 (or any arm64 Linux handheld running Armada OS), browse your games with a d-pad, and launch into the emulator — all from one AppImage.

A game-path argument still boots straight to the emulator for frontends (ES-DE, Pegasus, etc.).

---

## What it is

| | |
|---|---|
| **AppImage** | `XeniaNexus-arm64.AppImage` |
| **Routing** | No arg → Xenia360 dashboard; game path arg → `xenia_edge` directly |
| **Target** | AYN Odin 3 / Armada OS (arm64 Linux, Vulkan via Mesa Turnip) |
| **Emulated console** | Xbox 360 |

The dashboard is [Xenia360](https://github.com/xenia-360/Xenia360). Add your ROM folder under Settings, pick a game, and it runs the bundled `xenia_edge`.

`AppRun` sets `XENIA360_BUNDLED_EMULATOR` to the bundled binary. With that set the dashboard never downloads, detects or lets you choose another emulator. It still fetches covers and game metadata.

---

## Xenia360 upstream

`linux/xenia360/` is a git subtree of Xenia360, currently `v0.1.3`. A git remote is local to a clone, so add it once:

```bash
git remote add --no-tags xenia360 https://github.com/xenia-360/Xenia360.git
```

To take a new release (`--no-tags` keeps upstream's `v*` tags out of this repo):

```bash
git subtree pull --prefix=linux/xenia360 xenia360 refs/tags/<tag>
```

Our changes to it:

| File | Change |
|---|---|
| `src/emulator/bundled.rs` | New: reads `XENIA360_BUNDLED_EMULATOR` and pins the settings to it |
| `src/app.rs`, `ui/app.slint` | With a bundled emulator: no download, browse or Canary/Edge switching |
| `src/emulator/config.rs` | With a bundled emulator: no V-sync, FPS counter or Mute settings, and its own `readback_resolve` values |
| `src/app.rs` | The Steam shortcut points at `$APPIMAGE` rather than the temporary mount |
| `src/library/scanner.rs` | Lists XBLA packages that are named `.xex` |
| `src/browser.rs`, `ui/browser.slint`, `src/app.rs`, `ui/app.slint` | A built-in file and folder browser in place of the desktop's dialog |

---

## Code borrowed / attribution

This project is built on the shoulders of several excellent open-source projects.

### Emulator core
- **[xenia](https://github.com/xenia-project/xenia-edge)** — Xbox 360 emulator core, `src/`, `third_party/`.  
  Copyright © Ben Vanik and contributors. **BSD-3-Clause**.
- **[Xendroid-Plus](https://github.com/phforner0/Xendroid-Plus)** (this repository) — arm64/Snapdragon performance work and the Android integration layer wrapped around the xenia tree.  
  Copyright © phforner0 and contributors. **GNU AGPL-3.0**.

### Dashboard
- **[Xenia360](https://github.com/xenia-360/Xenia360)**, under `linux/xenia360/`.  
  Copyright © the Xenia360 contributors. **GPL-3.0-or-later**.  
  Ships the Open Sans fonts (`ui/fonts/`, **Apache-2.0**). Its Rust dependencies, including [Slint](https://slint.dev), are pinned in `Cargo.lock`.

### Emulator libraries
- **[SDL3](https://github.com/libsdl-org/SDL)** — the emulator's audio and gamepad layer, from the xenia vendored tree (`third_party/SDL3`).  
  **zlib license**.

---

## Licensing

The combined work is distributed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**.

- Xenia360 keeps its **GPL-3.0-or-later** license.  
  GPLv3 and AGPLv3 are compatible via Section 13 of each license.
- xenia core files retain their **BSD-3-Clause** headers.
- The Open Sans fonts keep their **Apache-2.0** license.

See [`LICENSE`](../../LICENSE) for the full AGPL-3.0 text.

---

## Building

Built automatically by `.github/workflows/linux-arm64.yml` on a native `ubuntu-22.04-arm` runner.

```bash
# 1. Build xenia_edge
./linux/build.sh

# 2. Build the dashboard (stable Rust)
cargo build --release --locked --manifest-path linux/xenia360/Cargo.toml
```

The CI bundles `xenia_edge` and `xenia360` into one AppDir and emits `XeniaNexus-arm64.AppImage` via linuxdeploy.

---

## Installing (Odin 3 / Armada OS)

```bash
# Download the AppImage from the latest CI release and copy to the device:
scp XeniaNexus-arm64.AppImage armada@192.168.68.30:~/Applications/
ssh armada@192.168.68.30 "chmod +x ~/Applications/XeniaNexus-arm64.AppImage"
```

Launch without arguments for the dashboard, or with a game path for frontends:

```bash
# Dashboard mode
~/Applications/XeniaNexus-arm64.AppImage

# Frontend / direct mode  
~/Applications/XeniaNexus-arm64.AppImage /path/to/game.iso
```

---

## Credits

- [Xenia360](https://github.com/xenia-360/Xenia360) — the dashboard
- [phforner0](https://github.com/phforner0) — Xendroid-Plus arm64 performance work
- [Ben Vanik](https://github.com/benvanik) and the xenia team — xenia emulator core
