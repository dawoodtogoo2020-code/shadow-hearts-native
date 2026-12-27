package local.retroid.shadowhearts;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

public class GameActivity extends Activity implements SurfaceHolder.Callback, InputManager.InputDeviceListener {
    // PS2 DualShock 2 bitmask (matches host/window.cpp Button enum)
    private static final int BTN_SELECT   = 1 << 0;
    private static final int BTN_L3       = 1 << 1;
    private static final int BTN_R3       = 1 << 2;
    private static final int BTN_START    = 1 << 3;
    private static final int BTN_UP       = 1 << 4;
    private static final int BTN_RIGHT    = 1 << 5;
    private static final int BTN_DOWN     = 1 << 6;
    private static final int BTN_LEFT     = 1 << 7;
    private static final int BTN_L2       = 1 << 8;
    private static final int BTN_R2       = 1 << 9;
    private static final int BTN_L1       = 1 << 10;
    private static final int BTN_R1       = 1 << 11;
    private static final int BTN_TRIANGLE = 1 << 12;
    private static final int BTN_CIRCLE   = 1 << 13;
    private static final int BTN_CROSS    = 1 << 14;
    private static final int BTN_SQUARE   = 1 << 15;

    private Prefs prefs;
    private SurfaceView surfaceView;
    private TextView fpsView;
    private TouchPad touchPad;
    private int touchButtons;
    private LinearLayout quickMenu;
    private LinearLayout quickMenuList;

    private boolean engineStarted = false;
    private boolean menuVisible = false;
    private int screenW = 1240;
    private int screenH = 1080;

