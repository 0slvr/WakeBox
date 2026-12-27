package com.wakebox.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colours and small view factories for the modern look (dark by default). */
public class Ui {
    public static boolean dark = true;
    public static final int[] ACCENTS = {0xFF60CDFF, 0xFF60A5FA, 0xFFA78BFA, 0xFFF472B6, 0xFFFB923C, 0xFFFACC15, 0xFF4ADE80, 0xFFF87171};
    public static int bg, card, card2, text, text2, accent, accentText, danger, warn, ok, stroke;

    /** Edge-to-edge (forced from targetSdk 35): keeps this view's content clear of the system bars and cutouts. */
    public static void insets(final View v, final boolean top, final boolean bottom) {
        if (Build.VERSION.SDK_INT < 20) return;
        final int l = v.getPaddingLeft(), t = v.getPaddingTop(), r = v.getPaddingRight(), b = v.getPaddingBottom();
        v.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @SuppressWarnings("deprecation")
            public android.view.WindowInsets onApplyWindowInsets(View view, android.view.WindowInsets in) {
                int il, it, ir, ib;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets x = in.getInsets(android.view.WindowInsets.Type.systemBars()
                            | android.view.WindowInsets.Type.displayCutout());
                    il = x.left; it = x.top; ir = x.right; ib = x.bottom;
                } else {
                    il = in.getSystemWindowInsetLeft(); it = in.getSystemWindowInsetTop();
                    ir = in.getSystemWindowInsetRight(); ib = in.getSystemWindowInsetBottom();
                }
                view.setPadding(l + il, t + (top ? it : 0), r + ir, b + (bottom ? ib : 0));
                return in;
            }
        });
        v.requestApplyInsets();
    }

    public interface Pick {
        void on(int index);
    }

    public static void init(Context c) {
        String t = new Prefs(c).theme();
        if ("light".equals(t)) {
            dark = false;
        } else if ("system".equals(t)) {
            int m = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            dark = (m == Configuration.UI_MODE_NIGHT_YES);
        } else {
            dark = true;
        }
        if (dark) {
            bg = 0xFF202020; card = 0xFF121212; card2 = 0xFF1E1E1E;
            text = 0xFFF0F0F0; text2 = 0xFFC5C5C5;
            accent = 0xFF60CDFF; accentText = 0xFF00131F;
            danger = 0xFFFF6B6B; warn = 0xFFFFB454; ok = 0xFF4ADE80; stroke = 0xFF2E2E2E;
        } else {
            bg = 0xFFF3F3F3; card = 0xFFFFFFFF; card2 = 0xFFEAEAEA;
            text = 0xFF1B1B1B; text2 = 0xFF5D5D5D;
            accent = 0xFF005FB8; accentText = 0xFFFFFFFF;
            danger = 0xFFD93F3F; warn = 0xFFC77700; ok = 0xFF1E9E52; stroke = 0xFFDEDEDE;
        }
        int ai = new Prefs(c).accent();
        if (ai < 0 || ai >= ACCENTS.length) ai = 0;
        accent = dark ? ACCENTS[ai] : ai == 0 ? 0xFF005FB8 : shade(ACCENTS[ai], 0.72f);
        double lum = (0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)) / 255.0;
        accentText = lum > 0.55 ? 0xFF10141A : 0xFFFFFFFF;
    }

    /** The colour the screen fades to at the bottom. */
    public static int bgEnd() {
        return dark ? 0xFF050505 : 0xFFE4E4E4;
    }

    public static GradientDrawable backdrop() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{bg, bgEnd()});
    }

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static int shade(int color, float f) {
        if (color == 0) return 0;
        int r = (int) (Color.red(color) * f);
        int g = (int) (Color.green(color) * f);
        int b = (int) (Color.blue(color) * f);
        return Color.argb(Color.alpha(color), r, g, b);
    }

    public static GradientDrawable rounded(Context c, int color, float radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    /** A hairline along the bottom and nothing else. */
    public static Drawable underline(Context c) {
        final Paint p = new Paint();
        p.setColor(stroke);
        final int h = dp(c, 1);
        return new Drawable() {
            @Override
            public void draw(Canvas canvas) {
                android.graphics.Rect b = getBounds();
                canvas.drawRect(b.left, b.bottom - h, b.right, b.bottom, p);
            }

            @Override
            public void setAlpha(int alpha) {
                p.setAlpha(alpha);
            }

            @Override
            public void setColorFilter(ColorFilter filter) {
                p.setColorFilter(filter);
            }

            @Override
            public int getOpacity() {
                return PixelFormat.TRANSLUCENT;
            }
        };
    }

    public static void setBg(View v, Drawable d) {
        v.setBackground(d);
    }

    public static void add(LinearLayout parent, View v, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(parent.getContext(), topDp);
        parent.addView(v, lp);
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(c, 4), dp(c, 14), dp(c, 4), dp(c, 14));
        setBg(l, underline(c));
        return l;
    }

    public static TextView tv(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        // align by the app language, not by the first letter (Latin names in Arabic)
        if (Build.VERSION.SDK_INT >= 17) t.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static boolean rtl(Context c) {
        return Build.VERSION.SDK_INT >= 17
                && c.getResources().getConfiguration().getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    /** A list card: rows separated by hairlines (settings, lists). Add rows with addRow. */
    public static LinearLayout group(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        setBg(l, underline(c));
        return l;
    }

    public static void addRow(LinearLayout group, View row) {
        Context c = group.getContext();
        if (group.getChildCount() > 0) {
            View line = new View(c);
            line.setBackgroundColor(stroke);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
            lp.leftMargin = dp(c, 4);
            lp.rightMargin = dp(c, 4);
            group.addView(line, lp);
        }
        group.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** One list row: title, optional grey line under it, and a chevron when it can be tapped. */
    public static LinearLayout row(Context c, String title, String sub, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 4), dp(c, 14), dp(c, 4), dp(c, 14));
        row.setMinimumHeight(dp(c, 64));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(tv(c, title, 16, text, false));
        if (sub != null && sub.length() > 0) {
            TextView d = tv(c, sub, 13, text2, false);
            d.setLineSpacing(0, 1.15f);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dl.topMargin = dp(c, 3);
            col.addView(d, dl);
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (l != null) {
            row.addView(Glyph.view(c, rtl(c) ? Glyph.LEFT : Glyph.RIGHT, text2, 0, 20),
                    new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)));
            pressable(row);
            row.setOnClickListener(l);
        }
        return row;
    }

    /** Transparent background that turns grey while the finger is down (rows, text actions inside a list card). */
    public static void pressable(View v) {
        Context c = v.getContext();
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, rounded(c, card2, 0, 0, 0));
        sld.addState(new int[]{}, rounded(c, 0, 0, 0, 0));
        setBg(v, sld);
    }

    /** Rounded pill used to pick one item from a short row (for example the computer to wake). */
    public static TextView chip(Context c, String s, boolean selected, View.OnClickListener l) {
        TextView t = tv(c, s, 15, selected ? accentText : text, true);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(dp(c, 18), dp(c, 11), dp(c, 18), dp(c, 11));
        setBg(t, rounded(c, selected ? accent : 0, 6, stroke, selected ? 0 : 1));
        t.setOnClickListener(l);
        return t;
    }

    /** Rows of round colour choices; the selected one has a ring and a tick. */
    public static LinearLayout swatches(Context c, int selected, final Pick cb) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int perRow = 4;
        for (int r = 0; r * perRow < ACCENTS.length; r++) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < perRow; k++) {
                final int idx = r * perRow + k;
                FrameLayout cell = new FrameLayout(c);
                if (idx < ACCENTS.length) {
                    int col = dark ? ACCENTS[idx] : idx == 0 ? 0xFF005FB8 : shade(ACCENTS[idx], 0.72f);
                    TextView d = new TextView(c);
                    d.setGravity(Gravity.CENTER);
                    d.setTextSize(18);
                    d.setTypeface(Typeface.DEFAULT_BOLD);
                    d.setTextColor((0.299 * Color.red(col) + 0.587 * Color.green(col) + 0.114 * Color.blue(col)) / 255.0 > 0.55 ? 0xFF10141A : 0xFFFFFFFF);
                    boolean on = idx == selected;
                    d.setText(on ? "\u2713" : "");
                    GradientDrawable g = new GradientDrawable();
                    g.setShape(GradientDrawable.OVAL);
                    g.setColor(col);
                    if (on) g.setStroke(dp(c, 3), text);
                    d.setBackground(g);
                    d.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) {
                            if (cb != null) cb.on(idx);
                        }
                    });
                    cell.addView(d, new FrameLayout.LayoutParams(dp(c, 46), dp(c, 46), Gravity.CENTER));
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(c, 58), 1f);
                row.addView(cell, lp);
            }
            box.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return box;
    }

    /** Quiet text action: no box around it. */
    public static TextView link(Context c, String s, View.OnClickListener l) {
        TextView t = tv(c, s, 14, accent, true);
        t.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
        t.setOnClickListener(l);
        return t;
    }

    /** A row with a title (and optional description) on one side and an on/off switch on the other. */
    public static LinearLayout switchRow(Context c, String title, String desc, boolean on, Toggle.OnChange cb) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(tv(c, title, 16, text, false));
        if (desc != null && desc.length() > 0) {
            TextView d = tv(c, desc, 13, text2, false);
            d.setLineSpacing(0, 1.15f);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dl.topMargin = dp(c, 4);
            col.addView(d, dl);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl.rightMargin = dp(c, 14);
        if (Build.VERSION.SDK_INT >= 17) cl.setMarginEnd(dp(c, 14));
        row.addView(col, cl);
        row.addView(new Toggle(c, on, cb));
        return row;
    }

    /** style: 0 = primary, 1 = tonal, 2 = danger outline. */
    public static Button button(Context c, String s, int style) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(c, 48));
        b.setMinimumHeight(dp(c, 48));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        int fill, txt, strokeC = 0, strokeW = 0;
        if (style == 0) {
            fill = accent; txt = accentText;
        } else if (style == 1) {
            fill = 0; txt = text; strokeC = stroke; strokeW = 1;
        } else {
            fill = 0; txt = danger; strokeC = danger; strokeW = 1;
        }
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, rounded(c, style == 2 ? shade(danger, 0.3f) : style == 1 ? card2 : shade(fill, 0.85f), 6, strokeC, strokeW));
        sld.addState(new int[]{}, rounded(c, fill, 6, strokeC, strokeW));
        setBg(b, sld);
        b.setTextColor(txt);
        if (Build.VERSION.SDK_INT >= 21) b.setStateListAnimator(null);
        return b;
    }

    public static EditText input(Context c, String hint, boolean password) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(16);
        e.setTextColor(text);
        e.setHintTextColor(text2);
        int p = dp(c, 16);
        e.setPadding(p, p, p, p);
        setBg(e, rounded(c, 0, 6, stroke, 1));
        if (password) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        return e;
    }

    public static LinearLayout segmented(final Context c, String[] labels, int selected, final Pick cb) {
        final LinearLayout row = new LinearLayout(c);
        final boolean stack = labels.length > 3;
        row.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        int pad = dp(c, 4);
        row.setPadding(pad, pad, pad, pad);
        setBg(row, rounded(c, 0, 8, stroke, 1));
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = new TextView(c);
            t.setText(labels[i]);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(14);
            t.setPadding(dp(c, 6), dp(c, 12), dp(c, 6), dp(c, 12));
            row.addView(t, stack
                    ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            t.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    styleSeg(c, row, idx);
                    if (cb != null) cb.on(idx);
                }
            });
        }
        styleSeg(c, row, selected);
        return row;
    }

    private static void styleSeg(Context c, LinearLayout row, int sel) {
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView t = (TextView) row.getChildAt(i);
            if (i == sel) {
                setBg(t, rounded(c, accent, 6, 0, 0));
                t.setTextColor(accentText);
                t.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                t.setBackgroundColor(0);
                t.setTextColor(text2);
                t.setTypeface(Typeface.DEFAULT);
            }
        }
    }
}
