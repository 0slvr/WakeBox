package com.wakebox.app;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.widget.TextView;

/** Status icons drawn in one stroke style. */
class Icons extends Drawable {
    static final int CHECK = 0, CROSS = 1, BANG = 2, BUSY = 3, EMPTY = 4, SELECTED = 5;
    private final int type, size;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Icons(int type, int color, int size) {
        this.type = type;
        this.size = size;
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(size / 9f);
    }

    static void set(TextView t, int type, int color) {
        t.setText("");
        t.setContentDescription(new String[]{"✓", "✗", "!", "…", "○", "◉"}[type]);
        t.setCompoundDrawablesWithIntrinsicBounds(new Icons(type, color, Ui.dp(t.getContext(), 18)), null, null, null);
    }

    @Override
    public void draw(Canvas c) {
        float s = size, x = getBounds().left, y = getBounds().top;
        p.setStyle(Paint.Style.STROKE);
        if (type == CHECK) {
            c.drawLine(x + s * .18f, y + s * .52f, x + s * .42f, y + s * .75f, p);
            c.drawLine(x + s * .42f, y + s * .75f, x + s * .83f, y + s * .27f, p);
        } else if (type == CROSS) {
            c.drawLine(x + s * .26f, y + s * .26f, x + s * .74f, y + s * .74f, p);
            c.drawLine(x + s * .74f, y + s * .26f, x + s * .26f, y + s * .74f, p);
        } else if (type == BANG) {
            c.drawLine(x + s * .5f, y + s * .2f, x + s * .5f, y + s * .58f, p);
            c.drawPoint(x + s * .5f, y + s * .8f, p);
        } else if (type == BUSY) {
            for (int i = 0; i < 3; i++) c.drawPoint(x + s * (.22f + .28f * i), y + s * .5f, p);
        } else {
            c.drawCircle(x + s * .5f, y + s * .5f, s * .36f, p);
            if (type == SELECTED) {
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(x + s * .5f, y + s * .5f, s * .18f, p);
            }
        }
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
