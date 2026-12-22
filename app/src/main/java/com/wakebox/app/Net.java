package com.wakebox.app;

import android.content.Context;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

public class Net {
    static {
        System.setProperty("http.keepAlive", "false");
    }

    /** Result of publishing a message. */
    /** Server clock minus this device's clock (ms), learned from the servers' answers. */
    public static volatile long clockOffset = 0;

    private static volatile boolean timeKnown = false;

    /** Asks the server for the time once, before the first signed command. Blocking. */
    static void syncTime(Context c, String server) {
        if (timeKnown) return;
        HttpURLConnection con = null;
        try {
            con = open(c, Rtdb.is(server) ? server + "/m/time.json" : server + "/v1/health");
            con.setConnectTimeout(5000);
            con.setReadTimeout(5000);
            con.getResponseCode();
            learnTime(con);
        } catch (Exception e) {
            // the device clock is used
        } finally {
            if (con != null) con.disconnect();
        }
    }

    static void learnTime(HttpURLConnection con) {
        long d = con.getDate();
        if (d > 0) {
            clockOffset = d + 500 - System.currentTimeMillis();
            timeKnown = true;
        }
    }

    public static class Res {
        public boolean ok;
        public String id = "";
        public int code;
        public String err = "";
        /** The server this message was sent to (or last tried). */
        public String server = "";
        /** Another server the reply might come from (set when the first attempt failed in a way that may still have delivered). */
        public String alt = "";

        /** Short English reason, for the log. */
        public String reasonEn() {
            if (ok) return "ok";
            if (code > 0) return "server replied " + code;
            return "no internet (" + err + ")";
        }

        /** Reason in the user's language, for the screen. */
        public String reason(Context c) {
            if (ok) return "ok";
            if (code == 429) return Lang.str(c, R.string.reason_rate);
            if (code > 0) return Lang.str(c, R.string.reason_server, code);
            return Lang.str(c, R.string.reason_offline, why(c));
        }

        /** What the low-level error means, in plain words. */
        public String why(Context c) {
            if (err.contains("UnknownHost")) return Lang.str(c, R.string.err_dns);
            if (err.contains("Timeout")) return Lang.str(c, R.string.err_timeout);
            if (err.contains("SSL")) return Lang.str(c, R.string.err_ssl);
            if (err.contains("Connect") || err.contains("NoRoute")) return Lang.str(c, R.string.err_connect);
            return err;
        }
    }

    private static SSLSocketFactory sFactory;
    private static boolean sBuilt = false;

    private static synchronized SSLSocketFactory factory(Context c) {
        if (!sBuilt) {
            sBuilt = true;
            // Android 7.1+ already trusts the certificate and speaks TLS 1.2 by default.
            if (Build.VERSION.SDK_INT < 25) {
                try {
                    sFactory = build(c.getApplicationContext());
                } catch (Exception e) {
                    sFactory = null;
                }
            }
        }
        return sFactory;
    }

