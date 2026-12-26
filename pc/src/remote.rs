//! Waking with confirmation: through the home box (like the phone app), or straight from this computer.
use crate::config::RTDB;
use crate::host::{self, Shared};
use crate::{boot, crypto, lan, server};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::time::{Duration, Instant};

/// MAC -> the step it is at; the page shows it under the computer.
static STEPS: Mutex<Option<HashMap<String, String>>> = Mutex::new(None);

pub fn steps() -> HashMap<String, String> {
    STEPS.lock().unwrap().clone().unwrap_or_default()
}

/// MAC -> which press is current; an older or stopped wake may no longer write its step.
static GENS: Mutex<Option<HashMap<String, u64>>> = Mutex::new(None);

fn bump(mac: &str) -> u64 {
    let mut g = GENS.lock().unwrap();
    let n = g.get_or_insert_with(HashMap::new).entry(mac.to_string()).or_insert(0);
    *n += 1;
    *n
}

fn current(mac: &str, gen: u64) -> bool {
    GENS.lock().unwrap().as_ref().and_then(|g| g.get(mac).copied()) == Some(gen)
}

/// "Stop waiting": the signal is already out, we only stop watching.
pub fn cancel(mac: &str) {
    bump(mac);
    if let Some(s) = STEPS.lock().unwrap().as_mut() {
        s.remove(mac);
    }
}

fn set(mac: &str, gen: u64, step: &str) {
    if !current(mac, gen) {
        return;
    }
    STEPS.lock().unwrap().get_or_insert_with(HashMap::new).insert(mac.to_string(), step.to_string());
}

fn busy(step: &str) -> bool {
    ["sending", "box", "waiting"].contains(&step)
}

fn new_id() -> String {
    crypto::new_code().to_lowercase()
}

/// Id of our own "is another box there?" question, which our own box must not answer.
static PROBE: Mutex<String> = Mutex::new(String::new());

pub fn is_probe(id: &str) -> bool {
    *PROBE.lock().unwrap() == id
}

/// (when, link, controlling, answer), so the message servers are not asked every 30 seconds.
static BOX: Mutex<Option<(Instant, String, bool, &'static str)>> = Mutex::new(None);

/// "online", "offline", "denied" or "nonet". As a home box, "online" means a second box answers on our link.
pub fn box_state(cfg: &Shared) -> &'static str {
    let (topic, far) = {
        let c = cfg.lock().unwrap();
        (c.topic.clone(), c.remote)
    };
    if let Some((at, t, f, state)) = BOX.lock().unwrap().as_ref() {
        // a missing box is looked for again sooner
        let keep = if far && *state != "online" { 30 } else { 300 };
        if *t == topic && *f == far && at.elapsed() < Duration::from_secs(keep) {
            return state;
        }
    }
    let state = ping(cfg, far);
    *BOX.lock().unwrap() = Some((Instant::now(), topic, far, state));
    state
}

fn ping(cfg: &Shared, far: bool) -> &'static str {
    let id = new_id();
    if !far {
        *PROBE.lock().unwrap() = id.clone();
    }
    let stop = Arc::new(AtomicBool::new(false));
    let Some(rx) = ask(cfg, &format!("PING|{id}"), vec![format!("PONG|{id}|")], &stop) else { return "nonet" };
    // PONG|id|ok|power  or  PONG|id|auth  or  PONG|id|time
    let answer = rx.recv_timeout(Duration::from_secs(15));
    stop.store(true, Ordering::SeqCst);
    match answer {
        Err(_) => "offline",
        Ok(m) if m.split('|').nth(2) == Some("ok") => "online",
        Ok(_) => "denied",
    }
}

/// Sends a signed command and returns the channel where the answers starting with `wanted` arrive.
fn ask(cfg: &Shared, body: &str, wanted: Vec<String>, stop: &Arc<AtomicBool>) -> Option<mpsc::Receiver<String>> {
    let (topic, key) = {
        let c = cfg.lock().unwrap();
        (c.topic.clone(), c.key.clone())
    };
    let backup = cfg.lock().unwrap().backup_server();
    server::sync_time();
    let msg = crypto::sign(&key, body);
    let srv = [RTDB, backup].into_iter().find(|s| server::publish(s, &topic, &msg).is_ok())?;
    let (tx, rx) = mpsc::channel();
    let stop = stop.clone();
    std::thread::spawn(move || {
        let alive = || !stop.load(Ordering::SeqCst);
        let mut seen: Vec<String> = Vec::new();
        while alive() {
            // `true` reads what is already there too, so a quick answer is not missed
            let _ = server::listen(srv, &topic, true, &alive, &mut |m, _| {
                if wanted.iter().any(|w| m.starts_with(w.as_str())) && !seen.iter().any(|s| s == m) {
                    seen.push(m.to_string());
                    return tx.send(m.to_string()).is_ok();
                }
                true
            });
            std::thread::sleep(Duration::from_secs(2));
        }
    });
    Some(rx)
}

