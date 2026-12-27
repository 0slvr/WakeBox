//! The home box: the same commands and answers as HostService.java.
use crate::boxes::{edit_served, served};
use crate::config::{Config, RTDB};
use crate::crypto::{self, Check};
use crate::{history, lan, server, watch};
use chrono::{Datelike, Local, TimeZone, Timelike};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

pub type Shared = Arc<Mutex<Config>>;

static LOG: Mutex<Vec<String>> = Mutex::new(Vec::new());

/// The last 60 log lines, newest first.
pub fn recent() -> Vec<String> {
    LOG.lock().unwrap().iter().rev().cloned().collect()
}

fn log_file() -> std::path::PathBuf {
    crate::config::path().with_file_name("log.txt")
}

/// Brings back the lines from before the last restart.
pub fn load_log() {
    if let Ok(text) = std::fs::read_to_string(log_file()) {
        *LOG.lock().unwrap() = text.lines().map(String::from).collect();
    }
}

pub fn clear_log() {
    LOG.lock().unwrap().clear();
    let _ = std::fs::remove_file(log_file());
}

pub fn log(s: &str) {
    let line = format!("[{}] {}", Local::now().format("%m-%d %H:%M:%S"), s);
    println!("{line}");
    let mut l = LOG.lock().unwrap();
    l.push(line);
    if l.len() > 60 {
        l.remove(0);
    }
    let _ = std::fs::write(log_file(), l.join("\n"));
}

fn save(c: &Config) {
    if let Err(e) = c.save() {
        log(&format!("could not save settings: {e}"));
    }
}

/// name,mac,ip;... -> (name, mac, ip), at most 8 like the app.
pub fn pcs(list: &str) -> Vec<(String, String, String)> {
    list.split(';')
        .filter_map(|item| {
            let mut f = item.split(',');
            let name = f.next()?.to_string();
            let mac = lan::normalize(f.next()?)?;
            Some((name, mac, f.next().unwrap_or("").to_string()))
        })
        .take(8)
        .collect()
}

pub fn encode(list: &[(String, String, String)]) -> String {
    list.iter().map(|p| format!("{},{},{}", p.0, p.1, p.2)).collect::<Vec<_>>().join(";")
}

/// Joins this side's list with the account's, using the list both agreed on last time (`base`), so a change
/// made on one side is never wiped by the other. Same rules as Pc.merge in the app.
pub fn merge(base: &str, mine: &str, theirs: &str) -> String {
    let (base, mine, theirs) = (pcs(base), pcs(mine), pcs(theirs));
    let find = |l: &[(String, String, String)], mac: &str| l.iter().find(|p| p.1 == mac).cloned();
    let mut out = Vec::new();
    for t in &theirs {
        match (find(&mine, &t.1), find(&base, &t.1)) {
            // changed here: keep ours, field by field
            (Some(m), Some(b)) => out.push((
                if m.0 == b.0 { t.0.clone() } else { m.0 },
                t.1.clone(),
                if m.2 == b.2 { t.2.clone() } else { m.2 },
            )),
            (Some(m), None) => out.push(m),
            // deleted here and untouched there: stays deleted
            (None, Some(b)) if b == *t => {}
            (None, _) => out.push(t.clone()),
        }
    }
    for m in &mine {
        // added here, or changed here after the other side deleted it
        if find(&theirs, &m.1).is_none() && find(&base, &m.1).as_ref() != Some(m) {
            out.push(m.clone());
        }
    }
    out.truncate(8);
    encode(&out)
}

/// Keeps valid schedules only: mac,days,HHMM,on;...
pub fn schedules(text: &str) -> Vec<(String, u8, u32, u32, bool)> {
    text.split(';')
        .filter_map(|item| {
            let f: Vec<&str> = item.split(',').collect();
            if f.len() < 4 || f[2].len() != 4 || !f[2].is_ascii() {
                return None;
            }
            let days = f[1].parse::<u8>().ok()? & 0x7F;
            let h = f[2][..2].parse::<u32>().ok()?;
            let m = f[2][2..].parse::<u32>().ok()?;
            let mac = lan::normalize(f[0])?;
            (days != 0 && h < 24 && m < 60).then_some((mac, days, h, m, f[3] == "1"))
        })
        .take(12)
        .collect()
}

/// The new list when `mac` is in it with another address, else None.
fn with_ip(list: &str, mac: &str, ip: &str) -> Option<String> {
    let mut l = pcs(list);
    let p = l.iter_mut().find(|p| p.1 == mac && p.2 != ip)?;
    p.2 = ip.to_string();
    Some(encode(&l))
}

