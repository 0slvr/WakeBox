package com.wakebox.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The readable activity list (wake requests, what the home box did, status changes, rejected commands).
 * One line per event: time \t kind \t level \t who \t text.  Kept separate from the technical log.
 */
public class History {
    public static final int OK = 0;
    public static final int WARN = 1;
    public static final int FAIL = 2;

    public static class Entry {
        public long time;
        public String kind = "";
        public int level;
        public String who = "";
        public String text = "";
    }

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "wakebox-history.txt");
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static String readAll(File f) throws Exception {
        if (!f.exists()) return "";
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    public static synchronized void add(Context c, String kind, int level, String who, String text) {
        try {
            String line = System.currentTimeMillis() + "\t" + kind + "\t" + level + "\t" + clean(who) + "\t" + clean(text) + "\n";
            File f = file(c);
            FileOutputStream o = new FileOutputStream(f, true);
            o.write(line.getBytes("UTF-8"));
            o.close();
            if (f.length() > 40000) {
                String[] lines = readAll(f).split("\n");
                StringBuilder sb = new StringBuilder();
                for (int i = Math.max(0, lines.length - 150); i < lines.length; i++) sb.append(lines[i]).append("\n");
                FileOutputStream w = new FileOutputStream(f, false);
                w.write(sb.toString().getBytes("UTF-8"));
                w.close();
            }
        } catch (Exception e) {
            // history must never crash the app
        }
    }

    /** Newest first. */
    public static synchronized List<Entry> list(Context c, int max) {
        ArrayList<Entry> out = new ArrayList<Entry>();
        try {
            String[] lines = readAll(file(c)).split("\n");
            for (int i = lines.length - 1; i >= 0 && out.size() < max; i--) {
                String[] a = lines[i].split("\t", -1);
                if (a.length < 5) continue;
                Entry e = new Entry();
                try {
                    e.time = Long.parseLong(a[0]);
                    e.level = Integer.parseInt(a[2]);
                } catch (NumberFormatException x) {
                    continue;
                }
                e.kind = a[1];
                e.who = a[3];
                e.text = a[4];
                out.add(e);
            }
        } catch (Exception e) {
            // empty list
        }
        return out;
    }

    public static synchronized void clear(Context c) {
        try {
            file(c).delete();
        } catch (Exception e) {
            // ignore
        }
    }

    /**
     * Remembers whether the home box is up or down. Returns true (and writes an entry) only when this is a change,
     * so the same change is never reported twice (by the screen and by the background check).
     */
    public static boolean box(Context c, Prefs p, boolean up) {
        String last = p.boxSeen();
        boolean changed = up ? "down".equals(last) : !"down".equals(last);
        p.setBoxSeen(up ? "up" : "down");
        if (changed) {
            add(c, "box", up ? OK : FAIL, "", Lang.str(c, up ? R.string.hist_box_up : R.string.hist_box_down));
        }
        return changed;
    }
}
