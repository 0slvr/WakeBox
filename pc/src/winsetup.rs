//! One press: the Windows settings that waking and shutting down need. Windows asks for permission first.
use base64::{engine::general_purpose::STANDARD, Engine};
use std::sync::atomic::{AtomicU8, Ordering};

/// 0 not run, 1 running, 2 done, 3 refused or failed.
pub static STATE: AtomicU8 = AtomicU8::new(0);

// fast startup off, network cards may wake the computer, the phone may reach the shutdown port
const SCRIPT: &str = r#"
$ErrorActionPreference = 'Stop'
try {
  Set-ItemProperty 'HKLM:\SYSTEM\CurrentControlSet\Control\Session Manager\Power' HiberbootEnabled 0
  foreach ($a in Get-NetAdapter -Physical) {
    try { Set-NetAdapterPowerManagement -Name $a.Name -WakeOnMagicPacket Enabled } catch {}
    try { powercfg /deviceenablewake $a.InterfaceDescription } catch {}
  }
  Remove-NetFirewallRule -DisplayName 'WakeBox shutdown' -ErrorAction SilentlyContinue
  New-NetFirewallRule -DisplayName 'WakeBox shutdown' -Direction Inbound -Protocol UDP -LocalPort 47616 -RemoteAddress LocalSubnet -Profile Any -Action Allow
  exit 0
} catch { exit 1 }
"#;

pub fn run() {
    if STATE.swap(1, Ordering::SeqCst) == 1 {
        return;
    }
    std::thread::spawn(|| {
        let utf16: Vec<u8> = SCRIPT.encode_utf16().flat_map(u16::to_le_bytes).collect();
        let outer = format!(
            "try {{ $p = Start-Process powershell -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ArgumentList '-NoProfile','-EncodedCommand','{}'; exit $p.ExitCode }} catch {{ exit 1 }}",
            STANDARD.encode(utf16)
        );
        let ok = crate::lan::command("powershell").args(["-NoProfile", "-Command", &outer]).status().is_ok_and(|s| s.success());
        STATE.store(if ok { 2 } else { 3 }, Ordering::SeqCst);
    });
}