/// Starts a wake in the background. A second press while one is running does nothing.
pub fn wake(cfg: Shared, mac: String, ip: String) {
    if steps().get(&mac).is_some_and(|s| busy(s)) {
        return;
    }
    let gen = bump(&mac);
    set(&mac, gen, "sending");
    std::thread::spawn(move || {
        let remote = cfg.lock().unwrap().remote;
        // on the same network the signal goes straight out, the box is only the way in from outside
        let direct = remote && lan::same_lan(&ip);
        let mut end = if remote && !direct { through_box(&cfg, &mac, &ip, gen) } else { from_here(&cfg, &mac, gen) };
        if direct && end == "send" {
            end = through_box(&cfg, &mac, &ip, gen);
        }
        host::log(&format!("wake {mac}: {end}"));
        // a cancelled wait is not a result
        if current(&mac, gen) {
            crate::history::add("wake", crate::history::level_of(end), end, &host::name_of(&cfg, &mac));
        }
        set(&mac, gen, end);
    });
}

fn from_here(cfg: &Shared, mac: &str, gen: u64) -> &'static str {
    let ip = host::find_ip(cfg, mac, "");
    if ip.as_deref().is_some_and(lan::alive) {
        return "already";
    }
    if lan::wake(mac, 3).0 == 0 {
        return "send";
    }
    let Some(ip) = ip else { return "sent" };
    set(mac, gen, "waiting");
    let start = Instant::now();
    let limit = Duration::from_secs(boot::limit(mac));
    while current(mac, gen) && start.elapsed() < limit {
        std::thread::sleep(Duration::from_secs(2));
        if lan::alive(&ip) {
            boot::record(mac, start.elapsed().as_secs());
            return "up";
        }
    }
    "down"
}

fn through_box(cfg: &Shared, mac: &str, ip: &str, gen: u64) -> &'static str {
    let id = new_id();
    let stop = Arc::new(AtomicBool::new(false));
    let device = if cfg!(windows) { "Windows" } else { "Linux" };
    let body = format!("WAKE|{mac}|{id}|{ip}|{device}");
    let wanted = vec![format!("ACK|{id}|"), format!("PC|{id}|"), format!("PX|{id}|")];
    let Some(rx) = ask(cfg, &body, wanted, &stop) else { return "nonet" };
    let end = answers(mac, gen, &rx);
    stop.store(true, Ordering::SeqCst);
    end
}

fn answers(mac: &str, gen: u64, rx: &mpsc::Receiver<String>) -> &'static str {
    // ACK|id|sent|targets|chk  or  ACK|id|0|why
    let Ok(ack) = rx.recv_timeout(Duration::from_secs(15)) else { return "nobox" };
    let a: Vec<&str> = ack.split('|').collect();
    match a.get(3).copied() {
        Some("auth") => return "auth",
        Some("time") => return "time",
        Some("badmac") => return "badmac",
        _ => {}
    }
    if a.get(2).and_then(|n| n.parse::<u32>().ok()).unwrap_or(0) == 0 {
        return "send";
    }
    if a.get(4).copied() != Some("chk") {
        return "sent";
    }
    set(mac, gen, "waiting");
    let start = Instant::now();
    while current(mac, gen) && start.elapsed() < Duration::from_secs(440) {
        let Ok(m) = rx.recv_timeout(Duration::from_secs(5)) else { continue };
        let p: Vec<&str> = m.split('|').collect();
        match (p.first().copied(), p.get(2).copied()) {
            (Some("PC"), Some("up")) => {
                if let Some(secs) = p.get(3).and_then(|s| s.parse().ok()) {
                    boot::record(mac, secs);
                }
                set(mac, gen, "up");
                return turned_off(mac, gen, rx);
            }
            (Some("PC"), Some("already")) => return "already",
            (Some("PC"), Some("down")) => return "down",
            (Some("PC"), Some("cut")) => return "cut",
            _ => {}
        }
    }
    "down"
}

/// The box stays with a started computer for 5 minutes and says if it turns off again (PX|id|off or cut).
fn turned_off(mac: &str, gen: u64, rx: &mpsc::Receiver<String>) -> &'static str {
    let start = Instant::now();
    while current(mac, gen) && start.elapsed() < Duration::from_secs(320) {
        let Ok(m) = rx.recv_timeout(Duration::from_secs(5)) else { continue };
        if m.starts_with("PX|") {
            return if m.split('|').nth(2) == Some("cut") { "cut" } else { "off" };
        }
    }
    "up"
}

