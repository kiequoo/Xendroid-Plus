<p align="center">
  <img src="linux/nexus/assets/icon/256.png" alt="Xenia Nexus" width="128">
</p>

<h1 align="center">Xenia Nexus</h1>

<p align="center"><strong>Xbox 360 emulation for Linux arm64 handhelds.</strong></p>

---

Xenia Nexus takes the emulation core of
[Xendroid+](https://github.com/phforner0/Xendroid-Plus), an Xbox 360 emulator for
Android (currently 0.5.6), and runs it natively on Linux arm64, as a single AppImage with the
[xenia-edge](https://github.com/has207/xenia-edge) desktop interface. It is its own
project, and keeps taking emulator updates from Xendroid+.

> [!NOTE]
> Xenia Nexus is experimental and tested on one device. How a game runs depends on the
> game and the GPU driver.

## What you get

- **The Xendroid+ emulator core**: its ARM64 JIT and its Adreno/Turnip graphics,
  kernel, file system and audio work, built as a Linux desktop app.
- **Games** as ISO, XEX, ZAR, CCI, Games on Demand (STFS) packages or extracted
  folders.

Android features such as touch controls, the in-game menu, save states, the
performance HUD and frame generation are not part of this build.

For a controller-driven dashboard instead of the desktop interface, see
[kiequoo/Xenia360](https://github.com/kiequoo/Xenia360), our fork of
[Xenia360](https://github.com/xenia-360/Xenia360).

## Tested on

**AYN Odin 3** (Adreno 830) running stock **Armada OS** with Mesa Turnip.

Start with **1x (native)** internal resolution; higher values ask much more of the
GPU.

## Getting started

1. Download `XeniaNexus-arm64.AppImage` from the
   [latest release](https://github.com/kiequoo/Xenia-Nexus/releases/latest).
2. Make it executable: `chmod +x XeniaNexus-arm64.AppImage`.
3. On Armada, add it to Steam as a non-Steam game, with these launch options:

   ```
   /usr/libexec/armada/armada-game-launch %command%
   ```

4. Open it. The first time, choose **File → Scan Folder for Games…** and pick
   your game folder. After that, choose a game with the d-pad and **A**, or
   double-tap it.

To start a game directly, pass its path to the AppImage. To quit, exit the game
from Steam.

Emulator settings are stored in `~/.local/share/Xenia/`, in
`xenia-edge.config.toml` and, per game, `config/<TitleID>.config.toml`.

## Netplay

Netplay is off by default. Pick **System Link** or **Xbox Live** from the
selector above the game list (or press **X**) before starting a game. The choice
is saved. For one game only, right-click it, choose **Config Overrides…** and
set `network_mode` (`1` System Link, `2` Xbox Live).

The server (`api_address`) and router port forwarding (`upnp`) are in the
`[Live]` section of the config file.

## Building

GitHub Actions builds the AppImage on a native arm64 runner:
[`.github/workflows/linux-arm64.yml`](.github/workflows/linux-arm64.yml) is the
reference for the toolchain and packaging. Pushing a `nexus-v*` tag publishes a
release. To build locally, see [`linux/README.md`](linux/README.md).

## Updating from Xendroid+

```sh
git remote add upstream https://github.com/phforner0/Xendroid-Plus.git  # once
git fetch upstream
git merge upstream/main
```

New shader variants upstream need a matching `.xesl` file in
`emulator-core/src/main/cpp/xenia/src/xenia/gpu/shaders`, or the Linux build fails
with a missing header. `tools/build/gen_android_spirv.py` lists each variant's
settings.

## Credits

- **[Xendroid+](https://github.com/phforner0/Xendroid-Plus)** by
  [phforner0](https://github.com/phforner0) and contributors, the emulator this is
  built on. Its [documentation](https://phforner0.github.io/Xendroid-Plus/) covers the
  Android app.
- **XenDroid** by [rfandango](https://github.com/rfandango), the original Android port.
- **[Xenia](https://github.com/xenia-project/xenia)**, Xenia Canary and
  [xenia-edge](https://github.com/has207/xenia-edge), the Xbox 360 emulator projects
  the core comes from.
- Third-party components keep their own licenses; see [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## License

The emulator code from Xendroid+ is licensed under the
[GNU Affero General Public License v3.0 or later](LICENSE). Code from Xenia and
third-party components keeps its own license.

## Legal

Xenia Nexus is a non-commercial, open-source project. It is not affiliated with or
endorsed by Microsoft; Xbox and Xbox 360 are trademarks of Microsoft Corporation. No
games, firmware, system files or keys are included. Use only backups of games you own.
