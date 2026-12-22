package com.wakebox.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;

/** What the boxes page asks the main screen to do, plus the name / home dialog. */
class BoxPicker {
    interface Host {
        /** Switch to this box and select this computer (mac may be null). */
        void pick(String boxId, String mac);
        void add();
        void changed();
        /** Use this box and open the "add a computer" form. */
        void addPc(String boxId);
        /** Use this box and open the full form of one computer. */
        void editPc(String boxId, String mac);
        /** Link this box entry to another physical device. */
        void relink(String boxId);
    }

    static String label(Context c, List<Boxes.Box> all, String id) {
        for (int i = 0; i < all.size(); i++) {
            Boxes.Box b = all.get(i);
            if (b.id.equals(id)) return b.name.length() > 0 ? b.name : c.getString(R.string.box_n, i + 1);
        }
        return c.getString(R.string.box_n, 1);
    }

    /** Name the box and say which home it is in. Existing homes are one tap. */
    static void edit(final Context c, final Prefs p, final Host host, final String id) {
        final List<Boxes.Box> all = Boxes.list(p);
        Boxes.Box me = null;
        List<String> homes = new ArrayList<String>();
        for (Boxes.Box b : all) {
            if (b.id.equals(id)) me = b;
            if (b.home.length() > 0 && !homes.contains(b.home)) homes.add(b.home);
        }
        if (me == null) return;
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, 0, pad, 0);
        final EditText name = Ui.input(c, c.getString(R.string.box_name_hint), false);
        name.setText(me.name);
        final EditText home = Ui.input(c, c.getString(R.string.box_home_hint), false);
        home.setText(me.home);
        Ui.add(root, name, 8);
        Ui.add(root, home, 8);
        if (homes.isEmpty()) {
            homes.add(c.getString(R.string.home_house));
            homes.add(c.getString(R.string.home_family));
            homes.add(c.getString(R.string.home_work));
        }
        for (final String h : homes) {
            Ui.add(root, Ui.link(c, h, new View.OnClickListener() {
                public void onClick(View v) {
                    home.setText(h);
                }
            }), 4);
        }
        ScrollView sc = new ScrollView(c);
        sc.addView(root);
        Dlg d = new Dlg(c);
        d.setTitle(c.getString(R.string.box_edit)).setView(sc)
                .setPositiveButton(c.getString(R.string.btn_save), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface x, int w) {
                        Boxes.rename(p, id, name.getText().toString(), home.getText().toString());
                        host.changed();
                    }
                })
                .setNegativeButton(c.getString(R.string.btn_pc_cancel), null);
        d.show();
    }
}
