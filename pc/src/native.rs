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
    /// Screen scale in percent.
    pub(crate) zoom: u32,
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
        let app = App { form: Form::default(), advanced: get(0) == 1, light: get(1) != 2, color: get(2).min(7), state, status, zoom: if get(3) == 0 { 100 } else { get(3).clamp(50, 250) as u32 }, picked: String::new(), arabic: true, tab: 0, reply: Default::default(), name: String::new(), mac: String::new(),
              ip: String::new(), editing: String::new(), sched_mac: String::new(), time: "07:00".into(), days: 0,
              replacing: String::new(), sure: String::new(), done };
        app.apply_look(&cc.egui_ctx);
        cc.egui_ctx.set_zoom_factor(app.zoom as f32 / 100.0);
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
        let zoom = (ctx.zoom_factor() * 100.0).round() as u32;
        if zoom != self.zoom {
            self.zoom = zoom;
            self.save_look(ctx);
        }
        egui::CentralPanel::default().show(ctx, |ui| {
            theme::backdrop(ui, self.light);
            let width = ui.available_width().min(560.0);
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
    pub(crate) fn accent(&self) -> egui::Color32 {
        let (r, g, b) = COLORS[self.color];
        egui::Color32::from_rgb(r, g, b)
    }

    fn header(&mut self, ui: &mut egui::Ui, title: &str, arabic: bool) {
        let (near, far) = sides(arabic);
        ui.add_space(14.0);
        ui.allocate_ui_with_layout(egui::vec2(ui.available_width(), 32.0), near, |ui| {
            if self.tab != 0 {
                let arrow = if arabic { "›" } else { "‹" };
                if ui.add(egui::Button::new(arrow).min_size(egui::vec2(32.0, 32.0))).clicked() {
                    self.tab = if matches!(self.tab, 1 | 7) { 0 } else { 7 };
                    self.sure.clear();
                }
            }
            ui.label(egui::RichText::new(title).size(20.0).strong());
            if self.tab == 0 {
                ui.with_layout(far, |ui| {
                    for (tab, a, e) in [(7, "الإعدادات", "Settings"), (1, "+ إضافة جهاز", "+ Add computer")] {
                        if ui.add(egui::Button::new(tr(arabic, a, e)).min_size(egui::vec2(120.0, 32.0))).clicked() {
                            self.tab = tab;
                        }
                    }
                });
            }
        });
        ui.add_space(10.0);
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
        let pages = [("أجهزتي", "My computers"), ("الأجهزة", "Computers"), ("الجدولة", "Schedules"), ("السجل", "Activity"), ("المساعدة", "Help"), ("الحساب", "Account"), ("المظهر والخيارات", "Appearance and options"), ("الإعدادات", "Settings")];
        let (a, e) = pages[self.tab.min(7)];
        let title = t(a, e);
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
        if self.tab == 0 {
            return self.home(ui, s, &list, arabic);
        }
        if self.tab == 7 {
            return self.menu(ui, s, arabic);
        }
        // Arabic pages line up on the right
        let side = if arabic { egui::Align::Max } else { egui::Align::Min };
        ui.with_layout(egui::Layout::top_down(side), |ui| match self.tab {
            1 => self.computers(ui, &list, &action, &answer, arabic),
            2 => self.schedules(ui, s, &list, arabic),
            3 => self.activity(ui, s, arabic),
            4 => self.help(ui, &list, &action, &answer, arabic),
            5 => self.account(ui, s, arabic),
            _ => self.settings(ui, s, arabic),
        });
    }

    fn home(&mut self, ui: &mut egui::Ui, s: &Value, list: &[Value], arabic: bool) {
        let t = |a: &str, e: &str| tr(arabic, a, e);
        let status = self.status.lock().unwrap().clone();
        let (near, far) = sides(arabic);
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            ui.allocate_ui_with_layout(egui::vec2(ui.available_width(), 18.0), near, |ui| match status["box"].as_str() {
                Some("online") => { ui.colored_label(theme::GREEN, t("● صندوق البيت متصل", "● Home box online")); }
                Some("other") => { ui.colored_label(theme::ORANGE, t("● يوجد صندوق ثانٍ", "● A second box is running")); }
                _ => {}
            });
            if list.is_empty() {
                theme::card(ui, |ui| { ui.label(t("لا توجد أجهزة بعد", "No computers yet")); });
            }
            if !list.iter().any(|p| p["mac"] == self.picked.as_str()) {
                self.picked = list.first().and_then(|p| p["mac"].as_str()).unwrap_or("").to_string();
            }
            if !self.picked.is_empty() {
                let busy = matches!(s["wake"][&self.picked].as_str(), Some("sending" | "box" | "waiting"));
                ui.vertical_centered(|ui| {
                    if theme::power(ui, self.accent()) {
                        send(json!({"action": if busy { "stop" } else { "wake" }, "mac": self.picked}));
                    }
                });
            }
            for p in list {
                let mac = p["mac"].as_str().unwrap_or("");
                let code = s["wake"][mac].as_str().unwrap_or("");
                let on = status["on"][mac].as_bool();
                let busy = matches!(code, "sending" | "box" | "waiting");
                theme::card(ui, |ui| {
                    ui.allocate_ui_with_layout(egui::vec2(ui.available_width(), 40.0), near, |ui| {
                        let dot = match on { Some(true) => theme::GREEN, Some(false) => egui::Color32::GRAY, None => theme::ORANGE };
                        ui.colored_label(dot, "●");
                        ui.with_layout(far, |ui| {
                            ui.menu_button("···", |ui| {
                                for (tab, a, e) in [(1, "تعديل أو حذف", "Edit or delete"), (2, "الجدولة", "Schedule")] {
                                    if ui.button(t(a, e)).clicked() {
                                        if tab == 2 {
                                            self.sched_mac = mac.to_string();
                                        }
                                        self.tab = tab;
                                        ui.close_menu();
                                    }
                                }
                            });
                            let (label, action) = if busy { (t("إيقاف", "Stop"), "stop") } else { (t("تشغيل", "Wake"), "wake") };
                            let mut b = egui::Button::new(egui::RichText::new(label).color(egui::Color32::WHITE)).fill(self.accent()).min_size(egui::vec2(116.0, 32.0));
                            if on == Some(true) && !busy {
                                b = egui::Button::new(egui::RichText::new(t("شغّال ✔", "Running ✔")).color(theme::GREEN)).min_size(egui::vec2(116.0, 32.0));
                            }
                            // pressing it while the computer is on does no harm
                            if ui.add(b).clicked() {
                                send(json!({"action": action, "mac": mac}));
                            }
                        let align = if arabic { egui::Align::Max } else { egui::Align::Min };
                        ui.with_layout(egui::Layout::top_down(align), |ui| {
                            let name = egui::RichText::new(ar(p["name"].as_str().unwrap_or(""))).strong();
                            // the large button wakes the computer whose name was pressed last
                            if ui.selectable_label(self.picked == mac, name).clicked() {
                                self.picked = mac.to_string();
                            }
                            let line = if !code.is_empty() {
                                t(step(code, true), step(code, false))
                            } else {
                                match on { Some(true) => t("يعمل", "On"), Some(false) => t("مطفأ", "Off"), None => t("غير معروف", "Unknown") }
                            };
                            ui.label(egui::RichText::new(line).small().weak());
                        });
                        });
                    });
                });
            }
        });
    }

    fn menu(&mut self, ui: &mut egui::Ui, s: &Value, arabic: bool) {
        let t = |a: &str, e: &str| tr(arabic, a, e);
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            let signed = s["signed"].as_str().unwrap_or("").to_string();
            let mut rows = vec![
                (5, t("الحساب والصناديق", "Account and boxes"), signed),
                (6, t("المظهر والخيارات", "Appearance and options"), String::new()),
                (2, t("الجدولة", "Schedules"), String::new()),
                (4, t("المساعدة", "Help"), String::new()),
            ];
            if self.advanced {
                rows.push((3, t("السجل", "Activity"), String::new()));
            }
            for (tab, title, sub) in rows {
                if theme::row(ui, &title, &sub, arabic) {
                    self.tab = tab;
                }
            }
        });
    }
}

