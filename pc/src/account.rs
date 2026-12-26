//! The same online account as the phone app (Fb.java): sign in, then keep the box code and computers in step.
use crate::boxes;
use crate::config::Config;
use crate::host::{self, log, Shared};
use crate::{crypto, ui};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

const API_KEY: &str = "AIzaSyBZC8e-djhgCD9QUQmihz-pwG9v4DgE2E0";
const DOCS: &str = "https://firestore.googleapis.com/v1/projects/wakebox-b55dd/databases/(default)/documents";
const GOOGLE_ID: &str = "51150740942-sic64816vdsrj08tel0gd6ocf8bg08p2.apps.googleusercontent.com";
/// Secret of the "Desktop app" client, set by the build.
pub const GOOGLE_SECRET: Option<&str> = option_env!("GOOGLE_DESKTOP_SECRET");

static SYNC: Mutex<()> = Mutex::new(());
/// (unused, sign-in page while waiting, error)
pub static GOOGLE: Mutex<(String, String, String)> = Mutex::new((String::new(), String::new(), String::new()));
static BUSY: AtomicBool = AtomicBool::new(false);
static STARTED: AtomicBool = AtomicBool::new(false);

/// Starts the box once, however we got its link.
pub fn start_box(cfg: &Shared) {
    let listens = {
        let c = cfg.lock().unwrap();
        !c.topic.is_empty() && !c.guest
    };
    if listens && !STARTED.swap(true, Ordering::SeqCst) {
        host::start(cfg.clone());
    }
}

/// (status, answer); status 0 means no connection.
fn done(r: Result<ureq::Response, ureq::Error>) -> (u16, Value) {
    let (code, res) = match r {
        Ok(res) => (res.status(), res),
        Err(ureq::Error::Status(code, res)) => (code, res),
        Err(_) => return (0, Value::Null),
    };
    (code, res.into_string().ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default())
}

fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new().timeout(Duration::from_secs(20)).build()
}

fn error_of(code: u16, v: &Value) -> String {
    if code == 0 {
        return "NETWORK".into();
    }
    let m = v["error"]["message"].as_str().or(v["error"].as_str()).unwrap_or("ERROR");
    m.split(' ').next().unwrap_or("ERROR").to_string()
}

fn auth(path: &str, body: Value) -> Result<(String, String), String> {
    let url = format!("https://identitytoolkit.googleapis.com/v1/{path}?key={API_KEY}");
    let (code, v) = done(agent().post(&url).set("Content-Type", "application/json").send_string(&body.to_string()));
    match (v["localId"].as_str(), v["refreshToken"].as_str()) {
        (Some(uid), Some(refresh)) if code == 200 => Ok((uid.to_string(), refresh.to_string())),
        _ => Err(error_of(code, &v)),
    }
}

/// Username or email, like the app.
pub fn sign_in(cfg: &Shared, who: &str, pass: &str) -> Result<(), String> {
    let who = who.trim().to_lowercase();
    let who_is_email = who.contains('@');
    let email = if who_is_email {
        who
    } else {
        if who.is_empty() || !who.chars().all(|c| c.is_ascii_alphanumeric() || "_.-".contains(c)) {
            return Err("BAD_LOGIN".into());
        }
        let (code, v) = done(agent().get(&format!("{DOCS}/usernames/{who}")).call());
        if code == 0 {
            return Err("NETWORK".into());
        }
        crypto::open(&who, pass, v["fields"]["enc"]["stringValue"].as_str().unwrap_or("")).ok_or("BAD_LOGIN")?
    };
    let ids = auth("accounts:signInWithPassword", json!({"email": email, "password": pass, "returnSecureToken": true}))?;
    let refresh = ids.1.clone();
    let by_email = who_is_email;
    adopt(cfg, ids, &email)?;
    if by_email {
        refresh_username(&refresh, pass, &email);
    }
    Ok(())
}

