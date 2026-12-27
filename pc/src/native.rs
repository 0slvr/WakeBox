//! The new window, in Rust only (egui). Phases 1 and 2: main screen, computers, schedules, activity, help. It talks to the running program like the old page does.

use crate::native_account::{Form, COLORS};
use crate::theme;
use eframe::egui;
use serde_json::{json, Value};
use std::sync::{Arc, Mutex};
use std::time::Duration;

fn call(token: &str, body: Value) -> Option<Value> {
    let text = ureq::post("http://127.0.0.1:47615/api")
        .set("X-Token", token)
        .timeout(Duration::from_secs(10))
        .send_string(&body.to_string())
        .ok()?
        .into_string()
        .ok()?;
    serde_json::from_str(&text).ok()
}

fn token() -> String {
    std::fs::read_to_string(crate::config::path().with_file_name("ui-token")).unwrap_or_default()
}

/// egui draws letters left to right as they come, so Arabic is joined and reordered first.
fn ar(s: &str) -> String {
    let joined = ar_reshaper::reshape_line(s);
    let info = unicode_bidi::BidiInfo::new(&joined, None);
    match info.paragraphs.first() {
        Some(p) => info.reorder_line(p, p.range.clone()).into_owned(),
        None => joined,
    }
}

fn step(code: &str, arabic: bool) -> &'static str {
    let (a, e) = match code {
        "sending" => ("جارٍ الإرسال", "Sending"),
        "box" => ("وصل الأمر إلى الصندوق", "Reached the box"),
        "waiting" => ("بانتظار الكمبيوتر", "Waiting for the computer"),
        "up" => ("تم التشغيل", "Started"),
        "already" => ("يعمل مسبقاً", "Already on"),
        "sent" => ("أُرسلت الإشارة", "Signal sent"),
        "down" => ("لم يعمل", "Did not start"),
        "cut" => ("انقطعت الكهرباء", "Power cut"),
        "off" => ("انطفأ مجدداً", "Turned off again"),
        "nonet" => ("لا يوجد إنترنت", "No internet"),
        "nobox" => ("الصندوق لا يرد", "The box did not answer"),
        "auth" => ("رفض الصندوق الأمر", "The box refused"),
        "time" => ("ساعة الجهاز غير صحيحة", "This clock is wrong"),
        "badmac" => ("عنوان MAC خاطئ", "Wrong MAC"),
        "send" => ("تعذر الإرسال", "Could not send"),
        _ => ("", ""),
    };
    if arabic { a } else { e }
}

pub(crate) struct App {
    state: Arc<Mutex<Value>>,
    pub(crate) arabic: bool,
    tab: usize,
    /// The last "status" answer: which computers are on, and the box.
    status: Arc<Mutex<Value>>,
    /// MAC of the computer the big button wakes.
    picked: String,
    /// The last answer of a command: (action, reply).
    pub(crate) reply: Arc<Mutex<(String, Value)>>,
    name: String,
    mac: String,
    ip: String,
    /// MAC of the computer being edited.
    editing: String,
    sched_mac: String,
    time: String,
    days: u8,
    replacing: String,
    /// What waits for a second press before it is deleted.
    pub(crate) sure: String,
    done: [bool; 8],
    pub(crate) form: Form,
    pub(crate) advanced: bool,
    pub(crate) light: bool,
    pub(crate) color: usize,
}

