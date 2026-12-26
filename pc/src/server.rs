//! The two message servers: Firebase (main) and ntfy.sh (backup).
use crate::config::RTDB;
use serde_json::{json, Value};
use std::io::{BufRead, BufReader};
use std::sync::atomic::{AtomicBool, AtomicI64, Ordering};
use std::time::Duration;

static LAST_CLEAN: AtomicI64 = AtomicI64::new(0);

fn agent(read_secs: u64) -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(read_secs))
        .user_agent("WakeBox-PC/0.1")
        .build()
}

/// Learns the server's clock once, so a wrong computer clock does not get commands refused.
pub fn sync_time() {
    static KNOWN: AtomicBool = AtomicBool::new(false);
    if KNOWN.load(Ordering::Relaxed) {
        return;
    }
    // an error answer carries the date too
    let res = match agent(5).get(&format!("{RTDB}/m/time.json")).timeout(Duration::from_secs(5)).call() {
        Ok(r) | Err(ureq::Error::Status(_, r)) => r,
        Err(_) => return,
    };
    let Some(date) = res.header("Date").and_then(|d| chrono::DateTime::parse_from_rfc2822(d).ok()) else { return };
    crate::crypto::set_clock_offset(date.timestamp() - chrono::Utc::now().timestamp());
    KNOWN.store(true, Ordering::Relaxed);
}

pub fn publish(server: &str, topic: &str, msg: &str) -> Result<(), String> {
    let a = agent(25);
    let res = if server == RTDB {
        let body = json!({"m": msg, "t": {".sv": "timestamp"}}).to_string();
        a.post(&format!("{server}/m/{topic}.json"))
            .set("Content-Type", "application/json")
            .send_string(&body)
    } else {
        a.post(&format!("{server}/{topic}")).send_string(msg)
    };
    res.map_err(|e| e.to_string())?;
    if server == RTDB {
        clean(topic);
    }
    Ok(())
}

/// Deletes messages older than 10 minutes, at most once every 10 minutes (the app does the same).
fn clean(topic: &str) {
    let now = chrono::Utc::now().timestamp_millis();
    if now - LAST_CLEAN.load(Ordering::Relaxed) < 600_000 {
        return;
    }
    LAST_CLEAN.store(now, Ordering::Relaxed);
    const CHARS: &[u8] = b"-0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ_abcdefghijklmnopqrstuvwxyz";
    let mut t = (now - 600_000) as u64;
    let mut key = [0u8; 8];
    for i in (0..8).rev() {
        key[i] = CHARS[(t % 64) as usize];
        t /= 64;
    }
    let url = format!("{RTDB}/m/{topic}.json");
    let end = format!("\"{}\"", String::from_utf8_lossy(&key));
    let Ok(res) = agent(10).get(&url).query("orderBy", "\"$key\"").query("endAt", &end).call() else { return };
    let Ok(text) = res.into_string() else { return };
    let Ok(Value::Object(old)) = serde_json::from_str(&text) else { return };
    if old.is_empty() {
        return;
    }
    let del: serde_json::Map<String, Value> = old.keys().map(|k| (k.clone(), Value::Null)).collect();
    let _ = agent(10)
        .post(&url)
        .set("X-HTTP-Method-Override", "PATCH")
        .send_string(&Value::Object(del).to_string());
}

/// Calls `on(text, server_time)` for each message until it returns false or the connection drops.
/// `all` also reads what is already on the channel. `alive` is checked on every line, keep-alives too.
pub fn listen(
    server: &str,
    topic: &str,
    all: bool,
    alive: &dyn Fn() -> bool,
    on: &mut dyn FnMut(&str, i64) -> bool,
) -> Result<(), String> {
    let a = agent(100);
    let rtdb = server == RTDB;
    let req = if rtdb {
        let r = a.get(&format!("{server}/m/{topic}.json")).set("Accept", "text/event-stream");
        if all { r } else { r.query("orderBy", "\"$key\"").query("limitToLast", "1") }
    } else {
        let r = a.get(&format!("{server}/{topic}/json"));
        if all { r.query("since", "all") } else { r }
    };
    let res = req.call().map_err(|e| e.to_string())?;
    let mut event = String::new();
    let mut first = true;
    for line in BufReader::new(res.into_reader()).lines() {
        let line = line.map_err(|e| e.to_string())?;
        if !alive() {
            return Ok(());
        }
        if !rtdb {
            let Ok(v) = serde_json::from_str::<Value>(&line) else { continue };
            if v["event"] == "message" && !on(v["message"].as_str().unwrap_or(""), v["time"].as_i64().unwrap_or(0)) {
                return Ok(());
            }
        } else if let Some(e) = line.strip_prefix("event:") {
            event = e.trim().to_string();
            if event == "cancel" || event == "auth_revoked" {
                return Err(event);
            }
        } else if let Some(d) = line.strip_prefix("data:") {
            if event != "put" && event != "patch" {
                continue;
            }
            let Ok(v) = serde_json::from_str::<Value>(d.trim()) else { continue };
            let snapshot = std::mem::replace(&mut first, false);
            // never run old commands again after a reconnect
            if snapshot && !all {
                continue;
            }
            let mut items: Vec<&Value> = Vec::new();
            if v["path"] == "/" {
                if let Some(o) = v["data"].as_object() {
                    let mut keys: Vec<&String> = o.keys().collect();
                    keys.sort();
                    items.extend(keys.into_iter().map(|k| &o[k]));
                }
            } else {
                items.push(&v["data"]);
            }
            for m in items {
                if let Some(text) = m["m"].as_str() {
                    if !on(text, m["t"].as_i64().unwrap_or(0) / 1000) {
                        return Ok(());
                    }
                }
            }
        }
    }
    Ok(())
}