/// From the phone, else the network table now, else the last one known (which is kept for next time).
pub fn find_ip(cfg: &Shared, mac: &str, given: &str) -> Option<String> {
    let fresh = if given.parse::<std::net::Ipv4Addr>().is_ok() { Some(given.to_string()) } else { lan::ip_for(mac) };
    let mut c = cfg.lock().unwrap();
    match fresh {
        Some(ip) => {
            // the box on screen and the one being served can both have this computer
            let shown = with_ip(&c.pcs, mac, &ip);
            let mine = with_ip(&served(&c).pcs, mac, &ip);
            let changed = shown.is_some() || mine.is_some();
            if let Some(list) = shown {
                c.pcs = list;
            }
            if let Some(list) = mine {
                edit_served(&mut c, |d| d.pcs = list);
            }
            if changed {
                save(&c);
            }
            Some(ip)
        }
        None => pcs(&c.pcs).into_iter().chain(pcs(&served(&c).pcs)).find(|p| p.1 == mac && !p.2.is_empty()).map(|p| p.2),
    }
}

/// The computer's name, or its address when it is not in the list.
pub fn name_of(cfg: &Shared, mac: &str) -> String {
    let c = cfg.lock().unwrap();
    pcs(&c.pcs).into_iter().chain(pcs(&served(&c).pcs)).find(|p| p.1 == mac).map(|p| p.0).unwrap_or_else(|| mac.to_string())
}

/// Starts the box in background threads.
pub fn start(cfg: Shared) {
    log("home box: listening started (keep this computer on)");
    let c = cfg.clone();
    std::thread::spawn(move || scheduler(c));
    for main in [true, false] {
        let c = cfg.clone();
        std::thread::spawn(move || listen_loop(c, main));
    }
}

fn listen_loop(cfg: Shared, main: bool) {
    let mut wait = 2;
    let mut last_reject: Option<Instant> = None;
    loop {
        let started = Instant::now();
        // read each time: signing in to an account can move the box to another link
        let topic = served(&cfg.lock().unwrap()).topic;
        if topic.is_empty() || topic == "guest" {
            std::thread::sleep(Duration::from_secs(2));
            continue;
        }
        let srv = if main { RTDB } else { cfg.lock().unwrap().backup_server() };
        let same = || {
            let c = cfg.lock().unwrap();
            served(&c).topic == topic && (main || c.backup_server() == srv)
        };
        let res = server::listen(srv, &topic, false, &same, &mut |msg, time| {
            handle(&cfg, srv, msg, time, &mut last_reject);
            true
        });
        if let Err(e) = res {
            log(&format!("connection to {srv} lost ({e}), retrying"));
        }
        if started.elapsed() > Duration::from_secs(60) {
            wait = 2;
        }
        std::thread::sleep(Duration::from_secs(wait));
        wait = (wait * 2).min(60);
    }
}

pub fn reply(cfg: &Shared, srv: &str, msg: &str) {
    let topic = served(&cfg.lock().unwrap()).topic;
    if let Err(e) = server::publish(srv, &topic, msg) {
        log(&format!("could not send the reply: {e}"));
    }
}

