//! The window: a small web page served only to this computer.
use crate::config::{self, Config};
use crate::host::{self, Shared};
use crate::backup;
use crate::boxes;
use crate::history;
use crate::{account, autostart, boot, crypto, invite, join, lan, remote};
use serde_json::{json, Value};
use std::io::{BufRead, BufReader, Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

const ADDR: &str = "127.0.0.1:47615";
const PAGE: &str = include_str!("page.html");

struct App {
    cfg: Shared,
    token: String,
    /// QR picture of the current invite code.
    qr: Arc<Mutex<(String, String)>>,
    inviting: Arc<AtomicBool>,
}

pub fn open_browser(url: &str) {
    let res = if cfg!(windows) {
        lan::command("rundll32").args(["url.dll,FileProtocolHandler", url]).spawn()
    } else {
        lan::command("xdg-open").arg(url).spawn()
    };
    if res.is_err() {
        println!("Open this in your browser: {url}");
    }
}

/// Its own window on Windows, the browser elsewhere.
fn open_window(token: &str) {
    let url = format!("http://{ADDR}/?t={token}");
    if cfg!(windows) {
        let started = std::env::current_exe().and_then(|exe| std::process::Command::new(exe).args(["native", &url]).spawn());
        if started.is_ok() {
            return;
        }
    }
    open_browser(&url);
}

/// Asks the copy already running to close (every version knows "quit").
fn quit_running(token: &str) {
    let Ok(mut s) = TcpStream::connect(ADDR) else { return };
    let _ = s.set_read_timeout(Some(Duration::from_secs(5)));
    let body = r#"{"action":"quit"}"#;
    let sent = write!(s, "POST /api HTTP/1.1\r\nHost: {ADDR}\r\nX-Token: {token}\r\nContent-Length: {}\r\n\r\n{body}", body.len());
    if sent.is_ok() {
        let _ = s.read_to_end(&mut Vec::new());
    }
}

pub fn serve(show: bool) {
    let token_file = config::path().with_file_name("ui-token");
    let mut bound = TcpListener::bind(ADDR);
    // opened by hand while another copy runs (maybe an older version): close that one and take its place
    if bound.is_err() && show {
        if let Ok(t) = std::fs::read_to_string(&token_file) {
            quit_running(&t);
            for _ in 0..20 {
                std::thread::sleep(Duration::from_millis(250));
                bound = TcpListener::bind(ADDR);
                if bound.is_ok() {
                    break;
                }
            }
        }
    }
    let Ok(listener) = bound else {
        println!("WakeBox is already running, or port 47615 is in use.");
        return;
    };
    // kept between starts, so an open page still works after an update
    let token = std::fs::read_to_string(&token_file)
        .ok()
        .filter(|t| t.len() == 24)
        .unwrap_or_else(|| format!("{}{}", crypto::new_code(), crypto::new_code()));
    let dir = token_file.parent().expect("has a folder");
    let _ = std::fs::create_dir_all(dir);
    // the token, log and sign-in are for this user only
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = std::fs::set_permissions(dir, std::fs::Permissions::from_mode(0o700));
    }
    let _ = std::fs::write(&token_file, &token);
    host::load_log();
    crate::poweroff::start();
    let saved = Config::load();
    let app = Arc::new(App {
        cfg: Arc::new(Mutex::new(saved.unwrap_or_default())),
        token: token.clone(),
        qr: Default::default(),
        inviting: Default::default(),
    });
    account::start_box(&app.cfg);
    account::watch(app.cfg.clone());
    crate::alerts::start(app.cfg.clone());
    #[cfg(windows)]
    {
        let (list, on_pick, token) = (app.clone(), app.clone(), token.clone());
        crate::tray::start(
            move || host::pcs(&list.cfg.lock().unwrap().pcs).into_iter().map(|p| (p.0, p.1)).collect(),
            move |id| match id {
                "open" => open_window(&token),
                "quit" => std::process::exit(0),
                mac => {
                    api(&on_pick, &json!({ "action": "wake", "mac": mac }));
                }
            },
        );
    }
    crate::update::watch();
    if show {
        open_window(&token);
    }
    for stream in listener.incoming().flatten() {
        let app = app.clone();
        std::thread::spawn(move || {
            let _ = request(&app, stream);
        });
    }
}

