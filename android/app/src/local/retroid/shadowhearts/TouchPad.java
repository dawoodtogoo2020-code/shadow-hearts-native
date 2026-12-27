package local.retroid.shadowhearts;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.DisplayCutout;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;

import java.util.function.IntConsumer;

final class TouchPad extends View {
    private final TouchLayout layout = new TouchLayout();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final IntConsumer onButtons;
    private final Runnable onMenu;
    private int pressed;
    private boolean tracking;

    TouchPad(Context context, IntConsumer onButtons, Runnable onMenu) {
        super(context);
        this.onButtons = onButtons;
        this.onMenu = onMenu;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        setFocusable(false);
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        DisplayCutout cutout = insets.getDisplayCutout();
        setPadding(cutout == null ? 0 : cutout.getSafeInsetLeft(),
                cutout == null ? 0 : cutout.getSafeInsetTop(),
                cutout == null ? 0 : cutout.getSafeInsetRight(),
                cutout == null ? 0 : cutout.getSafeInsetBottom());
        return super.onApplyWindowInsets(insets);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        if (changed) clear();
        layout.resize(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingLeft() - getPaddingRight(),
                getHeight() - getPaddingTop() - getPaddingBottom(), getResources().getDisplayMetrics().density);
    }

    @Override protected void onDraw(Canvas canvas) {
        float u = layout.unit;
        for (int i = 0; i < TouchLayout.LABEL.length; i++) {
            boolean down = (pressed & (1 << i)) != 0;
            float x = layout.x[i], y = layout.y[i], w = layout.halfWidth(i);
            boolean symbol = (i >= 4 && i <= 7) || (i >= 12 && i <= 15);
            float h = u * (symbol ? 0.47f : 0.36f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(down ? 0xE6F6C36A : 0x881A141E);
            canvas.drawRoundRect(x - w, y - h, x + w, y + h, h, h, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(u * 0.028f);
            paint.setColor(0xDDF4D69F);
            canvas.drawRoundRect(x - w, y - h, x + w, y + h, h, h, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(down ? 0xFF1A141E : 0xFFF9F4E9);
            paint.setTextSize(u * (symbol ? 0.5f : 0.27f));
            canvas.drawText(TouchLayout.LABEL[i], x, y - (paint.ascent() + paint.descent()) / 2, paint);
        }
    }

    void clear() {
        tracking = false;
        update(0);
    }

    private void update(int next) {
        if (pressed == next) return;
        pressed = next;
        invalidate();
        onButtons.accept(next);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        // Android can continue dispatching a gesture after a controller
        // connects or a menu takes over. Wait for a fresh visible press.
        if (action == MotionEvent.ACTION_DOWN) tracking = isShown();
        if (!tracking) return false;
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            clear();
            return true;
        }
        // Recompute from all remaining fingers, including when a pointer slides off a button.
        int next = 0;
        for (int i = 0; i < event.getPointerCount(); i++) {
            if (action == MotionEvent.ACTION_POINTER_UP && i == event.getActionIndex()) continue;
            int hit = layout.hit(event.getX(i), event.getY(i));
            if (hit == (1 << TouchLayout.MENU)) {
                if (i == event.getActionIndex() && (action == MotionEvent.ACTION_DOWN ||
                        action == MotionEvent.ACTION_POINTER_DOWN)) {
                    clear();
                    onMenu.run();
                    return true;
                }
            } else next |= hit;
        }
        update(next);
        return true;
    }
}