fn handle(cfg: &Shared, srv: &'static str, msg: &str, time: i64, last_reject: &mut Option<Instant>) {
    let a: Vec<&str> = msg.split('|').collect();
    let cmd = a[0];
    // our own replies pass through here too
    if !["WAKE", "PING", "GETMAC", "SETMAC", "GETPCS", "SETPCS", "PCST", "GETSCH", "SETSCH"].contains(&cmd) {
        return;
    }
    if served(&cfg.lock().unwrap()).remote {
        return;
    }
    let arg = |i: usize| a.get(i).copied().unwrap_or("");
    let second = ["WAKE", "SETMAC", "SETPCS", "SETSCH"].contains(&cmd);
    let id = if second { arg(2) } else { arg(1) };

    let key = served(&cfg.lock().unwrap()).key;
    let check = crypto::verify(&key, msg, time);
    if check != Check::Ok {
        if last_reject.map_or(true, |t| t.elapsed() > Duration::from_secs(60)) {
            *last_reject = Some(Instant::now());
            let why = if check == Check::BadTime { "time" } else { "auth" };
            log(&format!("rejected a {cmd} command ({why})"));
            history::add("sec", history::FAIL, why, "");
            let answer = match cmd {
                "WAKE" => format!("ACK|{id}|0|{why}"),
                "SETMAC" | "SETPCS" | "SETSCH" => format!("ACK|{id}|{why}"),
                "GETPCS" => format!("PCS|{id}|!{why}"),
                "GETSCH" => format!("SCH|{id}|!{why}"),
                "PCST" => format!("ST|{id}|!{why}"),
                "PING" => format!("PONG|{id}|{why}"),
                _ => format!("MAC|{id}|!{why}"),
            };
            reply(cfg, srv, &answer);
        }
        return;
    }
    {
        // the same command arriving twice (or on both servers) runs once
        let sig = msg.rsplit('|').next().unwrap_or("").to_string();
        let now = chrono::Utc::now().timestamp();
        let mut c = cfg.lock().unwrap();
        c.seen.retain(|s| now - s.1 <= 600);
        if c.seen.iter().any(|s| s.0 == sig) {
            return;
        }
        c.seen.push((sig, now));
        if cmd == "WAKE" || cmd.starts_with("SET") {
            save(&c);
        }
    }

    // our own search for a second box
    if cmd == "PING" && crate::remote::is_probe(id) {
        return;
    }

    match cmd {
        "PING" => reply(cfg, srv, &format!("PONG|{id}|ok|1")),
        "GETPCS" => {
            let l = served(&cfg.lock().unwrap()).pcs;
            reply(cfg, srv, &format!("PCS|{id}|{}", if l.is_empty() { "-" } else { &l }));
        }
        "SETPCS" => {
            let list = pcs(arg(1));
            if list.is_empty() && arg(1) != "-" {
                return reply(cfg, srv, &format!("ACK|{id}|bad"));
            }
            {
                let mut c = cfg.lock().unwrap();
                edit_served(&mut c, |d| d.pcs = encode(&list));
                save(&c);
            }
            log(&format!("saved {} computers", list.len()));
            reply(cfg, srv, &format!("ACK|{id}|set"));
        }
        "GETSCH" => {
            let l = served(&cfg.lock().unwrap()).sched;
            let l = if l.is_empty() { "-".to_string() } else { l };
            reply(cfg, srv, &format!("SCH|{id}|{l}|{}", Local::now().format("%H:%M")));
        }
        "SETSCH" => {
            let list = schedules(arg(1));
            if list.is_empty() && arg(1) != "-" {
                return reply(cfg, srv, &format!("ACK|{id}|bad"));
            }
            let text: Vec<String> = list
                .iter()
                .map(|s| format!("{},{},{:02}{:02},{}", s.0.replace(':', ""), s.1, s.2, s.3, s.4 as u8))
                .collect();
            {
                let mut c = cfg.lock().unwrap();
                edit_served(&mut c, |d| d.sched = text.join(";"));
                save(&c);
            }
            log("schedules saved");
            reply(cfg, srv, &format!("ACK|{id}|set"));
        }
        "GETMAC" => {
            let m = pcs(&served(&cfg.lock().unwrap()).pcs).first().map(|p| p.1.clone()).unwrap_or_else(|| "-".into());
            reply(cfg, srv, &format!("MAC|{id}|{m}"));
        }
        "SETMAC" => {
            let mac = lan::normalize(arg(1));
            let ok = mac.is_some();
            if let Some(mac) = mac {
                // keep it, as the Android box does: the phone is told it was saved
                let mut c = cfg.lock().unwrap();
                edit_served(&mut c, |d| {
                    let mut list = pcs(&d.pcs);
                    if list.len() < 8 && !list.iter().any(|p| p.1 == mac) {
                        list.push(("PC".into(), mac, String::new()));
                        d.pcs = encode(&list);
                    }
                });
                save(&c);
            }
            reply(cfg, srv, &format!("ACK|{id}|{}", if ok { "set" } else { "bad" }));
        }
        "PCST" => {
            let (cfg, id, macs) = (cfg.clone(), id.to_string(), arg(2).to_string());
            std::thread::spawn(move || {
                let st: Vec<String> = macs
                    .split(',')
                    .filter_map(lan::normalize)
                    .take(8)
                    .map(|mac| {
                        let state = match find_ip(&cfg, &mac, "") {
                            Some(ip) => if lan::alive(&ip) { "1" } else { "0" },
                            None => "?",
                        };
                        format!("{}={}", mac.replace(':', ""), state)
                    })
                    .collect();
                let st = if st.is_empty() { "-".to_string() } else { st.join(";") };
                reply(&cfg, srv, &format!("ST|{id}|{st}"));
            });
        }
        "WAKE" => {
            let Some(mac) = lan::normalize(arg(1)) else {
                return reply(cfg, srv, &format!("ACK|{id}|0|badmac"));
            };
            let ip = find_ip(cfg, &mac, arg(3));
            // checked beside the sending, so an off computer never delays the signal
            let probe = ip.clone().map(|ip| std::thread::spawn(move || lan::alive(&ip)));
            let (sent, targets) = lan::wake(&mac, 3);
            let chk = if ip.is_some() && sent > 0 { "|chk" } else { "" };
            reply(cfg, srv, &format!("ACK|{id}|{sent}|{targets}{chk}"));
            log(&format!("wake {mac}: sent {sent} packets"));
            let code = if sent > 0 { "sent" } else { "send" };
            history::add("in", history::level_of(code), code, &name_of(cfg, &mac));
            if let (Some(ip), true) = (ip, sent > 0) {
                let (cfg, id) = (cfg.clone(), id.to_string());
                let mac = mac.clone();
                std::thread::spawn(move || {
                    if probe.is_some_and(|t| t.join().unwrap_or(false)) {
                        log(&format!("{ip} was already on"));
                        history::add("pc", history::WARN, "already", &name_of(&cfg, &mac));
                        return reply(&cfg, srv, &format!("PC|{id}|already"));
                    }
                    watch::watch(&cfg, Some((srv, &id)), &mac, &ip);
                });
            }
        }
        _ => {}
    }
}