fn request(app: &App, mut s: TcpStream) -> std::io::Result<()> {
    s.set_read_timeout(Some(Duration::from_secs(10)))?;
    let mut r = BufReader::new(s.try_clone()?.take(131072));
    let mut first = String::new();
    r.read_line(&mut first)?;
    let (mut host_ok, mut authed, mut length) = (false, false, 0usize);
    loop {
        let mut line = String::new();
        if r.read_line(&mut line)? == 0 || line.trim().is_empty() {
            break;
        }
        if let Some((k, v)) = line.split_once(':') {
            let v = v.trim();
            match k.to_ascii_lowercase().as_str() {
                "host" => host_ok = v == ADDR,
                "x-token" => authed = v == app.token,
                "content-length" => length = v.parse().unwrap_or(0),
                _ => {}
            }
        }
    }
    let mut parts = first.split_whitespace();
    let (method, path) = (parts.next().unwrap_or(""), parts.next().unwrap_or(""));
    let (code, kind, body) = if !host_ok {
        ("403 Forbidden", "text/plain", "no".to_string())
    } else if method == "GET" && (path == "/" || path.starts_with("/?")) {
        ("200 OK", "text/html; charset=utf-8", PAGE.to_string())
    } else if !authed {
        ("403 Forbidden", "text/plain", "no".to_string())
    } else if method == "POST" && path == "/api" && length <= 65536 {
        let mut data = vec![0; length];
        r.read_exact(&mut data)?;
        let input: Value = serde_json::from_slice(&data).unwrap_or_default();
        ("200 OK", "application/json", api(app, &input).to_string())
    } else {
        ("404 Not Found", "text/plain", "no".to_string())
    };
    write!(s, "HTTP/1.1 {code}\r\nContent-Type: {kind}\r\nContent-Length: {}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n{body}", body.len())?;
    if body.contains("\"quit\":true") {
        s.flush()?;
        std::process::exit(0);
    }
    Ok(())
}

fn err(code: &str) -> Value {
    json!({ "error": code })
}