fn id_token(refresh: &str) -> Result<String, String> {
    let url = format!("https://securetoken.googleapis.com/v1/token?key={API_KEY}");
    let (code, v) = done(agent().post(&url).send_form(&[("grant_type", "refresh_token"), ("refresh_token", refresh)]));
    v["id_token"].as_str().map(String::from).ok_or_else(|| error_of(code, &v))
}

fn patch(url: &str, token: &str, body: &Value) -> (u16, Value) {
    done(agent()
        .post(url)
        .set("Authorization", &format!("Bearer {token}"))
        .set("X-HTTP-Method-Override", "PATCH")
        .set("Content-Type", "application/json")
        .send_string(&body.to_string()))
}

/// After a password reset the username still holds the email locked with the old password.
fn refresh_username(refresh: &str, pass: &str, email: &str) {
    let Ok(token) = id_token(refresh) else { return };
    let uid = claim(&token, "user_id");
    let (_, v) = done(agent().get(&format!("{DOCS}/users/{uid}")).set("Authorization", &format!("Bearer {token}")).call());
    let Some(name) = v["fields"]["username"]["stringValue"].as_str().filter(|n| valid_user(n)) else { return };
    let body = json!({"fields": {"enc": {"stringValue": crypto::seal(name, pass, email)}}});
    patch(&format!("{DOCS}/usernames/{name}?updateMask.fieldPaths=enc"), &token, &body);
}

/// A value from the middle part of a sign-in token.
fn claim(token: &str, key: &str) -> String {
    let part = token.split('.').nth(1).unwrap_or("");
    let v: Value = URL_SAFE_NO_PAD.decode(part).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
    v[key].as_str().unwrap_or("").to_string()
}

/// The app's rule: 3 to 20 of a-z, 0-9, _ and ., starting with a letter or digit.
fn valid_user(u: &str) -> bool {
    (3..=20).contains(&u.len())
        && u.starts_with(|c: char| c.is_ascii_lowercase() || c.is_ascii_digit())
        && u.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '_' || c == '.')
}

/// Accounts made without an email get this stand-in address, as in the app.
const NO_MAIL: &str = "@wakebox.invalid";

/// A new account: the username is required, the email is not (but without it there is no password reset).
pub fn create(cfg: &Shared, user: &str, email: &str, pass: &str) -> Result<(), String> {
    let user = user.trim().to_lowercase();
    let mut email = email.trim().to_lowercase();
    if !valid_user(&user) {
        return Err("BAD_USER".into());
    }
    if pass.chars().count() < 8 {
        return Err("WEAK_PASSWORD".into());
    }
    if email.is_empty() {
        email = format!("{user}{NO_MAIL}");
    }
    match done(agent().get(&format!("{DOCS}/usernames/{user}")).call()).0 {
        404 => {}
        200 => return Err("USERNAME_TAKEN".into()),
        _ => return Err("NETWORK".into()),
    }
    let ids = auth("accounts:signUp", json!({"email": email, "password": pass, "returnSecureToken": true}))?;
    let (uid, refresh) = ids.clone();
    adopt(cfg, ids, &email)?;
    // the account exists now; only the name can still fail (taken a moment ago)
    let token = id_token(&refresh)?;
    let body = json!({"fields": {"uid": {"stringValue": uid}, "enc": {"stringValue": crypto::seal(&user, pass, &email)}}});
    let (code, v) = done(agent()
        .post(&format!("{DOCS}/usernames?documentId={user}"))
        .set("Authorization", &format!("Bearer {token}"))
        .set("Content-Type", "application/json")
        .send_string(&body.to_string()));
    if code != 200 {
        return Err(if code == 409 { "USERNAME_TAKEN".into() } else { error_of(code, &v) });
    }
    let body = json!({"fields": {"username": {"stringValue": user}}});
    let (code, v) = patch(&format!("{DOCS}/users/{uid}?updateMask.fieldPaths=username"), &token, &body);
    if code != 200 {
        return Err(error_of(code, &v));
    }
    Ok(())
}

fn delete(url: &str, token: &str) -> Result<(), String> {
    let (code, v) = done(agent().delete(url).set("Authorization", &format!("Bearer {token}")).call());
    if code == 200 || code == 404 { Ok(()) } else { Err(error_of(code, &v)) }
}