fn scheduler(cfg: Shared) {
    let mut last = chrono::Utc::now().timestamp() / 60;
    loop {
        std::thread::sleep(Duration::from_secs(15));
        let now = chrono::Utc::now().timestamp() / 60;
        if now <= last {
            last = now;
            continue;
        }
        if served(&cfg.lock().unwrap()).remote {
            last = now;
            continue;
        }
        let list = schedules(&served(&cfg.lock().unwrap()).sched);
        // catch up after sleep, but never more than 5 minutes late
        for minute in (last + 1).max(now - 5)..=now {
            let Some(t) = Local.timestamp_opt(minute * 60, 0).single() else { continue };
            let day = t.weekday().num_days_from_sunday();
            for s in &list {
                if s.4 && s.2 == t.hour() && s.3 == t.minute() && (s.1 >> day) & 1 == 1 {
                    let (sent, _) = lan::wake(&s.0, 3);
                    log(&format!("scheduled wake {}: sent {sent} packets", s.0));
                    let code = if sent > 0 { "sent" } else { "send" };
                    history::add("sched", history::level_of(code), code, &name_of(&cfg, &s.0));
                    let (cfg, mac) = (cfg.clone(), s.0.clone());
                    std::thread::spawn(move || {
                        if let Some(ip) = find_ip(&cfg, &mac, "") {
                            if !lan::alive(&ip) {
                                watch::watch(&cfg, None, &mac, &ip);
                            }
                        }
                    });
                }
            }
        }
        last = now;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn merging_keeps_both_sides_changes() {
        let a = "A,AA:AA:AA:AA:AA:AA,";
        let b = "B,BB:BB:BB:BB:BB:BB,";
        let c = "C,CC:CC:CC:CC:CC:CC,";
        let both = format!("{a};{b}");
        // each side added one
        assert_eq!(merge(a, &both, &format!("{a};{c}")), format!("{a};{c};{b}"));
        // a deletion is kept, from either side
        assert_eq!(merge(&both, a, &both), a);
        assert_eq!(merge(&both, &both, a), a);
        // renamed on one side, address learned on the other
        assert_eq!(merge(a, "A,AA:AA:AA:AA:AA:AA,1.2.3.4", "New,AA:AA:AA:AA:AA:AA,"), "New,AA:AA:AA:AA:AA:AA,1.2.3.4");
    }

    #[test]
    fn learns_an_address() {
        let list = "PC,AA:BB:CC:DD:EE:FF,";
        let new = with_ip(list, "AA:BB:CC:DD:EE:FF", "192.168.1.9").unwrap();
        assert_eq!(new, "PC,AA:BB:CC:DD:EE:FF,192.168.1.9");
        assert_eq!(with_ip(&new, "AA:BB:CC:DD:EE:FF", "192.168.1.9"), None);
        assert_eq!(with_ip(list, "11:22:33:44:55:66", "192.168.1.9"), None);
    }
}
