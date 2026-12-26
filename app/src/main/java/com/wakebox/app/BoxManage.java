package com.wakebox.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

/** Full control over homes, boxes and their computers: rename, move, order, merge, copy, delete. */
class BoxManage {
    private final Context c;
    private final Prefs p;
    private final BoxPicker.Host host;

    private BoxManage(Context c, Prefs p, BoxPicker.Host host) {
        this.c = c;
        this.p = p;
        this.host = host;
    }

    /** Fills the page: every home, its boxes and their computers. */
    private static java.util.Map<String, Integer> status;   // MAC -> 1 on, 2 off (box in use only)

    static void build(Context c, LinearLayout root, Prefs p, BoxPicker.Host host, java.util.Map<String, Integer> on) {
        status = on;
        Boxes.ensure(p);
        new BoxManage(c, p, host).page(root);
    }

    private String s(int id, Object... a) { return c.getString(id, a); }

    private void confirm(String title, String msg, final Runnable yes) {
        final Sheet sheet = new Sheet(c, title, msg);
        LinearLayout row = new LinearLayout(c);
        android.widget.Button no = Ui.button(c, s(R.string.btn_pc_cancel), 1);
        android.widget.Button ok = Ui.button(c, title, 2);
        no.setOnClickListener(new android.view.View.OnClickListener() {
            public void onClick(android.view.View v) { sheet.dismiss(); }
        });
        ok.setOnClickListener(new android.view.View.OnClickListener() {
            public void onClick(android.view.View v) { sheet.dismiss(); yes.run(); }
        });
        row.addView(no, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(new android.view.View(c), Ui.dp(c, 8), 1);
        row.addView(ok, new LinearLayout.LayoutParams(0, -2, 1f));
        sheet.view(row);
        sheet.show();
    }

    private interface Text { void set(String v); }

    private void ask(String title, String old, final Text done) {
        final EditText in = Ui.input(c, title, false);
        in.setText(old);
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(c);
        wrap.setPadding(Ui.dp(c, 20), Ui.dp(c, 16), Ui.dp(c, 20), 0);
        wrap.addView(in);
        new Dlg(c).setTitle(title).setView(wrap)
                .setPositiveButton(s(R.string.btn_save), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { done.set(Pc.cleanName(in.getText().toString())); }
                })
                .setNegativeButton(s(R.string.btn_pc_cancel), null)
                .show();
    }

    private Boxes.Box box(String id) {
        for (Boxes.Box b : Boxes.list(p)) if (b.id.equals(id)) return b;
        return null;
    }

    private String label(String id) { return BoxPicker.label(c, Boxes.list(p), id); }

    private List<String> homes() {
        List<String> out = new ArrayList<String>();
        for (Boxes.Box b : Boxes.list(p)) if (b.home.length() > 0 && !out.contains(b.home)) out.add(b.home);
        return out;
    }

    /** Something was edited: draw the page again. */
    private void done() {
        host.changed();
    }

