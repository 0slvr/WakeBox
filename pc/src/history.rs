//! The readable activity list (History.java). The page turns the codes into words.
use serde_json::{json, Value};
use std::sync::Mutex;

pub const OK: u8 = 0;
pub const WARN: u8 = 1;
pub const FAIL: u8 = 2;

static LOCK: Mutex<()> = Mutex::new(());

fn path() -> std::path::PathBuf {
    crate::config::path().with_file_name("history.json")
}

fn read() -> Vec<Value> {
    std::fs::read_to_string(path()).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
}

/// Newest first, 100 at most.
pub fn list() -> Vec<Value> {
    let _one = LOCK.lock().unwrap();
    read()
}

pub fn add(kind: &str, level: u8, code: &str, name: &str) {
    let _one = LOCK.lock().unwrap();
    let mut all = read();
    all.insert(0, json!({"t": chrono::Utc::now().timestamp_millis(), "kind": kind, "level": level, "code": code, "name": name}));
    all.truncate(100);
    let _ = std::fs::write(path(), Value::Array(all).to_string());
}

pub fn clear() {
    let _one = LOCK.lock().unwrap();
    let _ = std::fs::remove_file(path());
}

/// The result of a wake, as the words for it are named in the page.
pub fn level_of(code: &str) -> u8 {
    match code {
        "up" | "sent" => OK,
        "already" | "off" => WARN,
        _ => FAIL,
    }
}