fn identity(method: &str, body: Value) -> (u16, Value) {
    let url = format!("https://identitytoolkit.googleapis.com/v1/accounts:{method}?key={API_KEY}");
    done(agent().post(&url).set("Content-Type", "application/json").send_string(&body.to_string()))
}

/// password, email, username or delete. Each needs the current password, which also gives the fresh
/// sign-in that Firebase asks for. Ok("pending") means a confirmation link was mailed first.
pub fn manage(cfg: &Shared, what: &str, pass: &str, value: &str) -> Result<&'static str, String> {
    let _one = SYNC.lock().unwrap();
    let (uid, old_refresh) = {
        let c = cfg.lock().unwrap();
        (c.uid.clone(), c.refresh.clone())
    };
    let token = id_token(&old_refresh)?;
    let email = claim(&token, "email");
    if email.is_empty() {
        return Err("NO_PASSWORD".into());
    }
    let (id, refresh) = auth("accounts:signInWithPassword", json!({"email": email, "password": pass, "returnSecureToken": true}))?;
    if id != uid {
        return Err("BAD_LOGIN".into());
    }
    let token = id_token(&refresh)?;
    let profile = format!("{DOCS}/users/{uid}");
    let (code, v) = done(agent().get(&profile).set("Authorization", &format!("Bearer {token}")).call());
    if code != 200 && code != 404 {
        return Err(error_of(code, &v));
    }
    let name = v["fields"]["username"]["stringValue"].as_str().filter(|n| valid_user(n)).unwrap_or("").to_string();

    // keeps the tokens of an account change, which replace the old ones
    let keep = |v: &Value, email: &str| {
        let mut c = cfg.lock().unwrap();
        if let Some(r) = v["refreshToken"].as_str() {
            c.refresh = r.to_string();
        }
        c.email = email.to_string();
        let _ = c.save();
    };
    let lock_email = |token: &str, pass: &str, email: &str| {
        if !name.is_empty() {
            let body = json!({"fields": {"enc": {"stringValue": crypto::seal(&name, pass, email)}}});
            patch(&format!("{DOCS}/usernames/{name}?updateMask.fieldPaths=enc"), token, &body);
        }
    };

    match what {
        "password" => {
            if value.chars().count() < 8 {
                return Err("WEAK_PASSWORD".into());
            }
            let (code, v) = identity("update", json!({"idToken": token, "password": value, "returnSecureToken": true}));
            if code != 200 {
                return Err(error_of(code, &v));
            }
            keep(&v, &email);
            lock_email(v["idToken"].as_str().unwrap_or(&token), value, &email);
        }
        "email" => {
            let new = value.trim().to_lowercase();
            if !new.contains('@') || new.ends_with(NO_MAIL) {
                return Err("INVALID_EMAIL".into());
            }
            let (code, v) = identity("update", json!({"idToken": token, "email": new, "returnSecureToken": true}));
            if code != 200 {
                if error_of(code, &v) != "OPERATION_NOT_ALLOWED" {
                    return Err(error_of(code, &v));
                }
                let (code, v) = identity("sendOobCode", json!({"requestType": "VERIFY_AND_CHANGE_EMAIL", "idToken": token, "newEmail": new}));
                return if code == 200 { Ok("pending") } else { Err(error_of(code, &v)) };
            }
            keep(&v, &new);
            lock_email(v["idToken"].as_str().unwrap_or(&token), pass, &new);
        }
        "username" => {
            let new = value.trim().to_lowercase();
            if !valid_user(&new) {
                return Err("BAD_USER".into());
            }
            if new == name {
                return Ok("");
            }
            // the new name is taken first, so a taken name changes nothing
            let body = json!({"fields": {"uid": {"stringValue": uid}, "enc": {"stringValue": crypto::seal(&new, pass, &email)}}});
            let (code, v) = done(agent()
                .post(&format!("{DOCS}/usernames?documentId={new}"))
                .set("Authorization", &format!("Bearer {token}"))
                .set("Content-Type", "application/json")
                .send_string(&body.to_string()));
            if code != 200 {
                return Err(if code == 409 { "USERNAME_TAKEN".into() } else { error_of(code, &v) });
            }
            let body = json!({"fields": {"username": {"stringValue": new}}});
            let (code, v) = patch(&format!("{profile}?updateMask.fieldPaths=username"), &token, &body);
            if code != 200 {
                return Err(error_of(code, &v));
            }
            if !name.is_empty() {
                let _ = delete(&format!("{DOCS}/usernames/{name}"), &token);
            }
        }
        "delete" => {
            // the data first, while we are certainly still allowed to remove it
            if !name.is_empty() {
                delete(&format!("{DOCS}/usernames/{name}"), &token)?;
            }
            delete(&profile, &token)?;
            let (code, v) = identity("delete", json!({"idToken": token}));
            if code != 200 && error_of(code, &v) != "USER_NOT_FOUND" {
                return Err(error_of(code, &v));
            }
            // the box and its computers stay on this computer
            let mut c = cfg.lock().unwrap();
            (c.uid, c.refresh, c.email, c.acct_pcs) = Default::default();
            c.save().map_err(|_| "save")?;
            log("the account was deleted");
        }
        _ => return Err("unknown".into()),
    }
    Ok("")
}

