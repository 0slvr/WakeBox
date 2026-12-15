package com.wakebox.app;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * "Remember my login": keeps the username/email and the password the user typed on the account screen so they
 * do not have to type them again after logging out. It lives in its own file (not in the account settings), so
 * logging out leaves it alone; deleting the account or unticking the box removes it.
 * The password is encrypted with a key held by the Android Keystore (Android 6+). On older phones only the
 * username/email is remembered, never the password.
 */
public class Remember {
    private static final String FILE = "wakebox_remember";
    private static final String ALIAS = "wakebox_remember_key";

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean has(Context c) {
        return ident(c).length() > 0;
    }

    public static String ident(Context c) {
        return sp(c).getString("id", "");
    }

    /** The remembered password, or "" if none is saved or it cannot be decrypted any more. */
    public static String password(Context c) {
        String blob = sp(c).getString("pw", "");
        if (blob.length() == 0 || Build.VERSION.SDK_INT < 23) return "";
        try {
            return decrypt(blob);
        } catch (Exception e) {
            return "";
        }
    }

    public static void save(Context c, String ident, String password) {
        String blob = "";
        if (Build.VERSION.SDK_INT >= 23 && password != null && password.length() > 0) {
            try {
                blob = encrypt(password);
            } catch (Exception e) {
                blob = "";
            }
        }
        sp(c).edit().putString("id", ident == null ? "" : ident).putString("pw", blob).commit();
    }

    public static void clear(Context c) {
        sp(c).edit().clear().commit();
    }

    @TargetApi(23)
    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return kg.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }

    @TargetApi(23)
    private static String encrypt(String plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] ct = c.doFinal(plain.getBytes("UTF-8"));
        return Base64.encodeToString(c.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(ct, Base64.NO_WRAP);
    }

    @TargetApi(23)
    private static String decrypt(String blob) throws Exception {
        int i = blob.indexOf(':');
        byte[] iv = Base64.decode(blob.substring(0, i), Base64.NO_WRAP);
        byte[] ct = Base64.decode(blob.substring(i + 1), Base64.NO_WRAP);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(c.doFinal(ct), "UTF-8");
    }
}
