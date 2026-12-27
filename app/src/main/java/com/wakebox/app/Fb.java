package com.wakebox.app;

import java.util.List;
import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;

/**
 * The online account (Firebase Authentication + Cloud Firestore) through its plain REST interface, so it needs no
 * library and no Google Play Services. The account holds: the home box's pairing code, the computer list and a
 * timestamp. Every call here blocks, so call it from a background thread.
 */
public class Fb {
    public static final String API_KEY = "AIzaSyBZC8e-djhgCD9QUQmihz-pwG9v4DgE2E0";
    /** Accounts made without an email get this stand-in address (it can never receive mail). */
    public static final String NO_MAIL = "@wakebox.invalid";

    public static boolean isNoMail(String email) {
        return email != null && email.endsWith(NO_MAIL);
    }

    /**
     * Google sign-in (see the setup notes). Create an OAuth client of type "TVs and Limited Input devices" in the
     * Google Cloud project of this Firebase project and paste its id and secret here. Empty = the Google buttons
     * tell the user it is not set up. (For this client type Google itself says the secret is not confidential.)
     */
    public static final String GOOGLE_CLIENT_ID = "51150740942-q4r0219tmnrhqs75c8chk7vm5b79oknl.apps.googleusercontent.com";
    public static final String GOOGLE_CLIENT_SECRET = BuildConfig.GOOGLE_CLIENT_SECRET;

    public static boolean googleReady() {
        return GOOGLE_CLIENT_ID.length() > 0 && GOOGLE_CLIENT_SECRET.length() > 0;
    }

    /**
     * Native Google sign-in (the account picker sheet). Paste here the "Web client ID" of the Firebase project
     * (Firebase console > Authentication > Sign-in method > Google > Web SDK configuration). It is NOT secret.
     * The phone also needs an OAuth client of type "Android" (package com.wakebox.app + SHA-1 of the signing key)
     * in the same Google Cloud project; that one needs no id in the code. See GOOGLE_SIGNIN.md.
     * Empty = native sign-in is off and the code method (device flow above) is used.
     */
    public static final String GOOGLE_WEB_CLIENT_ID = "51150740942-q9nvqeks7lvq9rd61r1i9sadm1d6h0gp.apps.googleusercontent.com";

    public static final String PROJECT = "wakebox-b55dd";
    private static final String AUTH = "https://identitytoolkit.googleapis.com/v1/";
    private static final String TOKEN = "https://securetoken.googleapis.com/v1/token?key=" + API_KEY;
    private static final String DOCS = "https://firestore.googleapis.com/v1/projects/" + PROJECT
            + "/databases/(default)/documents/";

    /** While true, saving the computer list does not send it to the account (used when we just loaded it from there). */
    public static volatile boolean quiet = false;

    public static class Res {
        public boolean ok;
        public int code;
        public String error = "";
        public JSONObject json;
        /** true when the change was accepted but still needs the user to confirm it (a link was sent by email) */
        public boolean pending;
    }

    /** What the account holds. exists = false when nothing was saved there yet. */
    public static class Acct {
        public boolean ok;
        public boolean exists;
        public String code = "";
        public String pcs = "";
        public long ts;
        public String username = "";
        public String nickname = "";
        public String phone = "";
        public String error = "";
    }

    /** Result of turning a username + password into the account email. */
    public static class Resolved {
        public String email = "";
        public String error = "";
    }

    // ---------------- http ----------------

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    private static String errorOf(JSONObject j) {
        if (j == null) return "ERROR";
        JSONObject e = j.optJSONObject("error");
        if (e == null) return "ERROR";
        String m = e.optString("message", "");
        if (m.matches("[A-Z0-9_]+( .*)?")) return m.split(" ")[0];
        String st = e.optString("status", "");
        return st.length() > 0 ? st : "ERROR";
    }

