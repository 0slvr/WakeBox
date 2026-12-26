package com.wakebox.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

/** Line icons for the boxes page, drawn in the same stroke style as Icons. */
class Glyph extends Drawable {
    static final int BOX = 0, PC = 1, MORE = 2, PLUS = 3, LEFT = 4, RIGHT = 5, USER = 6, LOOK = 7, BELL = 8, DOWN = 9, LINES = 10;
    private final int type;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    private Glyph(int type, int color) {
        this.type = type;
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
    }

    /** An icon centred in a square of size dp; bg = 0 means no rounded background. */
    static ImageView view(Context c, int type, int color, int bg, int dp) {
        ImageView v = new ImageView(c);
        v.setImageDrawable(new Glyph(type, color));
        if (bg != 0) Ui.setBg(v, Ui.rounded(c, bg, 14, 0, 0));
        int pad = Ui.dp(c, dp * 0.22f);
        v.setPadding(pad, pad, pad, pad);
        return v;
    }

    @Override
    public void draw(Canvas c) {
        float s = Math.min(getBounds().width(), getBounds().height());
        float x = getBounds().left, y = getBounds().top;
        p.setStrokeWidth(s / 11f);
        p.setStyle(type == MORE ? Paint.Style.FILL : Paint.Style.STROKE);
        if (type == BOX) {
            c.drawRoundRect(new RectF(x + s * .08f, y + s * .46f, x + s * .92f, y + s * .82f), s * .12f, s * .12f, p);
            c.drawPoint(x + s * .28f, y + s * .64f, p);
            c.drawArc(new RectF(x + s * .30f, y + s * .12f, x + s * .70f, y + s * .48f), 215, 110, false, p);
        } else if (type == PC) {
            c.drawRoundRect(new RectF(x + s * .08f, y + s * .14f, x + s * .92f, y + s * .68f), s * .08f, s * .08f, p);
            c.drawLine(x + s * .5f, y + s * .68f, x + s * .5f, y + s * .86f, p);
            c.drawLine(x + s * .30f, y + s * .86f, x + s * .70f, y + s * .86f, p);
        } else if (type == MORE) {
            for (int i = 0; i < 3; i++) c.drawCircle(x + s * .5f, y + s * (.18f + .32f * i), s * .08f, p);
        } else if (type == USER) {
            c.drawCircle(x + s * .5f, y + s * .32f, s * .18f, p);
            c.drawArc(new RectF(x + s * .16f, y + s * .58f, x + s * .84f, y + s * 1.14f), 180, 180, false, p);
        } else if (type == LOOK) {
            c.drawCircle(x + s * .5f, y + s * .5f, s * .36f, p);
            p.setStyle(Paint.Style.FILL);
            c.drawArc(new RectF(x + s * .14f, y + s * .14f, x + s * .86f, y + s * .86f), -90, 180, true, p);
        } else if (type == BELL) {
            c.drawArc(new RectF(x + s * .26f, y + s * .16f, x + s * .74f, y + s * .66f), 180, 180, false, p);
            c.drawLine(x + s * .26f, y + s * .41f, x + s * .26f, y + s * .70f, p);
            c.drawLine(x + s * .74f, y + s * .41f, x + s * .74f, y + s * .70f, p);
            c.drawLine(x + s * .14f, y + s * .70f, x + s * .86f, y + s * .70f, p);
            c.drawLine(x + s * .42f, y + s * .84f, x + s * .58f, y + s * .84f, p);
        } else if (type == DOWN) {
            c.drawLine(x + s * .5f, y + s * .14f, x + s * .5f, y + s * .62f, p);
            c.drawLine(x + s * .30f, y + s * .44f, x + s * .5f, y + s * .64f, p);
            c.drawLine(x + s * .70f, y + s * .44f, x + s * .5f, y + s * .64f, p);
            c.drawLine(x + s * .18f, y + s * .84f, x + s * .82f, y + s * .84f, p);
        } else if (type == LINES) {
            for (int i = 0; i < 3; i++) c.drawLine(x + s * .18f, y + s * (.26f + .24f * i), x + s * .82f, y + s * (.26f + .24f * i), p);
        } else if (type == LEFT || type == RIGHT) {
            float tip = type == LEFT ? .34f : .66f, end = 1f - tip;
            c.drawLine(x + s * end, y + s * .18f, x + s * tip, y + s * .5f, p);
            c.drawLine(x + s * tip, y + s * .5f, x + s * end, y + s * .82f, p);
        } else {
            c.drawLine(x + s * .5f, y + s * .2f, x + s * .5f, y + s * .8f, p);
            c.drawLine(x + s * .2f, y + s * .5f, x + s * .8f, y + s * .5f, p);
        }
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
