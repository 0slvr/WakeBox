package com.wakebox.app;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;

/** After a suspicious failure, asks once whether the electricity cuts often, and explains what to do. */
class PowerHelp {
    static void maybeAsk(final Activity a, int reason) {
        if (reason != Waker.R_PC_DOWN && reason != Waker.R_LINK_LOST && reason != Waker.R_BOX_LOST) return;
        final SharedPreferences sp = a.getSharedPreferences("wakebox_boot", Context.MODE_PRIVATE);
        if (sp.getBoolean("askedPower", false) || a.isFinishing()) return;
        new Dlg(a).setMessage(a.getString(R.string.power_ask))
                .setNegativeButton(a.getString(R.string.power_no), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        sp.edit().putBoolean("askedPower", true).apply();
                    }
                })
                .setPositiveButton(a.getString(R.string.power_yes), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        sp.edit().putBoolean("askedPower", true).apply();
                        new Dlg(a).setMessage(a.getString(R.string.power_help))
                                .setPositiveButton(a.getString(android.R.string.ok), null).show();
                    }
                }).show();
    }
}
