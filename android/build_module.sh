#!/usr/bin/env bash
set -euo pipefail
if [[ $# -ne 1 ]]; then echo 'Usage: android/build_module.sh <your US game CHD or ISO>' >&2; exit 2; fi
root="$(cd "$(dirname "$0")/.." && pwd)"
build="${SHADOW_BUILD_DIR:-$root/build/owner-module}"
if [[ "$(uname -s)" == Darwin ]]; then default_sdk="$HOME/Library/Android/sdk"; else default_sdk="$HOME/Android/Sdk"; fi
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$default_sdk}}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/30.0.16248370}"
wgpu="${SHADOW_WGPU_DIR:-$build/wgpu}"
for cmd in python3 cmake ninja clang++ curl; do command -v "$cmd" >/dev/null || { echo "Missing $cmd" >&2; exit 1; }; done
[[ -f "$ndk/build/cmake/android.toolchain.cmake" ]] || { echo 'Android NDK missing' >&2; exit 1; }
grep -Eq '^Pkg.Revision[[:space:]]*=[[:space:]]*30\.0\.16248370[[:space:]]*$' "$ndk/source.properties" || { echo 'Expected Android NDK 30.0.16248370 to match the loader C++ runtime' >&2; exit 1; }
mkdir -p "$build" "$wgpu"
generated="$(mktemp -d "$build/generated.XXXXXXXX")"
python3 "$root/android/prepare_elf.py" "$1" "$build/SLUS_203.47"
if [[ ! -f "$wgpu/lib/libwgpu_native.so" ]]; then
  archive="$build/wgpu.zip"
  curl -fL --retry 2 -o "$archive" https://github.com/gfx-rs/wgpu-native/releases/download/v29.0.1.1/wgpu-android-aarch64-release.zip
  python3 - "$archive" "$wgpu" <<'PY'
import hashlib, pathlib, sys, zipfile
archive, target = map(pathlib.Path, sys.argv[1:])
if hashlib.sha256(archive.read_bytes()).hexdigest() != '721741f1b05a20c1738166bedf7a5efb2ba4b382da689526d3fc33de22bdd573':
    sys.exit('wgpu checksum mismatch')
with zipfile.ZipFile(archive) as z:
    for name in ('lib/libwgpu_native.so', 'include/webgpu/wgpu.h', 'include/webgpu/webgpu.h'):
        z.extract(name, target)
PY
  rm "$archive"
fi
python3 - "$wgpu" <<'PY'
import hashlib, pathlib, sys
root = pathlib.Path(sys.argv[1])
expected = {'lib/libwgpu_native.so': '8fa49645ac72c470c4bc386b3f28ad48df3d2d56cd67c01e259361c30d91614b', 'include/webgpu/wgpu.h': '7bd23656d394f620a804b1f174444ea17082b6d330a2fca0c0e6b1121ec4b284', 'include/webgpu/webgpu.h': 'a483031c3fed05ea5dd1c74082a71676c46c5b2b820ccca10da515c033efc997'}
for name, digest in expected.items():
    if hashlib.sha256((root / name).read_bytes()).hexdigest() != digest:
        sys.exit('Unrecognized wgpu dependency: ' + name)
PY
cmake -S "$root" -B "$build/tools" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_CXX_COMPILER=clang++
cmake --build "$build/tools" --target eerecomp vurecomp
"$build/tools/eerecomp" "$build/SLUS_203.47" --out "$generated"
python3 "$root/android/patch_camera.py" "$generated"
# Reconstruct verified VU banks from the owner's ELF; the recipe contains offsets and hashes.
python3 "$root/android/generate_vu.py" "$build/SLUS_203.47" "$generated/owner-vu"
vu1="${SHADOW_VU1_DIR:-$generated/owner-vu/vu1}"
vu0="${SHADOW_VU0_DIR:-$generated/owner-vu/vu0}"
"$build/tools/vurecomp" "$vu1" "$generated" --vu0-dir "$vu0"
cmake -S "$root" -B "$build/arm64" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_shared -DPS2_GENERATED="$generated" -DPS2_WGPU_DIR="$wgpu"
cmake --build "$build/arm64" --target shadowhearts --parallel "${SHADOW_JOBS:-4}"
case "$(uname -s)" in Linux) host=linux-x86_64;; Darwin) host=darwin-x86_64;; *) echo 'Unsupported build host' >&2; exit 1;; esac
cp "$build/arm64/libshadowhearts.so" "$build/owner-module.so"
"$ndk/toolchains/llvm/prebuilt/$host/bin/llvm-strip" --strip-unneeded "$build/owner-module.so"
python3 -c 'import hashlib,sys; print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest(),sys.argv[1])' "$build/owner-module.so"
echo "Private module: $build/owner-module.so"
echo 'This file and generated sources contain code from your game. Do not share them.'
