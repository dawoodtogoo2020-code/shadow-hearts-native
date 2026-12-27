package local.retroid.shadowhearts;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;

public final class Prefs {
    public static final String PREF_FILE = "shadow_hearts.properties";

    // Aspect modes
    public static final int ASPECT_4_3 = 0;        // Native 4:3 (zero stretch, ideal for 2D+3D)
    public static final int ASPECT_31_27 = 1;      // Retroid Pocket Classic 31:27 (1240x1080)
    public static final int ASPECT_16_9 = 2;       // 16:9 Widescreen Hor+ (AYN Thor / Odin)
    public static final int ASPECT_21_9 = 3;       // 21:9 Ultrawide Hor+
    public static final int ASPECT_SCREEN = 4;     // Match device display native aspect
    public static final int ASPECT_31_27_CROP = 5;
    public static final int ASPECT_MODE_COUNT = 6;

    // Filter modes (maps to ps2::set_video_options bits)
    public static final int FILTER_FAST_MOBILE = 0; // 8: nearest display sampling with field blending
    public static final int FILTER_CAS_SHARP = 1;   // 4: Catmull-Rom + CAS Sharpness (Thor / Odin)
    public static final int FILTER_EDGE_AA = 2;     // 1: Edge-directed Anti-Aliasing
    public static final int FILTER_CRISP = 3;       // 0: Crisp Pixel Border Blend
    public static final int FILTER_SOFT = 4;        // 2: Soft TV Blend

    // FPS modes
    public static final int FPS_60_ACCURATE = 0;   // 60 Hz (Judgment Ring accurate)
    public static final int FPS_UNLOCKED = 1;      // Unlocked FPS (Max speed, PS2_NO_LIMIT=1)
    public static final int FPS_30_PACE = 2;       // 30 Hz Battery Saver

    public String discPath;
    public int aspectMode;
    public boolean horPlus;
    public int resScale;        // 1..4
    public int filterMode;      // 0..4
    public boolean blendFields;
    public int sharp2d;         // 0..2
    public boolean edgeClamp;
    public int fpsMode;         // 0..2
    public boolean stableAudio;
    public boolean hwGs;
    public boolean fastTextures;
    public boolean texOverrides;
    public boolean classicGraphicsGuard;
    public boolean dpadAsLeftStick;
    public int touchControls;
    public boolean showFps;
    public boolean autoLaunch;

    public static boolean isRetroidClassic() {
        String m = (Build.MODEL == null ? "" : Build.MODEL).toLowerCase();
        return m.contains("classic");
    }

    public static boolean isHighEndHandheld() {
        String m = (Build.MODEL == null ? "" : Build.MODEL).toLowerCase();
        return m.contains("odin") || m.contains("thor") || m.contains("pocket 5") || m.contains("pocket 4");
    }