    public static HttpURLConnection open(Context c, String url) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        if (con instanceof HttpsURLConnection) {
            SSLSocketFactory f = factory(c);
            if (f != null) ((HttpsURLConnection) con).setSSLSocketFactory(f);
        }
        con.setRequestProperty("User-Agent", "WakeBox/1.1");
        return con;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    public static Res publish(Context c, String server, String topic, String body) {
        Res r = once(c, server, topic, body);
        // no HTTP answer at all = weak network: try again (the signed body stays the same)
        for (int i = 1; i < 3 && !r.ok && r.code == 0; i++) {
            try {
                Thread.sleep(1500L * i);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            r = once(c, server, topic, body);
            // an earlier try may have arrived, so do not skip replies older than this one
            r.id = "";
        }
        return r;
    }

    private static Res once(Context c, String server, String topic, String body) {
        if (Rtdb.is(server)) return Rtdb.publish(c, server, topic, body);
        Res r = new Res();
        HttpURLConnection con = null;
        try {
            con = open(c, server + "/" + topic);
            con.setRequestMethod("POST");
            con.setConnectTimeout(15000);
            con.setReadTimeout(25000);
            con.setDoOutput(true);
            byte[] d = body.getBytes("UTF-8");
            con.setFixedLengthStreamingMode(d.length);
            OutputStream o = con.getOutputStream();
            o.write(d);
            o.close();
            r.code = con.getResponseCode();
            learnTime(con);
            if (r.code == 200) {
                r.ok = true;
                try {
                    JSONObject j = new JSONObject(readAll(con.getInputStream()));
                    r.id = j.optString("id");
                } catch (Exception e) {
                    // id is only needed for waiting for replies
                }
            }
        } catch (Exception e) {
            r.err = e.getClass().getSimpleName();
        } finally {
            if (con != null) con.disconnect();
        }
        return r;
    }

    /**
     * Publishes to the main server and, if that fails and a backup server is set, to the backup.
     * The body is sent exactly as given (already signed), so a copy that reaches both servers is recognised as a replay.
     */
    public static Res send(Context c, Prefs p, String body) {
        java.util.List<String> order = p.serverOrder();
        Res first = null;
        for (int i = 0; i < order.size(); i++) {
            String s = order.get(i);
            Res r = publish(c, s, p.topic(), body);
            r.server = s;
            if (r.ok) {
                if (order.size() > 1) {
                    p.setActive(s.equals(p.server()) ? "" : s);
                    if (first != null) {
                        AppLog.add(c, "server " + first.server + " failed (" + first.reasonEn() + "), sent through " + s);
                        if (first.code == 0) r.alt = first.server;   // it may have been delivered anyway
                    }
                }
                return r;
            }
            if (first == null) first = r;
        }
        return first;
    }

    /**
     * Waits (up to the given seconds) for a reply message that starts with the given prefix,
     * published after the message with id sinceId. Returns the reply text, or null.
     */
    public static String waitFor(Context c, Prefs p, String sinceId, String prefix, int seconds) {
        return waitFor(c, p, sinceId, prefix, seconds, 2000);
    }

    /** Waits for the reply on the server the message was sent to (and the other one, if the first try was unclear). */
    public static String waitFor(Context c, Prefs p, Res sent, String prefix, int seconds) {
        return waitFor(c, p, sent, prefix, seconds, 2000);
    }

    public static String waitFor(Context c, Prefs p, Res sent, String prefix, int seconds, int pollMs) {
        long end = System.currentTimeMillis() + seconds * 1000L;
        String server = sent.server.length() > 0 ? sent.server : p.server();
        String since = sent.id.length() > 0 ? sent.id : "1m";
        if (sent.alt.length() == 0) {   // the usual case: one open request, no repeated polling
            boolean[] failed = new boolean[1];
            String m = streamOnce(c, server, p.topic(), since, prefix, seconds, failed);
            if (m != null) return m;
            if (!failed[0]) return null;
        }
        while (System.currentTimeMillis() < end) {
            String m = pollOnce(c, server, p.topic(), since, prefix);
            if (m == null && sent.alt.length() > 0) m = pollOnce(c, sent.alt, p.topic(), "1m", prefix);
            if (m != null) return m;
            try {
                Thread.sleep(pollMs);
            } catch (InterruptedException e) {
                break;
            }
        }
        return null;
    }

    /**
     * Waits for a reply with ONE open request instead of asking again and again: the server keeps the connection
     * open and sends the message the moment it arrives. This is what keeps us far below the free server's
     * request limit. failed[0] is set when the connection broke early, so the caller can fall back to polling.
     */
    private static String streamOnce(Context c, String server, String topic, String since, String prefix, int seconds, boolean[] failed) {
        HttpURLConnection con = null;
        long end = System.currentTimeMillis() + seconds * 1000L;
        try {
            con = listenOpen(c, server, topic, since, false);
            con.setConnectTimeout(8000);
            con.setReadTimeout(seconds * 1000 + 2000);
            BufferedReader r = listenRead(con, server, since, false);
            String line = null;
            while (System.currentTimeMillis() < end && (line = r.readLine()) != null) {
                try {
                    JSONObject o = new JSONObject(line);
                    if ("message".equals(o.optString("event"))) {
                        String m = o.optString("message");
                        if (m.startsWith(prefix)) return m;
                    }
                } catch (Exception e) {
                    // skip a line that is not JSON
                }
            }
            if (line == null && System.currentTimeMillis() < end - 1000) failed[0] = true;   // closed too early
        } catch (java.net.SocketTimeoutException e) {
            failed[0] = System.currentTimeMillis() < end - 1000;
        } catch (Exception e) {
            failed[0] = true;
        } finally {
            if (con != null) con.disconnect();
        }
        return null;
    }

    /** Opens a connection that listens on a channel. since: null = only new messages. */
    public static HttpURLConnection listenOpen(Context c, String server, String topic, String since, boolean poll) throws IOException {
        if (Rtdb.is(server)) {
            HttpURLConnection con = open(c, Rtdb.listenUrl(server, topic, since));
            if (!poll) con.setRequestProperty("Accept", "text/event-stream");
            return con;
        }
        String q = poll ? "?poll=1&since=" + since : (since != null ? "?since=" + since : "");
        return open(c, server + "/" + topic + "/json" + q);
    }

    public static BufferedReader listenRead(HttpURLConnection con, String server, String since, boolean poll) throws IOException {
        if (Rtdb.is(server)) return Rtdb.reader(con, since, poll);
        return new BufferedReader(new InputStreamReader(con.getInputStream(), "UTF-8"));
    }

    /** Waits for a message that starts with prefix on one explicit channel (used for pairing invites). */
    public static String waitForTopic(Context c, String server, String topic, String sinceId, String prefix, int seconds, int pollMs) {
        long end = System.currentTimeMillis() + seconds * 1000L;
        String since = (sinceId != null && sinceId.length() > 0) ? sinceId : "1m";
        boolean[] failed = new boolean[1];
        String sm = streamOnce(c, server, topic, since, prefix, seconds, failed);
        if (sm != null) return sm;
        if (!failed[0]) return null;
        while (System.currentTimeMillis() < end) {
            String m = pollOnce(c, server, topic, since, prefix);
            if (m != null) return m;
            try {
                Thread.sleep(pollMs);
            } catch (InterruptedException e) {
                break;
            }
        }
        return null;
    }

    private static String pollOnce(Context c, String server, String topic, String since, String prefix) {
        HttpURLConnection con = null;
        try {
            con = listenOpen(c, server, topic, since, true);
            con.setConnectTimeout(8000);
            con.setReadTimeout(8000);
            BufferedReader r = listenRead(con, server, since, true);
            String line;
            while ((line = r.readLine()) != null) {
                try {
                    JSONObject o = new JSONObject(line);
                    if ("message".equals(o.optString("event"))) {
                        String m = o.optString("message");
                        if (m.startsWith(prefix)) return m;
                    }
                } catch (Exception e) {
                    // skip a line that is not JSON
                }
            }
        } catch (Exception e) {
            // try again until the time is over
        } finally {
            if (con != null) con.disconnect();
        }
        return null;
    }

    /** Same, but pauses pollMs between checks (use a longer pause for long waits, to save requests). */
    public static String waitFor(Context c, Prefs p, String sinceId, String prefix, int seconds, int pollMs) {
        long end = System.currentTimeMillis() + seconds * 1000L;
        String since = (sinceId != null && sinceId.length() > 0) ? sinceId : "1m";
        boolean[] failed = new boolean[1];
        String sm = streamOnce(c, p.server(), p.topic(), since, prefix, seconds, failed);
        if (sm != null) return sm;
        if (!failed[0]) return null;
        while (System.currentTimeMillis() < end) {
            String m = pollOnce(c, p.server(), p.topic(), since, prefix);
            if (m != null) return m;
            try {
                Thread.sleep(pollMs);
            } catch (InterruptedException e) {
                break;
            }
        }
        return null;
    }

    // ---- support for old Android versions (4.1 - 7.0) ----

    private static X509TrustManager systemTm(KeyStore ks) throws Exception {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) return (X509TrustManager) tm;
        }
        throw new IllegalStateException("no trust manager");
    }

    private static SSLSocketFactory build(Context ctx) throws Exception {
        final X509TrustManager sys = systemTm(null);

        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int n = 0;
        String[] names = new String[]{"isrgrootx1", "isrgrootx2"};
        for (int i = 0; i < names.length; i++) {
            int id = ctx.getResources().getIdentifier(names[i], "raw", ctx.getPackageName());
            if (id == 0) continue;
            InputStream in = ctx.getResources().openRawResource(id);
            try {
                Certificate cert = cf.generateCertificate(in);
                ks.setCertificateEntry(names[i], cert);
                n++;
            } catch (Exception e) {
                // skip a bad file
            } finally {
                try { in.close(); } catch (Exception e) { }
            }
        }
        final X509TrustManager extra = n > 0 ? systemTm(ks) : null;

        X509TrustManager combined = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                sys.checkClientTrusted(chain, authType);
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                try {
                    sys.checkServerTrusted(chain, authType);
                } catch (CertificateException e) {
                    if (extra == null) throw e;
                    extra.checkServerTrusted(chain, authType);
                }
            }

            public X509Certificate[] getAcceptedIssuers() {
                return sys.getAcceptedIssuers();
            }
        };

        SSLContext sc;
        try {
            sc = SSLContext.getInstance("TLSv1.2");
        } catch (Exception e) {
            sc = SSLContext.getInstance("TLS");
        }
        sc.init(null, new TrustManager[]{combined}, null);
        return new Tls12Factory(sc.getSocketFactory());
    }
}

