//! The same online account as the phone app (Fb.java): sign in, then keep the box code and computers in step.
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
    if !cfg.lock().unwrap().topic.is_empty() && !STARTED.swap(true, Ordering::SeqCst) {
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
    let email = if who.contains('@') {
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
    adopt(cfg, ids, &email)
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
            let due = last.map_or(true, |t| t.elapsed() > Duration::from_secs(180));
            let before = cfg.lock().unwrap().clone();
            if before.refresh.is_empty() || !(due || (before.pcs != before.acct_pcs && !failed)) {
                continue;
            }
            last = Some(Instant::now());
            let _one = SYNC.lock().unwrap();
            let mut new = before.clone();
            let res = sync_into(&mut new);
            let mut c = cfg.lock().unwrap();
            // changed or signed out meanwhile: try again next round
            if c.pcs != before.pcs || c.uid != before.uid {
                last = None;
                continue;
            }
            match res {
                Ok(()) => {
                    failed = false;
                    if new.code != before.code && new.remote {
                        c.remote = true;
                    }
                    (c.topic, c.key, c.code, c.pcs) = (new.topic, new.key, new.code, new.pcs);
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
