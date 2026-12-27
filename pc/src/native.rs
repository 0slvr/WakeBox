//! The new window, in Rust only (egui). Phases 1 and 2: main screen, computers, schedules, activity, help. It talks to the running program like the old page does.

use crate::native_account::{Form, COLORS};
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
        let mut done = [false; 8];
        let saved = std::fs::read_to_string(crate::config::path().with_file_name("guide")).unwrap_or_default();
        for (d, c) in done.iter_mut().zip(saved.chars()) {
            *d = c == '1';
        }
        let look = std::fs::read_to_string(crate::config::path().with_file_name("look")).unwrap_or_default();
        let look: Vec<usize> = look.split(',').filter_map(|x| x.parse().ok()).collect();
        let get = |i: usize| look.get(i).copied().unwrap_or(0);
        let app = App { form: Form::default(), advanced: get(0) == 1, light: get(1) == 1, color: get(2).min(7), state, arabic: true, tab: 0, reply: Default::default(), name: String::new(), mac: String::new(),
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
        let t = |a: &str, e: &str| if arabic { ar(a) } else { e.to_string() };
        egui::CentralPanel::default().show(ctx, |ui| {
            ui.vertical_centered(|ui| {
                if ui.button(if arabic { "English".to_string() } else { ar("العربية") }).clicked() {
                    self.arabic = !arabic;
                }
                ui.heading("WakeBox");
                ui.add_space(12.0);
                if s.is_null() {
                    ui.spinner();
                    return;
                }
                if s["setup"].as_bool() == Some(true) {
                    let (_, answer) = self.reply.lock().unwrap().clone();
                    if let Some(code) = answer["error"].as_str() {
                        ui.colored_label(egui::Color32::LIGHT_RED, format!("{} ({code})", t("حدث خطأ", "Something went wrong")));
                    }
                    self.setup_screen(ui, &s, arabic);
                    return;
                }
                let list = s["pcs"].as_array().cloned().unwrap_or_default();
                ui.horizontal_wrapped(|ui| {
                    let tabs = [("الرئيسية", "Home"), ("الأجهزة", "Computers"), ("الجدولة", "Schedules"), ("السجل", "Activity"), ("المساعدة", "Help"), ("الحساب", "Account"), ("الإعدادات", "Settings")];
                    for (i, (a, e)) in tabs.iter().enumerate() {
                        if ui.selectable_label(self.tab == i, t(a, e)).clicked() {
                            self.tab = i;
                            self.sure.clear();
                        }
                    }
                });
                ui.separator();
                let (action, answer) = self.reply.lock().unwrap().clone();
                if let Some(code) = answer["error"].as_str() {
                    let text = match code {
                        "mac" => t("عنوان MAC غير صحيح", "Wrong MAC address"),
                        "ip" => t("عنوان IP غير صحيح", "Wrong IP address"),
                        "full" => t("الحد الأقصى ثمانية أجهزة", "Eight computers at most"),
                        _ => format!("{} ({code})", t("حدث خطأ", "Something went wrong")),
                    };
                    ui.colored_label(egui::Color32::LIGHT_RED, text);
                }
                if answer["error"].is_null() && !answer.is_null() && matches!(action.as_str(), "reset" | "manage" | "autostart" | "backup" | "restore") {
                    let text = if action == "reset" || answer["note"] == "pending" {
                        t("أرسلنا رسالة إلى بريدك", "We sent an email")
                    } else {
                        t("تم", "Done")
                    };
                    ui.label(text);
                }
                if self.tab == 1 {
                    self.computers(ui, &list, &action, &answer, arabic);
                    return;
                }
                if self.tab == 2 {
                    self.schedules(ui, &s, &list, arabic);
                    return;
                }
                if self.tab == 3 {
                    self.activity(ui, &s, arabic);
                    return;
                }
                if self.tab == 4 {
                    self.help(ui, &list, &action, &answer, arabic);
                    return;
                }
                if self.tab == 5 {
                    self.account(ui, &s, arabic);
                    return;
                }
                if self.tab == 6 {
                    self.settings(ui, &s, arabic);
                    return;
                }
                if list.is_empty() {
                    ui.label(t("لا توجد أجهزة بعد", "No computers yet"));
                }
                egui::ScrollArea::vertical().show(ui, |ui| {
                    for p in &list {
                        let mac = p["mac"].as_str().unwrap_or("");
                        let code = s["wake"][mac].as_str().unwrap_or("");
                        ui.group(|ui| {
                            ui.set_width(ui.available_width());
                            ui.heading(ar(p["name"].as_str().unwrap_or("")));
                            let label = egui::RichText::new(t("تشغيل", "Wake")).size(22.0);
                            if ui.add_sized([180.0, 56.0], egui::Button::new(label)).clicked() {
                                send(json!({"action": "wake", "mac": mac}));
                            }
                            if !code.is_empty() {
                                ui.label(if arabic { ar(step(code, true)) } else { step(code, false).to_string() });
                            }
                            if matches!(code, "sending" | "box" | "waiting") && ui.button(t("إيقاف الانتظار", "Stop waiting")).clicked() {
                                send(json!({"action": "stop", "mac": mac}));
                            }
                        });
                        ui.add_space(8.0);
                    }
                });
            });
        });
    }
}

pub(crate) fn tr(arabic: bool, a: &str, e: &str) -> String {
    if arabic { ar(a) } else { e.to_string() }
}

impl App {
    fn apply_look(&self, ctx: &egui::Context) {
        let mut v = if self.light { egui::Visuals::light() } else { egui::Visuals::dark() };
        let (r, g, b) = COLORS[self.color];
        v.selection.bg_fill = egui::Color32::from_rgb(r, g, b).gamma_multiply(0.5);
        v.hyperlink_color = egui::Color32::from_rgb(r, g, b);
        v.widgets.hovered.bg_stroke = egui::Stroke::new(2.0, egui::Color32::from_rgb(r, g, b));
        ctx.set_visuals(v);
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
                ui.group(|ui| {
                    ui.set_width(ui.available_width());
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
                ui.group(|ui| {
                    ui.set_width(ui.available_width());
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
        viewport: egui::ViewportBuilder::default().with_inner_size([420.0, 640.0]),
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