impl App {
    fn new(cc: &eframe::CreationContext) -> App {
        // Windows fonts that have the joined Arabic shapes
        let windir = std::env::var("WINDIR").unwrap_or_else(|_| "C:\\Windows".into());
        if let Some(bytes) = ["tahoma.ttf", "segoeui.ttf"].iter().find_map(|f| std::fs::read(format!("{windir}\\Fonts\\{f}")).ok()) {
            let mut fonts = egui::FontDefinitions::default();
            fonts.font_data.insert("system".into(), egui::FontData::from_owned(bytes));
            if let Some(list) = fonts.families.get_mut(&egui::FontFamily::Proportional) {
                list.insert(0, "system".into());
            }
            cc.egui_ctx.set_fonts(fonts);
        }
        let state = Arc::new(Mutex::new(Value::Null));
        let (shared, ctx) = (state.clone(), cc.egui_ctx.clone());
        std::thread::spawn(move || {
            let mut misses = 0;
            loop {
                match call(&token(), json!({"action": "state"})) {
                    Some(v) => {
                        misses = 0;
                        *shared.lock().unwrap() = v;
                        ctx.request_repaint();
                    }
                    // the program was closed
                    None if !shared.lock().unwrap().is_null() => misses += 1,
                    None => {}
                }
                if misses >= 3 {
                    std::process::exit(0);
                }
                std::thread::sleep(Duration::from_secs(1));
            }
        });
        let status = Arc::new(Mutex::new(Value::Null));
        let (shared, ctx) = (status.clone(), cc.egui_ctx.clone());
        std::thread::spawn(move || loop {
            // every 30 seconds, like the web page
            let answer = call(&token(), json!({"action": "status"})).filter(|v| v["on"].is_object());
            let wait = if answer.is_some() { 30 } else { 3 };
            if let Some(v) = answer {
                *shared.lock().unwrap() = v;
                ctx.request_repaint();
            }
            std::thread::sleep(Duration::from_secs(wait));
        });
        let mut done = [false; 8];
        let saved = std::fs::read_to_string(crate::config::path().with_file_name("guide")).unwrap_or_default();
        for (d, c) in done.iter_mut().zip(saved.chars()) {
            *d = c == '1';
        }
        let look = std::fs::read_to_string(crate::config::path().with_file_name("look")).unwrap_or_default();
        let look: Vec<usize> = look.split(',').filter_map(|x| x.parse().ok()).collect();
        let get = |i: usize| look.get(i).copied().unwrap_or(0);
        let app = App { form: Form::default(), advanced: get(0) == 1, light: get(1) == 1, color: get(2).min(7), state, status, picked: String::new(), arabic: true, tab: 0, reply: Default::default(), name: String::new(), mac: String::new(),
              ip: String::new(), editing: String::new(), sched_mac: String::new(), time: "07:00".into(), days: 0,
              replacing: String::new(), sure: String::new(), done };
        app.apply_look(&cc.egui_ctx);
        app
    }
}

pub(crate) fn send(body: Value) {
    std::thread::spawn(move || {
        call(&token(), body);
    });
}

impl eframe::App for App {
    fn update(&mut self, ctx: &egui::Context, _: &mut eframe::Frame) {
        let s = self.state.lock().unwrap().clone();
        let arabic = self.arabic;
        egui::CentralPanel::default().show(ctx, |ui| {
            // one phone-wide column in the middle of the window
            let width = ui.available_width().min(440.0);
            ui.vertical_centered(|ui| {
                ui.allocate_ui_with_layout(egui::vec2(width, ui.available_height()), egui::Layout::top_down(egui::Align::Center), |ui| {
                    ui.set_width(width);
                    self.screen(ui, &s, arabic);
                });
            });
        });
    }
}

impl App {
    fn accent(&self) -> egui::Color32 {
        let (r, g, b) = COLORS[self.color];
        egui::Color32::from_rgb(r, g, b)
    }

    fn header(&mut self, ui: &mut egui::Ui, title: &str, arabic: bool) {
        let side = if arabic { egui::Layout::right_to_left(egui::Align::Center) } else { egui::Layout::left_to_right(egui::Align::Center) };
        ui.add_space(8.0);
        ui.allocate_ui_with_layout(egui::vec2(ui.available_width(), 44.0), side, |ui| {
            let icon = egui::RichText::new(match (self.tab, arabic) { (0, _) => "☰", (_, true) => "›", _ => "‹" }).size(24.0).color(self.accent());
            if ui.add(egui::Button::new(icon).min_size(egui::vec2(44.0, 44.0)).rounding(22.0)).clicked() {
                // home opens the menu, the menu goes home, a page goes back to the menu
                self.tab = match self.tab { 0 => 7, 7 => 0, _ => 7 };
                self.sure.clear();
            }
            ui.label(egui::RichText::new(title).size(26.0).strong());
        });
        ui.add_space(8.0);
    }

