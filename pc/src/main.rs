// no black console window on Windows
#![windows_subsystem = "windows"]

mod account;
mod alerts;
mod backup;
mod boot;
mod boxes;
mod config;
mod crypto;
mod history;
mod host;
mod lan;
mod poweroff;
mod remote;
mod server;
#[cfg(windows)]
mod tray;
#[cfg(windows)]
mod native;
#[cfg(windows)]
mod native_account;
#[cfg(windows)]
mod theme;
mod ui;
mod update;
mod watch;
#[cfg(windows)]
mod winsetup;
#[cfg(windows)]
mod window;

use config::{NTFY, RTDB};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

/// Shows short-lived invite codes until one phone joins, for 10 minutes at most.
pub fn invite(secret: &str, show: &mut dyn FnMut(&str)) {
    let joined = Arc::new(AtomicBool::new(false));
    // a QR left on the screen must not stay usable for ever
    for _ in 0..5 {
        if joined.load(Ordering::SeqCst) {
            break;
        }
        let code = crypto::new_code();
        let topic = crypto::topic_for(crypto::INVITE_USER, &code);
        let key = crypto::key_for(crypto::INVITE_USER, &code);
        show(&code);

        let end = Instant::now() + Duration::from_secs(120);
        let threads: Vec<_> = [RTDB, NTFY]
            .into_iter()
            .map(|srv| {
                let (joined, code, topic, key, secret) =
                    (joined.clone(), code.clone(), topic.clone(), key.clone(), secret.to_string());
                std::thread::spawn(move || {
                    let alive = || Instant::now() < end && !joined.load(Ordering::SeqCst);
                    while alive() {
                        let _ = server::listen(srv, &topic, true, &alive, &mut |m, t| {
                            let parts: Vec<&str> = m.split('|').collect();
                            if parts[0] != "JOIN" || parts.len() < 2 || crypto::verify(&key, m, t) != crypto::Check::Ok {
                                return true;
                            }
                            let answer = format!("JOINOK|{}|{}", parts[1], crypto::seal(crypto::INVITE_USER, &code, &secret));
                            if server::publish(srv, &topic, &answer).is_ok() {
                                joined.store(true, Ordering::SeqCst);
                                println!("\nPhone linked.");
                                return false;
                            }
                            true
                        });
                        std::thread::sleep(Duration::from_secs(2));
                    }
                })
            })
            .collect();
        // do not wait for a quiet connection to end: move on when the code expires
        while Instant::now() < end && !joined.load(Ordering::SeqCst) {
            std::thread::sleep(Duration::from_millis(500));
        }
        drop(threads);
    }
}

/// The other side of `invite`: trades a box's short-lived code for its permanent one (Invite.join in the app).
pub fn join(typed: &str) -> Result<String, &'static str> {
    let code = typed.trim().to_uppercase();
    let code = crypto::clean_code(code.strip_prefix("WAKEBOX:").unwrap_or(&code)).ok_or("code")?;
    let topic = crypto::topic_for(crypto::INVITE_USER, &code);
    let key = crypto::key_for(crypto::INVITE_USER, &code);
    let id = crypto::new_code();
    server::sync_time();
    let msg = crypto::sign(&key, &format!("JOIN|{id}"));
    let srv = [RTDB, NTFY].into_iter().find(|s| server::publish(s, &topic, &msg).is_ok()).ok_or("nonet")?;

    let (tx, rx) = std::sync::mpsc::channel();
    let done = Arc::new(AtomicBool::new(false));
    let stop = done.clone();
    std::thread::spawn(move || {
        let alive = || !stop.load(Ordering::SeqCst);
        while alive() {
            let _ = server::listen(srv, &topic, true, &alive, &mut |m, _| match joined_code(&code, &id, m) {
                Some(perm) => {
                    let _ = tx.send(perm);
                    stop.store(true, Ordering::SeqCst);
                    false
                }
                None => true,
            });
            std::thread::sleep(Duration::from_secs(2));
        }
    });
    let answer = rx.recv_timeout(Duration::from_secs(21));
    done.store(true, Ordering::SeqCst);
    answer.map_err(|_| "nobox")
}