    public static String findDefaultDisc() {
        String[] candidates = new String[] {
            "/sdcard/ROMs/ps2/Shadow Hearts (USA).chd",
            "/sdcard/ROMs/ps2/Shadow Hearts (USA).iso",
            "/storage/emulated/0/ROMs/ps2/Shadow Hearts (USA).chd",
            "/storage/emulated/0/ROMs/ps2/Shadow Hearts (USA).iso"
        };
        for (String p : candidates) {
            if (new File(p).isFile()) return p;
        }
        // Scan /storage/*/ROMs/ps2 for any Shadow Hearts .chd or .iso
        File storage = new File("/storage");
        File[] vols = storage.listFiles();
        if (vols != null) {
            for (File vol : vols) {
                File ps2Dir = new File(vol, "ROMs/ps2");
                File[] files = ps2Dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        String n = f.getName().toLowerCase();
                        if (n.contains("shadow hearts") && (n.endsWith(".chd") || n.endsWith(".iso"))) {
                            return f.getAbsolutePath();
                        }
                    }
                }
            }
        }
        return candidates[0];
    }

    private static int getInt(Properties sp, String k, int def) {
        try { return Integer.parseInt(sp.getProperty(k, String.valueOf(def))); } catch (Exception e) { return def; }
    }

    private static int getChoice(Properties sp, String key, int fallback, int start, int end) {
        int stored = getInt(sp, key, fallback);
        return stored >= start && stored <= end ? stored : fallback;
    }

    private static boolean getBool(Properties sp, String k, boolean def) {
        String v = sp.getProperty(k);
        return v == null ? def : Boolean.parseBoolean(v);
    }

    public static Prefs load(Context ctx) {
        Properties sp = new Properties();
        File pf = new File(ctx.getFilesDir(), PREF_FILE);
        if (pf.isFile()) {
            try (FileInputStream in = new FileInputStream(pf)) { sp.load(in); } catch (Exception ignored) {}
        }
        Prefs p = new Prefs();
        boolean highEnd = isHighEndHandheld();
        boolean classic = isRetroidClassic();

        p.discPath = sp.getProperty("discPath", "");
        if (p.discPath == null || p.discPath.isEmpty() || !new File(p.discPath).isFile()) {
            p.discPath = findDefaultDisc();
        }
        int defaultAspect = classic ? ASPECT_31_27 : highEnd ? ASPECT_16_9 : ASPECT_4_3;
        p.aspectMode = getChoice(sp, "aspectMode", defaultAspect, 0, ASPECT_MODE_COUNT - 1);
        p.horPlus = getBool(sp, "horPlus", highEnd);
        p.resScale = getChoice(sp, "resScale", highEnd ? 3 : 1, 1, 4);
        p.filterMode = getChoice(sp, "filterMode", highEnd ? FILTER_CAS_SHARP : FILTER_FAST_MOBILE, 0, FILTER_SOFT);
        p.blendFields = getBool(sp, "blendFields", true);
        p.sharp2d = getChoice(sp, "sharp2d", 2, 0, 2);
        p.edgeClamp = getBool(sp, "edgeClamp", true);
        p.fpsMode = getChoice(sp, "fpsMode", FPS_60_ACCURATE, 0, FPS_30_PACE);
        p.stableAudio = getBool(sp, "stableAudio", classic);
        p.hwGs = getBool(sp, "hwGs", !highEnd);
        p.fastTextures = getBool(sp, "fastTextures", classic);
        p.texOverrides = getBool(sp, "texOverrides", false);
        p.classicGraphicsGuard = getBool(sp, "classicGraphicsGuard", true);
        p.touchControls = getChoice(sp, "touchControls", TouchLayout.AUTO, TouchLayout.AUTO, TouchLayout.OFF);
        p.dpadAsLeftStick = getBool(sp, "dpadAsLeftStick", classic || !highEnd);
        p.showFps = getBool(sp, "showFps", false);
        p.autoLaunch = getBool(sp, "autoLaunch", false);
        return p;
    }

    public void save(Context ctx) {
        Properties sp = new Properties();
        sp.setProperty("discPath", discPath == null ? "" : discPath);
        sp.setProperty("aspectMode", String.valueOf(aspectMode));
        sp.setProperty("horPlus", String.valueOf(horPlus));
        sp.setProperty("resScale", String.valueOf(resScale));
        sp.setProperty("filterMode", String.valueOf(filterMode));
        sp.setProperty("blendFields", String.valueOf(blendFields));
        sp.setProperty("sharp2d", String.valueOf(sharp2d));
        sp.setProperty("edgeClamp", String.valueOf(edgeClamp));
        sp.setProperty("fpsMode", String.valueOf(fpsMode));
        sp.setProperty("stableAudio", String.valueOf(stableAudio));
        sp.setProperty("hwGs", String.valueOf(hwGs));
        sp.setProperty("fastTextures", String.valueOf(fastTextures));
        sp.setProperty("texOverrides", String.valueOf(texOverrides));
        sp.setProperty("classicGraphicsGuard", String.valueOf(classicGraphicsGuard));
        sp.setProperty("touchControls", String.valueOf(touchControls));
        sp.setProperty("dpadAsLeftStick", String.valueOf(dpadAsLeftStick));
        sp.setProperty("showFps", String.valueOf(showFps));
        sp.setProperty("autoLaunch", String.valueOf(autoLaunch));
        File pf = new File(ctx.getFilesDir(), PREF_FILE);
        try (FileOutputStream out = new FileOutputStream(pf)) {
            sp.store(out, "Shadow Hearts Native");
        } catch (Exception ignored) {}
    }

    public void applyClassicPreset() {
        aspectMode = ASPECT_31_27;
        horPlus = false;
        resScale = 1;
        filterMode = FILTER_FAST_MOBILE;
        blendFields = true;
        sharp2d = 2;
        edgeClamp = true;
        fpsMode = FPS_60_ACCURATE;
        stableAudio = true;
        hwGs = true;
        fastTextures = true;
        texOverrides = false;
        classicGraphicsGuard = true;
        dpadAsLeftStick = true;
    }

    public void applyOdinThorPreset() {
        aspectMode = ASPECT_16_9;
        horPlus = true;
        resScale = 3;
        filterMode = FILTER_CAS_SHARP;
        blendFields = true;
        sharp2d = 2;
        edgeClamp = true;
        fpsMode = FPS_UNLOCKED;
        stableAudio = false;
        hwGs = false;
        fastTextures = false;
        texOverrides = true;
        dpadAsLeftStick = false;
    }

    public float resolveAspect(int screenW, int screenH) {
        switch (aspectMode) {
            case ASPECT_4_3: return 4.0f / 3.0f;
            case ASPECT_31_27:
            case ASPECT_31_27_CROP: return 31.0f / 27.0f;
            case ASPECT_16_9: return 16.0f / 9.0f;
            case ASPECT_21_9: return 21.0f / 9.0f;
            case ASPECT_SCREEN:
                return (screenW > 0 && screenH > 0) ? ((float) screenW / (float) screenH) : (4.0f / 3.0f);
            default: return 4.0f / 3.0f;
        }
    }

    public int resolveVideoOpts() {
        final int displayFlags = (aspectMode == ASPECT_31_27_CROP ? 16 : 0) | (blendFields ? 0 : 32);
        if (useClassicGraphicsGuard()) return displayFlags | 8;
        switch (filterMode) {
            case FILTER_FAST_MOBILE: return displayFlags | 8;
            case FILTER_CAS_SHARP: return displayFlags | 4;
            case FILTER_EDGE_AA: return displayFlags | 1;
            case FILTER_CRISP: return displayFlags;
            case FILTER_SOFT: return displayFlags | 2;
            default: return displayFlags | 8;
        }
    }

    public boolean useClassicGraphicsGuard() {
        return isRetroidClassic() && classicGraphicsGuard;
    }

    public boolean useHardwareGs() {
        return useClassicGraphicsGuard() || hwGs;
    }

    public int worldScale() {
        return useHardwareGs() ? 1 : resScale;
    }

    public boolean useHdTexturePacks() {
        return !useHardwareGs() && texOverrides;
    }

    public int timingMode() {
        return useClassicGraphicsGuard() ? FPS_60_ACCURATE : fpsMode;
    }

    public static String aspectLabel(int mode) {
        switch (mode) {
            case ASPECT_4_3: return "Original 4:3 (Fit)";
            case ASPECT_31_27: return "Retroid Classic 31:27 (Full Image)";
            case ASPECT_31_27_CROP: return "Retroid Classic 31:27 (Crop Sides)";
            case ASPECT_16_9: return "16:9 Widescreen";
            case ASPECT_21_9: return "21:9 Ultrawide";
            case ASPECT_SCREEN: return "Native Display Ratio";
            default: return "Native 4:3";
        }
    }

    public static String filterLabel(int mode) {
        switch (mode) {
            case FILTER_FAST_MOBILE: return "Fast Mobile Sharp (Recommended)";
            case FILTER_CAS_SHARP: return "Catmull-Rom + CAS Sharp (Thor/Odin)";
            case FILTER_EDGE_AA: return "Edge-Directed AA";
            case FILTER_CRISP: return "Crisp Pixel";
            case FILTER_SOFT: return "Soft TV Blend";
            default: return "Fast Mobile Sharp";
        }
    }

    public static String fpsLabel(int mode) {
        switch (mode) {
            case FPS_60_ACCURATE: return "60 Hz Accurate (Judgment Ring Safe)";
            case FPS_UNLOCKED: return "Unlocked FPS (Max Performance)";
            case FPS_30_PACE: return "30 Hz Battery Saver";
            default: return "60 Hz Accurate";
        }
    }

    public static String sharp2dLabel(int mode) {
        switch (mode) {
            case 0: return "Smooth Bilinear";
            case 1: return "Balanced";
            default: return "Sharp";
        }
    }
}
