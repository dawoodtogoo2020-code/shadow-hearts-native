package local.retroid.shadowhearts;

// Pure geometry and hit testing. Indices match the existing native pad bit order.
final class TouchLayout {
    static final int AUTO = 0, ON = 1, OFF = 2;
    static final String[] MODES = {"Automatic", "Always on", "Off"};
    static final int MENU = 16;
    static final int DIRECTIONS = 0xf0;
    private static final int SELECT = 1;

    // Suppress only the touch chord. Physical buttons are merged separately.
    static int digital(int pressed) {
        return (pressed & SELECT) != 0 && (pressed & DIRECTIONS) != 0
                ? pressed & ~(SELECT | DIRECTIONS) : pressed;
    }

    static final String[] LABEL = {"Select", "L3", "R3", "Start", "▲", "▶", "▼", "◀",
            "L2", "R2", "L1", "R1", "△", "○", "×", "□", "Menu"};
    final float[] x = new float[LABEL.length], y = new float[LABEL.length];
    float unit;

    static int axis(int pressed, int negative, int positive, int physical) {
        if ((pressed & (negative | positive)) == 0) return physical;
        if (((pressed & negative) != 0) == ((pressed & positive) != 0)) return 0x80;
        return (pressed & negative) != 0 ? 0 : 255;
    }

    static boolean visible(int setting, boolean gamepad) {
        return setting == ON || (setting == AUTO && !gamepad);
    }

    void resize(float left, float top, float width, float height, float density) {
        unit = Math.max(0, Math.min(56 * density, Math.min(width / 10, height / 6)));
        float mid = left + width / 2, right = left + width;
        float bottom = top + height - unit * 0.9f;
        float row = top + unit * 0.87f;
        int[] shoulders = {10, 8, 1, 11, 9, 2};
        for (int i = 0; i < 3; i++) {
            put(shoulders[i], left + unit * (0.9f + i), row);
            put(shoulders[i + 3], right - unit * (0.9f + i), row);
        }
        put(MENU, mid, row);
        put(0, mid - unit * 0.77f, bottom);
        put(3, mid + unit * 0.77f, bottom);
        diamond(4, left + unit * 1.9f, bottom - unit);
        diamond(12, right - unit * 1.9f, bottom - unit);
    }

    private void put(int i, float cx, float cy) { x[i] = cx; y[i] = cy; }

    private void diamond(int first, float cx, float cy) {
        put(first, cx, cy - unit);
        put(first + 1, cx + unit, cy);
        put(first + 2, cx, cy + unit);
        put(first + 3, cx - unit, cy);
    }

    float halfWidth(int i) {
        return unit * ((i == 0 || i == 3 || i == MENU) ? 0.69f : 0.47f);
    }

    int hit(float px, float py) {
        if (unit <= 0) return 0;
        // A single thumb can roll between a cardinal direction and a diagonal.
        float dx = (px - x[4]) / unit;
        float dy = (py - y[5]) / unit;
        if (Math.abs(dx) <= 1.5f && Math.abs(dy) <= 1.5f) {
            float ax = Math.abs(dx), ay = Math.abs(dy);
            if (Math.max(ax, ay) < 0.28f) return 0;
            int horizontal = dx < 0 ? 7 : 5;
            int vertical = dy < 0 ? 4 : 6;
            return (ax > ay * 0.45f ? 1 << horizontal : 0)
                    | (ay > ax * 0.45f ? 1 << vertical : 0);
        }
        for (int i = 0; i < LABEL.length; i++) {
            if (i >= 4 && i <= 7) continue;
            if (Math.abs(px - x[i]) <= halfWidth(i) && Math.abs(py - y[i]) <= unit * 0.5f)
                return 1 << i;
        }
        return 0;
    }
}
