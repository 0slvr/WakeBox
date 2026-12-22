package com.wakebox.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The "where and what do I wake" list: grouped by home, one tap picks the computer and its box. */
class BoxPicker {
    interface Host {
        /** Switch to this box and select this computer (mac may be null). */
        void pick(String boxId, String mac);
        void add();
        void changed();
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

    static void show(final Context c, final Prefs p, final Host host) {
        final List<Boxes.Box> all = Boxes.list(p);
        final String cur = Boxes.currentId(p);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        root.setPadding(pad, 0, pad, pad);
        final AlertDialog[] dlg = new AlertDialog[1];

        Map<String, List<Boxes.Box>> homes = new LinkedHashMap<String, List<Boxes.Box>>();
        for (Boxes.Box b : all) {
            if (!homes.containsKey(b.home)) homes.put(b.home, new ArrayList<Boxes.Box>());
            homes.get(b.home).add(b);
        }
        for (Map.Entry<String, List<Boxes.Box>> h : homes.entrySet()) {
            String title = h.getKey().length() > 0 ? h.getKey() : (homes.size() > 1 ? c.getString(R.string.box_no_home) : "");
            if (title.length() > 0) Ui.add(root, Ui.tv(c, title, 15, Ui.text, true), 14);
            LinearLayout group = Ui.group(c);
            // the same computer behind two boxes of one home is shown once
            LinkedHashMap<String, List<Boxes.Box>> byPc = new LinkedHashMap<String, List<Boxes.Box>>();
            LinkedHashMap<String, String> names = new LinkedHashMap<String, String>();
            for (Boxes.Box b : h.getValue()) {
                String mine = h.getKey().length() > 0 ? "" : b.id;   // boxes without a home are never merged
                if (b.pcs.isEmpty()) {
                    byPc.put(b.id + "|", one(b));
                    names.put(b.id + "|", c.getString(R.string.box_no_pc));
                }
                for (Pc pc : b.pcs) {
                    String k = mine + "|" + pc.mac;
                    if (!byPc.containsKey(k)) {
                        byPc.put(k, new ArrayList<Boxes.Box>());
                        names.put(k, pc.name);
                    }
                    byPc.get(k).add(b);
                }
            }
            for (Map.Entry<String, List<Boxes.Box>> e : byPc.entrySet()) {
                Boxes.Box use = e.getValue().get(0);
                for (Boxes.Box b : e.getValue()) if (b.id.equals(cur)) use = b;
                final String id = use.id;
                String k = e.getKey();
                final String mac = k.endsWith("|") ? null : k.substring(k.indexOf('|') + 1);
                boolean on = id.equals(cur) && (mac == null || mac.equals(p.mac()));
                String sub = e.getValue().size() > 1 ? c.getString(R.string.box_many, e.getValue().size())
                        : label(c, all, id);
                LinearLayout row = Ui.row(c, names.get(k), sub, new View.OnClickListener() {
                    public void onClick(View v) {
                        dlg[0].dismiss();
                        host.pick(id, mac);
                    }
                });
                // same selected / not selected mark as the computer list on the home screen
                TextView mark = Ui.tv(c, "", 18, Ui.text2, false);
                Icons.set(mark, on ? Icons.SELECTED : Icons.EMPTY, on ? Ui.accent : Ui.text2);
                row.addView(mark, 0, new LinearLayout.LayoutParams(Ui.dp(c, 30), LinearLayout.LayoutParams.WRAP_CONTENT));
                Ui.addRow(group, row);
            }
            Ui.add(root, group, 8);
        }

        LinearLayout actions = Ui.group(c);
        Ui.addRow(actions, Ui.row(c, c.getString(R.string.box_add), null, new View.OnClickListener() {
            public void onClick(View v) {
                dlg[0].dismiss();
                host.add();
            }
        }));
        Ui.addRow(actions, Ui.row(c, c.getString(R.string.mg_title), null, new View.OnClickListener() {
            public void onClick(View v) {
                dlg[0].dismiss();
                BoxManage.show(c, p, host);
            }
        }));
        Ui.add(root, actions, 18);

        ScrollView sc = new ScrollView(c);
        sc.addView(root);
        dlg[0] = new Dlg(c).setTitle(c.getString(R.string.box_pick)).setView(sc).show();
    }

    private static List<Boxes.Box> one(Boxes.Box b) {
        List<Boxes.Box> l = new ArrayList<Boxes.Box>();
        l.add(b);
        return l;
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
        if (all.size() > 1) {
            d.setNeutralButton(c.getString(R.string.box_delete), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface x, int w) {
                    new Dlg(c).setTitle(c.getString(R.string.box_delete))
                            .setMessage(c.getString(R.string.box_delete_msg, label(c, all, id)))
                            .setPositiveButton(c.getString(R.string.box_delete), new DialogInterface.OnClickListener() {
                                public void onClick(DialogInterface y, int z) {
                                    Boxes.delete(p, id);
                                    host.changed();
                                }
                            })
                            .setNegativeButton(c.getString(R.string.btn_pc_cancel), null)
                            .show();
                }
            });
        }
        d.show();
    }
}
