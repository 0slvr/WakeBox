//! Shuts this computer down when a linked phone on the same network asks. Off until the user allows it.
use std::net::UdpSocket;
use std::time::Duration;

const PORT: u16 = 47616;

fn flag() -> std::path::PathBuf {
    crate::config::path().with_file_name("allow-off")
}

pub fn allowed() -> bool {
    flag().exists()
}

pub fn allow(on: bool) {
    let _ = if on { std::fs::write(flag(), "1") } else { std::fs::remove_file(flag()) };
}

/// Signed by our box's key, recent, and meant for one of this computer's addresses.
fn accepts(key: &str, msg: &str, own: &[String]) -> bool {
    crate::crypto::verify(key, msg, 0) == crate::crypto::Check::Ok
        && msg.split('|').next() == Some("OFF")
        && msg.split('|').nth(1).is_some_and(|ip| own.iter().any(|o| o == ip))
}

pub fn start() {
    std::thread::spawn(|| {
        // the port is opened only once the user has allowed it
        while !allowed() {
            std::thread::sleep(Duration::from_secs(2));
        }
        let Ok(socket) = UdpSocket::bind(("0.0.0.0", PORT)) else {
            crate::host::log("shutdown from phone: port 47616 is in use");
            return;
        };
        let mut buf = [0u8; 256];
        let mut last: Option<(String, std::time::Instant)> = None;
        loop {
            let Ok((n, from)) = socket.recv_from(&mut buf) else { continue };
            let Some(cfg) = crate::config::Config::load() else { continue };
            if !allowed() || cfg.guest {
                continue;
            }
            let msg = String::from_utf8_lossy(&buf[..n]).into_owned();
            let own: Vec<String> = if_addrs::get_if_addrs().unwrap_or_default().iter().map(|i| i.ip().to_string()).collect();
            if !accepts(&cfg.key, &msg, &own) {
                continue;
            }
            let _ = socket.send_to(b"OK", from);
            // the phone repeats its request until it hears us: act once
            if last.as_ref().is_some_and(|(m, t)| *m == msg && t.elapsed() < Duration::from_secs(300)) {
                continue;
            }
            last = Some((msg, std::time::Instant::now()));
            let args: &[&str] = if cfg!(windows) { &["/s", "/t", "30"] } else { &["-h", "+1"] };
            let _ = crate::lan::command("shutdown").args(args).status();
        }
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_only_our_own_signed_request() {
        let own = vec!["192.168.1.5".to_string()];
        let msg = crate::crypto::sign("k", "OFF|192.168.1.5");
        assert!(accepts("k", &msg, &own));
        assert!(!accepts("other", &msg, &own));
        assert!(!accepts("k", &crate::crypto::sign("k", "OFF|192.168.1.6"), &own));
    }
}