    fn screen(&mut self, ui: &mut egui::Ui, s: &Value, arabic: bool) {
        let t = |a: &str, e: &str| tr(arabic, a, e);
        if s.is_null() {
            ui.spinner();
            return;
        }
        if s["setup"].as_bool() == Some(true) {
            ui.heading("WakeBox");
            if ui.button(if arabic { "English".to_string() } else { ar("العربية") }).clicked() {
                self.arabic = !arabic;
            }
            if let Some(code) = self.reply.lock().unwrap().1["error"].as_str() {
                ui.colored_label(theme::RED, format!("{} ({code})", t("حدث خطأ", "Something went wrong")));
            }
            self.setup_screen(ui, s, arabic);
            return;
        }
        let pages = [("WakeBox", "WakeBox"), ("الأجهزة", "Computers"), ("الجدولة", "Schedules"), ("السجل", "Activity"), ("المساعدة", "Help"), ("الحساب", "Account"), ("المظهر والخيارات", "Interface"), ("الإعدادات", "Settings")];
        let (a, e) = pages[self.tab.min(7)];
        let title = if self.tab == 0 { e.to_string() } else { t(a, e) };
        self.header(ui, &title, arabic);
        let list = s["pcs"].as_array().cloned().unwrap_or_default();
        let (action, answer) = self.reply.lock().unwrap().clone();
        if let Some(code) = answer["error"].as_str() {
            let text = match code {
                "mac" => t("عنوان MAC غير صحيح", "Wrong MAC address"),
                "ip" => t("عنوان IP غير صحيح", "Wrong IP address"),
                "full" => t("الحد الأقصى ثمانية أجهزة", "Eight computers at most"),
                _ => format!("{} ({code})", t("حدث خطأ", "Something went wrong")),
            };
            ui.colored_label(theme::RED, text);
        }
        if answer["error"].is_null() && !answer.is_null() && matches!(action.as_str(), "reset" | "manage" | "autostart" | "backup" | "restore") {
            let text = if action == "reset" || answer["note"] == "pending" {
                t("أرسلنا رسالة إلى بريدك", "We sent an email")
            } else {
                t("تم", "Done")
            };
            ui.label(text);
        }
        match self.tab {
            0 => self.home(ui, s, &list, arabic),
            1 => self.computers(ui, &list, &action, &answer, arabic),
            2 => self.schedules(ui, s, &list, arabic),
            3 => self.activity(ui, s, arabic),
            4 => self.help(ui, &list, &action, &answer, arabic),
            5 => self.account(ui, s, arabic),
            6 => self.settings(ui, s, arabic),
            _ => self.menu(ui, s, arabic),
        }
    }

