use std::io::ErrorKind;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream, UdpSocket};
use std::process::{Command, Stdio};
use std::time::Duration;

/// Accepts any separator; returns AA:BB:CC:DD:EE:FF.
pub fn normalize(s: &str) -> Option<String> {
    let mut h = String::new();
    for c in s.chars() {
        if c.is_ascii_hexdigit() {
            h.push(c.to_ascii_uppercase());
        } else if !":-. ".contains(c) {
            return None;
        }
    }
    (h.len() == 12).then(|| (0..6).map(|i| &h[i * 2..i * 2 + 2]).collect::<Vec<_>>().join(":"))
}

pub fn command(name: &str) -> Command {
    let mut c = Command::new(name);
    use std::os::windows::process::CommandExt;
    c.creation_flags(0x0800_0000); // no console window
    c
}

/// This computer's own network cards, asked from Windows once.
pub fn is_own(mac: &str) -> bool {
    static OWN: std::sync::OnceLock<Vec<String>> = std::sync::OnceLock::new();
    let own = OWN.get_or_init(|| {
        let out = command("getmac").args(["/fo", "csv", "/nh"]).output();
        out.map(|o| own_macs(&String::from_utf8_lossy(&o.stdout))).unwrap_or_default()
    });
    own.iter().any(|m| m == mac)
}

/// The addresses in `getmac /fo csv /nh`: the first quoted field of each line.
fn own_macs(text: &str) -> Vec<String> {
    text.lines().filter_map(|l| normalize(l.split('"').nth(1)?)).collect()
}

#[cfg(test)]
mod tests {
    #[test]
    fn reads_own_addresses() {
        let text = "\"AA-BB-CC-00-11-22\",\"\\Device\\Tcpip_{1}\"\r\n\"N/A\",\"Hardware not present\"\r\n";
        assert_eq!(super::own_macs(text), ["AA:BB:CC:00:11:22"]);
    }
}

/// Magic packets on every network. Returns (packets sent, broadcast addresses).
pub fn wake(mac: &str, bursts: u32) -> (u32, usize) {
    let bytes: Vec<u8> = mac.split(':').filter_map(|x| u8::from_str_radix(x, 16).ok()).collect();
    if bytes.len() != 6 {
        return (0, 0);
    }
    let mut packet = vec![0xFF; 6];
    for _ in 0..16 {
        packet.extend(&bytes);
    }
    // sending from each card's own address reaches its network even with VPN or virtual cards around
    let mut targets = vec![(Ipv4Addr::UNSPECIFIED, Ipv4Addr::BROADCAST)];
    for i in if_addrs::get_if_addrs().unwrap_or_default() {
        if i.is_loopback() {
            continue;
        }
        if let if_addrs::IfAddr::V4(v4) = i.addr {
            if let Some(b) = v4.broadcast {
                targets.push((v4.ip, b));
            }
        }
    }
    let mut sent = 0;
    for n in 0..bursts {
        for (from, to) in &targets {
            let Ok(s) = UdpSocket::bind((*from, 0)) else { continue };
            let _ = s.set_broadcast(true);
            for port in [9, 7] {
                if s.send_to(&packet, (*to, port)).is_ok() {
                    sent += 1;
                }
            }
        }
        if n + 1 < bursts {
            std::thread::sleep(Duration::from_millis(200));
        }
    }
    (sent, targets.len())
}

/// A computer is on if it answers ping, or any common port accepts or refuses a connection.
pub fn alive(ip: &str) -> bool {
    let Ok(addr) = ip.parse::<IpAddr>() else { return false };
    let checks: Vec<_> = [135u16, 139, 445, 3389, 22, 80]
        .into_iter()
        .map(|p| {
            std::thread::spawn(move || match TcpStream::connect_timeout(&SocketAddr::new(addr, p), Duration::from_millis(900)) {
                Ok(_) => true,
                Err(e) => e.kind() == ErrorKind::ConnectionRefused,
            })
        })
        .collect();
    if checks.into_iter().any(|t| t.join().unwrap_or(false)) {
        return true;
    }
    command("ping")
        .args(["-n", "1", "-w", "900"])
        .arg(addr.to_string())
        .stdout(Stdio::piped())
        .output()
        // Windows returns success for "unreachable" answers too, so look for a real reply
        .map(|o| o.status.success() && String::from_utf8_lossy(&o.stdout).to_uppercase().contains("TTL="))
        .unwrap_or(false)
}

