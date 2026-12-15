package com.wakebox.app;

import java.security.MessageDigest;
import java.util.Locale;

public class Crypto {
    /** The signing key (never sent anywhere, and it cannot be worked out from the channel name). */
    public static String keyFor(String user, String pass) throws Exception {
        String u = user.trim().toLowerCase(Locale.ROOT);
        byte[] salt = ("wakebox-key-v1:" + u).getBytes("UTF-8");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] h = md.digest(("wakebox-key-v1:" + u + ":" + pass).getBytes("UTF-8"));
        for (int i = 0; i < 20000; i++) {
            md.reset();
            md.update(h);
            md.update(salt);
            h = md.digest();
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < h.length; i++) sb.append(String.format(Locale.US, "%02x", h[i] & 0xff));
        return sb.toString();
    }

    /** Turns username + password into a long private channel name. Same input = same channel on every device. */
    public static String topicFor(String user, String pass) throws Exception {
        String u = user.trim().toLowerCase(Locale.ROOT);
        byte[] salt = ("wakebox-v1:" + u).getBytes("UTF-8");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] h = md.digest(("wakebox-v1:" + u + ":" + pass).getBytes("UTF-8"));
        for (int i = 0; i < 20000; i++) {
            md.reset();
            md.update(h);
            md.update(salt);
            h = md.digest();
        }
        StringBuilder sb = new StringBuilder("wb");
        for (int i = 0; i < 20; i++) {
            sb.append(String.format(Locale.US, "%02x", h[i] & 0xff));
        }
        return sb.toString();
    }
}
