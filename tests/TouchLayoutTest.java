package local.retroid.shadowhearts;

// Run on a host JDK with TouchLayout.java. No Android device or game data needed.
public final class TouchLayoutTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }

    public static void main(String[] args) {
        check(TouchLayout.visible(TouchLayout.AUTO, false));
        check(!TouchLayout.visible(TouchLayout.AUTO, true));
        check(TouchLayout.visible(TouchLayout.ON, true));
        check(!TouchLayout.visible(TouchLayout.OFF, false));
        TouchLayout layout = new TouchLayout();
        check(layout.hit(0, 0) == 0);
        for (int[] size : new int[][]{{1240, 1080, 3}, {2400, 1080, 3}, {640, 320, 2},
                {800, 800, 2}, {2560, 1600, 2}}) {
            layout.resize(44, 0, size[0] - 44, size[1], size[2]);
            for (int i = 0; i < TouchLayout.LABEL.length; i++) {
                check(layout.x[i] - layout.halfWidth(i) >= 44);
                check(layout.x[i] + layout.halfWidth(i) <= size[0]);
                check(layout.y[i] - layout.unit / 2 >= 0);
                check(layout.y[i] + layout.unit / 2 <= size[1]);
                check(layout.hit(layout.x[i], layout.y[i]) == (1 << i));
            }
            float x = layout.x[4], y = layout.y[5];
            check(layout.hit(x, y) == 0);
            int diagonal = layout.hit(x + layout.unit, y - layout.unit);
            check(diagonal == 0x30);
            int cross = layout.hit(layout.x[14], layout.y[14]);
            check(TouchLayout.digital(diagonal | cross) == 0x4030);
            check(TouchLayout.digital(diagonal | cross | 1) == cross);
            check(TouchLayout.digital(1) == 1);
            check(TouchLayout.axis(diagonal, 128, 32, 19) == 255);
            check(TouchLayout.axis(diagonal, 16, 64, 19) == 0);
            check(TouchLayout.axis(128 | 32, 128, 32, 19) == 128);
            check(TouchLayout.axis(32, 16, 64, 19) == 19);
            check(TouchLayout.axis(0, 16, 64, 19) == 19);
        }
    }
}
