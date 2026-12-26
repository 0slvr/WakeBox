package com.wakebox.app;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.util.ArrayList;

/** Keyboard and TV remote support: everything tappable can be reached, and the selected item has a frame. */
final class Focus {
    static final String SKIP = "nofocus";

    static void install(Activity a) {
        final View top = a.getWindow().getDecorView();
        final View[] marked = new View[1];
        final GradientDrawable frame = new GradientDrawable();
        final Runnable draw = new Runnable() {
            public void run() {
                View f = top.findFocus();
                if (marked[0] != null) marked[0].getOverlay().remove(frame);
                marked[0] = null;
                if (f == null || f.isInTouchMode() || f instanceof android.widget.ScrollView) return;
                frame.setShape(f instanceof PowerButton ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
                frame.setCornerRadius(Ui.dp(f.getContext(), 12));
                frame.setStroke(Ui.dp(f.getContext(), 3), Ui.text);
                frame.setBounds(f.getScrollX(), f.getScrollY(), f.getScrollX() + f.getWidth(), f.getScrollY() + f.getHeight());
                f.getOverlay().add(frame);
                marked[0] = f;
            }
        };
        ViewTreeObserver o = top.getViewTreeObserver();
        o.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            public void onGlobalLayout() {
                open(top);
                draw.run();
            }
        });
        o.addOnGlobalFocusChangeListener(new ViewTreeObserver.OnGlobalFocusChangeListener() {
            public void onGlobalFocusChanged(View before, View now) {
                draw.run();
            }
        });
        o.addOnTouchModeChangeListener(new ViewTreeObserver.OnTouchModeChangeListener() {
            public void onTouchModeChanged(boolean touch) {
                top.post(draw);
            }
        });
    }

    /** Older Android versions do not let the keyboard reach clickable views unless told to. */
    private static void open(View v) {
        if (v.hasOnClickListeners() && !v.isFocusable() && !SKIP.equals(v.getTag())) v.setFocusable(true);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) open(g.getChildAt(i));
        }
    }

    /** Call before a screen is redrawn: the selection returns to the same place afterwards. */
    static void keep(final ViewGroup root) {
        View f = root.findFocus();
        if (f == null || f.isInTouchMode()) return;
        ArrayList<View> all = new ArrayList<View>();
        root.addFocusables(all, View.FOCUS_DOWN);
        final int at = all.indexOf(f);
        if (at < 0) return;
        root.post(new Runnable() {
            public void run() {
                open(root);
                ArrayList<View> now = new ArrayList<View>();
                root.addFocusables(now, View.FOCUS_DOWN);
                if (!now.isEmpty()) now.get(Math.min(at, now.size() - 1)).requestFocus();
            }
        });
    }
}
