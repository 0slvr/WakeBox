package com.wakebox.app;

import android.app.Dialog;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** A panel of actions that comes up from the bottom of the screen. */
class Sheet {
    private final Context c;
    private final Dialog d;
    private final LinearLayout body, group;

    Sheet(Context c, String title, String sub) {
        this.c = c;
        d = new Dialog(Dlg.themed(c));
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        body = new LinearLayout(c);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        body.setPadding(pad, Ui.dp(c, 10), pad, Ui.dp(c, 24));
        Ui.setBg(body, Ui.rounded(c, Ui.bg, 28, Ui.stroke, 1));
        View handle = new View(c);
        Ui.setBg(handle, Ui.rounded(c, Ui.stroke, 3, 0, 0));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 5));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        body.addView(handle, hp);
        Ui.add(body, Ui.tv(c, title, 20, Ui.text, true), 16);
        if (sub != null) Ui.add(body, Ui.tv(c, sub, 13, Ui.text2, false), 2);
        group = Ui.group(c);
        Ui.add(body, group, 14);
    }

    /** Free content under the title, above the action rows. */
    void view(View v) { Ui.add(body, v, 14); }

    void dismiss() { d.dismiss(); }

    Sheet add(String title, String sub, final Runnable r) {
        return row(title, sub, Ui.text, r);
    }

    Sheet danger(String title, final Runnable r) {
        return row(title, null, Ui.danger, r);
    }

    private Sheet row(String title, String sub, int color, final Runnable r) {
        LinearLayout row = Ui.row(c, title, sub, new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
                r.run();
            }
        });
        ((TextView) ((LinearLayout) row.getChildAt(0)).getChildAt(0)).setTextColor(color);
        Ui.addRow(group, row);
        return this;
    }

    void show() {
        if (d.isShowing()) return;
        if (group.getChildCount() == 0) group.setVisibility(View.GONE);
        ScrollView sc = new ScrollView(c);
        sc.addView(body);
        d.setContentView(sc);
        d.show();
        Window w = d.getWindow();
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.BOTTOM);
    }
}