/// Sends the reset message. Only an email works: a username does not show its address without the password.
pub fn reset(email: &str) -> Result<(), String> {
    let email = email.trim().to_lowercase();
    if !email.contains('@') || email.ends_with(NO_MAIL) {
        return Err("BAD_EMAIL".into());
    }
    let url = format!("https://identitytoolkit.googleapis.com/v1/accounts:sendOobCode?key={API_KEY}");
    let body = json!({"requestType": "PASSWORD_RESET", "email": email});
    let (code, v) = done(agent().post(&url).set("Content-Type", "application/json").send_string(&body.to_string()));
    if code == 200 { Ok(()) } else { Err(error_of(code, &v)) }
}

/// Pick the account in the browser; Google sends the answer back to this computer.
pub fn google(cfg: Shared) {
    let Some(secret) = GOOGLE_SECRET.filter(|s| !s.is_empty()) else { return };
    if BUSY.swap(true, Ordering::SeqCst) {
        // pressed again: the browser page was probably closed, so open it again
        let url = GOOGLE.lock().unwrap().1.clone();
        if !url.is_empty() {
            ui::open_browser(&url);
        }
        return;
    }
    *GOOGLE.lock().unwrap() = Default::default();
    std::thread::spawn(move || {
        if let Err(e) = google_flow(&cfg, secret) {
            log(&format!("Google sign in failed ({e})"));
            *GOOGLE.lock().unwrap() = (String::new(), String::new(), e);
        } else {
            *GOOGLE.lock().unwrap() = Default::default();
        }
        BUSY.store(false, Ordering::SeqCst);
    });
}

fn google_flow(cfg: &Shared, secret: &str) -> Result<(), String> {
    let listener = TcpListener::bind("127.0.0.1:0").map_err(|_| "port")?;
    listener.set_nonblocking(true).map_err(|_| "port")?;
    let redirect = format!("http://127.0.0.1:{}", listener.local_addr().map_err(|_| "port")?.port());
    let verifier: String = (0..5).map(|_| crypto::new_code()).collect();
    let challenge = URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()));
    let state = crypto::new_code();
    let url = format!(
        "https://accounts.google.com/o/oauth2/v2/auth?client_id={GOOGLE_ID}&redirect_uri={redirect}&response_type=code\
         &scope=openid%20email%20profile&prompt=select_account&code_challenge={challenge}&code_challenge_method=S256&state={state}"
    );
    *GOOGLE.lock().unwrap() = (String::new(), url.clone(), String::new());
    ui::open_browser(&url);
    let code = wait_for_code(&listener, &state)?;
    let (status, t) = done(agent().post("https://oauth2.googleapis.com/token").send_form(&[
        ("client_id", GOOGLE_ID),
        ("client_secret", secret),
        ("code", &code),
        ("code_verifier", &verifier),
        ("redirect_uri", &redirect),
        ("grant_type", "authorization_code"),
    ]));
    let Some(id) = t["id_token"].as_str() else { return Err(error_of(status, &t)) };
    let body = json!({"postBody": format!("id_token={id}&providerId=google.com"), "requestUri": "http://localhost",
                      "returnSecureToken": true});
    let ids = auth("accounts:signInWithIdp", body)?;
    adopt(cfg, ids, "Google")
}