/// True when `ip` is on one of this computer's own networks (/24, like the scan).
pub fn same_lan(ip: &str) -> bool {
    let Ok(ip) = ip.parse::<Ipv4Addr>() else { return false };
    if_addrs::get_if_addrs().unwrap_or_default().into_iter().any(|i| match i.addr {
        if_addrs::IfAddr::V4(v4) => v4.ip.is_private() && v4.ip.octets()[..3] == ip.octets()[..3],
        _ => false,
    })
}

/// Looks the address up in the system's ARP table.
pub fn ip_for(mac: &str) -> Option<String> {
    let text = String::from_utf8_lossy(&command("arp").arg("-a").output().ok()?.stdout).into_owned();
    for line in text.lines() {
        let mut words = line.split_whitespace();
        let Some(ip) = words.next() else { continue };
        if ip.parse::<Ipv4Addr>().is_ok() && words.any(|w| normalize(w).as_deref() == Some(mac)) {
            return Some(ip.to_string());
        }
    }
    None
}

/// Devices on the local network as (ip, mac). Takes a few seconds.
pub fn neighbors() -> Vec<(Ipv4Addr, String)> {
    let own: Vec<Ipv4Addr> = if_addrs::get_if_addrs()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|i| match i.addr {
            if_addrs::IfAddr::V4(v4) if v4.ip.is_private() => Some(v4.ip),
            _ => None,
        })
        .collect();
    // a tiny packet to every address makes the system learn who is there
    for ip in &own {
        let Ok(s) = UdpSocket::bind((*ip, 0)) else { continue };
        let [a, b, c, _] = ip.octets();
        for d in 1..255 {
            let _ = s.send_to(&[0], (Ipv4Addr::new(a, b, c, d), 9));
        }
    }
    std::thread::sleep(Duration::from_secs(3));

    let text = command("arp").arg("-a").output().map(|o| String::from_utf8_lossy(&o.stdout).into_owned()).unwrap_or_default();
    let mut found: Vec<(Ipv4Addr, String)> = Vec::new();
    for line in text.lines() {
        let mut words = line.split_whitespace();
        let Some(Ok(ip)) = words.next().map(str::parse::<Ipv4Addr>) else { continue };
        let Some(mac) = words.find_map(normalize) else { continue };
        let same_network = own.iter().any(|o| o.octets()[..3] == ip.octets()[..3] && *o != ip);
        // skip empty, broadcast and multicast entries
        let real = mac != "00:00:00:00:00:00" && mac != "FF:FF:FF:FF:FF:FF" && !mac.starts_with("01:00:5E");
        if same_network && real && !found.iter().any(|f| f.1 == mac) {
            found.push((ip, mac));
        }
    }
    found.sort();
    found
}

/// The same devices with their names, as (name, mac, ip).
pub fn scan() -> Vec<(String, String, String)> {
    let found = neighbors();
    let names: Vec<_> = found
        .into_iter()
        .take(64)
        .map(|(ip, mac)| std::thread::spawn(move || (name_of(ip), mac, ip.to_string())))
        .collect();
    names.into_iter().filter_map(|t| t.join().ok()).collect()
}

/// The computer's network name, or "" when it does not tell.
fn name_of(ip: Ipv4Addr) -> String {
    let ip = ip.to_string();
    let out = command("ping").args(["-a", "-n", "1", "-w", "500", &ip]).output();
    let Ok(out) = out else { return String::new() };
    let text = String::from_utf8_lossy(&out.stdout);
    // "Pinging NAME [address] ..." in every language: the word before [address]
    let name = text.split(&format!(" [{ip}]")).next().filter(|a| a.len() < text.len()).and_then(|a| a.split_whitespace().last());
    name.and_then(|n| n.split('.').next()).unwrap_or("").to_string()
}
