# Using the standalone Android launcher

The ARM64 launcher requires two files you provide yourself: a North American Shadow Hearts disc image (SLUS-20347) and a native module generated from that disc. Keep the module private. To install a later build in the same launcher, select **Replace owner module** on the Play tab and verify the new hash. You can generate it once and use it with the matching launcher release.

1. On your build computer, check out the source tag matching the APK. Install CMake, Ninja, Python 3, and clang++ with C++23 support. Install Android NDK 30.0.16248370 and set ANDROID_NDK_HOME to its directory. Put temporary build files on a drive with adequate space. The script targets x86-64 Linux and macOS. The initial build downloads wgpu-native with a pinned checksum.
2. From the repository root, run the command below. It validates the executable revision, reconstructs and verifies the vector programs from your disc, recompiles the game and prints the module path and its SHA-256. Transfer the module to your handheld privately and retain the printed hash.

   ```bash
   bash android/build_module.sh "/path/to/Shadow Hearts (USA).chd"
   ```

3. Install the release APK on your ARM64 Android device. Place your own disc at `/sdcard/ROMs/ps2/Shadow Hearts (USA).chd` or the corresponding `.iso` path. The launcher also scans `ROMs/ps2` on removable storage. Grant file access in the launcher.
4. Select **Play**, choose the module with the Android file picker and enter the SHA-256 from your own build. The module executes as native code on your device. Use the file you generated locally.
5. On the Retroid Pocket Classic, start with the **Classic 60 Hz** profile. The small movie at the lower right of the idle title screen is also present in the original US release.

The public launcher has its own package and saves. Its APK includes the Android frontend, the GPU and C++ runtime libraries, and notices in `assets/THIRD-PARTY-NOTICES.txt`. The separate owner-build APK procedure remains available in the project README.

## Touch controls

During play, the on-screen controls appear automatically when no physical gamepad is connected. To override detection, choose **System → Controls → On-screen controls** in the launcher. You can also press Android Back to open the Quick Menu, tap **On-screen controls** to cycle through **Automatic**, **Always on** and **Off**, then resume.

Slide a thumb around the arrows to move, including diagonally. Hold **Select** while using the arrows to steer the right stick instead. You can press an action button with a second finger. Tap **Menu** at the top to pause and open the Quick Menu. A physical controller continues to work with the overlay visible.
