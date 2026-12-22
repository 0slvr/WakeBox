package com.wakebox.app;

import android.app.Activity;
import android.widget.LinearLayout;

/** Play build: Google Play handles updates, so this does nothing. */
class Updater {
    static void check(Activity a, boolean manual) {}
    static void resume(Activity a) {}
    static android.view.View banner(Activity a) { return null; }
    static void addRow(Activity a, LinearLayout group) {}
}
