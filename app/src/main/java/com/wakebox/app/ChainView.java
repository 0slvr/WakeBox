package com.wakebox.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * Phone → Home box → PC, with the state of each link.
 * Link states: 0 = idle, 1 = working, 2 = ok, 3 = failed.
 * It shows why no IP address is needed: the phone talks to a device in the home, and that device talks to the PC.
 */
public class ChainView extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int segA = 0;
    private int segB = 0;
    private String lPhone = "", lBox = "", lPc = "", lNet = "", lLan = "";

    public ChainView(Context c) {
        super(c);
    }

    public void setLabels(String phone, String box, String pc, String net, String lan) {
        lPhone = phone; lBox = box; lPc = pc; lNet = net; lLan = lan;
        invalidate();
    }

    public void setStates(int a, int b) {
        segA = a;
        segB = b;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int h = Ui.dp(getContext(), 112);
        setMeasuredDimension(resolveSize(Ui.dp(getContext(), 300), wSpec), h);
    }

    private int segColor(int s) {
        if (s == 1) return Ui.warn;
        if (s == 2) return Ui.ok;
        if (s == 3) return Ui.danger;
        return Ui.stroke;
    }

    private float sp(float v) {
        return v * getResources().getDisplayMetrics().scaledDensity;
    }

    private float dp(float v) {
        return Ui.dp(getContext(), v);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float x1 = w * 0.16f, x2 = w * 0.5f, x3 = w * 0.84f;
        float cy = dp(40);
        float nr = dp(24);

        // links
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(dp(3));
        for (int i = 0; i < 2; i++) {
            int s = i == 0 ? segA : segB;
            p.setColor(segColor(s));
            p.setPathEffect(s == 1 ? new DashPathEffect(new float[]{dp(6), dp(6)}, 0) : null);
            float a = (i == 0 ? x1 : x2) + nr + dp(4);
            float b = (i == 0 ? x2 : x3) - nr - dp(4);
            c.drawLine(a, cy, b, cy, p);
        }
        p.setPathEffect(null);

        // link labels
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(sp(11));
        p.setColor(Ui.text2);
        c.drawText(lNet, (x1 + x2) / 2f, cy - dp(9), p);
        c.drawText(lLan, (x2 + x3) / 2f, cy - dp(9), p);

        // nodes
        drawNode(c, x1, cy, nr, Ui.accent);
        drawNode(c, x2, cy, nr, segA == 2 ? Ui.ok : (segA == 3 ? Ui.danger : Ui.stroke));
        drawNode(c, x3, cy, nr, segB == 2 ? Ui.ok : (segB == 3 ? Ui.danger : Ui.stroke));

        // icons
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(2));
        p.setColor(Ui.text);
        // phone
        c.drawRoundRect(new RectF(x1 - dp(7), cy - dp(11), x1 + dp(7), cy + dp(11)), dp(3), dp(3), p);
        c.drawLine(x1 - dp(2), cy + dp(7), x1 + dp(2), cy + dp(7), p);
        // home box
        Path house = new Path();
        house.moveTo(x2 - dp(11), cy + dp(1));
        house.lineTo(x2, cy - dp(10));
        house.lineTo(x2 + dp(11), cy + dp(1));
        c.drawPath(house, p);
        c.drawRect(x2 - dp(8), cy, x2 + dp(8), cy + dp(10), p);
        // PC
        c.drawRoundRect(new RectF(x3 - dp(11), cy - dp(9), x3 + dp(11), cy + dp(5)), dp(2), dp(2), p);
        c.drawLine(x3, cy + dp(5), x3, cy + dp(10), p);
        c.drawLine(x3 - dp(6), cy + dp(10), x3 + dp(6), cy + dp(10), p);

        // node labels
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(sp(12));
        p.setColor(Ui.text);
        float ly = cy + nr + dp(18);
        c.drawText(lPhone, x1, ly, p);
        c.drawText(lBox, x2, ly, p);
        c.drawText(lPc, x3, ly, p);
    }

    private void drawNode(Canvas c, float x, float y, float r, int ring) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.card2);
        c.drawCircle(x, y, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(2));
        p.setColor(ring);
        c.drawCircle(x, y, r, p);
    }
}