    fn home(&mut self, ui: &mut egui::Ui, s: &Value, list: &[Value], arabic: bool) {
        let t = |a: &str, e: &str| tr(arabic, a, e);
        let status = self.status.lock().unwrap().clone();
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            let active = s["boxes"].as_array().into_iter().flatten().find(|b| b["active"] == true);
            let name = active.and_then(|b| b["name"].as_str()).filter(|n| !n.is_empty()).map(ar);
            if s["guest"] != true && theme::row(ui, &name.unwrap_or_else(|| t("صندوق البيت", "Home box")), &t("اضغط لإدارة الصناديق", "Tap to manage boxes"), arabic) {
                self.tab = 5;
            }
            match status["box"].as_str() {
                Some("online") => { ui.colored_label(theme::GREEN, t("● الصندوق متصل", "● Home box: online")); }
                Some("other") => { ui.colored_label(theme::ORANGE, t("● يوجد صندوق ثانٍ", "● A second box is running")); }
                _ => {}
            }
            if list.is_empty() {
                ui.add_space(30.0);
                ui.label(t("لا توجد أجهزة بعد", "No computers yet"));
                if ui.button(t("إضافة جهاز", "Add a computer")).clicked() {
                    self.tab = 1;
                }
                return;
            }
            if !list.iter().any(|p| p["mac"] == self.picked.as_str()) {
                self.picked = list[0]["mac"].as_str().unwrap_or("").to_string();
            }
            let mac = self.picked.clone();
            let code = s["wake"][mac.as_str()].as_str().unwrap_or("");
            let on = status["on"][mac.as_str()].as_bool();
            ui.add_space(6.0);
            if theme::power(ui, self.accent()) {
                send(json!({"action": "wake", "mac": mac}));
            }
            let pc = list.iter().find(|p| p["mac"] == mac.as_str()).and_then(|p| p["name"].as_str()).unwrap_or("");
            ui.label(egui::RichText::new(ar(pc)).size(24.0).strong());
            let line = if !code.is_empty() {
                t(step(code, true), step(code, false))
            } else {
                match on {
                    Some(true) => t("الكمبيوتر يعمل", "The PC is on"),
                    Some(false) => t("الكمبيوتر مطفأ، اضغط للتشغيل", "The PC is off, press to wake"),
                    None => t("اضغط للتشغيل", "Press to wake"),
                }
            };
            ui.label(egui::RichText::new(line).weak());
            if matches!(code, "sending" | "box" | "waiting") && ui.button(t("إيقاف الانتظار", "Stop waiting")).clicked() {
                send(json!({"action": "stop", "mac": mac}));
            }
            ui.add_space(10.0);
            theme::card(ui, |ui| {
                for p in list {
                    let m = p["mac"].as_str().unwrap_or("");
                    let (dot, color) = match status["on"][m].as_bool() {
                        Some(true) => (t("● يعمل", "● On"), theme::GREEN),
                        Some(false) => (t("● مطفأ", "● Off"), theme::RED),
                        None => ("●".to_string(), theme::ORANGE),
                    };
                    let side = if arabic { egui::Layout::right_to_left(egui::Align::Center) } else { egui::Layout::left_to_right(egui::Align::Center) };
                    ui.allocate_ui_with_layout(egui::vec2(ui.available_width(), 34.0), side, |ui| {
                        if ui.selectable_label(self.picked == m, ar(p["name"].as_str().unwrap_or(""))).clicked() {
                            self.picked = m.to_string();
                        }
                        ui.colored_label(color, dot);
                    });
                }
            });
            if ui.link(t("إضافة أو تعديل الأجهزة", "Add or edit computers")).clicked() {
                self.tab = 1;
            }
            if ui.link(t("دليل الإعداد", "Setup guide")).clicked() {
                self.tab = 4;
            }
        });
    }

    fn menu(&mut self, ui: &mut egui::Ui, s: &Value, arabic: bool) {
        let t = |a: &str, e: &str| tr(arabic, a, e);
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            theme::card(ui, |ui| {
                ui.columns(2, |c| {
                    for (i, (a, e)) in [("بسيط", "Simple"), ("متقدم", "Advanced")].iter().enumerate() {
                        // Arabic reads from the right: the first choice goes there
                        let col = &mut c[if arabic { 1 - i } else { i }];
                        let chosen = self.advanced == (i == 1);
                        let mut b = egui::Button::new(t(a, e)).min_size(egui::vec2(col.available_width(), 40.0));
                        if chosen {
                            b = b.fill(self.accent().gamma_multiply(0.55));
                        }
                        if col.add(b).clicked() && !chosen {
                            self.advanced = i == 1;
                            self.save_look(col.ctx());
                        }
                    }
                });
            });
            let signed = s["signed"].as_str().unwrap_or("").to_string();
            let mut rows = vec![
                (5, t("الحساب", "Account"), signed),
                (6, t("المظهر والخيارات", "Interface"), t("المظهر واللون واللغة", "Theme, color, language")),
                (1, t("الأجهزة", "Computers"), String::new()),
                (2, t("الجدولة", "Schedules"), String::new()),
                (4, t("المساعدة", "Help"), t("دليل الإعداد والفحص", "Setup guide and test")),
            ];
            if self.advanced {
                rows.push((3, t("السجل", "Activity"), String::new()));
            }
            for (tab, title, sub) in rows {
                if theme::row(ui, &title, &sub, arabic) {
                    self.tab = tab;
                }
            }
            ui.add_space(8.0);
            let armed = self.sure == "logout";
            let label = if armed { t("اضغط للتأكيد", "Press again") } else { t("تسجيل الخروج", "Log out") };
            if ui.add(egui::Button::new(egui::RichText::new(label).color(theme::RED)).frame(false)).clicked() {
                if armed {
                    self.ask(ui.ctx(), json!({"action": "logout"}));
                    self.tab = 0;
                }
                self.sure = if armed { String::new() } else { "logout".into() };
            }
        });
    }
}