/// The permanent code inside `JOINOK|id|sealed`, if it answers our request.
fn joined_code(code: &str, id: &str, msg: &str) -> Option<String> {
    let blob = msg.strip_prefix("JOINOK|")?.strip_prefix(id)?.strip_prefix('|')?;
    crypto::clean_code(&crypto::open(crypto::INVITE_USER, code, blob)?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_only_its_own_join_answer() {
        let reply = format!("JOINOK|me|{}", crypto::seal(crypto::INVITE_USER, "ABCDEFGHJKMN", "NMKJHGFEDCBA"));
        assert_eq!(joined_code("ABCDEFGHJKMN", "me", &reply).as_deref(), Some("NMKJHGFEDCBA"));
        assert_eq!(joined_code("ABCDEFGHJKMN", "other", &reply), None);
        assert_eq!(joined_code("ABCDEFGHJKM2", "me", &reply), None);
    }
}

pub fn autostart(on: bool) -> std::io::Result<()> {
    let exe = std::env::current_exe()?;
    if cfg!(windows) {
        let key = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";
        let mut c = lan::command("reg");
        if on {
            c.args(["add", key, "/v", "WakeBox", "/f", "/d"]).arg(format!("\"{}\" run", exe.display()));
        } else {
            c.args(["delete", key, "/v", "WakeBox", "/f"]);
        }
        // deleting fails when it was never added, which is fine
        if !c.status()?.success() && on {
            return Err(std::io::Error::new(std::io::ErrorKind::Other, "reg failed"));
        }
    } else {
        let dir = std::path::PathBuf::from(std::env::var_os("HOME").unwrap_or_default()).join(".config/systemd/user");
        let unit = dir.join("wakebox.service");
        let systemctl = |a: &[&str]| std::process::Command::new("systemctl").arg("--user").args(a).status();
        if on {
            std::fs::create_dir_all(&dir)?;
            std::fs::write(&unit, format!("[Unit]\nDescription=WakeBox\n\n[Service]\nExecStart=\"{}\" run\nRestart=on-failure\n\n[Install]\nWantedBy=default.target\n", exe.display()))?;
            systemctl(&["daemon-reload"])?;
            systemctl(&["enable", "wakebox"])?;
        } else {
            // no --now: that would stop this very program in the middle of signing out
            systemctl(&["disable", "wakebox"])?;
            match std::fs::remove_file(unit) {
                Err(e) if e.kind() != std::io::ErrorKind::NotFound => return Err(e),
                _ => {}
            }
        }
    }
    Ok(())
}

const HELP: &str = "wakebox-pc                open WakeBox
wakebox-pc run            run in the background without opening the window
wakebox-pc autostart      start with this computer (autostart-off to stop)";

fn main() {
    match std::env::args().nth(1).as_deref() {
        None => ui::serve(true),
        Some("run") => ui::serve(false),
        #[cfg(windows)]
        Some("native") => {
            // the old page stays as a way out until the new window has proved itself
            if !native::show() {
                if let Some(url) = std::env::args().nth(2) {
                    ui::open_browser(&url);
                }
            }
        }
        #[cfg(windows)]
        Some("window") => {
            let url = std::env::args().nth(2).unwrap_or_default();
            if window::show(&url).is_err() {
                ui::open_browser(&url); // no WebView2 on this computer
            }
        }
        // started by the updater: give the old program time to close
        Some("updated") => {
            std::thread::sleep(Duration::from_secs(3));
            ui::serve(false)
        }
        Some(x @ ("autostart" | "autostart-off")) => match autostart(x == "autostart") {
            Ok(()) => println!("Done."),
            Err(e) => println!("Failed: {e}"),
        },
        _ => println!("{HELP}"),
    }
}
