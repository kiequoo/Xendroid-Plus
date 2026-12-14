<p align="center">
  <img src="linux/nexus/assets/icon/256.png" alt="Xenia Nexus" width="128">
</p>

<h1 align="center">Xenia Nexus</h1>

<p align="center"><strong>Xbox 360 emulation for Linux arm64 handhelds, with a controller-friendly launcher.</strong></p>

---

Xenia Nexus takes the emulation core of
[Xendroid+](https://github.com/phforner0/Xendroid-Plus), an Xbox 360 emulator for
Android, and runs it natively on Linux arm64. It adds a full-screen game launcher and
ships both as a single AppImage. It is its own project, and keeps taking emulator
updates from Xendroid+.

> [!NOTE]
> Xenia Nexus is experimental and tested on one device. How a game runs depends on the
> game and the GPU driver.

## What you get

- **The [Xenia360](https://github.com/xenia-360/Xenia360) dashboard**, built for a
  controller: your games with cover art, and settings for all games or one game. It
  always runs the bundled emulator.
- **The Xendroid+ emulator core**: its ARM64 JIT and its Adreno/Turnip graphics,
  kernel, file system and audio work, built as a Linux desktop app.
- **Games** as ISO, XEX, ZAR, Games on Demand (STFS) packages or extracted folders.
- **Quit a game** with **LB + RB + X**. Settings offers other combinations, including
  Back + Start.

Android features such as touch controls, the in-game menu, save states, the
performance HUD and frame generation are not part of this build.

## Tested on

**AYN Odin 3** (Adreno 830) running stock **Armada OS** with Mesa Turnip.

Start with **1x (native)** internal resolution; higher values ask much more of the
GPU.

## Getting started

1. Download `XeniaNexus-arm64.AppImage` from the latest successful
   **Linux ARM64** run under this repository's **Actions** tab (you need to be signed
   in to GitHub).
2. Make it executable: `chmod +x XeniaNexus-arm64.AppImage`.
3. On Armada, add it to Steam as a non-Steam game, with these launch options:

   ```
   /usr/libexec/armada/armada-game-launch %command%
   ```

4. Open it and add your games folder in Settings.

To run one game without the dashboard, pass its path to the AppImage.

The dashboard keeps its library and settings in `~/.local/share/xenia360`. The
emulator's own settings are in `~/.local/share/Xenia/`, in
`xenia-edge.config.toml` and, per game, `config/<TitleID>.config.toml`.

## Building

GitHub Actions builds the AppImage on a native arm64 runner:
[`.github/workflows/linux-arm64.yml`](.github/workflows/linux-arm64.yml) is the
reference for the toolchain and packaging. The dashboard's source is in
[`linux/xenia360`](linux/xenia360), and packaging notes are in
[`linux/nexus`](linux/nexus).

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
- **[Xenia360](https://github.com/xenia-360/Xenia360)**, the dashboard
  (GPL-3.0-or-later).
- Fonts (Open Sans, under Apache-2.0) and other third-party components keep their
  own licenses; see [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## License

The emulator code from Xendroid+ is licensed under the
[GNU Affero General Public License v3.0 or later](LICENSE). The Xenia360 dashboard
is GPL-3.0-or-later. Code from Xenia and third-party components keeps its own license.

## Legal

Xenia Nexus is a non-commercial, open-source project. It is not affiliated with or
endorsed by Microsoft; Xbox and Xbox 360 are trademarks of Microsoft Corporation. No
games, firmware, system files or keys are included. Use only backups of games you own.