    // Input state
    private int heldButtons = 0;
    private boolean selectHeld = false;
    private boolean hatUp, hatDown, hatLeft, hatRight;
    private boolean keyUp, keyDown, keyLeft, keyRight;
    private boolean trigL2, trigR2;
    private int analogLx = 0x80, analogLy = 0x80;
    private int analogRx = 0x80, analogRy = 0x80;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            if (engineStarted && prefs.showFps && fpsView != null) {
                fpsView.setVisibility(View.VISIBLE);
                fpsView.setText(NativeBridge.nativeGetStats());
            } else if (fpsView != null) {
                fpsView.setVisibility(View.GONE);
            }
            if (!isFinishing()) {
                handler.postDelayed(this, 500);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            NativeBridge.load(this);
        } catch (UnsatisfiedLinkError | SecurityException error) {
            Toast.makeText(this, "Could not load game module: " + error.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = Prefs.load(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        surfaceView = new SurfaceView(this);
        surfaceView.setFocusable(false);
        surfaceView.getHolder().addCallback(this);
        root.addView(surfaceView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        fpsView = new TextView(this);
        fpsView.setTextColor(0xFFE8D59E);
        fpsView.setBackgroundColor(0x99000000);
        fpsView.setTextSize(11f);
        fpsView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        fpsView.setPadding(dp(8), dp(4), dp(8), dp(4));
        fpsView.setVisibility(prefs.showFps ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams fpsLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        fpsLp.setMargins(dp(10), dp(10), 0, 0);
        root.addView(fpsView, fpsLp);

        touchPad = new TouchPad(this, buttons -> {
            touchButtons = buttons;
            syncPad();
        }, () -> toggleQuickMenu(true));
        root.addView(touchPad, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Quick menu overlay (hidden until Back or Select+Start)
        quickMenu = new LinearLayout(this);
        quickMenu.setOrientation(LinearLayout.VERTICAL);
        quickMenu.setGravity(Gravity.CENTER);
        quickMenu.setBackgroundColor(0xCC0A070C);
        quickMenu.setVisibility(View.GONE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xFF1A141E);
        cardBg.setCornerRadius(dp(14));
        cardBg.setStroke(dp(2), 0xFFD9A652);
        card.setBackground(cardBg);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));

        TextView header = new TextView(this);
        header.setText("SHADOW HEARTS  •  QUICK MENU");
        header.setTextColor(0xFFF2ECE4);
        header.setTextSize(16f);
        header.setTypeface(Typeface.SERIF, Typeface.BOLD);
        header.setPadding(0, 0, 0, dp(10));
        card.addView(header);

        quickMenuList = new LinearLayout(this);
        quickMenuList.setOrientation(LinearLayout.VERTICAL);
        card.addView(quickMenuList);

        // Make every row reachable on short landscape displays.
        ScrollView scroll = new ScrollView(this);
        scroll.addView(card);
        quickMenu.addView(scroll, new LinearLayout.LayoutParams(
                Math.min(dp(420), getResources().getDisplayMetrics().widthPixels),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(quickMenu, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
        applyImmersive();
        handler.postDelayed(hudTick, 500);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
        else releaseInput();
    }

    @Override protected void onStart() {
        super.onStart();
        if (touchPad == null) return;
        getSystemService(InputManager.class).registerInputDeviceListener(this, handler);
        updateTouchControls();
    }

    @Override protected void onStop() {
        if (touchPad != null) getSystemService(InputManager.class).unregisterInputDeviceListener(this);
        super.onStop();
    }

    @Override public void onInputDeviceAdded(int id) { updateTouchControls(); }
    @Override public void onInputDeviceChanged(int id) { updateTouchControls(); }
    @Override public void onInputDeviceRemoved(int id) {
        releaseInput();
        updateTouchControls();
    }

    private void updateTouchControls() {
        boolean gamepad = false;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && !device.isVirtual() && device.supportsSource(InputDevice.SOURCE_GAMEPAD)) {
                gamepad = true;
                break;
            }
        }
        boolean show = !menuVisible && TouchLayout.visible(prefs.touchControls, gamepad);
        if (!show) touchPad.clear();
        touchPad.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void releaseInput() {
        heldButtons = touchButtons = 0;
        selectHeld = hatUp = hatDown = hatLeft = hatRight = false;
        keyUp = keyDown = keyLeft = keyRight = trigL2 = trigR2 = false;
        analogLx = analogLy = analogRx = analogRy = 0x80;
        if (touchPad != null) touchPad.clear();
        syncPad();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        int w = surfaceView.getWidth();
        int h = surfaceView.getHeight();
        if (w > 0 && h > 0) {
            screenW = w;
            screenH = h;
        }
        if (!engineStarted) {
            File extFiles = getExternalFilesDir(null);
            String dataDir = (extFiles != null ? extFiles : getFilesDir()).getAbsolutePath();
            float aspect = prefs.resolveAspect(screenW, screenH);
            boolean classic = prefs.useClassicGraphicsGuard();
            boolean ok = NativeBridge.nativeStart(
                    prefs.discPath,
                    dataDir,
                    prefs.worldScale(),
                    aspect,
                    prefs.horPlus,
                    prefs.resolveVideoOpts(),
                    prefs.sharp2d,
                    prefs.edgeClamp,
                    prefs.timingMode(),
                    classic || prefs.stableAudio,
                    prefs.useHardwareGs(),
                    classic || prefs.fastTextures,
                    prefs.useHdTexturePacks(),
                    holder.getSurface(),
                    screenW,
                    screenH);
            if (!ok) {
                String err = NativeBridge.nativeGetLastError();
                Toast.makeText(this, "Shadow Hearts start failed: " + err, Toast.LENGTH_LONG).show();
                finish();
                return;
            }
            engineStarted = true;
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (width > 0 && height > 0) {
            screenW = width;
            screenH = height;
            if (engineStarted) {
                NativeBridge.nativeResize(width, height);
                if (prefs.aspectMode == Prefs.ASPECT_SCREEN) {
                    NativeBridge.nativeSetAspect(prefs.resolveAspect(screenW, screenH), prefs.horPlus);
                }
            }
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        releaseInput();
        if (engineStarted) {
            NativeBridge.nativeSetPaused(true);
        }
    }

    @Override
    protected void onPause() {
        releaseInput();
        super.onPause();
        if (engineStarted) {
            NativeBridge.nativeSetPaused(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive();
        if (engineStarted && !menuVisible) {
            NativeBridge.nativeSetPaused(false);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(hudTick);
        if (engineStarted) {
            NativeBridge.nativeStop();
            engineStarted = false;
        }
        super.onDestroy();
        // Cleanly reset the isolated :game process so next launch starts with fresh static runtime state
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    private StateListDrawable makeMenuItemBg(boolean accent) {
        GradientDrawable n = new GradientDrawable();
        n.setColor(accent ? 0xFFC92A3E : 0xFF241B29);
        n.setCornerRadius(dp(8));
        GradientDrawable f = new GradientDrawable();
        f.setColor(accent ? 0xFFE8465A : 0xFF3E2333);
        f.setCornerRadius(dp(8));
        f.setStroke(dp(2), 0xFFD9A652);
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, f);
        sld.addState(new int[]{android.R.attr.state_pressed}, f);
        sld.addState(new int[]{}, n);
        return sld;
    }

    private View addMenuRow(String text, boolean accent, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFF2ECE4);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(12), dp(9), dp(12), dp(9));
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(false);
        tv.setClickable(true);
        tv.setBackground(makeMenuItemBg(accent));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(click);
        quickMenuList.addView(tv);
        return tv;
    }

    private void toggleQuickMenu(boolean show) {
        releaseInput();
        menuVisible = show;
        updateTouchControls();
        if (engineStarted) {
            NativeBridge.nativeSetPaused(show);
        }
        if (!show) {
            quickMenu.setVisibility(View.GONE);
            applyImmersive();
            return;
        }
        rebuildQuickMenu();
        quickMenu.setVisibility(View.VISIBLE);
    }

    private void rebuildQuickMenu() {
        quickMenuList.removeAllViews();
        View resume = addMenuRow("Resume Game", true, v -> toggleQuickMenu(false));
        addMenuRow("On-screen controls: " + TouchLayout.MODES[prefs.touchControls], false, v -> {
            prefs.touchControls = (prefs.touchControls + 1) % TouchLayout.MODES.length;
            prefs.save(this);
            rebuildQuickMenu();
        });
        addMenuRow("Aspect: " + Prefs.aspectLabel(prefs.aspectMode) + (prefs.horPlus ? " [Hor+]" : ""), false, v -> {
            prefs.aspectMode = (prefs.aspectMode + 1) % Prefs.ASPECT_MODE_COUNT;
            prefs.horPlus = (prefs.aspectMode == Prefs.ASPECT_16_9 || prefs.aspectMode == Prefs.ASPECT_21_9);
            prefs.save(this);
            NativeBridge.nativeSetAspect(prefs.resolveAspect(screenW, screenH), prefs.horPlus);
            NativeBridge.nativeSetVideoOptions(prefs.resolveVideoOpts());
            rebuildQuickMenu();
        });
        if (!prefs.useClassicGraphicsGuard()) {
            addMenuRow("Frame Rate: " + Prefs.fpsLabel(prefs.fpsMode), false, v -> {
                prefs.fpsMode = (prefs.fpsMode + 1) % 3;
                prefs.save(this);
                NativeBridge.nativeSetFpsMode(prefs.fpsMode);
                rebuildQuickMenu();
            });
            addMenuRow("Filter: " + Prefs.filterLabel(prefs.filterMode), false, v -> {
                prefs.filterMode = (prefs.filterMode + 1) % 5;
                prefs.save(this);
                NativeBridge.nativeSetVideoOptions(prefs.resolveVideoOpts());
                rebuildQuickMenu();
            });
        }
        addMenuRow("Quick Save State", false, v -> {
            NativeBridge.nativeQuickSave();
            Toast.makeText(this, "Quick Save requested", Toast.LENGTH_SHORT).show();
            toggleQuickMenu(false);
        });
        addMenuRow("Quick Load State", false, v -> {
            NativeBridge.nativeQuickLoad();
            Toast.makeText(this, "Quick Load requested", Toast.LENGTH_SHORT).show();
            toggleQuickMenu(false);
        });
        addMenuRow("Performance Overlay: " + (prefs.showFps ? "ON" : "OFF"), false, v -> {
            prefs.showFps = !prefs.showFps;
            prefs.save(this);
            rebuildQuickMenu();
        });
        addMenuRow("Exit to Launcher (Save Memory Card)", false, v -> finish());
        resume.requestFocus();
    }

    private void syncPad() {
        if (!engineStarted) return;
        boolean up = keyUp || hatUp;
        boolean down = keyDown || hatDown;
        boolean left = keyLeft || hatLeft;
        boolean right = keyRight || hatRight;

        int buttons = heldButtons;
        if (trigL2) buttons |= BTN_L2;
        if (trigR2) buttons |= BTN_R2;

        int lx = analogLx;
        int ly = analogLy;
        int rx = analogRx;
        int ry = analogRy;

        if (prefs.dpadAsLeftStick && selectHeld && (up || down || left || right)) {
            // Classic mode: Select + D-Pad drives Right Stick (camera/controls)
            buttons &= ~BTN_SELECT;
            if (left) rx = 0x00;
            else if (right) rx = 0xFF;
            if (up) ry = 0x00;
            else if (down) ry = 0xFF;
        } else {
            if (up) buttons |= BTN_UP;
            if (down) buttons |= BTN_DOWN;
            if (left) buttons |= BTN_LEFT;
            if (right) buttons |= BTN_RIGHT;
            if (prefs.dpadAsLeftStick) {
                if (lx == 0x80) {
                    if (left) lx = 0x00;
                    else if (right) lx = 0xFF;
                }
                if (ly == 0x80) {
                    if (up) ly = 0x00;
                    else if (down) ly = 0xFF;
                }
            }
        }
        // Touch arrows also drive movement on devices with separate physical sticks.
        buttons |= TouchLayout.digital(touchButtons);
        int directions = touchButtons & TouchLayout.DIRECTIONS;
        if (directions != 0) {
            if ((touchButtons & BTN_SELECT) != 0) {
                rx = TouchLayout.axis(directions, BTN_LEFT, BTN_RIGHT, rx);
                ry = TouchLayout.axis(directions, BTN_UP, BTN_DOWN, ry);
            } else {
                lx = TouchLayout.axis(directions, BTN_LEFT, BTN_RIGHT, lx);
                ly = TouchLayout.axis(directions, BTN_UP, BTN_DOWN, ly);
            }
        }
        NativeBridge.nativeSetPad(buttons, lx, ly, rx, ry);
    }

    private int mapKeyToMask(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_Z:
                return BTN_CROSS;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_X:
                return BTN_CIRCLE;
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_A:
                return BTN_SQUARE;
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_S:
                return BTN_TRIANGLE;
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_Q:
                return BTN_L1;
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_E:
                return BTN_R1;
            case KeyEvent.KEYCODE_BUTTON_L2:
                return BTN_L2;
            case KeyEvent.KEYCODE_BUTTON_R2:
                return BTN_R2;
            case KeyEvent.KEYCODE_BUTTON_THUMBL:
                return BTN_L3;
            case KeyEvent.KEYCODE_BUTTON_THUMBR:
                return BTN_R3;
            case KeyEvent.KEYCODE_BUTTON_START:
                return BTN_START;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
                return BTN_SELECT;
            default:
                return 0;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = (event.getAction() == KeyEvent.ACTION_DOWN);

        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (down && event.getRepeatCount() == 0) {
                toggleQuickMenu(!menuVisible);
            }
            return true;
        }

        if (menuVisible) {
            if (down && code == KeyEvent.KEYCODE_BUTTON_B) {
                toggleQuickMenu(false);
                return true;
            }
            if (down && (code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
                View f = getCurrentFocus();
                if (f != null) f.performClick();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        if (code == KeyEvent.KEYCODE_BUTTON_SELECT) {
            selectHeld = down;
        }
        if (down && event.getRepeatCount() == 0 && code == KeyEvent.KEYCODE_BUTTON_START && selectHeld) {
            toggleQuickMenu(true);
            return true;
        }

        if (code == KeyEvent.KEYCODE_DPAD_UP) { keyUp = down; syncPad(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN) { keyDown = down; syncPad(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) { keyLeft = down; syncPad(); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) { keyRight = down; syncPad(); return true; }

        int mask = mapKeyToMask(code);
        if (mask != 0) {
            if (down) heldButtons |= mask;
            else heldButtons &= ~mask;
            syncPad();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private static int axisToByte(float v) {
        if (Math.abs(v) < 0.12f) return 0x80;
        int b = Math.round((v + 1.0f) * 127.5f);
        return Math.max(0, Math.min(255, b));
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (menuVisible) return super.dispatchGenericMotionEvent(event);
        if ((event.getSource() & InputDevice.SOURCE_JOYSTICK) != 0 && event.getAction() == MotionEvent.ACTION_MOVE) {
            float hx = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            hatLeft = hx < -0.5f;
            hatRight = hx > 0.5f;
            hatUp = hy < -0.5f;
            hatDown = hy > 0.5f;

            analogLx = axisToByte(event.getAxisValue(MotionEvent.AXIS_X));
            analogLy = axisToByte(event.getAxisValue(MotionEvent.AXIS_Y));
            analogRx = axisToByte(event.getAxisValue(MotionEvent.AXIS_Z));
            analogRy = axisToByte(event.getAxisValue(MotionEvent.AXIS_RZ));

            float lt = Math.max(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE));
            float rt = Math.max(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS));
            trigL2 = lt > 0.35f;
            trigR2 = rt > 0.35f;

            syncPad();
            return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }
}
