//! Icon beside the clock (Windows): open the window, wake a computer, close. Replaces the phone's widget.

use std::time::{Duration, Instant};
use tao::event_loop::{ControlFlow, EventLoopBuilder};
use tao::platform::windows::EventLoopBuilderExtWindows;
use tray_icon::menu::{Menu, MenuEvent, MenuItem, PredefinedMenuItem};
use tray_icon::{Icon, TrayIconBuilder};

/// `computers` gives (name, mac). `pick` gets "open", "quit" or a mac.
pub fn start(computers: impl Fn() -> Vec<(String, String)> + Send + 'static, pick: impl Fn(&str) + Send + 'static) {
    std::thread::spawn(move || {
        let event_loop = EventLoopBuilder::new().with_any_thread(true).build();
        let build = |list: &[(String, String)]| {
            let menu = Menu::new();
            let _ = menu.append(&MenuItem::with_id("open", "WakeBox", true, None));
            let _ = menu.append(&PredefinedMenuItem::separator());
            for (name, mac) in list {
                let _ = menu.append(&MenuItem::with_id(mac.as_str(), format!("⏻  {name}"), true, None));
            }
            let _ = menu.append(&PredefinedMenuItem::separator());
            let _ = menu.append(&MenuItem::with_id("quit", "✕", true, None));
            menu
        };
        let mut shown = computers();
        let icon = Icon::from_rgba(include_bytes!("icon.rgba").to_vec(), 64, 64).ok();
        let mut builder = TrayIconBuilder::new().with_tooltip("WakeBox").with_menu(Box::new(build(&shown)));
        if let Some(icon) = icon {
            builder = builder.with_icon(icon);
        }
        let Ok(tray) = builder.build() else { return };
        let mut next = Instant::now();
        event_loop.run(move |_, _, flow| {
            while let Ok(event) = MenuEvent::receiver().try_recv() {
                pick(event.id.0.as_str());
            }
            if Instant::now() >= next {
                let list = computers();
                if list != shown {
                    tray.set_menu(Some(Box::new(build(&list))));
                    shown = list;
                }
                next = Instant::now() + Duration::from_millis(500);
            }
            *flow = ControlFlow::WaitUntil(next);
        });
    });
}