/// The direction a row starts in, and the one for what sits at its other end.
fn sides(arabic: bool) -> (egui::Layout, egui::Layout) {
    let rtl = egui::Layout::right_to_left(egui::Align::Center);
    let ltr = egui::Layout::left_to_right(egui::Align::Center);
    if arabic { (rtl, ltr) } else { (ltr, rtl) }
}

pub(crate) fn tr(arabic: bool, a: &str, e: &str) -> String {
    if arabic { ar(a) } else { e.to_string() }
}

impl App {
    fn apply_look(&self, ctx: &egui::Context) {
        theme::apply(ctx, self.light, self.accent());
    }

    pub(crate) fn save_look(&self, ctx: &egui::Context) {
        let text = format!("{},{},{},{}", self.advanced as u8, if self.light { 1 } else { 2 }, self.color, self.zoom);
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
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            for p in list {
                let get = |k: &str| p[k].as_str().unwrap_or("").to_string();
                let mac = get("mac");
                theme::card(ui, |ui| {
                    ui.label(ar(&get("name")));
                    ui.label(format!("{mac}  {}", get("ip")));
                    theme::actions(ui, arabic, |ui| {
                        if ui.button(tr(arabic, "تعديل", "Edit")).clicked() {
                            (self.name, self.mac, self.ip, self.editing) = (get("name"), mac.clone(), get("ip"), mac.clone());
                        }
                        if self.confirmed(ui, &mac, arabic) {
                            self.ask(ui.ctx(), json!({"action": "remove", "mac": mac}));
                        }
                    });
                });
            }
            ui.add_space(4.0);
            let accent = self.accent();
            theme::card(ui, |ui| {
            for (label, field) in [(tr(arabic, "اسم الجهاز", "Name"), &mut self.name), ("MAC".into(), &mut self.mac), ("IP".into(), &mut self.ip)] {
                theme::field(ui, label, field, false);
            }
            if theme::wide(ui, tr(arabic, "حفظ الجهاز", "Save computer"), Some(accent)) {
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
            if theme::wide(ui, tr(arabic, "البحث في الشبكة", "Search the network"), None) {
                self.ask(ui.ctx(), json!({"action": "scan"}));
            }
            if action == "scan" {
                if answer.is_null() {
                    ui.spinner();
                }
                for d in answer["found"].as_array().into_iter().flatten() {
                    let text = format!("{}  {}", ar(d["name"].as_str().unwrap_or("")), d["ip"].as_str().unwrap_or(""));
                    if theme::wide(ui, text, None) {
                        let get = |k: &str| d[k].as_str().unwrap_or("").to_string();
                        (self.name, self.mac, self.ip) = (get("name"), get("mac"), get("ip"));
                        self.editing.clear();
                    }
                }
            }
            });
        });
    }

    fn schedules(&mut self, ui: &mut egui::Ui, s: &Value, list: &[Value], arabic: bool) {
        if s["guest"].as_bool() == Some(true) {
            ui.label(tr(arabic, "الجدولة غير متاحة للضيف", "Schedules are not available to guests"));
            return;
        }
        let names = [("الأحد", "Sun"), ("الاثنين", "Mon"), ("الثلاثاء", "Tue"), ("الأربعاء", "Wed"), ("الخميس", "Thu"), ("الجمعة", "Fri"), ("السبت", "Sat")];
        let name_of = |mac: &str| list.iter().find(|p| p["mac"] == mac).and_then(|p| p["name"].as_str()).map(ar).unwrap_or_else(|| mac.to_string());
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            for x in s["sched"].as_array().into_iter().flatten() {
                let item = x["item"].as_str().unwrap_or("").to_string();
                let mac = x["mac"].as_str().unwrap_or("");
                let mask = x["days"].as_u64().unwrap_or(0) as u8;
                let on = x["on"].as_bool() == Some(true);
                theme::card(ui, |ui| {
                    ui.label(format!("{}  {}", x["time"].as_str().unwrap_or(""), name_of(mac)));
                    let days: Vec<String> = (0..7).filter(|i| mask & (1 << i) != 0).map(|i| tr(arabic, names[i].0, names[i].1)).collect();
                    ui.label(days.join("  "));
                    theme::actions(ui, arabic, |ui| {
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
            let accent = self.accent();
            theme::section(ui, tr(arabic, "جدول جديد", "New schedule"), |ui| {
                for p in list {
                    let mac = p["mac"].as_str().unwrap_or("");
                    if theme::wide(ui, name_of(mac), (self.sched_mac == mac).then_some(accent)) {
                        self.sched_mac = mac.to_string();
                    }
                }
                theme::field(ui, tr(arabic, "الوقت", "Time"), &mut self.time, false);
                {
                    ui.columns(7, |c| {
                        for i in 0..7usize {
                            let col = &mut c[if arabic { 6 - i } else { i }];
                            let set = self.days & (1 << i) != 0;
                            if theme::wide(col, tr(arabic, names[i].0, names[i].1), set.then_some(accent)) {
                                self.days ^= 1 << i;
                            }
                        }
                    });
                }
                let ready = !self.sched_mac.is_empty() && self.days != 0;
                ui.add_enabled_ui(ready, |ui| {
                    if theme::wide(ui, tr(arabic, "حفظ الجدول", "Save schedule"), Some(accent)) {
                        self.ask(ui.ctx(), json!({"action": "schedule", "replace": self.replacing, "mac": self.sched_mac, "time": self.time, "days": self.days}));
                        self.replacing.clear();
                    }
                });
            });
        });
    }

    fn activity(&mut self, ui: &mut egui::Ui, s: &Value, arabic: bool) {
        if self.confirmed(ui, "history", arabic) {
            self.ask(ui.ctx(), json!({"action": "clearhist"}));
        }
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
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
        // what only a person can do: (title, how)
        let steps = [
            (("BIOS: فعّل الإيقاظ", "BIOS: turn on waking"), ("أعد التشغيل واضغط Del أو F2. ابحث عن Wake on LAN أو Power On By PCI-E واجعله Enabled", "Restart and press Del or F2. Find Wake on LAN or Power On By PCI-E and set it to Enabled")),
            (("BIOS: أطفئ ErP", "BIOS: turn off ErP"), ("في نفس القائمة اجعل ErP أو EuP على Disabled ثم احفظ بزر F10", "In the same menu set ErP or EuP to Disabled, then save with F10")),
            (("سلك الشبكة", "Network cable"), ("صل الكمبيوتر بالراوتر بسلك", "Connect the computer to the router with a cable")),
            (("عنوان ثابت", "Fixed address"), ("من صفحة الراوتر احجز عنوان IP لهذا الكمبيوتر", "In the router page, reserve an IP address for this computer")),
        ];
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            let accent = self.accent();
            theme::section(ui, tr(arabic, "تجهيز تلقائي", "Automatic setup"), |ui| {
                ui.label(tr(arabic, "يطفئ التشغيل السريع", "Turns Fast Startup off"));
                ui.label(tr(arabic, "يسمح لكرت الشبكة بالإيقاظ", "Lets the network card wake the computer"));
                ui.label(tr(arabic, "يسمح للهاتف بالوصول عبر جدار الحماية", "Lets the phone through the firewall"));
                if theme::wide(ui, tr(arabic, "تجهيز ويندوز", "Set up Windows"), Some(accent)) {
                    crate::winsetup::run();
                }
                match crate::winsetup::STATE.load(std::sync::atomic::Ordering::SeqCst) {
                    1 => { ui.spinner(); }
                    2 => { ui.colored_label(theme::GREEN, tr(arabic, "تم", "Done")); }
                    3 => { ui.colored_label(theme::RED, tr(arabic, "لم يكتمل", "Did not finish")); }
                    _ => {}
                }
                let mut off = crate::poweroff::allowed();
                if ui.checkbox(&mut off, tr(arabic, "السماح بالإطفاء من الهاتف", "Let my phone shut this computer down")).changed() {
                    crate::poweroff::allow(off);
                }
            });
            for (i, (title, how)) in steps.iter().enumerate() {
                theme::card(ui, |ui| {
                    if ui.checkbox(&mut self.done[i], tr(arabic, title.0, title.1)).changed() {
                        let text: String = self.done.iter().map(|d| if *d { '1' } else { '0' }).collect();
                        let _ = std::fs::write(crate::config::path().with_file_name("guide"), text);
                    }
                    ui.label(egui::RichText::new(tr(arabic, how.0, how.1)).weak());
                });
            }
            ui.add_space(8.0);
            ui.label(tr(arabic, "أطفئ الكمبيوتر الآخر ثم اضغط اختبار", "Shut the other computer down, then test"));
            for p in list {
                let text = format!("{}  {}", tr(arabic, "اختبار", "Test"), ar(p["name"].as_str().unwrap_or("")));
                if theme::wide(ui, text, None) {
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
        viewport: egui::ViewportBuilder::default().with_icon(egui::IconData { rgba: include_bytes!("icon.rgba").to_vec(), width: 64, height: 64 }).with_inner_size([880.0, 580.0]).with_min_inner_size([380.0, 440.0]),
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