/// Waits up to 5 minutes for the browser to come back.
fn wait_for_code(listener: &TcpListener, state: &str) -> Result<String, String> {
    let end = Instant::now() + Duration::from_secs(300);
    while Instant::now() < end {
        let Ok((mut stream, _)) = listener.accept() else {
            std::thread::sleep(Duration::from_millis(200));
            continue;
        };
        let _ = stream.set_nonblocking(false);
        let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
        let mut buf = [0u8; 8192];
        let n = stream.read(&mut buf).unwrap_or(0);
        let request = String::from_utf8_lossy(&buf[..n]);
        let path = request.split_whitespace().nth(1).unwrap_or("");
        let query = path.split_once('?').map_or("", |x| x.1);
        let get = |name: &str| query.split('&').find_map(|p| p.split_once('=').filter(|x| x.0 == name).map(|x| decode(x.1)));
        // anything without our own random value is not the answer we asked for
        if get("state").as_deref() != Some(state) {
            let _ = stream.write_all(b"HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            continue;
        }
        let page = "<meta charset=utf-8><body style='font:20px sans-serif;text-align:center;padding:60px'>ارجع لبرنامج WakeBox<br>Go back to WakeBox";
        let _ = write!(stream, "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{page}", page.len());
        return get("code").ok_or_else(|| get("error").unwrap_or_else(|| "ERROR".into()));
    }
    Err("timeout".into())
}

/// Turns %2F and friends back into characters.
fn decode(s: &str) -> String {
    let b = s.as_bytes();
    let mut out = Vec::new();
    let mut i = 0;
    while i < b.len() {
        let hex = (b[i] == b'%').then(|| b.get(i + 1..i + 3)).flatten();
        match hex.and_then(|h| std::str::from_utf8(h).ok()).and_then(|h| u8::from_str_radix(h, 16).ok()) {
            Some(byte) => {
                out.push(byte);
                i += 3;
            }
            None => {
                out.push(b[i]);
                i += 1;
            }
        }
    }
    String::from_utf8_lossy(&out).into_owned()
}

/// Remembers the sign-in and takes over what the account holds. Nothing is kept if that fails.
fn adopt(cfg: &Shared, (uid, refresh): (String, String), name: &str) -> Result<(), String> {
    let mut new = cfg.lock().unwrap().clone();
    (new.uid, new.refresh, new.email, new.acct_pcs) = (uid, refresh, name.to_string(), String::new());
    let _one = SYNC.lock().unwrap();
    sync_into(&mut new)?;
    new.save().map_err(|_| "save")?;
    *cfg.lock().unwrap() = new;
    log("signed in to the account");
    start_box(cfg);
    Ok(())
}

/// One round: the account wins if it changed, else our changes are sent to it.
fn sync_into(c: &mut Config) -> Result<(), String> {
    boxes::on_main(c, sync_main)
}

fn sync_main(c: &mut Config) -> Result<(), String> {
    let url = format!("https://securetoken.googleapis.com/v1/token?key={API_KEY}");
    let (code, v) = done(agent().post(&url).send_form(&[("grant_type", "refresh_token"), ("refresh_token", &c.refresh)]));
    let Some(token) = v["id_token"].as_str() else { return Err(error_of(code, &v)) };
    if let Some(r) = v["refresh_token"].as_str() {
        c.refresh = r.to_string();
    }
    let bearer = format!("Bearer {token}");
    let doc = format!("{DOCS}/users/{}", c.uid);
    let (code, v) = done(agent().get(&doc).set("Authorization", &bearer).call());
    if code != 200 && code != 404 {
        return Err(error_of(code, &v));
    }
    let remote_code = v["fields"]["boxCode"]["stringValue"].as_str().unwrap_or("");
    let remote_pcs = v["fields"]["pcs"]["stringValue"].as_str().unwrap_or("");
    let linked = crypto::clean_code(remote_code);
    if remote_pcs != c.acct_pcs && (linked.is_some() || !remote_pcs.is_empty()) {
        c.pcs = host::encode(&host::pcs(remote_pcs));
        c.acct_pcs = remote_pcs.to_string();
    }
    match linked {
        // the account already has another home box: control it, two boxes on one link would both answer
        Some(k) if k != c.code => {
            c.link(k);
            c.remote = true;
        }
        Some(_) => {}
        None if c.code.is_empty() => c.link(crypto::new_code()),
        None => {}
    }
    if remote_code != c.code || c.pcs != c.acct_pcs {
        let body = json!({"fields": {
            "boxCode": {"stringValue": c.code},
            "pcs": {"stringValue": c.pcs},
            "updatedAt": {"integerValue": chrono::Utc::now().timestamp_millis().to_string()}}});
        let (code, v) = done(agent()
            .post(&format!("{doc}?updateMask.fieldPaths=boxCode&updateMask.fieldPaths=pcs&updateMask.fieldPaths=updatedAt"))
            .set("Authorization", &bearer)
            .set("X-HTTP-Method-Override", "PATCH")
            .set("Content-Type", "application/json")
            .send_string(&body.to_string()));
        if code != 200 {
            return Err(error_of(code, &v));
        }
        c.acct_pcs = c.pcs.clone();
    }
    Ok(())
}

/// Sends local changes within seconds, and looks for the phone's changes every 3 minutes.
pub fn watch(cfg: Shared) {
    std::thread::spawn(move || {
        let mut last: Option<Instant> = None;
        let mut failed = false;
        loop {
            std::thread::sleep(Duration::from_secs(10));
            let _one = SYNC.lock().unwrap();
            let due = last.map_or(true, |t| t.elapsed() > Duration::from_secs(180));
            let before = cfg.lock().unwrap().clone();
            if before.refresh.is_empty() || !(due || (boxes::served(&before).pcs != before.acct_pcs && !failed)) {
                continue;
            }
            last = Some(Instant::now());
            let mut new = before.clone();
            let res = sync_into(&mut new);
            let mut c = cfg.lock().unwrap();
            // changed or signed out meanwhile: try again next round
            if boxes::served(&c).pcs != boxes::served(&before).pcs || c.uid != before.uid {
                last = None;
                continue;
            }
            match res {
                Ok(()) => {
                    failed = false;
                    let (old, got) = (boxes::served(&before), boxes::served(&new));
                    boxes::edit_served(&mut c, |d| {
                        if got.code != old.code {
                            if got.remote {
                                d.remote = true;
                            }
                            (d.pcs_dirty, d.sched_dirty) = (false, false);
                        }
                        (d.topic, d.key, d.code, d.pcs) = (got.topic, got.key, got.code, got.pcs);
                    });
                    (c.acct_pcs, c.refresh) = (new.acct_pcs, new.refresh);
                }
                Err(e) => {
                    if !failed {
                        log(&format!("could not sync the account ({e})"));
                    }
                    failed = true;
                    if ["TOKEN_EXPIRED", "USER_NOT_FOUND", "USER_DISABLED", "INVALID_REFRESH_TOKEN"].contains(&e.as_str()) {
                        c.refresh.clear();
                    }
                }
            }
            if let Err(e) = c.save() {
                log(&format!("could not save settings: {e}"));
            }
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn usernames_follow_the_app() {
        assert!(valid_user("ali_1.x"));
        for bad in ["ab", "_ali", "Ali", "a b c", "abcdefghijklmnopqrstu", "a/b"] {
            assert!(!valid_user(bad), "{bad}");
        }
    }
}
