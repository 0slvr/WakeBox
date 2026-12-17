package com.wakebox.app;

import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs every command with a key made from the password (HMAC-SHA256) and checks it on the home box.
 * Signed message:  BODY|timestamp|signature   (signature covers BODY|timestamp).
 * The box rejects: wrong/missing signature, a timestamp more than 2 minutes away from the ntfy server's clock,
 * and any signature it has already seen (so a copied command cannot be replayed).
 */
public class Auth {
    public static final int OK = 0;
    public static final int UNSIGNED = 1;
    public static final int BADSIG = 2;
    public static final int BADTIME = 3;
    public static final int REPLAY = 4;

    private static final long MAX_SKEW = 120;

    private static final Map<String, Long> seen = new LinkedHashMap<String, Long>();

    public static String dump() {
        synchronized (seen) {
            StringBuilder sb = new StringBuilder();
            long now = System.currentTimeMillis();
            for (Map.Entry<String, Long> e : seen.entrySet()) {
                if (now - e.getValue() <= 600000L) sb.append(e.getKey()).append(':').append(e.getValue()).append(';');
            }
            return sb.toString();
        }
    }

    public static void load(String s) {
        synchronized (seen) {
            for (String item : s.split(";")) {
                int i = item.indexOf(':');
                if (i < 0) continue;
                try {
                    seen.put(item.substring(0, i), Long.parseLong(item.substring(i + 1)));
                } catch (NumberFormatException e) {
                    // skip
                }
            }
        }
    }

    private static String hmac(String key, String data) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key.getBytes("UTF-8"), "HmacSHA256"));
        byte[] h = m.doFinal(data.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < h.length; i++) sb.append(String.format("%02x", h[i] & 0xff));
        return sb.toString();
    }

    /** Adds the timestamp and signature. With no key (old login) the body is sent as it is. */
    public static String sign(String key, String body) {
        if (key == null || key.length() == 0) return body;
        try {
            String payload = body + "|" + ((System.currentTimeMillis() + Net.clockOffset) / 1000L);
            return payload + "|" + hmac(key, payload);
        } catch (Exception e) {
            return body;
        }
    }

    /** serverTime = the time (seconds) the ntfy server stored the message; 0 if unknown. */
    public static int verify(String key, String msg, long serverTime) {
        if (key == null || key.length() == 0) return OK;   // this box has no key yet (logged in before the update)
        int last = msg.lastIndexOf('|');
        if (last < 0) return UNSIGNED;
        String payload = msg.substring(0, last);
        String sig = msg.substring(last + 1);
        int prev = payload.lastIndexOf('|');
        if (prev < 0 || sig.length() != 64) return UNSIGNED;
        long ts;
        try {
            ts = Long.parseLong(payload.substring(prev + 1));
        } catch (NumberFormatException e) {
            return UNSIGNED;
        }
        String expect;
        try {
            expect = hmac(key, payload);
        } catch (Exception e) {
            return BADSIG;
        }
        if (!MessageDigest.isEqual(expect.getBytes(), sig.getBytes())) return BADSIG;
        long ref = serverTime > 0 ? serverTime : System.currentTimeMillis() / 1000L;
        if (Math.abs(ref - ts) > MAX_SKEW) return BADTIME;
        synchronized (seen) {
            long now = System.currentTimeMillis();
            java.util.Iterator<Map.Entry<String, Long>> it = seen.entrySet().iterator();
            while (it.hasNext()) {
                if (now - it.next().getValue() > 600000L) it.remove(); else break;
            }
            if (seen.containsKey(sig)) return REPLAY;
            seen.put(sig, now);
            while (seen.size() > 1000) {
                java.util.Iterator<String> k = seen.keySet().iterator();
                k.next();
                k.remove();
            }
        }
        return OK;
    }
}