pub(crate) fn tr(arabic: bool, a: &str, e: &str) -> String {
    if arabic { ar(a) } else { e.to_string() }
}

impl App {
    fn apply_look(&self, ctx: &egui::Context) {
        theme::apply(ctx, self.light, self.accent());
    }

    pub(crate) fn save_look(&self, ctx: &egui::Context) {
        let text = format!("{},{},{}", self.advanced as u8, self.light as u8, self.color);
        let _ = std::fs::write(crate::config::path().with_file_name("look"), text);
        self.apply_look(ctx);
    }

    /// Sends a command and keeps its answer for the screen.
    pub(crate) fn ask(&self, ctx: &egui::Context, body: Value) {
        let (slot, ctx) = (self.reply.clone(), ctx.clone());
        let action = body["action"].as_str().unwrap_or("").to_string();
        *slot.lock().unwrap() = (action.clone(), Value::Null);
        std::thread::spawn(move || {
            let answer = call(&token(), body).unwrap_or_else(|| json!({"error": "connection"}));
            *slot.lock().unwrap() = (action, answer);
            ctx.request_repaint();
        });
    }

    /// True on the second press.
    pub(crate) fn confirmed(&mut self, ui: &mut egui::Ui, key: &str, arabic: bool) -> bool {
        let armed = self.sure == key;
        let label = if armed { tr(arabic, "اضغط للتأكيد", "Press again") } else { tr(arabic, "حذف", "Delete") };
        if ui.button(label).clicked() {
            self.sure = if armed { String::new() } else { key.to_string() };
            return armed;
        }
        false
    }

    fn computers(&mut self, ui: &mut egui::Ui, list: &[Value], action: &str, answer: &Value, arabic: bool) {
        egui::ScrollArea::vertical().show(ui, |ui| {
            for p in list {
                let get = |k: &str| p[k].as_str().unwrap_or("").to_string();
                let mac = get("mac");
                theme::card(ui, |ui| {
                    ui.label(ar(&get("name")));
                    ui.label(format!("{mac}  {}", get("ip")));
                    ui.horizontal(|ui| {
                        if ui.button(tr(arabic, "تعديل", "Edit")).clicked() {
                            (self.name, self.mac, self.ip, self.editing) = (get("name"), mac.clone(), get("ip"), mac.clone());
                        }
                        if self.confirmed(ui, &mac, arabic) {
                            self.ask(ui.ctx(), json!({"action": "remove", "mac": mac}));
                        }
                    });
                });
            }
            ui.separator();
            for (label, field) in [(tr(arabic, "اسم الجهاز", "Name"), &mut self.name), ("MAC".into(), &mut self.mac), ("IP".into(), &mut self.ip)] {
                ui.label(label);
                ui.text_edit_singleline(field);
            }
            if ui.button(tr(arabic, "حفظ الجهاز", "Save computer")).clicked() {
                // "add" replaces the same MAC; a changed MAC leaves the old entry to delete
                let clean = |x: &str| x.chars().filter(char::is_ascii_hexdigit).collect::<String>().to_uppercase();
                let (slot, ctx) = (self.reply.clone(), ui.ctx().clone());
                let body = json!({"action": "add", "name": self.name, "mac": self.mac, "ip": self.ip});
                let old = (!self.editing.is_empty() && clean(&self.editing) != clean(&self.mac)).then(|| self.editing.clone());
                std::thread::spawn(move || {
                    let answer = call(&token(), body).unwrap_or_else(|| json!({"error": "connection"}));
                    if answer["error"].is_null() {
                        if let Some(mac) = old {
                            call(&token(), json!({"action": "remove", "mac": mac}));
                        }
                    }
                    *slot.lock().unwrap() = ("add".into(), answer);
                    ctx.request_repaint();
                });
                self.editing.clear();
            }
            if ui.button(tr(arabic, "البحث في الشبكة", "Search the network")).clicked() {
                self.ask(ui.ctx(), json!({"action": "scan"}));
            }
            if action == "scan" {
                if answer.is_null() {
                    ui.spinner();
                }
                for d in answer["found"].as_array().into_iter().flatten() {
                    let text = format!("{}  {}", ar(d["name"].as_str().unwrap_or("")), d["ip"].as_str().unwrap_or(""));
                    if ui.button(text).clicked() {
                        let get = |k: &str| d[k].as_str().unwrap_or("").to_string();
                        (self.name, self.mac, self.ip) = (get("name"), get("mac"), get("ip"));
                        self.editing.clear();
                    }
                }
            }
        });
    }

