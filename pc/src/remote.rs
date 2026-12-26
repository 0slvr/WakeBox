//! Waking with confirmation: through the home box (like the phone app), or straight from this computer.
use crate::config::{NTFY, RTDB};
use crate::host::{self, Shared};
use crate::{crypto, lan, server};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::time::{Duration, Instant};

/// MAC -> the step it is at; the page shows it under the computer.
static STEPS: Mutex<Option<HashMap<String, String>>> = Mutex::new(None);

pub fn steps() -> HashMap<String, String> {
    STEPS.lock().unwrap().clone().unwrap_or_default()
}

fn set(mac: &str, step: &str) {
    STEPS.lock().unwrap().get_or_insert_with(HashMap::new).insert(mac.to_string(), step.to_string());
}

fn busy(step: &str) -> bool {
    ["sending", "box", "waiting"].contains(&step)
}

fn new_id() -> String {
    crypto::new_code().to_lowercase()
}

/// Sends a signed command and returns the channel where the answers starting with `wanted` arrive.
fn ask(cfg: &Shared, body: &str, wanted: Vec<String>, stop: &Arc<AtomicBool>) -> Option<mpsc::Receiver<String>> {
    let (topic, key) = {
        let c = cfg.lock().unwrap();
        (c.topic.clone(), c.key.clone())
    };
    let msg = crypto::sign(&key, body);
    let srv = [RTDB, NTFY].into_iter().find(|s| server::publish(s, &topic, &msg).is_ok())?;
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
    set(&mac, "sending");
    std::thread::spawn(move || {
        let remote = cfg.lock().unwrap().remote;
        let end = if remote { through_box(&cfg, &mac, &ip) } else { from_here(&cfg, &mac) };
        host::log(&format!("wake {mac}: {end}"));
        set(&mac, end);
    });
}

fn from_here(cfg: &Shared, mac: &str) -> &'static str {
    let ip = host::find_ip(cfg, mac, "");
    if ip.as_deref().is_some_and(lan::alive) {
        return "already";
    }
    if lan::wake(mac, 3).0 == 0 {
        return "send";
    }
    let Some(ip) = ip else { return "sent" };
    set(mac, "waiting");
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(180) {
        std::thread::sleep(Duration::from_secs(2));
        if lan::alive(&ip) {
            return "up";
        }
    }
    "down"
}

fn through_box(cfg: &Shared, mac: &str, ip: &str) -> &'static str {
    let id = new_id();
    let stop = Arc::new(AtomicBool::new(false));
    let body = format!("WAKE|{mac}|{id}|{ip}|Windows");
    let wanted = vec![format!("ACK|{id}|"), format!("PC|{id}|")];
    let Some(rx) = ask(cfg, &body, wanted, &stop) else { return "nonet" };
    let end = answers(mac, &rx);
    stop.store(true, Ordering::SeqCst);
    end
}

fn answers(mac: &str, rx: &mpsc::Receiver<String>) -> &'static str {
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
    set(mac, "waiting");
    let start = Instant::now();
    while start.elapsed() < Duration::from_secs(440) {
        let Ok(m) = rx.recv_timeout(Duration::from_secs(5)) else { continue };
        let p: Vec<&str> = m.split('|').collect();
        match (p.first().copied(), p.get(2).copied()) {
            (Some("PC"), Some("up")) => return "up",
            (Some("PC"), Some("already")) => return "already",
            (Some("PC"), Some("down")) => return "down",
            (Some("PC"), Some("cut")) => return "cut",
            _ => {}
        }
    }
    "down"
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
