package com.wakebox.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedList;

/**
 * Firebase Realtime Database used as a message server through its REST interface.
 * Messages live under /m/{channel}/{pushId} = {m: text, t: server time}. The reader turns them into the same
 * JSON lines that ntfy sends, so the rest of the app treats both servers alike.
 */
public class Rtdb {
    public static final String URL = "https://wakebox-b55dd-default-rtdb.europe-west1.firebasedatabase.app";
    private static final String KEY_CHARS = "-0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_abcdefghijklmnopqrstuvwxyz";
    private static volatile long lastClean = 0;

    public static boolean is(String server) {
        return server.endsWith(".firebasedatabase.app");
    }

    private static String node(String server, String topic) {
        return server + "/m/" + topic + ".json";
    }

    public static Net.Res publish(Context c, String server, String topic, String body) {
        Net.Res r = new Net.Res();
        HttpURLConnection con = null;
        try {
            JSONObject j = new JSONObject();
            j.put("m", body);
            j.put("t", new JSONObject().put(".sv", "timestamp"));
            con = Net.open(c, node(server, topic));
            con.setRequestMethod("POST");
            con.setConnectTimeout(10000);
            con.setReadTimeout(15000);
            write(con, j.toString());
            r.code = con.getResponseCode();
            Net.learnTime(con);
            if (r.code == 200) {
                r.ok = true;
                r.id = new JSONObject(readAll(con.getInputStream())).optString("name");
                clean(c, server, topic);
            }
        } catch (Exception e) {
            if (!r.ok) r.err = e.getClass().getSimpleName();
        } finally {
            if (con != null) con.disconnect();
        }
        return r;
    }

    /** Removes messages older than 10 minutes, at most once every 10 minutes, so the database stays tiny. */
    private static void clean(final Context c, final String server, final String topic) {
        long now = System.currentTimeMillis();
        if (now - lastClean < 600000L) return;
        lastClean = now;
        long t = now - 600000L;
        char[] k = new char[8];
        for (int i = 7; i >= 0; i--) {
            k[i] = KEY_CHARS.charAt((int) (t % 64));
            t /= 64;
        }
        final String end = new String(k);
        new Thread(new Runnable() {
            public void run() {
                HttpURLConnection con = null;
                try {
                    con = Net.open(c, node(server, topic) + "?orderBy=" + q("$key") + "&endAt=" + q(end));
                    con.setReadTimeout(10000);
                    JSONObject old = new JSONObject(readAll(con.getInputStream()));
                    con.disconnect();
                    JSONObject del = new JSONObject();
                    Iterator<String> it = old.keys();
                    while (it.hasNext()) del.put(it.next(), JSONObject.NULL);
                    if (del.length() == 0) return;
                    con = Net.open(c, node(server, topic));
                    con.setRequestMethod("POST");
                    con.setRequestProperty("X-HTTP-Method-Override", "PATCH");
                    write(con, del.toString());
                    con.getResponseCode();
                } catch (Exception e) {
                    // cleaning can wait for the next time
                } finally {
                    if (con != null) con.disconnect();
                }
            }
        }).start();
    }

    /** Removes a whole one-time channel after the other side had time to read it. */
    public static void deleteLater(final Context c, final String server, final String topic) {
        new Thread(new Runnable() {
            public void run() {
                HttpURLConnection con = null;
                try {
                    Thread.sleep(60000);
                    con = Net.open(c, node(server, topic));
                    con.setRequestMethod("POST");
                    con.setRequestProperty("X-HTTP-Method-Override", "DELETE");
                    con.getResponseCode();
                } catch (Exception e) {
                    // best effort
                } finally {
                    if (con != null) con.disconnect();
                }
            }
        }).start();
    }

    /** since: null = only new messages, "all", a message id, or anything else = the last minute or so. */
    public static String listenUrl(String server, String topic, String since) {
        String url = node(server, topic);
        if ("all".equals(since)) return url;
        if (since != null && since.startsWith("-")) return url + "?orderBy=" + q("$key") + "&startAt=" + q(since);
        return url + "?orderBy=" + q("$key") + "&limitToLast=" + (since == null ? 1 : 30);
    }

    private static String q(String s) {
        try {
            return URLEncoder.encode("\"" + s + "\"", "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static void write(HttpURLConnection con, String s) throws IOException {
        byte[] d = s.getBytes("UTF-8");
        con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/json");
        con.setFixedLengthStreamingMode(d.length);
        OutputStream o = con.getOutputStream();
        o.write(d);
        o.close();
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    /** Reads either a live stream (server-sent events) or one plain answer (poll) as ntfy-style lines. */
    public static class Lines extends BufferedReader {
        private final LinkedList<String> queue = new LinkedList<String>();
        private final boolean poll;
        private final String since;
        private boolean first = true;
        private boolean done = false;
        private String event = "";

        Lines(Reader in, String since, boolean poll) {
            super(in);
            this.since = since;
            this.poll = poll;
            if (!poll) queue.add("{\"event\":\"open\"}");
        }

        @Override
        public String readLine() throws IOException {
            while (queue.isEmpty()) {
                if (done) return null;
                if (poll) {
                    StringBuilder sb = new StringBuilder();
                    String l;
                    while ((l = super.readLine()) != null) sb.append(l);
                    done = true;
                    try {
                        if (!"null".equals(sb.toString())) addAll(new JSONObject(sb.toString()));
                    } catch (Exception e) {
                        throw new IOException("bad answer");
                    }
                    continue;
                }
                String l = super.readLine();
                if (l == null) return null;
                if (l.startsWith("event:")) {
                    event = l.substring(6).trim();
                    if ("cancel".equals(event) || "auth_revoked".equals(event)) throw new IOException(event);
                } else if (l.startsWith("data:")) {
                    if ("keep-alive".equals(event)) {
                        queue.add("{\"event\":\"keepalive\"}");
                    } else if ("put".equals(event) || "patch".equals(event)) {
                        data(l.substring(5).trim());
                    }
                }
            }
            return queue.removeFirst();
        }

        private void data(String s) {
            try {
                JSONObject j = new JSONObject(s);
                String path = j.optString("path");
                JSONObject d = j.optJSONObject("data");
                boolean snapshot = first;
                first = false;
                if (d == null) return;
                // the box must not run old commands again after a reconnect
                if (snapshot && since == null) return;
                if ("/".equals(path)) addAll(d);
                else add(path.substring(1), d);
            } catch (Exception e) {
                // skip an event that cannot be read
            }
        }

        private void addAll(JSONObject all) {
            ArrayList<String> keys = new ArrayList<String>();
            Iterator<String> it = all.keys();
            while (it.hasNext()) keys.add(it.next());
            Collections.sort(keys);
            for (String k : keys) add(k, all.optJSONObject(k));
        }

        private void add(String id, JSONObject v) {
            if (v == null || id.equals(since)) return;
            long t = v.optLong("t");
            if (since != null && !"all".equals(since) && !since.startsWith("-")
                    && t < System.currentTimeMillis() - 150000L) return;
            try {
                queue.add(new JSONObject().put("event", "message").put("id", id)
                        .put("time", t / 1000L).put("message", v.optString("m")).toString());
            } catch (Exception e) {
                // skip
            }
        }
    }

    static BufferedReader reader(HttpURLConnection con, String since, boolean poll) throws IOException {
        return new Lines(new InputStreamReader(con.getInputStream(), "UTF-8"), since, poll);
    }
}