/** Android 4.1-4.4 supports TLS 1.2 but leaves it switched off; this switches it on. */
class Tls12Factory extends SSLSocketFactory {
    private final SSLSocketFactory d;

    Tls12Factory(SSLSocketFactory d) { this.d = d; }

    public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }

    public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }

    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
        return fix(d.createSocket(s, host, port, autoClose));
    }

    public Socket createSocket(String host, int port) throws IOException {
        return fix(d.createSocket(host, port));
    }

    public Socket createSocket(String host, int port, InetAddress la, int lp) throws IOException {
        return fix(d.createSocket(host, port, la, lp));
    }

    public Socket createSocket(InetAddress host, int port) throws IOException {
        return fix(d.createSocket(host, port));
    }

    public Socket createSocket(InetAddress a, int port, InetAddress la, int lp) throws IOException {
        return fix(d.createSocket(a, port, la, lp));
    }

    public Socket createSocket() throws IOException {
        return fix(d.createSocket());
    }

    private Socket fix(Socket s) {
        if (s instanceof SSLSocket) {
            SSLSocket ss = (SSLSocket) s;
            String[] sup = ss.getSupportedProtocols();
            ArrayList<String> en = new ArrayList<String>();
            String[] want = new String[]{"TLSv1.2", "TLSv1.1", "TLSv1"};
            for (int i = 0; i < want.length; i++) {
                for (int j = 0; j < sup.length; j++) {
                    if (sup[j].equals(want[i])) en.add(want[i]);
                }
            }
            if (!en.isEmpty()) ss.setEnabledProtocols(en.toArray(new String[0]));
        }
        return s;
    }
}
