package com.wakebox.app;

import java.security.SecureRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pairing code: the home box generates a random 12-character code (about 59 bits) and the phone types or
 * pastes it. The code replaces the hand-made username + password, so nobody picks a weak or mistyped secret.
 * No look-alike characters (0/O, 1/I/L) so it is easy to read out and type.
 */
public class Pairing {
    /** Fixed account name used with a generated code (the code itself is the secret). */
    public static final String USER = "wakebox";
    private static final String ALPHA = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final Pattern DASHED = Pattern.compile(
            "([ABCDEFGHJKMNPQRSTUVWXYZ2-9]{4})-([ABCDEFGHJKMNPQRSTUVWXYZ2-9]{4})-([ABCDEFGHJKMNPQRSTUVWXYZ2-9]{4})");

    public static String newCode() {
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) sb.append(ALPHA.charAt(r.nextInt(ALPHA.length())));
        return sb.toString();
    }

    /** ABCDEFGHJKMN -> ABCD-EFGH-JKMN */
    public static String format(String c) {
        if (c == null || c.length() != 12) return c == null ? "" : c;
        return c.substring(0, 4) + "-" + c.substring(4, 8) + "-" + c.substring(8, 12);
    }

    /** Finds a code in typed or pasted text (also inside a whole shared message). Returns 12 characters or null. */
    public static String extract(String raw) {
        if (raw == null) return null;
        String up = raw.toUpperCase(java.util.Locale.ROOT);
        Matcher m = DASHED.matcher(up);
        if (m.find()) return m.group(1) + m.group(2) + m.group(3);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < up.length(); i++) {
            char ch = up.charAt(i);
            if (Character.isLetterOrDigit(ch)) sb.append(ch);
        }
        if (sb.length() != 12) return null;
        for (int i = 0; i < 12; i++) if (ALPHA.indexOf(sb.charAt(i)) < 0) return null;
        return sb.toString();
    }
}
