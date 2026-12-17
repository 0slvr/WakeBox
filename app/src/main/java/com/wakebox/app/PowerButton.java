package com.wakebox.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** The big round power button on the home screen. */
public class PowerButton extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int color;
    private int iconColor;
    private boolean busy = false;
    private float angle = 0;
    private int sizeDp = 190;

    public void setSizeDp(int dp) {
        sizeDp = dp;
        requestLayout();
    }

    public PowerButton(Context c) {
        super(c);
        setClickable(true);
        color = Ui.accent;
        iconColor = Ui.accentText;
    }

    public void setStyle(int mainColor, int symbolColor) {
        color = mainColor;
        iconColor = symbolColor;
        invalidate();
    }

    public void setBusy(boolean b) {
        busy = b;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int s = Ui.dp(getContext(), sizeDp);
        setMeasuredDimension(s, s);
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    private static int alpha(int c, int a) {
        return (a << 24) | (c & 0xFFFFFF);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f;
        float k = isPressed() ? 0.94f : 1f;

        p.setStyle(Paint.Style.FILL);
        p.setColor(alpha(color, 38));
        c.drawCircle(cx, cy, r * 0.96f * k, p);
        p.setColor(alpha(color, 80));
        c.drawCircle(cx, cy, r * 0.80f * k, p);
        p.setColor(color);
        c.drawCircle(cx, cy, r * 0.62f * k, p);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(r * 0.075f);
        p.setColor(iconColor);
        float ir = r * 0.24f * k;
        RectF oval = new RectF(cx - ir, cy - ir + r * 0.03f, cx + ir, cy + ir + r * 0.03f);
        c.drawArc(oval, -60, 300, false, p);
        c.drawLine(cx, cy - ir * 1.15f, cx, cy - ir * 0.05f, p);

        if (busy) {
            angle = (angle + 7) % 360;
            p.setColor(color);
            p.setStrokeWidth(r * 0.05f);
            RectF ring = new RectF(cx - r * 0.92f, cy - r * 0.92f, cx + r * 0.92f, cy + r * 0.92f);
            c.drawArc(ring, angle, 80, false, p);
            postInvalidateOnAnimation();
        }
    }
}
