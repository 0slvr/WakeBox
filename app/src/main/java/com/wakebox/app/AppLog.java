package com.wakebox.app;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Small log file kept inside the app, so problems can be seen (and copied) from the app itself. */
public class AppLog {
    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "wakebox-log.txt");
    }

    public static synchronized void add(Context c, String msg) {
        try {
            String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date()) + "  " + msg + "\n";
            File f = file(c);
            FileOutputStream o = new FileOutputStream(f, true);
            o.write(line.getBytes("UTF-8"));
            o.close();
            if (f.length() > 60000) trim(f);
        } catch (Exception e) {
            // logging must never crash the app
        }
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

    private static void trim(File f) throws Exception {
        String[] lines = readAll(f).split("\n");
        int from = Math.max(0, lines.length - 200);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) sb.append(lines[i]).append("\n");
        FileOutputStream o = new FileOutputStream(f, false);
        o.write(sb.toString().getBytes("UTF-8"));
        o.close();
    }

    /** Newest line first. */
    public static synchronized String readNewestFirst(Context c) {
        try {
            String[] lines = readAll(file(c)).split("\n");
            ArrayList<String> l = new ArrayList<String>();
            for (int i = lines.length - 1; i >= 0; i--) {
                if (lines[i].trim().length() > 0) l.add(lines[i]);
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < l.size(); i++) sb.append(l.get(i)).append("\n");
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static synchronized void clear(Context c) {
        try {
            file(c).delete();
        } catch (Exception e) {
            // ignore
        }
    }
}
