package com.wakebox.app;

import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/** Moves the boxes and computers to another phone as one password-protected text. */
class Backup {
    private static final String HEAD = "WB1:";
    // the link to the boxes and the computers; account sign-in data is deliberately left out
    private static final String[] KEYS = {"user", "topic", "mode", "key", "mac", "pcip", "paircode", "boxcode",
            "pcs", "boxpcs", "boxsched", "activesrv", "pcsel", "activeat", "sch_last", "boxes", "box_id",
            "guest", "server"};

    static String export(Prefs p, String password) throws Exception {
        JSONArray a = new JSONArray();
        for (String k : KEYS) {
            Object v = p.sp().getAll().get(k);
            if (v == null) continue;
            String type = v instanceof Boolean ? "b" : v instanceof Integer ? "i" : v instanceof Long ? "l" : "s";
            a.put(new JSONObject().put("k", k).put("t", type).put("v", v));
        }
        byte[] salt = new byte[16], iv = new byte[16];
        SecureRandom r = new SecureRandom();
        r.nextBytes(salt);
        r.nextBytes(iv);
        byte[] keys = derive(password, salt);
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keys, 0, 32, "AES"), new IvParameterSpec(iv));
        byte[] data = c.doFinal(a.toString().getBytes("UTF-8"));
        byte[] out = new byte[32 + data.length + 32];
        System.arraycopy(salt, 0, out, 0, 16);
        System.arraycopy(iv, 0, out, 16, 16);
        System.arraycopy(data, 0, out, 32, data.length);
        System.arraycopy(sign(keys, out, out.length - 32), 0, out, out.length - 32, 32);
        return HEAD + Base64.encodeToString(out, Base64.NO_WRAP);
    }

    /** False when the text or the password is wrong; nothing is changed then. */
    static boolean restore(Prefs p, String text, String password) {
        try {
            String t = text.replaceAll("\\s", "");
            if (!t.startsWith(HEAD)) return false;
            byte[] in = Base64.decode(t.substring(HEAD.length()), Base64.DEFAULT);
            if (in.length < 80) return false;
            byte[] keys = derive(password, Arrays.copyOfRange(in, 0, 16));
            if (!MessageDigest.isEqual(sign(keys, in, in.length - 32), Arrays.copyOfRange(in, in.length - 32, in.length))) {
                return false;
            }
            Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keys, 0, 32, "AES"), new IvParameterSpec(in, 16, 16));
            JSONArray a = new JSONArray(new String(c.doFinal(in, 32, in.length - 64), "UTF-8"));
            SharedPreferences.Editor ed = p.sp().edit();
            for (String k : KEYS) ed.remove(k);
            ed.remove("box_adding");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String k = o.getString("k"), type = o.getString("t");
                if ("b".equals(type)) ed.putBoolean(k, o.getBoolean("v"));
                else if ("i".equals(type)) ed.putInt(k, o.getInt("v"));
                else if ("l".equals(type)) ed.putLong(k, o.getLong("v"));
                else ed.putString(k, o.getString("v"));
            }
            if (!ed.commit()) return false;
            p.snapshot();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] derive(String password, byte[] salt) throws Exception {
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                .generateSecret(new PBEKeySpec(password.toCharArray(), salt, 20000, 512)).getEncoded();
    }

    private static byte[] sign(byte[] keys, byte[] data, int length) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(keys, 32, 32, "HmacSHA256"));
        m.update(data, 0, length);
        return m.doFinal();
    }
}