/// Asks the home box which computers are on: MAC -> true/false.
pub fn status(cfg: &Shared, macs: &[String]) -> HashMap<String, bool> {
    let id = new_id();
    let stop = Arc::new(AtomicBool::new(false));
    let body = format!("PCST|{id}|{}", macs.join(","));
    let Some(rx) = ask(cfg, &body, vec![format!("ST|{id}|")], &stop) else { return HashMap::new() };
    let answer = rx.recv_timeout(Duration::from_secs(15)).unwrap_or_default();
    stop.store(true, Ordering::SeqCst);
    answer
        .split('|')
        .nth(2)
        .unwrap_or("")
        .split(';')
        .filter_map(|item| {
            let (mac, state) = item.split_once('=')?;
            let on = match state {
                "1" => true,
                "0" => false,
                _ => return None,
            };
            Some((lan::normalize(mac)?, on))
        })
        .collect()
}

/// One save to the box at a time, so an older list never lands after a newer one.
static SAVING: Mutex<()> = Mutex::new(());

/// (link, when) the box's lists were last read.
static PULLED: Mutex<Option<(String, Instant)>> = Mutex::new(None);

/// Sends the computers or the schedules to the box. The "dirty" mark stays until the box confirms.
fn push(cfg: &Shared, sched: bool) {
    let _one = SAVING.lock().unwrap();
    let (list, dirty, topic) = {
        let c = cfg.lock().unwrap();
        if sched { (c.sched.clone(), c.sched_dirty, c.topic.clone()) } else { (c.pcs.clone(), c.pcs_dirty, c.topic.clone()) }
    };
    if !dirty {
        return;
    }
    let id = new_id();
    let stop = Arc::new(AtomicBool::new(false));
    let cmd = if sched { "SETSCH" } else { "SETPCS" };
    let text = if list.is_empty() { "-" } else { list.as_str() };
    let Some(rx) = ask(cfg, &format!("{cmd}|{text}|{id}"), vec![format!("ACK|{id}|")], &stop) else { return };
    let ok = rx.recv_timeout(Duration::from_secs(15)).is_ok_and(|a| a.split('|').nth(2) == Some("set"));
    stop.store(true, Ordering::SeqCst);
    if ok {
        let mut c = cfg.lock().unwrap();
        // changed again meanwhile: the newer list is still to be sent
        // another box is on screen now: its mark is not ours to clear
        if c.topic != topic {
        } else if sched && c.sched == list {
            c.sched_dirty = false;
            let _ = c.save();
        } else if !sched && c.pcs == list {
            c.pcs_dirty = false;
            let _ = c.save();
        }
    }
}

/// Saves a local change on the box without keeping the window waiting.
pub fn push_later(cfg: Shared, sched: bool) {
    std::thread::spawn(move || push(&cfg, sched));
}

/// Reads one list from the box; None when it did not answer or refused.
fn fetch(cfg: &Shared, cmd: &str, tag: &str) -> Option<String> {
    let id = new_id();
    let stop = Arc::new(AtomicBool::new(false));
    let rx = ask(cfg, &format!("{cmd}|{id}"), vec![format!("{tag}|{id}|")], &stop)?;
    let answer = rx.recv_timeout(Duration::from_secs(15));
    stop.store(true, Ordering::SeqCst);
    let list = answer.ok()?.split('|').nth(2)?.to_string();
    (!list.starts_with('!')).then_some(list)
}

/// While controlling: sends what is waiting, then every 5 minutes takes the box's lists.
pub fn sync_lists(cfg: &Shared) {
    push(cfg, false);
    push(cfg, true);
    let topic = cfg.lock().unwrap().topic.clone();
    {
        let mut p = PULLED.lock().unwrap();
        if p.as_ref().is_some_and(|(t, at)| *t == topic && at.elapsed() < Duration::from_secs(300)) {
            return;
        }
        *p = Some((topic.clone(), Instant::now()));
    }
    let pcs = fetch(cfg, "GETPCS", "PCS");
    let sched = fetch(cfg, "GETSCH", "SCH");
    let mut c = cfg.lock().unwrap();
    if c.topic != topic || !c.remote {
        return;
    }
    // an empty list of computers on the box never wipes the ones here
    if let Some(list) = pcs {
        let list = host::pcs(&list);
        if !c.pcs_dirty && !list.is_empty() {
            c.pcs = host::encode(&list);
        }
    }
    // schedules only run on the box, so what it has is what there is
    if let Some(list) = sched {
        if !c.sched_dirty {
            c.sched = if list == "-" { String::new() } else { list };
        }
    }
    let _ = c.save();
}
