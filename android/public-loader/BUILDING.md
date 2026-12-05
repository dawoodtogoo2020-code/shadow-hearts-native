# Building the public launcher

The launcher build takes no game input. Run `python android/build_loader.py --help` in the repository root for its arguments. Set `JAVA_HOME` to a JDK 21 installation and `SHADOW_SIGNING_PASSWORD` to the signing key password. Supply Android Build Tools 36.0.0, Platform 36 android.jar, a PKCS12 or JKS signing key, and the following public ARM64 libraries.

- `libwgpu_native.so` from the wgpu-native v29.0.1.1 Android AArch64 release, under `lib/` in the ZIP.
- `libc++_shared.so` from Android NDK 30.0.16248370, under `toolchains/llvm/prebuilt/<host>/sysroot/usr/lib/aarch64-linux-android/`.

The builder verifies both dependency hashes, signs and verifies the APK, checks 16 KB ZIP alignment, and audits its native library list. Use the release signing identity for updates to the published package. Owner modules are built separately with `android/build_module.sh`.