fn api(app: &App, v: &Value) -> Value {
    let arg = |k: &str| v[k].as_str().unwrap_or("").trim().to_string();
    let action = arg("action");
    let ready = !app.cfg.lock().unwrap().topic.is_empty();
    match action.as_str() {
        "login" => {
            return match account::sign_in(&app.cfg, &arg("user"), v["pass"].as_str().unwrap_or("")) {
                Ok(()) => json!({}),
                Err(e) => err(&e),
            }
        }
        "create" => {
            return match account::create(&app.cfg, &arg("user"), &arg("email"), v["pass"].as_str().unwrap_or("")) {
                Ok(()) => json!({}),
                Err(e) => err(&e),
            }
        }
        "reset" => {
            return match account::reset(&arg("user")) {
                Ok(()) => json!({}),
                Err(e) => err(&e),
            }
        }
        "manage" => {
            return match account::manage(&app.cfg, &arg("what"), v["pass"].as_str().unwrap_or(""), v["value"].as_str().unwrap_or("")) {
                Ok(note) => json!({ "note": note }),
                Err(e) => err(&e),
            }
        }
        "google" => {
            account::google(app.cfg.clone());
            return json!({});
        }
        "setup" => {
            let mut c = app.cfg.lock().unwrap();
            if ready || !c.topic.is_empty() {
                return err("already");
            }
            let mut new = Config::default();
            new.link(crypto::new_code());
            if new.save().is_err() {
                return err("save");
            }
            *c = new;
            drop(c);
            account::start_box(&app.cfg);
            return json!({});
        }
        "guest" => {
            let mut c = app.cfg.lock().unwrap();
            if !c.topic.is_empty() {
                return err("already");
            }
            let new = Config::guest();
            if new.save().is_err() {
                return err("save");
            }
            *c = new;
            return json!({});
        }
        "join" => {
            if ready {
                return err("already");
            }
            // no lock while waiting for the box: the page keeps asking for the state
            let code = match join(&arg("code")) {
                Ok(c) => c,
                Err(e) => return err(e),
            };
            let mut c = app.cfg.lock().unwrap();
            if !c.topic.is_empty() {
                return err("already");
            }
            let mut new = Config::default();
            new.link(code);
            new.remote = true;
            if new.save().is_err() {
                return err("save");
            }
            *c = new;
            drop(c);
            account::start_box(&app.cfg);
            return json!({});
        }
        _ => {}
    }
    if !ready {
        return json!({ "setup": true, "google": google_state() });
    }
    // a guest has no box: nothing that would need one
    let guest = app.cfg.lock().unwrap().guest;
    if guest && ["role", "invite", "addbox", "switch", "boxname", "boxremove", "boxmove", "schedule", "toggle", "unschedule"].contains(&action.as_str()) {
        return err("guest");
    }

    match action.as_str() {
        "state" => state(app),
        "clearhist" => {
            history::clear();
            json!({})
        }
        "addbox" => {
            let code = match join(&arg("code")) {
                Ok(c) => c,
                Err(e) => return err(e),
            };
            let mut c = app.cfg.lock().unwrap();
            boxes::add(&mut c, code);
            saved(&c)
        }
        "switch" | "boxname" | "boxremove" | "boxmove" => {
            let mut c = app.cfg.lock().unwrap();
            boxes::ensure(&mut c);
            let id = arg("id");
            match action.as_str() {
                "switch" => boxes::switch_to(&mut c, &id),
                "boxname" => boxes::rename(&mut c, &id, &arg("name"), &arg("home")),
                "boxremove" => boxes::remove(&mut c, &id),
                _ => boxes::move_by(&mut c, &id, if v["up"].as_bool().unwrap_or(false) { -1 } else { 1 }),
            }
            saved(&c)
        }
        "add" => {
            let name: String = arg("name").chars().filter(|x| !"|;,".contains(*x) && !x.is_control()).take(24).collect();
            let Some(mac) = lan::normalize(&arg("mac")) else { return err("mac") };
            let ip = arg("ip");
            if !ip.is_empty() && ip.parse::<std::net::Ipv4Addr>().is_err() {
                return err("ip");
            }
            let mut c = app.cfg.lock().unwrap();
            let mut list = host::pcs(&c.pcs);
            list.retain(|p| p.1 != mac);
            if list.len() >= 8 {
                return err("full");
            }
            list.push((if name.is_empty() { "PC".into() } else { name }, mac, ip));
            c.pcs = host::encode(&list);
            changed(app, &mut c, false)
        }
        "scan" => {
            let found: Vec<Value> = lan::scan().iter().map(|d| json!({"name": d.0, "mac": d.1, "ip": d.2})).collect();
            json!({ "found": found })
        }
        "remove" => {
            let mut c = app.cfg.lock().unwrap();
            let mut list = host::pcs(&c.pcs);
            list.retain(|p| p.1 != arg("mac"));
            c.pcs = host::encode(&list);
            changed(app, &mut c, false)
        }
        // NetTest.java: straight to the computer, no internet and no box
        "test" => {
            let Some(mac) = lan::normalize(&arg("mac")) else { return err("mac") };
            let ip = host::find_ip(&app.cfg, &mac, "");
            if ip.as_deref().is_some_and(lan::alive) {
                return json!({ "ip": ip, "on": true });
            }
            let same = ip.as_deref().map(lan::same_lan);
            // a known address elsewhere: a signal sent from here cannot reach it
            if same == Some(false) {
                return json!({ "ip": ip, "same": false });
            }
            json!({ "ip": ip, "sent": lan::wake(&mac, 3).0 })
        }
        "alive" => json!({ "on": arg("ip").parse::<std::net::Ipv4Addr>().is_ok() && lan::alive(&arg("ip")) }),
        "wake" => {
            let Some(mac) = lan::normalize(&arg("mac")) else { return err("mac") };
            let ip = host::pcs(&app.cfg.lock().unwrap().pcs).into_iter().find(|p| p.1 == mac).map(|p| p.2).unwrap_or_default();
            remote::wake(app.cfg.clone(), mac, ip);
            json!({})
        }
        "stop" => {
            let Some(mac) = lan::normalize(&arg("mac")) else { return err("mac") };
            remote::cancel(&mac);
            json!({})
        }
        "wakeall" => {
            let list = host::pcs(&app.cfg.lock().unwrap().pcs);
            for p in list {
                remote::wake(app.cfg.clone(), p.1, p.2);
            }
            json!({})
        }
        "status" => {
            if app.cfg.lock().unwrap().remote {
                remote::sync_lists(&app.cfg);
            }
            let (list, far) = {
                let c = app.cfg.lock().unwrap();
                (host::pcs(&c.pcs), c.remote)
            };
            let on: std::collections::HashMap<String, bool> = if far {
                let macs: Vec<String> = list.into_iter().map(|p| p.1).collect();
                if macs.is_empty() { Default::default() } else { remote::status(&app.cfg, &macs) }
            } else {
                list.into_iter()
                    .filter_map(|p| host::find_ip(&app.cfg, &p.1, "").map(|ip| (p.1, lan::alive(&ip))))
                    .collect()
            };
            // as a box, an answer means a second box is there
            json!({ "on": on, "box": if guest { "" } else { remote::box_state(&app.cfg) }, "far": far })
        }
        "export" | "restore" => {
            let pass = v["pass"].as_str().unwrap_or("");
            let mut c = app.cfg.lock().unwrap();
            if pass.chars().count() < 4 {
                return err("short");
            }
            if action == "export" {
                if c.topic.is_empty() {
                    return err("empty");
                }
                json!({ "text": backup::export(&c, pass) })
            } else if !c.refresh.is_empty() {
                // the account would overwrite what was restored
                err("signedin")
            } else if backup::restore(&mut c, &arg("text"), pass) {
                let out = saved(&c);
                drop(c);
                account::start_box(&app.cfg);
                out
            } else {
                err("wrong")
            }
        }
        "backup" => {
            let url = arg("url");
            let clean = if url.is_empty() { String::new() } else {
                let Some(s) = Config::clean_server(&url) else { return err("url") };
                s
            };
            let mut c = app.cfg.lock().unwrap();
            c.backup = clean;
            saved(&c)
        }
        "role" => {
            let mut c = app.cfg.lock().unwrap();
            let far = v["remote"].as_bool().unwrap_or(false);
            // controlling another box only makes sense with a shared account
            if far && c.refresh.is_empty() {
                return err("account");
            }
            // joined by code and no account: as a box it would be a second one on the same link
            if !far && c.remote && c.refresh.is_empty() {
                return err("account");
            }
            // only the main box can be served by this computer
            if !far && !boxes::active_is_main(&c) {
                return err("account");
            }
            c.remote = far;
            saved(&c)
        }
        "schedule" => {
            let item = format!("{},{},{},1", arg("mac").replace(':', ""), v["days"].as_u64().unwrap_or(0) & 127, arg("time").replace(':', ""));
            if host::schedules(&item).is_empty() {
                return err("schedule");
            }
            let mut c = app.cfg.lock().unwrap();
            let mut list: Vec<String> = c.sched.split(';').filter(|x| !x.is_empty()).map(String::from).collect();
            // an edit takes the old one's place and keeps it on or off
            let old = arg("replace");
            let item = match list.iter().position(|x| *x == old) {
                Some(i) => {
                    let off = list.remove(i).ends_with(",0");
                    if off { format!("{}0", &item[..item.len() - 1]) } else { item }
                }
                None => item,
            };
            if list.len() >= 12 {
                return err("full");
            }
            list.push(item);
            c.sched = list.join(";");
            changed(app, &mut c, true)
        }
        "unschedule" => {
            let item = arg("item");
            let mut c = app.cfg.lock().unwrap();
            c.sched = c.sched.split(';').filter(|x| *x != item).collect::<Vec<_>>().join(";");
            changed(app, &mut c, true)
        }
        "toggle" => {
            let item = arg("item");
            let mut c = app.cfg.lock().unwrap();
            c.sched = c
                .sched
                .split(';')
                .map(|x| match x.rsplit_once(',') {
                    Some((head, on)) if x == item => format!("{head},{}", if on == "0" { 1 } else { 0 }),
                    _ => x.to_string(),
                })
                .collect::<Vec<_>>()
                .join(";");
            changed(app, &mut c, true)
        }
        "invite" => {
            let secret = app.cfg.lock().unwrap().code.clone();
            if secret.is_empty() {
                return err("account");
            }
            if !app.inviting.swap(true, Ordering::SeqCst) {
                let (qr, busy) = (app.qr.clone(), app.inviting.clone());
                std::thread::spawn(move || {
                    invite(&secret, &mut |code| {
                        let text = format!("WAKEBOX:{}", crypto::dashed(code));
                        let svg = qrcode::QrCode::new(text.as_bytes())
                            .map(|q| q.render::<qrcode::render::svg::Color>().min_dimensions(220, 220).build())
                            .unwrap_or_default();
                        *qr.lock().unwrap() = (crypto::dashed(code), svg);
                    });
                    *qr.lock().unwrap() = Default::default();
                    busy.store(false, Ordering::SeqCst);
                });
            }
            json!({})
        }
        "autostart" => match autostart(v["on"].as_bool().unwrap_or(false)) {
            Ok(()) => json!({}),
            Err(_) => err("autostart"),
        },
        "quit" => json!({ "quit": true }),
        "logout" => {
            let _ = autostart(false);
            let _ = std::fs::remove_file(config::path());
            *app.cfg.lock().unwrap() = Config::default();
            host::clear_log();
            history::clear();
            json!({})
        }
        _ => err("unknown"),
    }
}

