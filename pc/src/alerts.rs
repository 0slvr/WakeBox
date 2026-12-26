//! While controlling a box in another home: says when it goes offline and when it is back (Monitor.java).

use crate::host::Shared;
use crate::remote;
use std::process::Command;
use std::time::Duration;

pub fn start(cfg: Shared) {
    std::thread::spawn(move || {
        // the link being watched, and whether it was last reported as gone
        let (mut link, mut down) = (String::new(), false);
        loop {
            std::thread::sleep(Duration::from_secs(300));
            let (topic, watch) = {
                let c = cfg.lock().unwrap();
                (c.topic.clone(), c.remote && !c.guest && !c.topic.is_empty())
            };
            if topic != link {
                (link, down) = (topic, false);
            }
            if !watch {
                continue;
            }
            let mut state = remote::box_state(&cfg);
            if state == "offline" && !down {
                // asked twice before believing it (the cached answer lasts 30 s)
                std::thread::sleep(Duration::from_secs(35));
                state = remote::box_state(&cfg);
            }
            // nothing can be learned while this computer is offline
            if state == "nonet" || (state == "offline") == down {
                continue;
            }
            down = !down;
            notify(if down {
                "Home box is offline / صندوق البيت غير متصل"
            } else {
                "Home box is back online / عاد صندوق البيت إلى الاتصال"
            });
        }
    });
}

/// A system notification using what the system already has, so no extra library.
fn notify(text: &str) {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        let script = format!(
            "Add-Type -AssemblyName System.Windows.Forms,System.Drawing;\
             $n=New-Object System.Windows.Forms.NotifyIcon;$n.Icon=[System.Drawing.SystemIcons]::Information;\
             $n.Visible=$true;$n.ShowBalloonTip(10000,'WakeBox','{text}','Info');Start-Sleep 10;$n.Dispose()"
        );
        // 0x08000000: no console window
        let _ = Command::new("powershell").args(["-NoProfile", "-Command", &script]).creation_flags(0x0800_0000).spawn();
    }
    #[cfg(not(windows))]
    {
        let _ = Command::new("notify-send").args(["WakeBox", text]).spawn();
    }
}
