//! The same online account as the phone app (Fb.java): sign in, then keep the box code and computers in step.
use crate::config::Config;
use crate::host::{self, log, Shared};
use crate::{crypto, ui};
use serde_json::{json, Value};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

const API_KEY: &str = "AIzaSyBZC8e-djhgCD9QUQmihz-pwG9v4DgE2E0";
const DOCS: &str = "https://firestore.googleapis.com/v1/projects/wakebox-b55dd/databases/(default)/documents";
const GOOGLE_ID: &str = "51150740942-q4r0219tmnrhqs75c8chk7vm5b79oknl.apps.googleusercontent.com";
/// Set by the build from the same GitHub secret as the app.
pub const GOOGLE_SECRET: Option<&str> = option_env!("GOOGLE_CLIENT_SECRET");

static SYNC: Mutex<()> = Mutex::new(());
/// (code to type, page to open, error)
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

/// Google's "type this code" sign-in, as the app does on phones without the account picker.
pub fn google(cfg: Shared) {
    let Some(secret) = GOOGLE_SECRET.filter(|s| !s.is_empty()) else { return };
    if BUSY.swap(true, Ordering::SeqCst) {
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
    let (code, v) = done(agent().post("https://oauth2.googleapis.com/device/code")
        .send_form(&[("client_id", GOOGLE_ID), ("scope", "openid email profile")]));
    let (Some(device), Some(user)) = (v["device_code"].as_str(), v["user_code"].as_str()) else { return Err(error_of(code, &v)) };
    let url = v["verification_url"].as_str().unwrap_or("https://www.google.com/device").to_string();
    *GOOGLE.lock().unwrap() = (user.to_string(), url.clone(), String::new());
    ui::open_browser(&url);
    let mut wait = v["interval"].as_u64().unwrap_or(5).max(3);
    let end = Instant::now() + Duration::from_secs(v["expires_in"].as_u64().unwrap_or(300));
    while Instant::now() < end {
        std::thread::sleep(Duration::from_secs(wait));
        let (code, t) = done(agent().post("https://oauth2.googleapis.com/token").send_form(&[
            ("client_id", GOOGLE_ID),
            ("client_secret", secret),
            ("device_code", device),
            ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
        ]));
        if let Some(id) = t["id_token"].as_str() {
            let body = json!({"postBody": format!("id_token={id}&providerId=google.com"), "requestUri": "http://localhost",
                              "returnSecureToken": true});
            let ids = auth("accounts:signInWithIdp", body)?;
            return adopt(cfg, ids, "Google");
        }
        match error_of(code, &t).as_str() {
            "authorization_pending" | "NETWORK" => {}
            "slow_down" => wait += 5,
            e => return Err(e.to_string()),
        }
    }
    Err("expired_token".into())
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
        Some(k) if k != c.code => c.link(k),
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
