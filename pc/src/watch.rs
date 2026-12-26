//! After a wake: did it start, did the power go, did it turn off again? (Like the Android box.)
use crate::history;
use crate::host::{log, name_of, reply, Shared};
use crate::lan;
use std::net::Ipv4Addr;
use std::thread::sleep;
use std::time::{Duration, Instant};

/// Other devices that are on. When several vanish together while the router answers, the power was probably cut.
fn witnesses(pc: &str) -> Vec<String> {
    let Ok(pc) = pc.parse::<Ipv4Addr>() else { return Vec::new() };
    let net = pc.octets();
    let others: Vec<String> = lan::neighbors()
        .into_iter()
        .map(|d| d.0)
        .filter(|ip| ip.octets()[..3] == net[..3] && *ip != pc && ip.octets()[3] != 1)
        .take(20)
        .map(|ip| ip.to_string())
        .collect();
    alive_of(&alive_of(&others))
}

fn alive_of(ips: &[String]) -> Vec<String> {
    let checks: Vec<_> = ips.iter().cloned().map(|ip| std::thread::spawn(move || lan::alive(&ip).then_some(ip))).collect();
    checks.into_iter().filter_map(|t| t.join().ok().flatten()).collect()
}

fn missing(ips: &[String]) -> Vec<String> {
    let on = alive_of(ips);
    ips.iter().filter(|ip| !on.contains(ip)).cloned().collect()
}

/// `phone` is (server, command id); scheduled wakes have none and only write to the log.
pub fn watch(cfg: &Shared, phone: Option<(&str, &str)>, mac: &str, ip: &str) {
    let tell = |tag: &str, rest: &str| {
        if let Some((srv, id)) = phone {
            reply(cfg, srv, &format!("{tag}|{id}|{rest}"));
        }
    };
    let note = |code: &str| history::add("pc", history::level_of(code), code, &name_of(cfg, mac));
    let found = {
        let ip = ip.to_string();
        std::thread::spawn(move || witnesses(&ip))
    };
    let mut found = Some(found);
    let mut wit: Vec<String> = Vec::new();
    let router = ip.rsplit_once('.').map(|x| format!("{}.1", x.0)).unwrap_or_default();
    let (mut start, mut checked, mut strikes, mut resent) = (Instant::now(), Instant::now(), 0, false);

    while start.elapsed() < Duration::from_secs(300) {
        sleep(Duration::from_secs(2));
        if found.as_ref().is_some_and(|t| t.is_finished()) {
            wit = found.take().and_then(|t| t.join().ok()).unwrap_or_default();
        }
        let mut gone = Vec::new();
        if !resent && wit.len() >= 2 && checked.elapsed() > Duration::from_secs(10) {
            gone = missing(&wit);
            checked = Instant::now();
            strikes = if gone.len() >= 2 && lan::alive(&router) { strikes + 1 } else { 0 };
        }
        if strikes >= 2 && !resent {
            log(&format!("power cut while {ip} was starting"));
            tell("PC", "cut");
            note("cut");
            // send again once, only after the power stayed back for 3 minutes
            let cut_at = Instant::now();
            let mut back: Option<Instant> = None;
            while cut_at.elapsed() < Duration::from_secs(900) && back.map_or(true, |b| b.elapsed() < Duration::from_secs(180)) {
                sleep(Duration::from_secs(10));
                if missing(&gone).len() * 2 > gone.len() {
                    back = None;
                } else if back.is_none() {
                    back = Some(Instant::now());
                }
            }
            if !back.is_some_and(|b| b.elapsed() >= Duration::from_secs(180)) {
                return;
            }
            log("power is back, sending the signal once more");
            lan::wake(mac, 3);
            resent = true;
            strikes = 0;
            start = Instant::now();
            continue;
        }
        if lan::alive(ip) {
            let secs = start.elapsed().as_secs();
            log(&format!("{ip} started after {secs} s"));
            tell("PC", &format!("up|{secs}"));
            note("up");
            // a run that included a power cut says nothing about the boot time
            if !resent {
                crate::boot::record(mac, secs);
            }
            // stay with it for 5 minutes: did it start and then turn off?
            let up = Instant::now();
            let mut miss = 0;
            while miss < 3 && up.elapsed() < Duration::from_secs(300) {
                sleep(Duration::from_secs(5));
                miss = if lan::alive(ip) { 0 } else { miss + 1 };
            }
            if miss >= 3 {
                let why = if missing(&wit).is_empty() { "off" } else { "cut" };
                log(&format!("{ip} turned off again ({why})"));
                tell("PX", why);
                note(why);
            }
            return;
        }
    }
    log(&format!("{ip} did not answer"));
    tell("PC", "down");
    note("down");
}