    private void page(LinearLayout root) {
        final String cur = Boxes.currentId(p);
        List<Boxes.Box> all = Boxes.list(p);
        List<String> groups = homes();
        duplicates(root, all, cur);
        boolean loose = false;
        for (Boxes.Box b : all) loose |= b.home.length() == 0;
        if (loose) groups.add("");
        for (final String h : groups) {
            if (h.length() > 0 || groups.size() > 1) {
                LinearLayout head = line();
                head.addView(Ui.tv(c, h.length() > 0 ? h : s(R.string.box_no_home), 17, Ui.text, true), grow());
                if (h.length() > 0) head.addView(Ui.link(c, s(R.string.btn_pc_edit), new View.OnClickListener() {
                    public void onClick(View v) { home(h); }
                }));
                Ui.add(root, head, 24);
            }
            for (Boxes.Box b : all) {
                if (b.home.equals(h)) Ui.add(root, card(b, b.id.equals(cur)), 12);
            }
        }
        android.widget.Button add = Ui.button(c, s(R.string.box_add), 0);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { host.add(); }
        });
        Ui.add(root, add, 24);
    }

    /** The same computer saved under two boxes: say so and offer to merge them. */
    private void duplicates(LinearLayout root, List<Boxes.Box> all, String cur) {
        for (int i = 0; i < all.size(); i++) {
            for (int j = i + 1; j < all.size(); j++) {
                for (Pc pc : all.get(i).pcs) {
                    if (!has(all.get(j).pcs, pc.mac)) continue;
                    // merge away the box that is not in use
                    final String from = all.get(j).id.equals(cur) ? all.get(i).id : all.get(j).id;
                    LinearLayout card = Ui.card(c);
                    card.addView(Ui.tv(c, s(R.string.ui_duplicate, pc.name), 14, Ui.text, false));
                    Ui.add(card, Ui.link(c, s(R.string.mg_merge), new View.OnClickListener() {
                        public void onClick(View v) { merge(from); }
                    }), 6);
                    Ui.add(root, card, 12);
                    return;
                }
            }
        }
    }

    private LinearLayout line() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams grow() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout.LayoutParams square(int dp) {
        return new LinearLayout.LayoutParams(Ui.dp(c, dp), Ui.dp(c, dp));
    }

    /** Icon, title (and grey line), optional three-dot button. */
    private LinearLayout item(View icon, String title, String sub, int color,
                              View.OnClickListener tap, View.OnClickListener more) {
        LinearLayout r = line();
        r.setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10));
        r.setMinimumHeight(Ui.dp(c, 60));
        r.addView(icon, square(44));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(c, 14), 0, Ui.dp(c, 14), 0);
        col.addView(Ui.tv(c, title, 16, color, sub != null));
        if (sub != null) col.addView(Ui.tv(c, sub, 13, color == Ui.accent ? Ui.accent : Ui.text2, false));
        r.addView(col, grow());
        if (more != null) {
            View dots = Glyph.view(c, Glyph.MORE, Ui.text2, 0, 44);
            dots.setContentDescription(s(R.string.btn_more_options));
            dots.setOnClickListener(more);
            r.addView(dots, square(44));
        }
        Ui.pressable(r);
        r.setOnClickListener(tap);
        return r;
    }

    private View card(final Boxes.Box b, boolean active) {
        LinearLayout g = Ui.group(c);
        if (active) Ui.setBg(g, Ui.rounded(c, Ui.card, 24, Ui.accent, 2));
        String sub = active ? s(R.string.box_in_use) : s(R.string.box_pc_count, b.pcs.size());
        View.OnClickListener menu = new View.OnClickListener() {
            public void onClick(View v) { boxMenu(b.id); }
        };
        Ui.addRow(g, item(Glyph.view(c, Glyph.BOX, active ? Ui.accentText : Ui.accent, active ? Ui.accent : Ui.card2, 44),
                label(b.id), sub, active ? Ui.accent : Ui.text, menu, menu));
        for (int i = 0; i < b.pcs.size(); i++) {
            final int at = i;
            final Pc pc = b.pcs.get(i);
            boolean on = active && pc.mac.equals(p.mac());
            LinearLayout row = item(Glyph.view(c, Glyph.PC, on ? Ui.accent : Ui.text2, 0, 44), pc.name, null,
                    on ? Ui.accent : Ui.text,
                    new View.OnClickListener() {
                        public void onClick(View v) { host.pick(b.id, pc.mac); }
                    },
                    new View.OnClickListener() {
                        public void onClick(View v) { pcMenu(b.id, at); }
                    });
            Integer st = active ? status.get(pc.mac) : null;
            if (st != null) {
                ((LinearLayout) row.getChildAt(1)).addView(Ui.tv(c, "\u25CF " + s(st == 1 ? R.string.pc_online
                        : R.string.pc_offline), 13, st == 1 ? Ui.ok : Ui.text2, false));
            }
            Ui.addRow(g, row);
        }
        if (b.pcs.size() < Pc.MAX) {
            Ui.addRow(g, item(Glyph.view(c, Glyph.PLUS, Ui.accent, 0, 44), s(R.string.mg_add_pc), null, Ui.accent,
                    new View.OnClickListener() {
                        public void onClick(View v) { host.addPc(b.id); }
                    }, null));
        }
        return g;
    }

    private void moveHome(String from, String to) {
        for (Boxes.Box b : Boxes.list(p)) if (b.home.equals(from)) Boxes.rename(p, b.id, b.name, to);
        done();
    }

    private void home(final String h) {
        Sheet m = new Sheet(c, h, null);
        m.add(s(R.string.mg_rename), null, new Runnable() {
            public void run() {
                ask(s(R.string.mg_rename), h, new Text() {
                    public void set(String v) { moveHome(h, v); }
                });
            }
        });
        for (final String other : homes()) {
            if (other.equals(h)) continue;
            m.add(s(R.string.mg_merge_into, other), null, new Runnable() { public void run() { moveHome(h, other); } });
        }
        m.danger(s(R.string.mg_home_delete), new Runnable() {
            public void run() {
                confirm(s(R.string.mg_home_delete), s(R.string.mg_home_delete_msg), new Runnable() {
                    public void run() { moveHome(h, ""); }
                });
            }
        });
        m.show();
    }

    private void boxMenu(final String id) {
        Sheet m = new Sheet(c, label(id), null);
        if (!id.equals(Boxes.currentId(p))) {
            m.add(s(R.string.mg_use), null, new Runnable() { public void run() { host.pick(id, null); } });
        }
        m.add(s(R.string.box_edit), null, new Runnable() {
            public void run() { BoxPicker.edit(c, p, host, id); }
        });
        final List<Boxes.Box> all = Boxes.list(p);
        m.add(s(R.string.ui_more), null, new Runnable() { public void run() { moreMenu(id); } });
        if (all.size() > 1) {
            m.danger(s(R.string.box_delete), new Runnable() {
                public void run() {
                    confirm(s(R.string.box_delete), s(R.string.box_delete_msg, label(id)), new Runnable() {
                        public void run() { Boxes.delete(p, id); done(); }
                    });
                }
            });
        }
        m.show();
    }

    /** Order, merging and replacing: needed rarely, so one tap further. */
    private void moreMenu(final String id) {
        Sheet m = new Sheet(c, s(R.string.ui_more), label(id));
        final List<Boxes.Box> all = Boxes.list(p);
        if (all.size() > 1) {
            if (!all.get(0).id.equals(id)) m.add(s(R.string.mg_up), null, new Runnable() {
                public void run() { Boxes.move(p, id, -1); done(); }
            });
            if (!all.get(all.size() - 1).id.equals(id)) m.add(s(R.string.mg_down), null, new Runnable() {
                public void run() { Boxes.move(p, id, 1); done(); }
            });
            m.add(s(R.string.mg_merge), null, new Runnable() { public void run() { merge(id); } });
        }
        m.add(s(R.string.mg_relink), null, new Runnable() {
            public void run() {
                confirm(s(R.string.mg_relink), s(R.string.change_box_msg), new Runnable() {
                    public void run() { host.relink(id); }
                });
            }
        });
        m.show();
    }

    private void merge(final String id) {
        Sheet m = new Sheet(c, s(R.string.mg_merge), label(id));
        for (final Boxes.Box to : Boxes.list(p)) {
            if (to.id.equals(id)) continue;
            m.add(label(to.id), null, new Runnable() {
                public void run() {
                    confirm(s(R.string.mg_merge), s(R.string.mg_merge_msg, label(id), label(to.id)), new Runnable() {
                        public void run() {
                            Boxes.Box from = box(id), into = box(to.id);
                            for (Pc pc : from.pcs) {
                                if (has(into.pcs, pc.mac)) continue;
                                if (into.pcs.size() >= Pc.MAX) {   // nothing is lost: stop before changing anything
                                    new Dlg(c).setMessage(s(R.string.pcs_max)).setPositiveButton(android.R.string.ok, null).show();
                                    return;
                                }
                                into.pcs.add(pc);
                            }
                            Boxes.setPcs(p, into.id, into.pcs);
                            Boxes.delete(p, id);
                            done();
                        }
                    });
                }
            });
        }
        m.show();
    }

    private static boolean has(List<Pc> l, String mac) {
        for (Pc x : l) if (x.mac.equals(mac)) return true;
        return false;
    }

    private void save(String id, List<Pc> l) {
        Boxes.setPcs(p, id, l);
        host.changed();
    }

    private void pcMenu(final String id, final int at) {
        final Boxes.Box b = box(id);
        final Pc pc = b.pcs.get(at);
        Sheet m = new Sheet(c, pc.name, label(id) + "  ·  " + pc.mac);
        m.add(s(R.string.mg_rename), null, new Runnable() {
            public void run() {
                ask(s(R.string.mg_rename), pc.name, new Text() {
                    public void set(String v) {
                        if (v.length() > 0) pc.name = v;
                        save(id, b.pcs);
                    }
                });
            }
        });
        m.add(s(R.string.mg_address), null, new Runnable() {
            public void run() { host.editPc(id, pc.mac); }
        });
        for (int step = -1; step <= 1; step += 2) {
            final int to = at + step;
            if (to < 0 || to >= b.pcs.size()) continue;
            m.add(s(step < 0 ? R.string.mg_up : R.string.mg_down), null, new Runnable() {
                public void run() {
                    java.util.Collections.swap(b.pcs, at, to);
                    save(id, b.pcs);
                }
            });
        }
        for (final Boxes.Box o : Boxes.list(p)) {
            if (o.id.equals(id) || has(o.pcs, pc.mac) || o.pcs.size() >= Pc.MAX) continue;
            m.add(s(R.string.mg_move_to, label(o.id)), null, new Runnable() {
                public void run() {
                    o.pcs.add(pc);
                    Boxes.setPcs(p, o.id, o.pcs);
                    b.pcs.remove(at);
                    save(id, b.pcs);
                }
            });
            m.add(s(R.string.mg_copy_to, label(o.id)), null, new Runnable() {
                public void run() {
                    o.pcs.add(pc);
                    Boxes.setPcs(p, o.id, o.pcs);
                    host.changed();
                }
            });
        }
        m.danger(s(R.string.btn_pc_delete), new Runnable() {
            public void run() {
                confirm(s(R.string.btn_pc_delete), pc.name, new Runnable() {
                    public void run() {
                        b.pcs.remove(at);
                        save(id, b.pcs);
                    }
                });
            }
        });
        m.show();
    }
}
