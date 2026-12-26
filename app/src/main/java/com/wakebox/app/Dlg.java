package com.wakebox.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Build;
import android.view.ContextThemeWrapper;
import android.widget.Button;

/** AlertDialog that follows the app's theme, card shape and accent color. */
class Dlg extends AlertDialog.Builder {
    Dlg(Context c) {
        super(themed(alive(c)));
    }

    /** A dialog asked for by a screen that has since been rebuilt goes to the new one. */
    private static Context alive(Context c) {
        if (android.os.Build.VERSION.SDK_INT >= 17 && c instanceof android.app.Activity && ((android.app.Activity) c).isDestroyed()
                && MainBase.current != null) return MainBase.current;
        return c;
    }

    static Context themed(Context c) {
        int theme;
        if (Build.VERSION.SDK_INT >= 21) {
            theme = Ui.dark ? android.R.style.Theme_Material_Dialog_Alert
                    : android.R.style.Theme_Material_Light_Dialog_Alert;
        } else {
            theme = Ui.dark ? android.R.style.Theme_Holo_Dialog : android.R.style.Theme_Holo_Light_Dialog;
        }
        return new ContextThemeWrapper(c, theme);
    }

    @Override
    public AlertDialog show() {
        AlertDialog d;
        try {
            d = super.show();
        } catch (android.view.WindowManager.BadTokenException e) {
            return super.create();   // the screen is closed: nothing to show it on
        }
        d.getWindow().setBackgroundDrawable(Ui.rounded(getContext(), Ui.card, 20, Ui.stroke, Ui.dark ? 0 : 1));
        int[] ids = {DialogInterface.BUTTON_POSITIVE, DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_NEUTRAL};
        for (int id : ids) {
            Button b = d.getButton(id);
            if (b != null) {
                b.setAllCaps(false);
                b.setTextColor(Ui.accent);
            }
        }
        return d;
    }
}