    fn schedules(&mut self, ui: &mut egui::Ui, s: &Value, list: &[Value], arabic: bool) {
        if s["guest"].as_bool() == Some(true) {
            ui.label(tr(arabic, "الجدولة غير متاحة للضيف", "Schedules are not available to guests"));
            return;
        }
        let names = [("الأحد", "Sun"), ("الاثنين", "Mon"), ("الثلاثاء", "Tue"), ("الأربعاء", "Wed"), ("الخميس", "Thu"), ("الجمعة", "Fri"), ("السبت", "Sat")];
        let name_of = |mac: &str| list.iter().find(|p| p["mac"] == mac).and_then(|p| p["name"].as_str()).map(ar).unwrap_or_else(|| mac.to_string());
        egui::ScrollArea::vertical().show(ui, |ui| {
            for x in s["sched"].as_array().into_iter().flatten() {
                let item = x["item"].as_str().unwrap_or("").to_string();
                let mac = x["mac"].as_str().unwrap_or("");
                let mask = x["days"].as_u64().unwrap_or(0) as u8;
                let on = x["on"].as_bool() == Some(true);
                theme::card(ui, |ui| {
                    ui.label(format!("{}  {}", x["time"].as_str().unwrap_or(""), name_of(mac)));
                    let days: Vec<String> = (0..7).filter(|i| mask & (1 << i) != 0).map(|i| tr(arabic, names[i].0, names[i].1)).collect();
                    ui.label(days.join("  "));
                    ui.horizontal(|ui| {
                        let flip = if on { tr(arabic, "إيقاف", "Turn off") } else { tr(arabic, "تفعيل", "Turn on") };
                        if ui.button(flip).clicked() {
                            self.ask(ui.ctx(), json!({"action": "toggle", "item": item}));
                        }
                        if ui.button(tr(arabic, "تعديل", "Edit")).clicked() {
                            (self.sched_mac, self.days, self.replacing) = (mac.to_string(), mask, item.clone());
                            self.time = x["time"].as_str().unwrap_or("").to_string();
                        }
                        if self.confirmed(ui, &item, arabic) {
                            self.ask(ui.ctx(), json!({"action": "unschedule", "item": item}));
                        }
                    });
                });
            }
            ui.separator();
            for p in list {
                let mac = p["mac"].as_str().unwrap_or("");
                if ui.radio(self.sched_mac == mac, name_of(mac)).clicked() {
                    self.sched_mac = mac.to_string();
                }
            }
            ui.horizontal(|ui| {
                ui.label(tr(arabic, "الوقت", "Time"));
                ui.add(egui::TextEdit::singleline(&mut self.time).desired_width(60.0));
            });
            ui.horizontal_wrapped(|ui| {
                for (i, (a, e)) in names.iter().enumerate() {
                    let mut set = self.days & (1 << i) != 0;
                    if ui.checkbox(&mut set, tr(arabic, a, e)).changed() {
                        self.days ^= 1 << i;
                    }
                }
            });
            let ready = !self.sched_mac.is_empty() && self.days != 0;
            if ui.add_enabled(ready, egui::Button::new(tr(arabic, "حفظ الجدول", "Save schedule"))).clicked() {
                self.ask(ui.ctx(), json!({"action": "schedule", "replace": self.replacing, "mac": self.sched_mac, "time": self.time, "days": self.days}));
                self.replacing.clear();
            }
        });
    }

