package com.wakebox.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Drawn pictures for the setup guide: small copies of the BIOS, Windows and router screens
 * with the thing to change circled in amber. Drawn in code, so they need no image files and stay sharp.
 */
public class GuideArt extends View {
    public static final int BIOS_WOL = 0;
    public static final int BIOS_ERP = 1;
    public static final int WIN_FAST = 2;
    public static final int WIN_WAKE = 3;
    public static final int WIN_MAGIC = 4;
    public static final int CABLE = 5;
    public static final int MAC = 6;
    public static final int ROUTER = 7;
    public static final int TEST = 8;

    private static final int AMBER = 0xFFFFB300;
    private static final float H = 58f;   // the picture is 100 units wide and 58 high

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int type;
    private float u;

    public GuideArt(Context c, int type) {
        super(c);
        this.type = type;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, (int) (width * H / 100f));
    }

    // ---------------- small drawing helpers (all sizes in units of 1/100 of the width) ----------------

    private void rr(Canvas c, float l, float t, float r, float b, float rad, int fill) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(fill);
        c.drawRoundRect(new RectF(l * u, t * u, r * u, b * u), rad * u, rad * u, p);
    }

    private void ring(Canvas c, float l, float t, float r, float b, float rad, int col, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw * u);
        p.setColor(col);
        c.drawRoundRect(new RectF(l * u, t * u, r * u, b * u), rad * u, rad * u, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void hi(Canvas c, float l, float t, float r, float b) {
        ring(c, l, t, r, b, 1.5f, AMBER, 0.9f);
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2, int col, float sw) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(sw * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(col);
        c.drawLine(x1 * u, y1 * u, x2 * u, y2 * u, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void txt(Canvas c, String s, float x, float y, float size, int col, boolean bold, boolean right, boolean mono) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        p.setTextSize(size * u);
        p.setTypeface(mono ? Typeface.MONOSPACE : (bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT));
        p.setTextAlign(right ? Paint.Align.RIGHT : Paint.Align.LEFT);
        c.drawText(s, x * u, y * u, p);
    }

    private void txt(Canvas c, String s, float x, float y, float size, int col, boolean bold) {
        txt(c, s, x, y, size, col, bold, false, false);
    }

    private void tick(Canvas c, float x, float y, float s, int col) {
        line(c, x + 0.2f * s, y + 0.52f * s, x + 0.42f * s, y + 0.74f * s, col, 0.7f);
        line(c, x + 0.42f * s, y + 0.74f * s, x + 0.82f * s, y + 0.28f * s, col, 0.7f);
    }

    /** A Windows-style check box. */
    private void box(Canvas c, float x, float y, float s, boolean on) {
        if (on) {
            rr(c, x, y, x + s, y + s, 0.6f, 0xFF0067C0);
            tick(c, x, y, s, 0xFFFFFFFF);
        } else {
            rr(c, x, y, x + s, y + s, 0.6f, 0xFFFFFFFF);
            ring(c, x, y, x + s, y + s, 0.6f, 0xFF7A7A7A, 0.4f);
        }
    }

    private void arrowRight(Canvas c, float x1, float y, float x2, int col) {
        line(c, x1, y, x2 - 2f, y, col, 1.2f);
        Path h = new Path();
        h.moveTo(x2 * u, y * u);
        h.lineTo((x2 - 3.2f) * u, (y - 2.2f) * u);
        h.lineTo((x2 - 3.2f) * u, (y + 2.2f) * u);
        h.close();
        p.setStyle(Paint.Style.FILL);
        p.setColor(col);
        c.drawPath(h, p);
    }

    private void monitor(Canvas c, float l, float t, float r, float b, int screen) {
        rr(c, l, t, r, b, 1.8f, 0xFF39465A);
        rr(c, l + 1.6f, t + 1.6f, r - 1.6f, b - 1.6f, 0.8f, screen);
        float mid = (l + r) / 2f;
        rr(c, mid - 2f, b, mid + 2f, b + 4f, 0.4f, 0xFF39465A);
        rr(c, mid - 6f, b + 4f, mid + 6f, b + 5.6f, 0.8f, 0xFF39465A);
    }

    // ---------------- window frames ----------------

    private void windowsFrame(Canvas c, String title) {
        rr(c, 4, 3, 96, 55, 1.8f, 0xFFF3F3F3);
        rr(c, 4, 3, 96, 10.5f, 1.8f, 0xFFFFFFFF);
        txt(c, title, 7, 8.2f, 3.3f, 0xFF222222, false);
        txt(c, "\u2014   \u25A1   \u2715", 93, 8.2f, 3.1f, 0xFF444444, false, true, false);
    }

    private void biosFrame(Canvas c, String title, String[] labels, String[] vals, int hiIdx) {
        rr(c, 4, 3, 96, 55, 1.8f, 0xFF0A1B33);
        rr(c, 4, 3, 96, 10.5f, 1.8f, 0xFF123A6B);
        txt(c, title, 7, 8.2f, 3.4f, 0xFFFFFFFF, true);
        for (int i = 0; i < labels.length; i++) {
            float y0 = 14.5f + i * 10f;
            boolean on = i == hiIdx;
            if (on) rr(c, 6, y0, 94, y0 + 8, 1f, 0xFF1D4E89);
            txt(c, labels[i], 9, y0 + 5.4f, 3.6f, on ? 0xFFFFFFFF : 0xFFB9CFEA, on);
            txt(c, "[" + vals[i] + "]", 91, y0 + 5.4f, 3.6f, on ? 0xFFFFD54F : 0xFF86A9D6, on, true, false);
        }
        if (hiIdx >= 0) hi(c, 5, 14.5f + hiIdx * 10f - 0.8f, 95, 14.5f + hiIdx * 10f + 8.8f);
    }

    // ---------------- the pictures ----------------

    @Override
    protected void onDraw(Canvas c) {
        u = getWidth() / 100f;
        if (u <= 0) return;
        rr(c, 0, 0, 100, H, 2.5f, Ui.bg);
        switch (type) {
            case BIOS_WOL:
                biosFrame(c, "BIOS  \u00B7  Power Management",
                        new String[]{"CPU Fan Control", "Wake on LAN", "USB Wake", "Boot Delay"},
                        new String[]{"Auto", "Enabled", "Disabled", "0 s"}, 1);
                break;
            case BIOS_ERP:
                biosFrame(c, "BIOS  \u00B7  Power Management",
                        new String[]{"Restore AC Power Loss", "ErP / EuP Ready", "Wake on LAN", "USB Wake"},
                        new String[]{"Last State", "Disabled", "Enabled", "Disabled"}, 1);
                break;
            case WIN_FAST:
                windowsFrame(c, "System Settings");
                txt(c, "Shutdown settings", 8, 19, 3.8f, 0xFF222222, true);
                box(c, 9, 23.5f, 4.6f, false);
                txt(c, "Turn on fast startup (recommended)", 17, 27.4f, 3.1f, 0xFF222222, true);
                hi(c, 6.5f, 21.8f, 93.5f, 30.6f);
                box(c, 9, 34, 4.6f, true);
                txt(c, "Sleep", 17, 37.9f, 3.1f, 0xFF555555, false);
                box(c, 9, 44, 4.6f, false);
                txt(c, "Hibernate", 17, 47.9f, 3.1f, 0xFF555555, false);
                break;
            case WIN_WAKE:
                windowsFrame(c, "Ethernet Properties");
                txt(c, "General", 8, 17, 3.1f, 0xFF555555, false);
                txt(c, "Advanced", 25, 17, 3.1f, 0xFF555555, false);
                txt(c, "Power Management", 44, 17, 3.1f, 0xFF0067C0, true);
                line(c, 43, 19, 78, 19, 0xFF0067C0, 0.6f);
                box(c, 9, 24, 4.4f, false);
                txt(c, "Allow the computer to turn off this device", 16.5f, 27.6f, 2.9f, 0xFF777777, false);
                box(c, 9, 34, 4.4f, true);
                txt(c, "Allow this device to wake the computer", 16.5f, 37.6f, 2.9f, 0xFF222222, true);
                hi(c, 6.5f, 32.2f, 93.5f, 40.6f);
                box(c, 9, 44, 4.4f, true);
                txt(c, "Only allow a magic packet to wake the computer", 16.5f, 47.6f, 2.9f, 0xFF222222, true);
                hi(c, 6.5f, 42.2f, 93.5f, 50.6f);
                break;
            case WIN_MAGIC:
                windowsFrame(c, "Ethernet Properties");
                txt(c, "General", 8, 17, 3.1f, 0xFF555555, false);
                txt(c, "Advanced", 25, 17, 3.1f, 0xFF0067C0, true);
                line(c, 24, 19, 41, 19, 0xFF0067C0, 0.6f);
                txt(c, "Power Management", 46, 17, 3.1f, 0xFF555555, false);
                rr(c, 7, 22, 52, 52, 0.8f, 0xFFFFFFFF);
                ring(c, 7, 22, 52, 52, 0.8f, 0xFFBDBDBD, 0.4f);
                String[] props = {"Speed & Duplex", "Wake on Magic Packet", "Wake on pattern match", "Flow Control"};
                for (int i = 0; i < props.length; i++) {
                    float y0 = 24 + i * 6.8f;
                    if (i == 1) rr(c, 8, y0, 51, y0 + 5.8f, 0.5f, 0xFFCCE4F7);
                    txt(c, props[i], 10, y0 + 4.1f, 2.9f, 0xFF222222, i == 1);
                }
                txt(c, "Value:", 56, 26, 3.1f, 0xFF555555, false);
                rr(c, 56, 28, 92, 36, 0.8f, 0xFFFFFFFF);
                ring(c, 56, 28, 92, 36, 0.8f, 0xFF7A7A7A, 0.4f);
                txt(c, "Enabled", 58.5f, 33.4f, 3.3f, 0xFF222222, true);
                txt(c, "\u25BE", 90, 33.4f, 3.3f, 0xFF222222, false, true, false);
                hi(c, 55, 27f, 93, 37f);
                break;
            case CABLE:
                monitor(c, 8, 16, 34, 36, 0xFF0E1621);
                rr(c, 64, 31, 94, 43, 2f, 0xFF39465A);
                for (int i = 0; i < 3; i++) {
                    p.setColor(Ui.ok);
                    c.drawCircle((70 + i * 5.5f) * u, 37 * u, 1.1f * u, p);
                }
                line(c, 68, 31, 66, 21, 0xFF39465A, 1.2f);
                line(c, 90, 31, 92, 21, 0xFF39465A, 1.2f);
                // the cable
                line(c, 21, 41.5f, 21, 49, AMBER, 1.5f);
                line(c, 21, 49, 79, 49, AMBER, 1.5f);
                line(c, 79, 49, 79, 43, AMBER, 1.5f);
                txt(c, "LAN cable", 36, 54.5f, 3.3f, AMBER, true);
                // no Wi-Fi
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(0.9f * u);
                p.setColor(0xFF7B8798);
                for (int i = 1; i <= 3; i++) {
                    float r = i * 3.4f;
                    c.drawArc(new RectF((49 - r) * u, (26 - r) * u, (49 + r) * u, (26 + r) * u), -135, 90, false, p);
                }
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(49 * u, 26 * u, 0.9f * u, p);
                line(c, 43, 12, 55, 26, Ui.danger, 1.2f);
                line(c, 55, 12, 43, 26, Ui.danger, 1.2f);
                txt(c, "Wi-Fi", 40, 33, 3.1f, 0xFF7B8798, false);
                break;
            case MAC:
                rr(c, 4, 3, 96, 55, 1.8f, 0xFF0C0C0C);
                rr(c, 4, 3, 96, 10.5f, 1.8f, 0xFF2B2B2B);
                txt(c, "Command Prompt", 7, 8.2f, 3.3f, 0xFFFFFFFF, false);
                txt(c, "C:\\Users\\me> ipconfig /all", 7, 17.5f, 3f, 0xFFCCCCCC, false, false, true);
                txt(c, "Ethernet adapter Ethernet:", 7, 25.5f, 3f, 0xFFCCCCCC, false, false, true);
                txt(c, "  Description . . . : Realtek PCIe GbE", 7, 33.5f, 3f, 0xFF8A8A8A, false, false, true);
                txt(c, "  Physical Address. : 08-BF-B8-15-2F-24", 7, 41.5f, 3f, 0xFFFFD54F, true, false, true);
                hi(c, 5.5f, 37.6f, 94.5f, 44.6f);
                txt(c, "  DHCP Enabled. . . : Yes", 7, 49.5f, 3f, 0xFF8A8A8A, false, false, true);
                break;
            case ROUTER:
                windowsFrame(c, "Router  \u00B7  DHCP reservation");
                txt(c, "Device", 9, 18, 3f, 0xFF777777, true);
                txt(c, "IP address", 38, 18, 3f, 0xFF777777, true);
                txt(c, "my pc", 9, 28.4f, 3.2f, 0xFF222222, true);
                txt(c, "192.168.31.98", 38, 28.4f, 3.2f, 0xFF222222, true);
                rr(c, 71, 24, 91, 30.5f, 3.2f, Ui.ok);
                txt(c, "Reserved", 74.2f, 28.5f, 2.9f, 0xFFFFFFFF, true);
                hi(c, 6.5f, 22.2f, 93.5f, 32.2f);
                txt(c, "phone", 9, 39.4f, 3.2f, 0xFF555555, false);
                txt(c, "192.168.31.54", 38, 39.4f, 3.2f, 0xFF555555, false);
                txt(c, "tv", 9, 49.4f, 3.2f, 0xFF555555, false);
                txt(c, "192.168.31.61", 38, 49.4f, 3.2f, 0xFF555555, false);
                break;
            case TEST:
                rr(c, 9, 9, 29, 49, 3.5f, 0xFF39465A);
                rr(c, 11, 13, 27, 45, 1.8f, 0xFF0E1621);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.1f * u);
                p.setColor(Ui.ok);
                c.drawCircle(19 * u, 31 * u, 4.2f * u, p);
                p.setStyle(Paint.Style.FILL);
                line(c, 19, 25.5f, 19, 30, Ui.ok, 1.1f);
                arrowRight(c, 33, 29, 56, Ui.accent);
                monitor(c, 61, 14, 91, 36, 0xFF0E1621);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Ui.ok);
                c.drawCircle(76 * u, 25 * u, 6.5f * u, p);
                tick(c, 69.5f, 18.5f, 13f, 0xFFFFFFFF);
                txt(c, "Test at home", 40, 54, 3.4f, Ui.text2, true);
                break;
            default:
                break;
        }
    }
}
