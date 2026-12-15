package com.wakebox.app;

import android.util.Base64;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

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

    // ---------------- username -> email (the email is stored encrypted with the password) ----------------

    private static final int UN_ROUNDS = 150000;

    /** Two 32-byte keys (encrypt, mac) from username + password. The password is hashed to ASCII first so that
     *  non-Latin passwords give the same keys on every Android version. */
    private static byte[][] unKeys(String name, String pw) throws Exception {
        byte[] sh = MessageDigest.getInstance("SHA-256").digest(pw.getBytes("UTF-8"));
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < sh.length; i++) hex.append(String.format(Locale.US, "%02x", sh[i] & 0xff));
        byte[] salt = ("wakebox-un-v1:" + name.trim().toLowerCase(Locale.ROOT)).getBytes("UTF-8");
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1");
        byte[] k = f.generateSecret(new PBEKeySpec(hex.toString().toCharArray(), salt, UN_ROUNDS, 512)).getEncoded();
        return new byte[][]{Arrays.copyOfRange(k, 0, 32), Arrays.copyOfRange(k, 32, 64)};
    }

    /** base64(iv + AES-CBC(email) + HMAC). Only someone who knows the password can open it. */
    public static String sealEmail(String name, String pw, String email) throws Exception {
        byte[][] k = unKeys(name, pw);
        byte[] iv = new byte[16];
        new SecureRandom().nextBytes(iv);
        Cipher ci = Cipher.getInstance("AES/CBC/PKCS5Padding");
        ci.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k[0], "AES"), new IvParameterSpec(iv));
        byte[] ct = ci.doFinal(email.getBytes("UTF-8"));
        byte[] body = new byte[16 + ct.length];
        System.arraycopy(iv, 0, body, 0, 16);
        System.arraycopy(ct, 0, body, 16, ct.length);
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(k[1], "HmacSHA256"));
        byte[] tag = m.doFinal(body);
        byte[] all = new byte[body.length + tag.length];
        System.arraycopy(body, 0, all, 0, body.length);
        System.arraycopy(tag, 0, all, body.length, tag.length);
        return Base64.encodeToString(all, Base64.NO_WRAP);
    }

    /** The email, or null when the password is wrong or the data is damaged. */
    public static String openEmail(String name, String pw, String blob) {
        try {
            byte[] all = Base64.decode(blob, Base64.NO_WRAP);
            if (all.length < 16 + 16 + 32) return null;
            byte[][] k = unKeys(name, pw);
            byte[] body = Arrays.copyOfRange(all, 0, all.length - 32);
            byte[] tag = Arrays.copyOfRange(all, all.length - 32, all.length);
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(k[1], "HmacSHA256"));
            if (!MessageDigest.isEqual(m.doFinal(body), tag)) return null;
            Cipher ci = Cipher.getInstance("AES/CBC/PKCS5Padding");
            ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k[0], "AES"), new IvParameterSpec(Arrays.copyOfRange(body, 0, 16)));
            return new String(ci.doFinal(body, 16, body.length - 16), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }
}
