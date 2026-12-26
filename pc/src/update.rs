//! Updates itself from the same GitHub releases as the Android app (full releases only).
use crate::host::log;
use serde_json::Value;
use std::io::Read;
use std::time::Duration;

const LATEST: &str = "https://api.github.com/repos/0slvr/WakeBox/releases/latest";
const ASSET: &str = if cfg!(windows) { "WakeBox-PC.exe" } else { "wakebox-pc-linux" };

/// Set by the release build; a test build has none and never updates.
pub const BUILD: Option<&str> = option_env!("BUILD_NUMBER");
pub const VERSION: Option<&str> = option_env!("VERSION_NAME");

pub fn watch() {
    let Some(mine) = BUILD.and_then(|b| b.parse::<u32>().ok()) else { return };
    std::thread::spawn(move || {
        if let Ok(exe) = std::env::current_exe() {
            let _ = std::fs::remove_file(exe.with_extension("old"));
        }
        loop {
            if let Err(e) = check(mine) {
                log(&format!("update check failed: {e}"));
            }
            std::thread::sleep(Duration::from_secs(6 * 3600));
        }
    });
}

fn check(mine: u32) -> Result<(), String> {
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(60))
        .user_agent("WakeBox-PC")
        .build();
    let text = agent.get(LATEST).call().map_err(|e| e.to_string())?.into_string().map_err(|e| e.to_string())?;
    let v: Value = serde_json::from_str(&text).map_err(|e| e.to_string())?;
    let build = v["tag_name"].as_str().and_then(|t| t.strip_prefix("build-")).and_then(|n| n.parse::<u32>().ok());
    let Some(build) = build.filter(|b| *b > mine) else { return Ok(()) };
    let asset = v["assets"].as_array().and_then(|a| a.iter().find(|x| x["name"] == ASSET));
    let Some(asset) = asset else { return Ok(()) };
    let url = asset["browser_download_url"].as_str().ok_or("no address")?;
    let size = asset["size"].as_u64().ok_or("no size")?;

    log(&format!("downloading build {build}"));
    let mut data = Vec::new();
    agent.get(url).call().map_err(|e| e.to_string())?
        .into_reader().take(50_000_000).read_to_end(&mut data).map_err(|e| e.to_string())?;
    let magic: &[u8] = if cfg!(windows) { b"MZ" } else { b"\x7fELF" };
    if data.len() as u64 != size || !data.starts_with(magic) {
        return Err("incomplete download".into());
    }
    install(&data).map_err(|e| e.to_string())
}

/// Puts the new program in place of this one and starts it.
fn install(data: &[u8]) -> std::io::Result<()> {
    let exe = std::env::current_exe()?;
    let new = exe.with_extension("new");
    let old = exe.with_extension("old");
    std::fs::write(&new, data)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(&new, std::fs::Permissions::from_mode(0o755))?;
    }
    // a running program can be renamed, but not overwritten
    let _ = std::fs::remove_file(&old);
    std::fs::rename(&exe, &old)?;
    if let Err(e) = std::fs::rename(&new, &exe) {
        let _ = std::fs::rename(&old, &exe);
        return Err(e);
    }
    if cfg!(unix) && std::env::var_os("INVOCATION_ID").is_some() {
        std::process::exit(1); // systemd starts the new one
    }
    std::process::Command::new(&exe).arg("updated").spawn()?;
    std::process::exit(0);
}
