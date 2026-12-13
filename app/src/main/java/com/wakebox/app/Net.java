package com.wakebox.app;

import android.content.Context;
import android.os.Build;

import java.io.IOException;
import java.io.InputStream;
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
        con.setRequestProperty("User-Agent", "WakeBox/1.0");
        return con;
    }

    public static boolean publish(Context c, String server, String topic, String body) {
        HttpURLConnection con = null;
        try {
            con = open(c, server + "/" + topic);
            con.setRequestMethod("POST");
            con.setConnectTimeout(10000);
            con.setReadTimeout(15000);
            con.setDoOutput(true);
            byte[] d = body.getBytes("UTF-8");
            con.setFixedLengthStreamingMode(d.length);
            OutputStream o = con.getOutputStream();
            o.write(d);
            o.close();
            return con.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** Sends the "wake my PC" command for the logged-in account. Blocking. */
    public static boolean sendWake(Context c, Prefs p) {
        return publish(c, p.server(), p.topic(), "WAKE|" + p.mac() + "|" + System.currentTimeMillis());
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
