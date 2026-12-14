# Building Xenia Nexus on Linux arm64

For building locally. GitHub Actions builds the released AppImage, and
[`.github/workflows/linux-arm64.yml`](../.github/workflows/linux-arm64.yml) is the
reference for the toolchain and packaging. See the [main README](../README.md) for
what Xenia Nexus is.

## Quick start (Odin 3 / Armada OS)

The Odin 3 uses an immutable Fedora bootc root (no host compiler). Build inside a
distrobox container so the base image stays untouched:

```bash
# 1. Create a build container (once)
distrobox create --name xenia-build --image ubuntu:22.04
distrobox enter xenia-build

# 2. Inside the container — install toolchain + deps (once)
UBUNTU_BASE=$(lsb_release -cs)
wget -qO- https://apt.llvm.org/llvm-snapshot.gpg.key \
  | sudo tee /etc/apt/trusted.gpg.d/apt.llvm.org.asc
sudo add-apt-repository --no-update \
  "deb http://apt.llvm.org/${UBUNTU_BASE}/ llvm-toolchain-${UBUNTU_BASE}-21 main"
sudo add-apt-repository -y --no-update ppa:ubuntu-toolchain-r/test
sudo apt-get -y update
sudo apt-get -y install --no-install-recommends \
  clang-21 lld-21 libclang-rt-21-dev llvm-21
sudo apt-get -y install \
  g++-14 cmake ninja-build pkg-config \
  libgtk-3-dev libx11-dev libx11-xcb-dev libxext-dev libxrandr-dev \
  libxinerama-dev libxcursor-dev libxi-dev libxss-dev libxkbcommon-dev \
  libxfixes-dev libxtst-dev libfontconfig1-dev \
  libasound2-dev libpulse-dev libudev-dev libdbus-1-dev libcurl4-openssl-dev \
  python3 python3-pip git wget

# 3. Clone and build (the distrobox shares your home directory)
cd ~/dev/Xendroid-Plus
./linux/build.sh
```

The emulator lands at
`emulator-core/src/main/cpp/xenia/build/bin/Linux/Release/xenia_edge`.

Run a title:

```bash
# TU_DEBUG=sysmem is needed on Adreno 830; the AppImage sets it for you.
TU_DEBUG=sysmem ./emulator-core/src/main/cpp/xenia/build/bin/Linux/Release/xenia_edge \
    /path/to/game.iso
```

`build.sh` builds the emulator only. To build the launcher:

```bash
cmake -S linux/nexus -B linux/nexus/build -G "Ninja Multi-Config" \
    -DCMAKE_C_COMPILER=clang-21
cmake --build linux/nexus/build --config Release
```

## Compiler

`CC` and `CXX` override the default `clang-21` and `clang++-21`.

## What is not built

The Android app and its native layer (JNI, AAudio, ADPF) are not part of this build.
The emulator is the desktop target inside the embedded xenia tree, and uses SDL3 for
audio and gamepads.

## Pulling upstream changes

```bash
git fetch upstream
git merge upstream/main
```

The port changes some of upstream's source files, so expect the occasional conflict
there. New shader variants upstream also need a matching `.xesl` file in
`emulator-core/src/main/cpp/xenia/src/xenia/gpu/shaders`, or the build fails with a
missing header.