/// Saves, and while controlling sends the new list to the box too.
fn changed(app: &App, c: &mut Config, sched: bool) -> Value {
    if c.remote {
        if sched {
            c.sched_dirty = true;
        } else {
            c.pcs_dirty = true;
        }
    }
    let result = saved(c);
    if c.remote {
        // runs after the caller lets go of the settings
        remote::push_later(app.cfg.clone(), sched);
    }
    result
}

fn saved(c: &Config) -> Value {
    match c.save() {
        Ok(()) => json!({}),
        Err(_) => err("save"),
    }
}

/// null when this build has no Google secret.
fn google_state() -> Value {
    if account::GOOGLE_SECRET.map_or(true, str::is_empty) {
        return Value::Null;
    }
    let g = account::GOOGLE.lock().unwrap();
    json!({"code": g.0, "url": g.1, "error": g.2})
}

fn state(app: &App) -> Value {
    let c = app.cfg.lock().unwrap().clone();
    let pcs: Vec<Value> = host::pcs(&c.pcs).iter().map(|p| json!({"name": p.0, "mac": p.1, "ip": p.2})).collect();
    let sched: Vec<Value> = c.sched.split(';').filter(|x| !x.is_empty()).filter_map(|item| {
        let s = host::schedules(item).into_iter().next()?;
        Some(json!({"item": item, "on": s.4, "mac": s.0, "days": s.1, "time": format!("{:02}:{:02}", s.2, s.3)}))
    }).collect();
    let invite = if app.inviting.load(Ordering::SeqCst) {
        let q = app.qr.lock().unwrap();
        json!({"code": q.0, "svg": q.1})
    } else {
        Value::Null
    };
    let list: Vec<Value> = c.boxes.list.iter().map(|e| json!({"id": e.id, "name": e.name, "home": e.home, "main": e.main, "active": e.id == c.boxes.active})).collect();
    json!({"guest": c.guest, "boxes": list, "main": boxes::active_is_main(&c), "version": crate::update::VERSION, "build": crate::update::BUILD, "pcs": pcs, "sched": sched, "log": host::recent(), "hist": history::list(), "invite": invite, "account": c.code.is_empty(), "remote": c.remote, "backup": c.backup, "usual": host::pcs(&c.pcs).into_iter().map(|p| { let n = boot::usual(&p.1); (p.1, n) }).collect::<std::collections::HashMap<_, _>>(), "unsent": c.remote && (c.pcs_dirty || c.sched_dirty), "wake": remote::steps(),
           "google": google_state(), "signed": if c.refresh.is_empty() { "" } else { c.email.as_str() }})
}
