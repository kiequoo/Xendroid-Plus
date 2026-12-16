# Launching XenDroid from emulation frontends (ES-DE, Daijishō, Beacon, ...)

XenDroid's emulator activity is exported and boots a game directly from a launch
intent, the same way Dolphin/PPSSPP standalone integrations work. No XenDroid UI
is involved; when the game exits, the emulator process ends and control returns
to the frontend.

## Package & Intent surface

- **Package name**:
  - `xendroid.compose.fork` — **Xendroid+ releases** (standard release APK)
  - `xendroid.compose` — upstream / base package (`xendroid.compose.debug` on local debug builds)
- **Activity class**: `xendroid.compose.EmulatorHostActivity`
  - Full component (Xendroid+ release): `xendroid.compose.fork/xendroid.compose.EmulatorHostActivity`
  - Full component (base package): `xendroid.compose/xendroid.compose.EmulatorHostActivity`
- **Action**: `xendroid.intent.action.xendroid` (or `android.intent.action.VIEW`)
- **Game selection**, first match wins:
  1. string extra `game_uri` — absolute path, `file://`, or `content://` (including `.xendroid` shortcut files)
  2. string extra `AutoStartFile` — same formats (the Dolphin convention,
     so Dolphin-style frontend templates can be copied verbatim)
  3. the intent **data URI** (`file://`, `content://`, or a bare path)

`content://` URIs are resolved to a real path where possible
(documents-provider IDs, provider-embedded paths, MediaStore lookup) with an
open-fd passthrough as last resort. **Prefer sending a plain absolute path** —
XenDroid runs in All Files Access real-path mode, so raw paths are the native
format and work for ISO/ZAR/XEX/STFS and `.xendroid` shortcuts alike.

Command-line test (Xendroid+ release package `xendroid.compose.fork`; replace
with `xendroid.compose` if using the base package):

```sh
adb shell am start -n xendroid.compose.fork/xendroid.compose.EmulatorHostActivity \
  -a xendroid.intent.action.xendroid \
  --es game_uri '/storage/emulated/0/ROMs/xbox360/Game.iso'
```

## XBLA & installed content shortcuts (`.xendroid`)

Xbox Live Arcade (XBLA) titles and installed GOD / STFS packages live inside
XenDroid's content tree (`content/0000000000000000/<TitleID>/000D0000/<package>`)
under extensionless hex filenames, which external frontends such as Daijishō,
Beacon, and ES-DE cannot scrape by title name on their own.

To expose any XBLA or library game cleanly to an external frontend:

1. Open the game's page in XenDroid.
2. Tap **⋮ (More)** → **Export frontend shortcut (.xendroid)**.
3. Save `<Game Name>.xendroid` into your frontend's `xbox360` ROM folder.

### `.xendroid` file format

A `.xendroid` file is a small UTF-8 `key=value` text file (up to 8 KB):

- Lines starting with `#` and blank lines are ignored.
- Values may optionally be wrapped in single (`'...'`) or double (`"..."`) quotes.
- `path=` (**required**, non-empty): absolute target path (`file://` and `content://` are also accepted, or a path relative to the `.xendroid` file's folder).
- `title_id=` (optional): 8-digit hex Xbox 360 Title ID for reference/scraping.
- `name=` (optional): human-readable game title.
- Self-referential / nested `.xendroid` targets are rejected (resolution is strictly capped at 1 hop so shortcut loops cannot occur).

Example `Castle Crashers.xendroid`:

```ini
# Xendroid frontend shortcut
name=Castle Crashers
title_id=584108CF
path=/storage/emulated/0/XenDroid/content/0000000000000000/584108CF/000D0000/F9E1D2C3B4A59687
```

## ES-DE

ES-DE has no built-in Xbox 360 system on Android, so add a custom system.
Files live in `ES-DE/custom_systems/` on the device.

`es_find_rules.xml` (lists both `xendroid.compose.fork` and `xendroid.compose`
so ES-DE detects whichever build is installed):

```xml
<?xml version="1.0"?>
<ruleList>
  <emulator name="XENDROID">
    <rule type="androidpackage">
      <entry>xendroid.compose.fork/xendroid.compose.EmulatorHostActivity</entry>
      <entry>xendroid.compose/xendroid.compose.EmulatorHostActivity</entry>
    </rule>
  </emulator>
</ruleList>
```

`es_systems.xml`:

```xml
<?xml version="1.0"?>
<systemList>
  <system>
    <name>xbox360</name>
    <fullname>Microsoft Xbox 360</fullname>
    <path>%ROMPATH%/xbox360</path>
    <extension>.iso .ISO .zar .ZAR .xex .XEX .xendroid .XENDROID</extension>
    <command label="XenDroid (Standalone)">%EMULATOR_XENDROID% %ACTIVITY_CLEAR_TASK% %ACTION%=xendroid.intent.action.xendroid %EXTRA_game_uri%=%ROMRAW%</command>
    <platform>xbox360</platform>
    <theme>xbox360</theme>
  </system>
</systemList>
```

`%ROMRAW%` passes the unescaped absolute path (XenDroid's native format). A
SAF-style variant also works thanks to the content resolver (including for
`.xendroid` files): `%EXTRA_AutoStartFile%=%ROMSAF%`.

## Daijishō / Beacon

Create a custom player with:

- **Package**: `xendroid.compose.fork` (Xendroid+ releases) or `xendroid.compose`
- **Class / Component**: `xendroid.compose.EmulatorHostActivity`
- **Action**: `xendroid.intent.action.xendroid`
- **Accepted extensions**: `iso`, `zar`, `xex`, `xendroid`
- **Extra (string)**: `game_uri` = `{file.path}` (Daijishō) / the raw path variable
  of the frontend

Place exported `<Game Name>.xendroid` files inside your Xbox 360 ROM directory so
Daijishō / Beacon automatically scrapes box art from the `.xendroid` filename stem
and launches the underlying XBLA content package directly.

## Notes for frontend maintainers

- The activity is `singleTask` in its own `:emu` process; the process exits
  when the game closes, so back-to-back launches always cold-boot cleanly.
- One game per process; sending a second launch intent while a game is running
  routes to the existing session (it does not switch games).
- Supported formats: `.iso` (XGD), `.zar`, `.xex`, STFS / GOD containers, and
  `.xendroid` shortcut files.