    /** method: GET, POST, PATCH or DELETE (PATCH and DELETE are sent as POST + override header: old Android cannot send them). */
    private static Res call(Context c, String method, String url, String bearer, String body, String type) {
        Res r = new Res();
        HttpURLConnection con = null;
        try {
            con = Net.open(c, url);
            con.setConnectTimeout(12000);
            con.setReadTimeout(15000);
            con.setRequestMethod("GET".equals(method) ? "GET" : "POST");
            if ("PATCH".equals(method) || "DELETE".equals(method)) con.setRequestProperty("X-HTTP-Method-Override", method);
            if (bearer != null) con.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                byte[] b = body.getBytes("UTF-8");
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", type);
                con.setFixedLengthStreamingMode(b.length);
                OutputStream o = con.getOutputStream();
                o.write(b);
                o.close();
            }
            int code = con.getResponseCode();
            InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String text = in == null ? "" : read(in);
            r.code = code;
            r.ok = code >= 200 && code < 300;
            if (text.length() > 0) {
                try {
                    r.json = new JSONObject(text);
                } catch (Exception e) {
                    r.json = null;
                }
            }
            if (!r.ok) r.error = errorOf(r.json);
        } catch (Exception e) {
            r.ok = false;
            r.code = 0;
            r.error = "NETWORK";
        } finally {
            if (con != null) con.disconnect();
        }
        return r;
    }

    private static Res callJson(Context c, String method, String url, String bearer, JSONObject body) {
        return call(c, method, url, bearer, body == null ? null : body.toString(), "application/json; charset=UTF-8");
    }

    // ---------------- sign in ----------------

    public static Res signUp(Context c, Prefs p, String email, String pw) {
        return auth(c, p, "accounts:signUp", email, pw);
    }

    public static Res signIn(Context c, Prefs p, String email, String pw) {
        return auth(c, p, "accounts:signInWithPassword", email, pw);
    }

    private static Res auth(Context c, Prefs p, String path, String email, String pw) {
        try {
            JSONObject b = new JSONObject();
            b.put("email", email);
            b.put("password", pw);
            b.put("returnSecureToken", true);
            Res r = callJson(c, "POST", AUTH + path + "?key=" + API_KEY, null, b);
            if (r.ok && r.json != null) {
                String uid = r.json.optString("localId", "");
                String id = r.json.optString("idToken", "");
                String rf = r.json.optString("refreshToken", "");
                long secs = 3600;
                try {
                    secs = Long.parseLong(r.json.optString("expiresIn", "3600"));
                } catch (NumberFormatException e) {
                    // keep one hour
                }
                if (uid.length() == 0 || rf.length() == 0) {
                    r.ok = false;
                    r.error = "ERROR";
                } else {
                    p.fbSave(email, uid, rf, id, System.currentTimeMillis() + secs * 1000L);
                }
            }
            return r;
        } catch (Exception e) {
            Res r = new Res();
            r.error = "ERROR";
            return r;
        }
    }

    public static Res resetPassword(Context c, String email) {
        try {
            JSONObject b = new JSONObject();
            b.put("requestType", "PASSWORD_RESET");
            b.put("email", email);
            return callJson(c, "POST", AUTH + "accounts:sendOobCode?key=" + API_KEY, null, b);
        } catch (Exception e) {
            Res r = new Res();
            r.error = "ERROR";
            return r;
        }
    }

    /** A valid ID token, refreshed when it is about to expire. null = not signed in or no network. */
    public static String token(Context c, Prefs p) {
        if (!p.fbSignedIn()) return null;
        if (p.fbIdToken().length() > 0 && System.currentTimeMillis() < p.fbExpiry() - 60000L) return p.fbIdToken();
        try {
            String form = "grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(p.fbRefresh(), "UTF-8");
            Res r = call(c, "POST", TOKEN, null, form, "application/x-www-form-urlencoded");
            if (!r.ok || r.json == null) {
                // the account was removed or the password was changed elsewhere: sign out here too
                if ("TOKEN_EXPIRED".equals(r.error) || "USER_NOT_FOUND".equals(r.error)
                        || "USER_DISABLED".equals(r.error) || "INVALID_REFRESH_TOKEN".equals(r.error)) {
                    p.fbSignOut();
                }
                return null;
            }
            String id = r.json.optString("id_token", "");
            String rf = r.json.optString("refresh_token", p.fbRefresh());
            long secs = 3600;
            try {
                secs = Long.parseLong(r.json.optString("expires_in", "3600"));
            } catch (NumberFormatException e) {
                // keep one hour
            }
            if (id.length() == 0) return null;
            p.fbSetToken(rf, id, System.currentTimeMillis() + secs * 1000L);
            return id;
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------- the account's data (users/<uid>) ----------------

    private static String docUrl(Prefs p) {
        return DOCS + "users/" + p.fbUid();
    }

    private static String strField(JSONObject fields, String name) {
        if (fields == null) return "";
        JSONObject f = fields.optJSONObject(name);
        return f == null ? "" : f.optString("stringValue", "");
    }

    /** Reads what the account holds. ok = false means the read itself failed (see error). */
    public static Acct pull(Context c, Prefs p) {
        Acct a = new Acct();
        String tok = token(c, p);
        if (tok == null) {
            a.error = "NETWORK";
            return a;
        }
        Res r = call(c, "GET", docUrl(p), tok, null, null);
        if (r.code == 404) {
            a.ok = true;
            a.exists = false;
            return a;
        }
        if (!r.ok || r.json == null) {
            a.error = r.error;
            return a;
        }
        JSONObject fields = r.json.optJSONObject("fields");
        a.ok = true;
        a.exists = fields != null;
        a.code = strField(fields, "boxCode");
        a.pcs = strField(fields, "pcs");
        a.username = strField(fields, "username");
        a.nickname = strField(fields, "nickname");
        a.phone = strField(fields, "phone");
        p.fbSetNick(a.nickname);
        p.fbSetPhone(a.phone);
        a.ts = serverTime(r.json);
        if (a.ts == 0 && fields != null) {
            JSONObject t = fields.optJSONObject("updatedAt");
            if (t != null) {
                try {
                    a.ts = Long.parseLong(t.optString("integerValue", "0"));
                } catch (NumberFormatException e) {
                    a.ts = 0;
                }
            }
        }
        if (!Boxes.activeIsMain(p)) {   // the saved link and computers belong to the main box, not this one
            a.exists = true;
            a.code = p.boxCode();
            a.pcs = Pc.encode(p.pcs());
            a.ts = 0;
        }
        return a;
    }

    /** The time Firestore itself last changed the document (ms), so phone clocks do not matter. 0 if unknown. */
    private static long serverTime(JSONObject doc) {
        if (doc == null) return 0;
        String s = doc.optString("updateTime", "");
        if (s.length() < 20) return 0;
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            long ms = f.parse(s.substring(0, 19)).getTime();
            if (s.charAt(19) == '.') ms += Integer.parseInt((s.substring(20).replace("Z", "") + "000").substring(0, 3));
            return ms;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Saves this phone's box code and computer list to the account. */
    public static Res push(Context c, Prefs p) {
        Res bad = new Res();
        bad.error = "NETWORK";
        if (!Boxes.activeIsMain(p)) {   // extra boxes stay on this phone; the account keeps the main one
            bad.ok = true;
            bad.error = "";
            return bad;
        }
        String tok = token(c, p);
        if (tok == null) return bad;
        // read first: what the computer program or another phone added must not be written over
        Acct theirs = pull(c, p);
        if (!theirs.ok) {
            bad.error = theirs.error;
            return bad;
        }
        if (theirs.exists && theirs.code.equals(p.boxCode())) {
            List<Pc> mine = p.pcs();
            List<Pc> both = Pc.merge(Pc.decode(p.fbBase()), mine, Pc.decode(theirs.pcs));
            if (!Pc.encode(both).equals(Pc.encode(mine))) p.storePcs(both);
        }
        try {
            long now = System.currentTimeMillis();
            String list = Pc.encode(p.pcs());
            JSONObject fields = new JSONObject();
            fields.put("boxCode", new JSONObject().put("stringValue", p.boxCode()));
            fields.put("pcs", new JSONObject().put("stringValue", list));
            fields.put("updatedAt", new JSONObject().put("integerValue", String.valueOf(now)));
            JSONObject body = new JSONObject().put("fields", fields);
            String url = docUrl(p) + "?updateMask.fieldPaths=boxCode&updateMask.fieldPaths=pcs&updateMask.fieldPaths=updatedAt";
            Res r = callJson(c, "PATCH", url, tok, body);
            if (r.ok) {
                p.fbSetSynced(serverTime(r.json) > 0 ? serverTime(r.json) : now);
                p.fbSetBase(list);
            }
            return r;
        } catch (Exception e) {
            return bad;
        }
    }

    private static final Object PUSH_LOCK = new Object();

    /** Fire-and-forget push. Does nothing when not signed in, or while `quiet` is on. */
    public static void pushAsync(final Context c, final Prefs p) {
        if (quiet || !p.fbSignedIn()) return;
        new Thread(new Runnable() {
            public void run() {
                synchronized (PUSH_LOCK) {
                    push(c, p);
                }
            }
        }).start();
    }

    // ---------------- usernames (usernames/<name>: uid + the email encrypted with the password) ----------------

    /** 1 = free, 0 = taken, -1 = could not tell (no network). */
    public static int usernameFree(Context c, String name) {
        Res r = call(c, "GET", DOCS + "usernames/" + name, null, null, null);
        if (r.code == 404) return 1;
        if (r.ok) return 0;
        return -1;
    }

    /** Opens the stored email with the password. error = NETWORK, or BAD_LOGIN for an unknown name / wrong password. */
    public static Resolved resolveUsername(Context c, String name, String pw) {
        Resolved o = new Resolved();
        Res r = call(c, "GET", DOCS + "usernames/" + name, null, null, null);
        if (r.code == 0) {
            o.error = "NETWORK";
            return o;
        }
        if (!r.ok || r.json == null) {
            o.error = "BAD_LOGIN";
            return o;
        }
        String enc = strField(r.json.optJSONObject("fields"), "enc");
        String email = Crypto.openEmail(name, pw, enc);
        if (email == null || email.length() == 0) o.error = "BAD_LOGIN";
        else o.email = email;
        return o;
    }

    /** Takes the username for the signed-in account. error = USERNAME_TAKEN when someone else has it. */
    public static Res claimUsername(Context c, Prefs p, String name, String pw, String email) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        try {
            JSONObject fields = new JSONObject();
            fields.put("uid", new JSONObject().put("stringValue", p.fbUid()));
            fields.put("enc", new JSONObject().put("stringValue", Crypto.sealEmail(name, pw, email)));
            Res r = callJson(c, "POST", DOCS + "usernames?documentId=" + name, tok, new JSONObject().put("fields", fields));
            if (!r.ok) {
                if (r.code == 409 || "ALREADY_EXISTS".equals(r.error)) r.error = "USERNAME_TAKEN";
                return r;
            }
            JSONObject uf = new JSONObject().put("username", new JSONObject().put("stringValue", name));
            Res r2 = callJson(c, "PATCH", docUrl(p) + "?updateMask.fieldPaths=username", tok, new JSONObject().put("fields", uf));
            if (r2.ok) p.fbSetUser(name);
            return r2;
        } catch (Exception e) {
            return bad;
        }
    }

    /** Re-encrypts the stored email with the current password (keeps the username working after a password reset). */
    public static void refreshUsername(Context c, Prefs p, String name, String pw, String email) {
        String tok = token(c, p);
        if (tok == null) return;
        try {
            JSONObject fields = new JSONObject();
            fields.put("enc", new JSONObject().put("stringValue", Crypto.sealEmail(name, pw, email)));
            callJson(c, "PATCH", DOCS + "usernames/" + name + "?updateMask.fieldPaths=enc", tok, new JSONObject().put("fields", fields));
        } catch (Exception e) {
            // best effort
        }
    }

    /** Puts a real email on the signed-in account (call right after a fresh sign-in). */
    public static Res linkEmail(Context c, Prefs p, String email) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        try {
            JSONObject b = new JSONObject();
            b.put("idToken", tok);
            b.put("email", email);
            b.put("returnSecureToken", true);
            Res r = callJson(c, "POST", AUTH + "accounts:update?key=" + API_KEY, null, b);
            if (r.ok && r.json != null) {
                String id = r.json.optString("idToken", "");
                String rf = r.json.optString("refreshToken", "");
                long secs = 3600;
                try {
                    secs = Long.parseLong(r.json.optString("expiresIn", "3600"));
                } catch (NumberFormatException e) {
                    // keep one hour
                }
                if (id.length() > 0 && rf.length() > 0) {
                    String user = p.fbUser();
                    long synced = p.fbSynced();
                    p.fbSave(email, p.fbUid(), rf, id, System.currentTimeMillis() + secs * 1000L);
                    p.fbSetUser(user);
                    p.fbSetSynced(synced);
                }
            }
            return r;
        } catch (Exception e) {
            return bad;
        }
    }

    // ---------------- delete the whole online account ----------------

    /**
     * Permanently deletes the online account. A recent sign-in is checked first; then the saved data and the
     * username are removed, and the sign-in account last. error = CREDENTIAL_TOO_OLD_LOGIN_AGAIN when a fresh
     * login is needed, NETWORK when there is no connection.
     */
    public static Res deleteAccount(Context c, Prefs p) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        String name = p.fbUser();
        String uid = p.fbUid();
        try {
            // deleting needs a recent sign-in: check first, so nothing is removed if it would be refused
            String part = tok.split("\\.")[1];
            JSONObject claims = new JSONObject(new String(android.util.Base64.decode(part, android.util.Base64.URL_SAFE), "UTF-8"));
            if (System.currentTimeMillis() / 1000L - claims.optLong("auth_time") > 240) {
                bad.error = "CREDENTIAL_TOO_OLD_LOGIN_AGAIN";
                return bad;
            }
            // the data first, while we are certainly still allowed to remove it
            if (name.length() > 0) {
                Res d = call(c, "DELETE", DOCS + "usernames/" + name, tok, "", "application/json; charset=UTF-8");
                if (!d.ok && d.code != 404) return d;
            }
            if (uid.length() > 0) {
                Res d = call(c, "DELETE", DOCS + "users/" + uid, tok, "", "application/json; charset=UTF-8");
                if (!d.ok && d.code != 404) return d;
            }
            Res r = callJson(c, "POST", AUTH + "accounts:delete?key=" + API_KEY, null, new JSONObject().put("idToken", tok));
            if (!r.ok && !"USER_NOT_FOUND".equals(r.error)) return r;
            Res done = new Res();
            done.ok = true;
            done.code = 200;
            return done;
        } catch (Exception e) {
            return bad;
        }
    }

    // ======================================================================================================
    // Account management: password, email, username, nickname, mobile number, Google
    // ======================================================================================================

    /** How the account signs in, as the server knows it. */
    public static class Info {
        public boolean ok;
        public String error = "";
        public String email = "";
        public boolean hasPassword;
        public boolean hasGoogle;
        public String googleEmail = "";
    }

    private static long expiryOf(String secs) {
        long s = 3600;
        try {
            s = Long.parseLong(secs);
        } catch (NumberFormatException e) {
            // keep one hour
        }
        return System.currentTimeMillis() + s * 1000L;
    }

    /** Keeps the new tokens of an account update (they replace the old ones; nothing else changes). */
    private static void keepTokens(Prefs p, JSONObject j, String email) {
        if (j == null) return;
        String id = j.optString("idToken", "");
        String rf = j.optString("refreshToken", "");
        if (id.length() > 0 && rf.length() > 0) {
            p.fbReplaceTokens(email, rf, id, expiryOf(j.optString("expiresIn", "3600")));
        }
    }

    /** Asks the server which sign-in methods the account has, and remembers it. */
    public static Info lookup(Context c, Prefs p) {
        Info i = new Info();
        String tok = token(c, p);
        if (tok == null) {
            i.error = "NETWORK";
            return i;
        }
        try {
            Res r = callJson(c, "POST", AUTH + "accounts:lookup?key=" + API_KEY, null, new JSONObject().put("idToken", tok));
            if (!r.ok || r.json == null) {
                i.error = r.error;
                return i;
            }
            org.json.JSONArray users = r.json.optJSONArray("users");
            JSONObject u = users == null ? null : users.optJSONObject(0);
            if (u == null) {
                i.error = "USER_NOT_FOUND";
                return i;
            }
            i.email = u.optString("email", "");
            org.json.JSONArray pi = u.optJSONArray("providerUserInfo");
            if (pi != null) {
                for (int k = 0; k < pi.length(); k++) {
                    JSONObject o = pi.optJSONObject(k);
                    if (o == null) continue;
                    String id = o.optString("providerId", "");
                    if ("password".equals(id)) i.hasPassword = true;
                    if ("google.com".equals(id)) {
                        i.hasGoogle = true;
                        i.googleEmail = o.optString("email", "");
                    }
                }
            }
            i.ok = true;
            p.fbSetProviders(i.hasPassword, i.hasGoogle);
            return i;
        } catch (Exception e) {
            i.error = "NETWORK";
            return i;
        }
    }

    /** Proves the password again (the server wants a recent sign-in before it changes anything sensitive). */
    public static Res reauthPassword(Context c, Prefs p, String pw) {
        Res bad = new Res();
        try {
            JSONObject b = new JSONObject();
            b.put("email", p.fbEmail());
            b.put("password", pw);
            b.put("returnSecureToken", true);
            Res r = callJson(c, "POST", AUTH + "accounts:signInWithPassword?key=" + API_KEY, null, b);
            if (r.ok && r.json != null) {
                if (!p.fbUid().equals(r.json.optString("localId", ""))) {
                    r.ok = false;
                    r.error = "OTHER_ACCOUNT";
                    return r;
                }
                keepTokens(p, r.json, p.fbEmail());
            }
            return r;
        } catch (Exception e) {
            bad.error = "NETWORK";
            return bad;
        }
    }

    /** Sets a new password (or the first one, for an account that so far signs in with Google only). Needs a fresh sign-in. */
    public static Res changePassword(Context c, Prefs p, String newPw) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        try {
            JSONObject b = new JSONObject();
            b.put("idToken", tok);
            b.put("password", newPw);
            b.put("returnSecureToken", true);
            Res r = callJson(c, "POST", AUTH + "accounts:update?key=" + API_KEY, null, b);
            if (r.ok) {
                keepTokens(p, r.json, p.fbEmail());
                p.fbSetProviders(true, p.fbHasGoogle());
            }
            return r;
        } catch (Exception e) {
            return bad;
        }
    }

    /**
     * Changes the sign-in email. Needs a fresh sign-in. Some Firebase projects only allow "verify first": then a
     * confirmation link is mailed to the new address and the result has pending = true (nothing changed yet).
     */
    public static Res changeEmail(Context c, Prefs p, String newEmail) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        try {
            JSONObject b = new JSONObject();
            b.put("idToken", tok);
            b.put("email", newEmail);
            b.put("returnSecureToken", true);
            Res r = callJson(c, "POST", AUTH + "accounts:update?key=" + API_KEY, null, b);
            if (r.ok) {
                keepTokens(p, r.json, newEmail);
                return r;
            }
            if ("OPERATION_NOT_ALLOWED".equals(r.error)) {
                JSONObject v = new JSONObject();
                v.put("requestType", "VERIFY_AND_CHANGE_EMAIL");
                v.put("idToken", tok);
                v.put("newEmail", newEmail);
                Res r2 = callJson(c, "POST", AUTH + "accounts:sendOobCode?key=" + API_KEY, null, v);
                if (r2.ok) r2.pending = true;
                return r2;
            }
            return r;
        } catch (Exception e) {
            return bad;
        }
    }

    /**
     * Moves the account to a new username: the new name is taken first (so a taken name changes nothing), then the
     * old name is released. pw is the account password (it protects the stored email), email the sign-in email.
     */
    public static Res changeUsername(Context c, Prefs p, String newName, String pw, String email) {
        String old = p.fbUser();
        if (newName.equals(old)) {
            Res same = new Res();
            same.ok = true;
            same.code = 200;
            return same;
        }
        int free = usernameFree(c, newName);
        if (free == 0) {
            Res r = new Res();
            r.error = "USERNAME_TAKEN";
            return r;
        }
        if (free < 0) {
            Res r = new Res();
            r.error = "NETWORK";
            return r;
        }
        Res cl = claimUsername(c, p, newName, pw, email);
        if (!cl.ok) return cl;
        if (old.length() > 0) {
            String tok = token(c, p);
            if (tok != null) call(c, "DELETE", DOCS + "usernames/" + old, tok, "", "application/json; charset=UTF-8");   // best effort
        }
        return cl;
    }

    private static Res setProfileField(Context c, Prefs p, String field, String value) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        try {
            JSONObject fields = new JSONObject().put(field, new JSONObject().put("stringValue", value));
            return callJson(c, "PATCH", docUrl(p) + "?updateMask.fieldPaths=" + field, tok, new JSONObject().put("fields", fields));
        } catch (Exception e) {
            return bad;
        }
    }

    /** Nickname: shown in the app, kept in the account. Empty removes it. */
    public static Res setNickname(Context c, Prefs p, String nick) {
        Res r = setProfileField(c, p, "nickname", nick);
        if (r.ok) {
            p.fbSetNick(nick);
            String tok = token(c, p);
            if (tok != null) {
                try {
                    JSONObject b = new JSONObject();
                    b.put("idToken", tok);
                    b.put("displayName", nick);
                    b.put("returnSecureToken", false);
                    callJson(c, "POST", AUTH + "accounts:update?key=" + API_KEY, null, b);   // best effort: the name Google shows too
                } catch (Exception e) {
                    // ignore
                }
            }
        }
        return r;
    }

    /** Mobile number kept in the account as a contact number (not verified by SMS). Empty removes it. */
    public static Res setPhone(Context c, Prefs p, String phone) {
        Res r = setProfileField(c, p, "phone", phone);
        if (r.ok) p.fbSetPhone(phone);
        return r;
    }

    // ---------------- Google (OAuth "device" flow: no Play Services and no browser redirect needed) ----------------

    public static class DeviceCode {
        public boolean ok;
        public String error = "";
        public String device = "";
        public String user = "";
        public String url = "https://www.google.com/device";
        public int expires = 300;
        public int interval = 5;
    }

    private static String oauthError(Res r) {
        if (r.json != null) {
            Object e = r.json.opt("error");
            if (e instanceof String) return (String) e;
        }
        return r.error.length() > 0 ? r.error : "ERROR";
    }

    private static String enc(String s) throws Exception {
        return java.net.URLEncoder.encode(s, "UTF-8");
    }

    /** Step 1: ask Google for a short code the user types at google.com/device. */
    public static DeviceCode googleStart(Context c) {
        DeviceCode d = new DeviceCode();
        if (!googleReady()) {
            d.error = "NOT_READY";
            return d;
        }
        try {
            String form = "client_id=" + enc(GOOGLE_CLIENT_ID) + "&scope=" + enc("openid email profile");
            Res r = call(c, "POST", "https://oauth2.googleapis.com/device/code", null, form, "application/x-www-form-urlencoded");
            if (!r.ok || r.json == null) {
                d.error = r.code == 0 ? "NETWORK" : oauthError(r);
                return d;
            }
            d.device = r.json.optString("device_code", "");
            d.user = r.json.optString("user_code", "");
            String u = r.json.optString("verification_url", "");
            if (u.length() > 0) d.url = u;
            d.expires = r.json.optInt("expires_in", 300);
            d.interval = Math.max(3, r.json.optInt("interval", 5));
            d.ok = d.device.length() > 0 && d.user.length() > 0;
            if (!d.ok) d.error = "ERROR";
            return d;
        } catch (Exception e) {
            d.error = "NETWORK";
            return d;
        }
    }

    /** Step 2 (repeat): has the user finished? ok + json.id_token = yes; error authorization_pending = not yet. */
    public static Res googlePoll(Context c, String deviceCode) {
        Res bad = new Res();
        try {
            String form = "client_id=" + enc(GOOGLE_CLIENT_ID) + "&client_secret=" + enc(GOOGLE_CLIENT_SECRET)
                    + "&device_code=" + enc(deviceCode) + "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code");
            Res r = call(c, "POST", "https://oauth2.googleapis.com/token", null, form, "application/x-www-form-urlencoded");
            if (!r.ok) r.error = r.code == 0 ? "NETWORK" : oauthError(r);
            return r;
        } catch (Exception e) {
            bad.error = "NETWORK";
            return bad;
        }
    }

    /**
     * Turns Google's id_token into the Firebase account. link = true adds Google to the account that is signed in
     * now; link = false signs in (or creates the account). reauth = true only refreshes the sign-in of the account
     * that is signed in (it must be the same account). json.isNewUser tells a brand new account.
     */
    public static Res signInGoogle(Context c, Prefs p, String googleIdToken, boolean link, boolean reauth) {
        Res bad = new Res();
        bad.error = "NETWORK";
        try {
            JSONObject b = new JSONObject();
            b.put("postBody", "id_token=" + enc(googleIdToken) + "&providerId=google.com");
            b.put("requestUri", "http://localhost");
            b.put("returnSecureToken", true);
            b.put("returnIdpCredential", true);
            if (link) {
                String tok = token(c, p);
                if (tok == null) return bad;
                b.put("idToken", tok);
            }
            Res r = callJson(c, "POST", AUTH + "accounts:signInWithIdp?key=" + API_KEY, null, b);
            if (!r.ok || r.json == null) return r;
            String uid = r.json.optString("localId", "");
            String id = r.json.optString("idToken", "");
            String rf = r.json.optString("refreshToken", "");
            if (uid.length() == 0 || id.length() == 0 || rf.length() == 0) {
                r.ok = false;
                r.error = r.json.optBoolean("needConfirmation", false) ? "NEED_CONFIRMATION" : "ERROR";
                return r;
            }
            if (link || reauth) {
                if (!uid.equals(p.fbUid())) {
                    r.ok = false;
                    r.error = "OTHER_ACCOUNT";
                    return r;
                }
                p.fbReplaceTokens(p.fbEmail(), rf, id, expiryOf(r.json.optString("expiresIn", "3600")));
            } else {
                String em = r.json.optString("email", "");
                p.fbSave(em, uid, rf, id, expiryOf(r.json.optString("expiresIn", "3600")));
            }
            return r;
        } catch (Exception e) {
            return bad;
        }
    }

    /** Removes Google from the account (only sensible when the account also has a password). */
    public static Res unlinkGoogle(Context c, Prefs p) {
        Res bad = new Res();
        bad.error = "NETWORK";
        String tok = token(c, p);
        if (tok == null) return bad;
        try {
            JSONObject b = new JSONObject();
            b.put("idToken", tok);
            b.put("deleteProvider", new org.json.JSONArray().put("google.com"));
            b.put("returnSecureToken", true);
            Res r = callJson(c, "POST", AUTH + "accounts:update?key=" + API_KEY, null, b);
            if (r.ok) {
                keepTokens(p, r.json, p.fbEmail());
                p.fbSetProviders(p.fbHasPw(), false);
            }
            return r;
        } catch (Exception e) {
            return bad;
        }
    }
}
