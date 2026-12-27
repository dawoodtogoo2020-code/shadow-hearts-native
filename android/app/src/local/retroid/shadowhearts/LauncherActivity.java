package local.retroid.shadowhearts;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public class LauncherActivity extends Activity {
    private static final int BACKGROUND = 0xFF120E16;
    private static final int PANEL = 0xFF211923;
    private static final int PANEL_FOCUS = 0xFF38252E;
    private static final int BORDER = 0xFF423039;
    private static final int INK = 0xFFF5E9DC;
    private static final int MUTED = 0xFFC7AFB9;
    private static final int BRASS = 0xFFE7BD7A;
    private static final int WINE = 0xFF762C43;
    private static final int WINE_FOCUS = 0xFF98415B;
    private static final int READY = 0xFFA9C6AB;
    private static final int MISSING = 0xFFFFB596;
    private static final Typeface TITLE = Typeface.create("serif", Typeface.NORMAL);
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final String[] TABS = {"Play", "Display", "Graphics", "System"};
    private static final int TAB_PLAY = 0;
    private static final int TAB_DISPLAY = 1;
    private static final int TAB_GRAPHICS = 2;

    private static final String[] ASPECTS = {
            "Original 4:3", "31:27 Full Image", "16:9 Widescreen", "21:9 Ultrawide",
            "Match Display", "31:27 Crop Sides"
    };
    private static final String[] ASPECT_DETAILS = {
            "Show the full original picture in proportion, with borders on the Classic.",
            "Fill the Classic panel and keep all dialogue visible. The picture is slightly narrower.",
            "Set a 16:9 viewport. The optional Hor+ camera widens supported 3D scenes.",
            "Set a 21:9 viewport. The optional Hor+ camera widens supported 3D scenes.",
            "Use the whole display at its native shape.",
            "Fill the Classic panel and keep original proportions. The sides of the picture are cropped."
    };
    private static final String[] OUTPUT_FILTERS = {"Fast Mobile", "Cubic + CAS", "Edge-Directed AA", "Crisp Pixels", "Soft TV"};
    private static final String[] OUTPUT_DETAILS = {
            "Lightweight scaling with field blending. Best starting point for the Classic.",
            "Sharper cubic scaling with contrast-adaptive sharpening. Costs more GPU time.",
            "Smooth angled edges when enlarging the picture.",
            "Keep pixel edges defined with a narrow blend at their borders.",
            "Blend the whole picture for a softer TV look."
    };
    private static final String[] FRAME_RATES = {"60 Hz Accurate", "Unlocked", "30 Hz Battery"};
    private static final String[] FRAME_DETAILS = {
            "Targets 60 vblanks per second for original Judgment Ring timing.",
            "Runs as fast as the device can go. Useful for checking performance headroom.",
            "Limits emulation to 30 vblanks per second to save power. The game runs more slowly."
    };

    private Prefs prefs;
    private int tab = TAB_PLAY;
    private FrameLayout hero;
    private LinearLayout heroContent;
    private TextView playButton;
    private final TextView[] tabButtons = new TextView[TABS.length];
    private ScrollView scroll;
    private LinearLayout content;
    private View firstRow;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Prefs.load(this);
        boolean direct = getIntent() != null && getIntent().getBooleanExtra("direct", false);
        if (state == null && (direct || prefs.autoLaunch) && discReady()) {
            launchGame();
            if (direct && (!getResources().getBoolean(R.bool.import_owner_module) || new File(getFilesDir(), "owner-module.so").isFile())) {
                finish();
                return;
            }
        }
        if (state != null) tab = state.getInt("tab", TAB_PLAY);
        buildUi();
        selectTab(tab);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (content == null) return;
        applyImmersive();
        prefs = Prefs.load(this);
        renderPage(currentRowKey(), scroll.getScrollY());
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("tab", tab);
        super.onSaveInstanceState(state);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) applyImmersive();
    }

    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, float size, int color, Typeface face) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(face);
        view.setIncludeFontPadding(false);
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout.LayoutParams fillRow() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private GradientDrawable panel(int color, int line, float radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        if (line != Color.TRANSPARENT) background.setStroke(dp(1), line);
        return background;
    }

    private StateListDrawable buttonBackground(int normal, int line, int focused) {
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_pressed}, panel(focused, BRASS, 8));
        background.addState(new int[]{android.R.attr.state_focused}, panel(focused, BRASS, 8));
        background.addState(new int[]{}, panel(normal, line, 8));
        return background;
    }

    private void buildUi() {
        LinearLayout root = column();
        root.setBackgroundColor(BACKGROUND);

        hero = new FrameLayout(this);
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setImageResource(R.drawable.launcher_train);
        art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        hero.addView(art, new FrameLayout.LayoutParams(-1, -1));
        View contrast = new View(this);
        contrast.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xF0120E16, 0x98120E16, 0x00120E16}));
        hero.addView(contrast, new FrameLayout.LayoutParams(-1, -1));
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x10120E16, 0x00120E16, BACKGROUND}));
        hero.addView(fade, new FrameLayout.LayoutParams(-1, -1));
        heroContent = column();
        heroContent.setGravity(Gravity.BOTTOM | Gravity.START);
        heroContent.setPadding(dp(26), dp(18), dp(26), dp(14));
        hero.addView(heroContent, new FrameLayout.LayoutParams(-1, -1));
        root.addView(hero, new LinearLayout.LayoutParams(-1, dp(234)));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(dp(22), 0, dp(22), dp(9));
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            TextView tabButton = text(TABS[i], 13, MUTED, MEDIUM);
            tabButton.setGravity(Gravity.CENTER);
            tabButton.setFocusable(true);
            tabButton.setOnClickListener(v -> selectTab(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(39), 1);
            if (i > 0) params.leftMargin = dp(7);
            tabs.addView(tabButton, params);
            tabButtons[i] = tabButton;
        }
        root.addView(tabs, fillRow());

        scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setPadding(dp(22), 0, dp(22), dp(6));
        content = column();
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(24), dp(6), dp(24), dp(7));
        footer.setBackgroundColor(0xFF1B141D);
        footer.addView(text("L1 / R1   Switch tabs", 11, MUTED, MEDIUM),
                new LinearLayout.LayoutParams(0, -2, 1));
        footer.addView(text("START   Play", 11, BRASS, MEDIUM));
        root.addView(footer, fillRow());

        setContentView(root);
        applyImmersive();
    }

    private void selectTab(int index) {
        tab = (index + TABS.length) % TABS.length;
        for (int i = 0; i < TABS.length; i++) {
            boolean selected = i == tab;
            tabButtons[i].setSelected(selected);
            tabButtons[i].setTextColor(selected ? INK : MUTED);
            tabButtons[i].setBackground(buttonBackground(selected ? WINE : PANEL, selected ? WINE_FOCUS : BORDER, PANEL_FOCUS));
        }
        renderHero();
        renderPage(null, 0);
    }

    private void renderHero() {
        heroContent.removeAllViews();
        boolean home = tab == TAB_PLAY;
        int heightDp = (int) (getResources().getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density);
        hero.getLayoutParams().height = dp(home ? Math.min(226, Math.max(168, heightDp * 0.45f)) : 109);
        hero.requestLayout();

        TextView caption = text("NATIVE PORT", 10, BRASS, MEDIUM);
        caption.setLetterSpacing(0.19f);
        heroContent.addView(caption);

        TextView title = text(home ? "Shadow\nHearts" : "Shadow Hearts", home ? 51 : 34, INK, TITLE);
        title.setAccessibilityHeading(true);
        title.setLetterSpacing(0.01f);
        title.setLineSpacing(dp(-5), 1f);
        LinearLayout.LayoutParams titleParams = fillRow();
        titleParams.topMargin = dp(5);
        heroContent.addView(title, titleParams);

        playButton = null;
        if (home) {
            playButton = text("▶   Play game", 15, INK, MEDIUM);
            playButton.setTag("play");
            playButton.setGravity(Gravity.CENTER);
            playButton.setFocusable(true);
            playButton.setBackground(buttonBackground(WINE, WINE_FOCUS, WINE_FOCUS));
            playButton.setOnClickListener(v -> launchGame());
            LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(dp(151), dp(41));
            buttonParams.topMargin = dp(13);
            heroContent.addView(playButton, buttonParams);
        }
    }

    private void renderPage(String focusKey, int scrollY) {
        content.removeAllViews();
        firstRow = null;
        switch (tab) {
            case TAB_PLAY: renderPlay(); break;
            case TAB_DISPLAY: renderDisplay(); break;
            case TAB_GRAPHICS: renderGraphics(); break;
            default: renderSystem(); break;
        }
        View target = focusKey == null ? null : "play".equals(focusKey) ? playButton : content.findViewWithTag(focusKey);
        if (target == null) target = playButton != null ? playButton : firstRow;
        if (target != null) target.requestFocus();
        scroll.post(() -> scroll.scrollTo(0, scrollY));
    }

    private String currentRowKey() {
        View focused = getCurrentFocus();
        return focused != null && focused.getTag() instanceof String ? (String) focused.getTag() : null;
    }

    private void saveAndRefresh(String focusKey) {
        prefs.save(this);
        renderPage(focusKey, scroll.getScrollY());
    }

    private void renderPlay() {
        File disc = new File(prefs.discPath);
        boolean ready = discReady();
        TextView status = text(ready ? "●  " + disc.getName()
                : (hasStorageAccess() ? "●  Game disc unavailable" : "●  Storage access needed"),
                12, ready ? READY : MISSING, MEDIUM);
        status.setPadding(dp(4), dp(3), dp(4), dp(9));
        content.addView(status, fillRow());

        if (!hasStorageAccess()) {
            addRow("grant", "Grant storage access", "Give the port access to the game disc.", null, v -> requestStoragePerm());
        } else if (!ready) {
            addRow("rescan", "Find game disc", "Scan for Shadow Hearts on internal storage and the SD card.", null, v -> rescanDisc());
        }

        LinearLayout setup = new LinearLayout(this);
        setup.setBackground(panel(PANEL, BORDER, 9));
        setup.setPadding(0, dp(11), 0, dp(11));
        addSummary(setup, "Display", displayRatio(), false);
        addSummary(setup, "World", prefs.worldScale() + "× resolution", true);
        addSummary(setup, "Timing", FRAME_RATES[prefs.timingMode()], true);
        content.addView(setup, fillRow());

        if (getResources().getBoolean(R.bool.import_owner_module) && new File(getFilesDir(), "owner-module.so").isFile()) {
            addRow("owner-module", "Replace owner module", "Choose the new module generated from your disc. Your saves stay in place.", "Select", v -> pickOwnerModule());
        }
        section("Presets");
        addRow("classic", "Retroid Pocket Classic", "31:27 full image, 1× hardware rendering, 60 Hz target.",
                "Apply", v -> {
                    prefs.applyClassicPreset();
                    saveAndRefresh("classic");
                    Toast.makeText(this, "Classic preset applied", Toast.LENGTH_SHORT).show();
                });
        if (!Prefs.isRetroidClassic()) {
            addRow("high", "AYN Thor / Odin", "16:9 Hor+, 3× compute rendering, unlocked timing.", "Apply", v -> {
                prefs.applyOdinThorPreset();
                saveAndRefresh("high");
                Toast.makeText(this, "Thor / Odin preset applied", Toast.LENGTH_SHORT).show();
            });
        }
    }

    private String displayRatio() {
        switch (prefs.aspectMode) {
            case Prefs.ASPECT_31_27:
            case Prefs.ASPECT_31_27_CROP: return "31:27";
            case Prefs.ASPECT_16_9: return "16:9";
            case Prefs.ASPECT_21_9: return "21:9";
            case Prefs.ASPECT_SCREEN: return "Full panel";
            default: return "4:3";
        }
    }

    private void addSummary(LinearLayout setup, String label, String value, boolean rule) {
        if (rule) {
            View divider = new View(this);
            divider.setBackgroundColor(BORDER);
            setup.addView(divider, new LinearLayout.LayoutParams(dp(1), -1));
        }
        LinearLayout item = column();
        item.setPadding(dp(12), 0, dp(10), 0);
        item.addView(text(label, 11, MUTED, Typeface.DEFAULT));
        TextView shown = text(value, 15, INK, MEDIUM);
        shown.setPadding(0, dp(3), 0, 0);
        item.addView(shown);
        setup.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void renderDisplay() {
        section("Picture");
        choice("aspect", "Aspect ratio", ASPECT_DETAILS[prefs.aspectMode],
                prefs.aspectMode, ASPECTS, ASPECT_DETAILS, value -> {
                    prefs.aspectMode = value;
                    prefs.horPlus = value == Prefs.ASPECT_16_9 || value == Prefs.ASPECT_21_9;
                });
        if (prefs.aspectMode == Prefs.ASPECT_16_9 || prefs.aspectMode == Prefs.ASPECT_21_9) {
            toggle("camera", "Hor+ camera", "Widen the camera in supported 3D scenes.", prefs.horPlus, v -> prefs.horPlus = v);
        }
        section("Presentation");
        if (prefs.useClassicGraphicsGuard()) {
            addRow("scaler", "Output filter", "Use Custom graphics to try more demanding filters.", "Fast Mobile", null);
        } else {
            choice("scaler", "Output filter", "Scale the finished picture to the display.",
                    prefs.filterMode, OUTPUT_FILTERS, OUTPUT_DETAILS, v -> prefs.filterMode = v);
        }
        choice("fields", "Interlaced fields", "Control how the display combines PS2 fields.",
                prefs.blendFields ? 0 : 1, new String[]{"Blend fields", "Single field"},
                new String[]{"Blend adjacent fields to steady text and fine edges.",
                        "Show the latest field. This uses less GPU work and may make fine text shimmer."},
                v -> prefs.blendFields = v == 0);
    }

    private void renderGraphics() {
        if (Prefs.isRetroidClassic()) {
            choice("graphics-mode", "Graphics profile", "The Classic profile keeps demanding options out of the way.",
                    prefs.classicGraphicsGuard ? 0 : 1, new String[]{"Classic 60 Hz", "Custom (experimental)"},
                    new String[]{"Keep the fast renderer, 1× resolution, and original game timing.",
                            "Use your saved settings. Compute rendering, higher resolutions, and filters can slow gameplay."},
                    v -> prefs.classicGraphicsGuard = v == 0);
        }
        boolean classic = prefs.useClassicGraphicsGuard();
        section("World");
        if (classic) {
            addRow("renderer", "Renderer", "Original world resolution with fast nearest texture sampling.",
                    "Hardware GS · 1×", null);
        } else {
            choice("renderer", "Renderer", prefs.hwGs ? "Fast rendering at original world resolution."
                            : "Enable higher world resolutions and texture packs.",
                    prefs.hwGs ? 0 : 1, new String[]{"Hardware GS", "Compute GS"},
                    new String[]{"Fast 1× rendering for the Classic.", "Higher rendering scales and HD texture packs. Needs more GPU time."},
                    v -> prefs.hwGs = v == 0);
        }
        if (!classic && prefs.hwGs) {
            addRow("scale-fixed", "World resolution", "Choose Compute GS to increase world resolution.", "1×", null);
            choice("textures", "World texture filter", "Sample surfaces such as scenery and character textures.",
                    prefs.fastTextures ? 0 : 1, new String[]{"Fast nearest", "Game filtering"},
                    new String[]{"Use nearest sampling for speed.", "Use the original sampling requested by the game."},
                    v -> prefs.fastTextures = v == 0);
        } else if (!classic) {
            choice("scale", "World resolution", "Higher scales sharpen the world and increase GPU load.",
                    prefs.resScale - 1, new String[]{"1×", "2×", "3×", "4×"}, null, v -> prefs.resScale = v + 1);
        }
        section("Interface");
        choice("ui-filter", "2D UI texture filter", prefs.useHardwareGs()
                        ? "Tune the sampling of text and flat sprites separately from world textures."
                        : "Tune UI edges when Compute GS is set above 1×.",
                prefs.sharp2d, new String[]{"Smooth", "Balanced", "Sharp"},
                new String[]{"Blend texel edges smoothly.", "Keep moderate edge sharpness.", "Keep fine glyph strokes and sprite edges defined."},
                v -> prefs.sharp2d = v);
        if (!prefs.useHardwareGs()) {
            toggle("edge", "Sprite edge clamp", "Reduce edge bleed on upscaled sprites.", prefs.edgeClamp, v -> prefs.edgeClamp = v);
            toggle("overrides", "HD texture packs", "Load replacement textures from the app’s textures folder.", prefs.texOverrides, v -> prefs.texOverrides = v);
        }
    }

    private void renderSystem() {
        section("Timing & sound");
        if (prefs.useClassicGraphicsGuard()) {
            addRow("rate", "Frame rate mode", "Preserve the original Judgment Ring timing.", "60 Hz Accurate", null);
            addRow("audio", "Audio buffer", "Absorb short stalls.", "Stable", null);
        } else {
            choice("rate", "Frame rate mode", "Choose the game’s timing target.",
                    prefs.fpsMode, FRAME_RATES, FRAME_DETAILS, v -> prefs.fpsMode = v);
            choice("audio", "Audio buffer", "A larger buffer helps absorb short stalls.",
                    prefs.stableAudio ? 0 : 1, new String[]{"Stable", "Low latency"},
                    new String[]{"Use a longer buffer for smoother audio through short stalls.", "Use a shorter buffer for more immediate audio."},
                    v -> prefs.stableAudio = v == 0);
        }
        toggle("overlay", "Performance overlay", "Show emulation FPS and the longest frame interval in the last half-second sample.",
                prefs.showFps, v -> prefs.showFps = v);

        section("Controls");
        choice("touch", "On-screen controls", "Use the touch pad for movement. Hold Select for the right stick.",
                prefs.touchControls, TouchLayout.MODES,
                new String[]{"Show when no physical gamepad is connected.",
                        "Keep the buttons visible even with a controller connected.",
                        "Use a physical controller or keyboard only."},
                v -> prefs.touchControls = v);
        choice("dpad", "D-pad mapping", "Select + Start opens the Quick Menu during play.",
                prefs.dpadAsLeftStick ? 0 : 1, new String[]{"Classic D-pad", "Separate sticks"},
                new String[]{"Use the D-pad for movement and menus. Hold Select to emulate the right stick.",
                        "Map each physical stick and the D-pad independently."},
                v -> prefs.dpadAsLeftStick = v == 0);

        section("Startup & storage");
        toggle("auto", "Launch straight into the game", "Skip this screen when opening from ES-DE or Android.",
                prefs.autoLaunch, v -> prefs.autoLaunch = v);
        if (!hasStorageAccess()) {
            addRow("grant", "Grant storage access", "Give the port access to the game disc.", null, v -> requestStoragePerm());
        }
        addRow("rescan", "Rescan for game disc", new File(prefs.discPath).getName(), null, v -> rescanDisc());
    }

    private void section(String heading) {
        TextView label = text(heading, 22, INK, TITLE);
        label.setAccessibilityHeading(true);
        label.setPadding(dp(3), dp(10), 0, dp(7));
        content.addView(label, fillRow());
    }

    private View addRow(String key, String label, String detail, String value, View.OnClickListener onClick) {
        View row = makeRow(label, detail, value, onClick != null, false);
        row.setTag(key);
        if (onClick != null) {
            row.setOnClickListener(onClick);
            if (firstRow == null) firstRow = row;
        }
        LinearLayout.LayoutParams params = fillRow();
        params.bottomMargin = dp(7);
        content.addView(row, params);
        return row;
    }

    private View makeRow(String label, String detail, String value, boolean selectable, boolean selected) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(13), dp(8), dp(13), dp(8));
        row.setFocusable(selectable);
        row.setBackground(selectable ? buttonBackground(selected ? PANEL_FOCUS : PANEL,
                selected ? 0xFF8F6B4A : BORDER, PANEL_FOCUS) : panel(PANEL, BORDER, 8));

        LinearLayout left = column();
        left.addView(text(label, 14, INK, MEDIUM));
        if (detail != null) {
            TextView explain = text(detail, 11, MUTED, Typeface.DEFAULT);
            explain.setLineSpacing(dp(2), 1f);
            explain.setPadding(0, dp(4), 0, 0);
            left.addView(explain);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        if (value != null) {
            TextView right = text(value, 12, BRASS, MEDIUM);
            right.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            right.setMaxWidth(dp(141));
            LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(-2, -2);
            valueParams.leftMargin = dp(15);
            row.addView(right, valueParams);
        }
        return row;
    }

    private void choice(String key, String label, String detail, int selected, String[] labels,
                        String[] details, IntConsumer update) {
        addRow(key, label, detail, labels[selected] + "  ›",
                v -> showChoices(label, selected, labels, details, value -> {
                    update.accept(value);
                    saveAndRefresh(key);
                }));
    }

    private void toggle(String key, String label, String detail, boolean enabled, Consumer<Boolean> update) {
        choice(key, label, detail, enabled ? 1 : 0, new String[]{"Off", "On"}, null, v -> update.accept(v == 1));
    }

    private void showChoices(String title, int selected, String[] labels, String[] notes, IntConsumer accept) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout picker = column();
        picker.setPadding(dp(16), dp(16), dp(16), dp(13));
        picker.setBackground(panel(0xFF201722, BRASS, 13));

        TextView titleView = text(title, 25, INK, TITLE);
        titleView.setAccessibilityHeading(true);
        titleView.setPadding(dp(3), 0, 0, dp(12));
        picker.addView(titleView, fillRow());

        ScrollView optionsScroll = new ScrollView(this);
        optionsScroll.setFocusable(false);
        optionsScroll.setDefaultFocusHighlightEnabled(false);
        optionsScroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        optionsScroll.setVerticalScrollBarEnabled(false);
        LinearLayout options = column();
        optionsScroll.addView(options);
        LinearLayout.LayoutParams optionsParams = fillRow();
        int maxOptionsHeight = getResources().getDisplayMetrics().heightPixels - dp(125);
        if (labels.length * dp(64) > maxOptionsHeight) optionsParams.height = Math.max(dp(72), maxOptionsHeight);
        picker.addView(optionsScroll, optionsParams);
        View current = null;
        for (int i = 0; i < labels.length; i++) {
            final int value = i;
            boolean active = i == selected;
            View row = makeRow(labels[i], notes == null ? null : notes[i], active ? "Current" : null, true, active);
            row.setSelected(active);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (value != selected) accept.accept(value);
            });
            LinearLayout.LayoutParams params = fillRow();
            params.bottomMargin = dp(6);
            options.addView(row, params);
            if (active) current = row;
        }

        TextView dismiss = text("Close", 13, MUTED, MEDIUM);
        dismiss.setGravity(Gravity.CENTER);
        dismiss.setPadding(dp(15), dp(9), dp(15), dp(9));
        dismiss.setFocusable(true);
        dismiss.setBackground(buttonBackground(PANEL, BORDER, PANEL_FOCUS));
        dismiss.setOnClickListener(v -> dialog.dismiss());
        LinearLayout.LayoutParams dismissParams = new LinearLayout.LayoutParams(-2, -2);
        dismissParams.gravity = Gravity.END;
        dismissParams.topMargin = dp(4);
        picker.addView(dismiss, dismissParams);

        dialog.setContentView(picker);
        dialog.setOnKeyListener((d, key, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (key == KeyEvent.KEYCODE_BUTTON_B || key == KeyEvent.KEYCODE_ESCAPE) {
                dialog.dismiss();
                return true;
            }
            View focused = dialog.getCurrentFocus();
            return key == KeyEvent.KEYCODE_BUTTON_A && focused != null && focused.performClick();
        });
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(0.7f);
        window.getDecorView().setSystemUiVisibility(getWindow().getDecorView().getSystemUiVisibility());
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dialog.show();
        int availableWidth = getResources().getDisplayMetrics().widthPixels;
        window.setLayout(Math.min(dp(430), availableWidth - dp(42)), -2);
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        if (current != null) {
            View currentChoice = current;
            currentChoice.post(currentChoice::requestFocus);
        }
    }

    private boolean hasStorageAccess() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager();
    }

    private boolean discReady() {
        return hasStorageAccess() && new File(prefs.discPath).isFile();
    }

    private void requestStoragePerm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (android.content.ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        }
    }

    private void rescanDisc() {
        prefs.discPath = Prefs.findDefaultDisc();
        saveAndRefresh("rescan");
        Toast.makeText(this, discReady() ? "Game disc found" : "Shadow Hearts disc not found", Toast.LENGTH_SHORT).show();
    }

    private static final int PICK_OWNER_MODULE = 823;
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_OWNER_MODULE || result != RESULT_OK || data == null || data.getData() == null) return;
        File module = new File(getFilesDir(), "owner-module.so");
        File tmp = new File(getFilesDir(), "owner-module.tmp");
        try {
            if (tmp.exists() && !tmp.delete()) throw new java.io.IOException("Cannot remove incomplete prior import");
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            try (java.io.InputStream input = getContentResolver().openInputStream(data.getData()); java.io.FileOutputStream output = new java.io.FileOutputStream(tmp)) {
                if (input == null) throw new java.io.IOException("Cannot open selected file");
                if (!tmp.setReadOnly()) throw new java.io.IOException("Cannot protect module file");
                byte[] buf = new byte[65536]; int n; long total = 0;
                while ((n = input.read(buf)) != -1) { total += n; if (total > 256L*1024*1024) throw new java.io.IOException("Module too large"); digest.update(buf, 0, n); output.write(buf, 0, n); }
            }
            StringBuilder hex = new StringBuilder(); for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            try (java.io.DataInputStream f = new java.io.DataInputStream(new java.io.FileInputStream(tmp))) {
                byte[] header = new byte[20];
                f.readFully(header);
                if (header[0] != 0x7f || header[1] != 'E' || header[2] != 'L' || header[3] != 'F' || header[4] != 2 || header[5] != 1 || header[16] != 3 || header[17] != 0 || (header[18] & 255) != 183 || header[19] != 0) throw new java.io.IOException("Expected an ARM64 Android module");
            }
            android.widget.EditText expected = new android.widget.EditText(this);
            expected.setSingleLine(true);
            expected.setHint("SHA-256 from your build output");
            new android.app.AlertDialog.Builder(this).setTitle("Confirm your own module")
                .setMessage("This file contains executable code with this app's permissions. Only use a module you built yourself from trusted source. Enter the SHA-256 printed by your build; this checks the transfer, not the code's safety.")
                .setView(expected)
                .setPositiveButton("Verify and import", (dialog, which) -> {
                    if (!hex.toString().equalsIgnoreCase(expected.getText().toString().trim())) { tmp.delete(); Toast.makeText(this, "SHA-256 does not match", Toast.LENGTH_LONG).show(); return; }
                    if (!tmp.renameTo(module)) { tmp.delete(); Toast.makeText(this, "Could not install module", Toast.LENGTH_LONG).show(); return; }
                    Toast.makeText(this, "Module imported", Toast.LENGTH_SHORT).show();
                    launchGame();
                })
                .setNegativeButton("Cancel", (dialog, which) -> tmp.delete())
                .setOnCancelListener(dialog -> tmp.delete()).show();
        } catch (Exception e) { tmp.delete(); Toast.makeText(this, "Import failed: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    private void pickOwnerModule() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        startActivityForResult(pick, PICK_OWNER_MODULE);
    }

    private void launchGame() {
        if (!hasStorageAccess()) {
            requestStoragePerm();
            return;
        }
        if (!discReady()) {
            Toast.makeText(this, "Shadow Hearts disc not found. Rescan storage in System.", Toast.LENGTH_LONG).show();
            return;
        }
        if (getResources().getBoolean(R.bool.import_owner_module) && !new File(getFilesDir(), "owner-module.so").isFile()) {
            new android.app.AlertDialog.Builder(this).setTitle("Import your owner-built module")
                .setMessage("Select the module you built from your own game. You will need the SHA-256 printed by the build.")
                .setPositiveButton("Select file", (dialog, which) -> pickOwnerModule())
                .setNegativeButton("Cancel", null).show();
            return;
        }
        prefs.save(this);
        startActivity(new Intent(this, GameActivity.class));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean shortcut = code == KeyEvent.KEYCODE_BUTTON_L1 || code == KeyEvent.KEYCODE_BUTTON_R1
                || code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_BUTTON_A;
        if (!shortcut) return super.dispatchKeyEvent(event);
        if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() != 0) return true;
        switch (code) {
            case KeyEvent.KEYCODE_BUTTON_L1: selectTab(tab - 1); break;
            case KeyEvent.KEYCODE_BUTTON_R1: selectTab(tab + 1); break;
            case KeyEvent.KEYCODE_BUTTON_START: launchGame(); break;
            default:
                View focused = getCurrentFocus();
                if (focused != null) focused.performClick();
        }
        return true;
    }
}
