# Shadow Hearts Native for Android

An unofficial Android arm64 owner-build preview for the North American PS2 release of Shadow Hearts (SLUS-20347). The build translates the game executable from your own disc on your computer. The source kit includes build tools, runtime code and original launcher artwork. You need your own game disc image to build and play.

## Standalone Android launcher

The public launcher accepts a module generated on your computer from your own North American disc. It installs separately from the private owner build. See the [setup instructions](android/public-loader/PLAYING.md).

## Build and install the private owner APK

Install Python 3, Ninja, CMake and a recent C++ compiler with C++23 library support. Install a JDK and use Android Studio's SDK Manager to install Android SDK Platform 36, Build-Tools 36.0.0 and NDK 28.2.13676358. The build script supports macOS and x86-64 Linux. Set `JAVA_HOME` if the JDK is separate from your system Java, and `ANDROID_HOME` if the SDK is outside its default location. The first build downloads a pinned, checksum-verified Android release of wgpu-native.

Run this command from the repository root.

```bash
./android/build_apk.sh "/path/to/Shadow Hearts (USA).chd"
```

An ISO dump of the same revision also works. The build validates the original ELF and creates `build/android-owner/Shadow-Hearts-Owner-Build.apk` signed with your local Android debug key.

1. Install that APK on an arm64 Android 10 or newer device with Vulkan support.
2. Copy your own disc image to `/sdcard/ROMs/ps2/Shadow Hearts (USA).chd` or use the corresponding `.iso` filename. Start the launcher and grant its file access so it can read the disc.
3. On the Retroid Pocket Classic, choose **Retroid Pocket Classic** on the **Play** tab for the 31:27 display preset, 1× hardware rendering and the 60 Hz target. Use the **Display**, **Graphics** and **System** tabs to adjust presentation, graphics and audio. The controller and touch both work in the launcher.

## Preview scope

The preset uses 60 Hz for game timing. Heavy transitions and first-use effects can miss a display refresh. The launcher can change the world rendering scale when Compute GS is selected and offers independent UI sampling. Cinematics have their own centered presentation path.

The base owner build translates the PS2 Emotion Engine program at build time and interprets vector-unit programs by default. To use your own captured vector-unit programs, set `SHADOW_VU0_DIR` and/or `SHADOW_VU1_DIR` when building. The optional inputs are local to your build. Performance and compatibility can vary by driver, device and scene.

## Credits

This Android preview wraps the [ps2-native-recomp](https://github.com/exoteric33/ps2-native-recomp) runtime by Samir Nuri / exoteric33 and contributors, based on revision `157e178`. See the [MIT license](LICENSE) and [upstream documentation](README.upstream.md). The renderer uses [wgpu-native](https://github.com/gfx-rs/wgpu-native). This is an independent fan project. The original game and marks belong to their respective rights holders. AI tools assisted with the Android port, documentation and original launcher artwork.
