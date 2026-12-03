package local.retroid.shadowhearts;

import android.view.Surface;

public final class NativeBridge {
    static {
        System.loadLibrary("wgpu_native");
        System.loadLibrary("shadowhearts");
    }

    public static native boolean nativeStart(
            String discPath,
            String dataDir,
            int scale,
            float aspect,
            boolean horPlus,
            int videoOpts,
            int sharp2d,
            boolean edgeClamp,
            int fpsMode,
            boolean stableAudio,
            boolean hwGs,
            boolean fastTextures,
            boolean texOverrides,
            Surface surface,
            int width,
            int height);

    public static native void nativeResize(int width, int height);
    public static native void nativeSetPad(int buttons, int lx, int ly, int rx, int ry);
    public static native void nativeSetPaused(boolean paused);
    public static native void nativeSetVideoOptions(int opts);
    public static native void nativeSetAspect(float aspect, boolean horPlus);
    public static native void nativeSetFpsMode(int mode);
    public static native void nativeQuickSave();
    public static native void nativeQuickLoad();
    public static native String nativeGetStats();
    public static native String nativeGetLastError();
    public static native void nativeStop();
}
