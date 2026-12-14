# Xenia Nexus packaging

What the [Linux ARM64 workflow](../../.github/workflows/linux-arm64.yml) needs to
package `xenia_edge` as `XeniaNexus-arm64.AppImage`. See the
[main README](../../README.md) for what Xenia Nexus is.

| File | Use |
|---|---|
| `assets/AppRun` | Sets `TU_DEBUG=sysmem` (unless already set) and runs `xenia_edge` with the arguments given |
| `assets/xenia-nexus.desktop` | Desktop entry |
| `assets/icon/` | Icons |

A release is published by pushing a `nexus-v*` tag.