    fn activity(&mut self, ui: &mut egui::Ui, s: &Value, arabic: bool) {
        if self.confirmed(ui, "history", arabic) {
            self.ask(ui.ctx(), json!({"action": "clearhist"}));
        }
        egui::ScrollArea::vertical().show(ui, |ui| {
            for e in s["hist"].as_array().into_iter().flatten() {
                let code = e["code"].as_str().unwrap_or("");
                let known = step(code, arabic);
                let words = if known.is_empty() { code.to_string() } else if arabic { ar(known) } else { known.to_string() };
                let when = chrono::DateTime::from_timestamp_millis(e["t"].as_i64().unwrap_or(0))
                    .map(|d| d.with_timezone(&chrono::Local).format("%m-%d %H:%M").to_string())
                    .unwrap_or_default();
                let mark = ["✔", "!", "✖"][e["level"].as_u64().unwrap_or(0).min(2) as usize];
                ui.label(format!("{mark}  {when}  {words}  {}", ar(e["name"].as_str().unwrap_or(""))));
            }
        });
    }

    fn help(&mut self, ui: &mut egui::Ui, list: &[Value], action: &str, answer: &Value, arabic: bool) {
        let steps = [
            ("فعّل Wake on LAN من إعدادات BIOS", "Turn on Wake on LAN in the BIOS"),
            ("أطفئ خيار ErP / EuP", "Turn off ErP / EuP"),
            ("أطفئ التشغيل السريع في ويندوز", "Turn off Fast Startup"),
            ("اسمح لكرت الشبكة بإيقاظ الكمبيوتر", "Let the network card wake the computer"),
            ("فعّل Wake on Magic Packet", "Enable Wake on Magic Packet"),
            ("استخدم سلك الشبكة", "Use a network cable"),
            ("تأكد من عنوان MAC", "Check the MAC address"),
            ("ثبّت عنوان IP من الراوتر", "Give it a fixed IP in the router"),
        ];
        egui::ScrollArea::vertical().show(ui, |ui| {
            for (i, (a, e)) in steps.iter().enumerate() {
                if ui.checkbox(&mut self.done[i], tr(arabic, a, e)).changed() {
                    let text: String = self.done.iter().map(|d| if *d { '1' } else { '0' }).collect();
                    let _ = std::fs::write(crate::config::path().with_file_name("guide"), text);
                }
            }
            ui.separator();
            ui.label(tr(arabic, "أطفئ الكمبيوتر الآخر ثم اضغط اختبار", "Shut the other computer down, then test"));
            for p in list {
                let text = format!("{}  {}", tr(arabic, "اختبار", "Test"), ar(p["name"].as_str().unwrap_or("")));
                if ui.button(text).clicked() {
                    self.ask(ui.ctx(), json!({"action": "test", "mac": p["mac"]}));
                }
            }
            if action == "test" {
                if answer.is_null() {
                    ui.spinner();
                } else if answer["error"].is_null() {
                    let text = if answer["on"].as_bool() == Some(true) {
                        tr(arabic, "الكمبيوتر يعمل، أطفئه أولاً", "It is already on")
                    } else if answer["same"].as_bool() == Some(false) {
                        tr(arabic, "الكمبيوتر ليس على هذه الشبكة", "It is not on this network")
                    } else {
                        tr(arabic, "أُرسلت الإشارة، انتظر دقيقة وراقب الكمبيوتر", "Signal sent, watch the computer for a minute")
                    };
                    ui.label(text);
                }
            }
        });
    }
}

pub fn show() -> bool {
    // start the program itself when it is not running
    if std::net::TcpStream::connect("127.0.0.1:47615").is_err() {
        if let Ok(exe) = std::env::current_exe() {
            let _ = std::process::Command::new(exe).arg("run").spawn();
        }
    }
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default().with_inner_size([430.0, 780.0]).with_min_inner_size([360.0, 560.0]),
        ..Default::default()
    };
    match eframe::run_native("WakeBox", options, Box::new(|cc| Ok(Box::new(App::new(cc))))) {
        Ok(()) => true,
        Err(e) => {
            crate::host::log(&format!("new window failed: {e}"));
            false
        }
    }
}
