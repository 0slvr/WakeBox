package com.wakebox.app;

import android.content.Context;
import android.content.DialogInterface;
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

    static void show(Context c, Prefs p, BoxPicker.Host host) {
        Boxes.ensure(p);
        new BoxManage(c, p, host).top();
    }

    /** A titled list of actions. */
    private static class Menu {
        final List<String> names = new ArrayList<String>();
        final List<Runnable> acts = new ArrayList<Runnable>();
        void add(String n, Runnable r) { names.add(n); acts.add(r); }
    }

    private String s(int id, Object... a) { return c.getString(id, a); }

    private void open(String title, final Menu m) {
        new Dlg(c).setTitle(title)
                .setItems(m.names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { m.acts.get(w).run(); }
                })
                .setNegativeButton(s(R.string.btn_pc_cancel), null)
                .show();
    }

    private void confirm(String title, String msg, final Runnable yes) {
        new Dlg(c).setTitle(title).setMessage(msg)
                .setPositiveButton(title, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { yes.run(); }
                })
                .setNegativeButton(s(R.string.btn_pc_cancel), null)
                .show();
    }

    private interface Text { void set(String v); }

    private void ask(String title, String old, final Text done) {
        final EditText in = Ui.input(c, title, false);
        in.setText(old);
        new Dlg(c).setTitle(title).setView(in)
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

    /** Something was edited: refresh the screen behind and come back to the list. */
    private void done() {
        host.changed();
        top();
    }

    private void top() {
        Menu m = new Menu();
        for (final String h : homes()) {
            m.add(s(R.string.mg_home, h), new Runnable() { public void run() { home(h); } });
        }
        for (final Boxes.Box b : Boxes.list(p)) {
            String n = label(b.id) + (b.home.length() > 0 ? " (" + b.home + ")" : "");
            m.add(s(R.string.mg_box, n), new Runnable() { public void run() { boxMenu(b.id); } });
        }
        m.add(s(R.string.box_add), new Runnable() { public void run() { host.add(); } });
        open(s(R.string.mg_title), m);
    }

    private void moveHome(String from, String to) {
        for (Boxes.Box b : Boxes.list(p)) if (b.home.equals(from)) Boxes.rename(p, b.id, b.name, to);
        done();
    }

    private void home(final String h) {
        Menu m = new Menu();
        m.add(s(R.string.mg_rename), new Runnable() {
            public void run() {
                ask(s(R.string.mg_rename), h, new Text() {
                    public void set(String v) { moveHome(h, v); }
                });
            }
        });
        for (final String other : homes()) {
            if (other.equals(h)) continue;
            m.add(s(R.string.mg_merge_into, other), new Runnable() { public void run() { moveHome(h, other); } });
        }
        m.add(s(R.string.mg_home_delete), new Runnable() {
            public void run() {
                confirm(s(R.string.mg_home_delete), s(R.string.mg_home_delete_msg), new Runnable() {
                    public void run() { moveHome(h, ""); }
                });
            }
        });
        open(h, m);
    }

    private void boxMenu(final String id) {
        Menu m = new Menu();
        m.add(s(R.string.mg_use), new Runnable() {
            public void run() { host.pick(id, null); }
        });
        m.add(s(R.string.box_edit), new Runnable() {
            public void run() { BoxPicker.edit(c, p, host, id); }
        });
        m.add(s(R.string.mg_pcs), new Runnable() { public void run() { pcs(id); } });
        if (Boxes.list(p).size() > 1) {
            m.add(s(R.string.mg_up), new Runnable() {
                public void run() { Boxes.move(p, id, -1); done(); }
            });
            m.add(s(R.string.mg_down), new Runnable() {
                public void run() { Boxes.move(p, id, 1); done(); }
            });
            m.add(s(R.string.mg_merge), new Runnable() { public void run() { merge(id); } });
        }
        m.add(s(R.string.mg_relink), new Runnable() {
            public void run() {
                confirm(s(R.string.mg_relink), s(R.string.change_box_msg), new Runnable() {
                    public void run() { host.relink(id); }
                });
            }
        });
        if (Boxes.list(p).size() > 1) {
            m.add(s(R.string.box_delete), new Runnable() {
                public void run() {
                    confirm(s(R.string.box_delete), s(R.string.box_delete_msg, label(id)), new Runnable() {
                        public void run() { Boxes.delete(p, id); done(); }
                    });
                }
            });
        }
        open(label(id), m);
    }

    private void merge(final String id) {
        Menu m = new Menu();
        for (final Boxes.Box to : Boxes.list(p)) {
            if (to.id.equals(id)) continue;
            m.add(label(to.id), new Runnable() {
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
        open(s(R.string.mg_merge), m);
    }

    private static boolean has(List<Pc> l, String mac) {
        for (Pc x : l) if (x.mac.equals(mac)) return true;
        return false;
    }

    private void pcs(final String id) {
        Menu m = new Menu();
        final Boxes.Box b = box(id);
        for (int i = 0; i < b.pcs.size(); i++) {
            final int at = i;
            m.add(b.pcs.get(i).name, new Runnable() { public void run() { pcMenu(id, at); } });
        }
        if (b.pcs.isEmpty()) m.add(s(R.string.box_no_pc), new Runnable() { public void run() { boxMenu(id); } });
        open(label(id), m);
    }

    private void save(String id, List<Pc> l) {
        Boxes.setPcs(p, id, l);
        host.changed();
        pcs(id);
    }

    private void pcMenu(final String id, final int at) {
        final Boxes.Box b = box(id);
        final Pc pc = b.pcs.get(at);
        Menu m = new Menu();
        m.add(s(R.string.mg_rename), new Runnable() {
            public void run() {
                ask(s(R.string.mg_rename), pc.name, new Text() {
                    public void set(String v) {
                        if (v.length() > 0) pc.name = v;
                        save(id, b.pcs);
                    }
                });
            }
        });
        for (int step = -1; step <= 1; step += 2) {
            final int to = at + step;
            if (to < 0 || to >= b.pcs.size()) continue;
            m.add(s(step < 0 ? R.string.mg_up : R.string.mg_down), new Runnable() {
                public void run() {
                    java.util.Collections.swap(b.pcs, at, to);
                    save(id, b.pcs);
                }
            });
        }
        for (final Boxes.Box o : Boxes.list(p)) {
            if (o.id.equals(id) || has(o.pcs, pc.mac) || o.pcs.size() >= Pc.MAX) continue;
            m.add(s(R.string.mg_move_to, label(o.id)), new Runnable() {
                public void run() {
                    o.pcs.add(pc);
                    Boxes.setPcs(p, o.id, o.pcs);
                    b.pcs.remove(at);
                    save(id, b.pcs);
                }
            });
            m.add(s(R.string.mg_copy_to, label(o.id)), new Runnable() {
                public void run() {
                    o.pcs.add(pc);
                    Boxes.setPcs(p, o.id, o.pcs);
                    host.changed();
                    pcs(id);
                }
            });
        }
        m.add(s(R.string.btn_pc_delete), new Runnable() {
            public void run() {
                confirm(s(R.string.btn_pc_delete), pc.name, new Runnable() {
                    public void run() {
                        b.pcs.remove(at);
                        save(id, b.pcs);
                    }
                });
            }
        });
        open(pc.name, m);
    }
}
