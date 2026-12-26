//! How long each computer usually takes to start (like BootWatch in the phone app).
use crate::config;
use serde_json::{json, Map, Value};
use std::sync::Mutex;

/// The file is read and written by one thread at a time.
static FILE: Mutex<()> = Mutex::new(());

fn read() -> Map<String, Value> {
    let text = std::fs::read_to_string(config::path().with_file_name("boot.json")).unwrap_or_default();
    serde_json::from_str(&text).unwrap_or_default()
}

fn times(all: &Map<String, Value>, mac: &str) -> Vec<u64> {
    all.get(mac).and_then(Value::as_array).map(|a| a.iter().filter_map(Value::as_u64).collect()).unwrap_or_default()
}

/// Remembers the last 7 boot times.
pub fn record(mac: &str, secs: u64) {
    let _one = FILE.lock().unwrap();
    let mut all = read();
    let mut t = times(&all, mac);
    t.insert(0, secs);
    t.truncate(7);
    all.insert(mac.to_string(), json!(t));
    let _ = std::fs::write(config::path().with_file_name("boot.json"), Value::Object(all).to_string());
}

/// Median boot time, or 0 when this computer was never measured.
pub fn usual(mac: &str) -> u64 {
    let mut t = times(&read(), mac);
    t.sort_unstable();
    t.get(t.len() / 2).copied().unwrap_or(0)
}

/// How long to wait: learned from the slowest recent boot, generous while nothing is known.
pub fn limit(mac: &str) -> u64 {
    match times(&read(), mac).into_iter().max().unwrap_or(0) {
        0 => 300,
        max => (max * 2 + 60).clamp(120, 420),
    }
}
