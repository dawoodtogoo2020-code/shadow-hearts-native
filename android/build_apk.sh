#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 || $# -gt 2 ]]; then
    echo "Usage: android/build_apk.sh <owner-disc.chd | owner-disc.iso | SLUS_203.47> [output.apk]" >&2
    exit 2
fi

root="$(cd "$(dirname "$0")/.." && pwd)"
app="$root/android/app"
build="$root/build/android-owner"
source="$1"
output="${2:-$build/Shadow-Hearts-Owner-Build.apk}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$sdk" ]]; then
    if [[ "$(uname -s)" == Darwin ]]; then sdk="$HOME/Library/Android/sdk"; else sdk="$HOME/Android/Sdk"; fi
fi
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/28.2.13676358}"
bt="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-36/android.jar"
if [[ -n "${JAVA_HOME:-}" ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
for tool in cmake ninja python3 javac keytool zip; do
    command -v "$tool" >/dev/null || { echo "Missing build tool: $tool" >&2; exit 1; }
done
for required in "$ndk/build/cmake/android.toolchain.cmake" "$platform" "$bt/aapt2" "$bt/d8" "$bt/zipalign" "$bt/apksigner"; do
    [[ -f "$required" ]] || { echo "Missing Android SDK component: $required" >&2; exit 1; }
done
case "$(uname -s)" in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
    *) echo "Use macOS or x86-64 Linux to build." >&2; exit 1 ;;
esac
llvm="$ndk/toolchains/llvm/prebuilt/$host"
mkdir -p "$build"
stage="$(mktemp -d "${TMPDIR:-/tmp}/shadow-owner.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT

python3 "$root/android/prepare_elf.py" "$source" "$stage/SLUS_203.47"
wgpu="${SHADOW_WGPU_DIR:-$build/wgpu}"
if [[ ! -f "$wgpu/lib/libwgpu_native.so" && -z "${SHADOW_WGPU_DIR:-}" ]]; then
    archive="$stage/wgpu.zip"
    curl -fL --retry 2 -o "$archive" 'https://github.com/gfx-rs/wgpu-native/releases/download/v29.0.1.1/wgpu-android-aarch64-release.zip'
    python3 - "$archive" "$wgpu" <<'PY'
from pathlib import Path
import hashlib
import sys
import zipfile

archive, target = map(Path, sys.argv[1:])
expected = "721741f1b05a20c1738166bedf7a5efb2ba4b382da689526d3fc33de22bdd573"
if hashlib.sha256(archive.read_bytes()).hexdigest() != expected:
    sys.exit("wgpu-native archive checksum mismatch.")
with zipfile.ZipFile(archive) as z:
    for name in ("lib/libwgpu_native.so", "include/webgpu/wgpu.h", "include/webgpu/webgpu.h"):
        z.extract(name, target)
PY
fi
[[ -f "$wgpu/lib/libwgpu_native.so" ]] || { echo "Android arm64 wgpu-native is missing from $wgpu" >&2; exit 1; }

# Use a native compiler for the translation tools. Android's compiler builds the final library.
cmake -S "$root" -B "$build/tools" -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build "$build/tools" --target eerecomp vurecomp
generated="$build/generated"
mkdir -p "$generated"
"$build/tools/eerecomp" "$stage/SLUS_203.47" --out "$generated"
python3 "$root/android/patch_camera.py" "$generated"
shopt -s nullglob
old_vu=("$generated"/vu1_*.cpp)
if (( ${#old_vu[@]} )); then rm -- "${old_vu[@]}"; fi
if [[ -n "${SHADOW_VU1_DIR:-}" || -n "${SHADOW_VU0_DIR:-}" ]]; then
    args=("${SHADOW_VU1_DIR:--}" "$generated")
    if [[ -n "${SHADOW_VU0_DIR:-}" ]]; then args+=(--vu0-dir "$SHADOW_VU0_DIR"); fi
    "$build/tools/vurecomp" "${args[@]}"
fi

cmake -S "$root" -B "$build/arm64" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
    -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_shared -DPS2_GENERATED="$generated" -DPS2_WGPU_DIR="$wgpu"
cmake --build "$build/arm64" --target shadowhearts --parallel "${SHADOW_JOBS:-6}"

mkdir -p "$stage/"{gen,classes,dex,apk/lib/arm64-v8a}
cp "$build/arm64/libshadowhearts.so" "$wgpu/lib/libwgpu_native.so" \
    "$llvm/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$stage/apk/lib/arm64-v8a/"
"$llvm/bin/llvm-strip" --strip-unneeded "$stage/apk/lib/arm64-v8a/libshadowhearts.so"
"$bt/aapt2" compile --dir "$app/res" -o "$stage/resources.zip"
"$bt/aapt2" link -o "$stage/unaligned.apk" -I "$platform" --manifest "$app/AndroidManifest.xml" \
    --java "$stage/gen" --min-sdk-version 29 --target-sdk-version 35 "$stage/resources.zip"

sources=()
while IFS= read -r -d '' file; do sources+=("$file"); done < <(find "$app/src" "$stage/gen" -name '*.java' -print0)
javac -source 11 -target 11 -encoding UTF-8 -classpath "$platform" -d "$stage/classes" "${sources[@]}"
(cd "$stage/classes" && zip -q -r "$stage/classes.jar" .)
"$bt/d8" --min-api 29 --lib "$platform" --output "$stage/dex" "$stage/classes.jar"
(cd "$stage/dex" && zip -q "$stage/unaligned.apk" classes.dex)
(cd "$stage/apk" && zip -q -0 -r "$stage/unaligned.apk" lib)
"$bt/zipalign" -f -P 16 4 "$stage/unaligned.apk" "$stage/aligned.apk"

keystore="$HOME/.android/debug.keystore"
if [[ ! -f "$keystore" ]]; then
    mkdir -p "$HOME/.android"
    keytool -genkeypair -noprompt -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Android Debug,O=Android,C=US' -alias androiddebugkey -keystore "$keystore" \
        -storepass android -keypass android
fi
"$bt/apksigner" sign --ks "$keystore" --ks-key-alias androiddebugkey --ks-pass pass:android \
    --key-pass pass:android --v4-signing-enabled false --out "$stage/signed.apk" "$stage/aligned.apk"
"$bt/apksigner" verify "$stage/signed.apk"
mkdir -p "$(dirname "$output")"
mv -f "$stage/signed.apk" "$output"
printf 'Owner APK built at %s\n' "$output"
