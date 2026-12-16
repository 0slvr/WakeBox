package com.wakebox.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** A small on/off switch drawn in the app colours. */
public class Toggle extends View {
    public interface OnChange {
        void on(boolean value);
    }

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean checked;
    private final OnChange cb;

    public Toggle(Context c, boolean checked, OnChange cb) {
        super(c);
        this.checked = checked;
        this.cb = cb;
        setClickable(true);
        setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Toggle.this.checked = !Toggle.this.checked;
                invalidate();
                if (Toggle.this.cb != null) Toggle.this.cb.on(Toggle.this.checked);
            }
        });
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(Ui.dp(getContext(), 52), Ui.dp(getContext(), 32));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        p.setStyle(Paint.Style.FILL);
        p.setColor(checked ? Ui.accent : Ui.stroke);
        c.drawRoundRect(new RectF(0, h * 0.08f, w, h * 0.92f), h * 0.42f, h * 0.42f, p);
        p.setColor(checked ? Ui.accentText : Ui.text2);
        float r = h * 0.30f;
        float cx = checked ? w - h * 0.5f : h * 0.5f;
        c.drawCircle(cx, h / 2f, r, p);
    }
}
