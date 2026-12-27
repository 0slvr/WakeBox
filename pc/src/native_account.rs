//! Phase 3 of the new window: first-run screen, account, boxes, phone link and settings.

use crate::native::{send, tr, App};
use crate::theme;
use eframe::egui;
use serde_json::{json, Value};

pub const COLORS: [(u8, u8, u8); 8] = [(0, 95, 184), (13, 148, 136), (139, 92, 246), (236, 72, 153),
    (239, 68, 68), (249, 115, 22), (234, 179, 8), (34, 197, 94)];

/// What is typed on these screens.
#[derive(Default)]
pub struct Form {
    user: String,
    email: String,
    pass: String,
    pass2: String,
    code: String,
    new_value: String,
    backup_pass: String,
    backup_text: String,
    server: String,
    server_loaded: bool,
    names: std::collections::HashMap<String, (String, String)>,
}

impl App {
    fn sign_in(&mut self, ui: &mut egui::Ui, s: &Value, ar: bool) {
        theme::field(ui, tr(ar, "اسم المستخدم أو البريد", "Username or email"), &mut self.form.user, false);
        theme::field(ui, tr(ar, "كلمة المرور", "Password"), &mut self.form.pass, true);
        if theme::wide(ui, tr(ar, "تسجيل الدخول", "Sign in"), Some(self.accent())) {
            self.ask(ui.ctx(), json!({"action": "login", "user": self.form.user, "pass": self.form.pass}));
        }
        if !s["google"].is_null() && theme::wide(ui, tr(ar, "الدخول بحساب Google", "Sign in with Google"), None) {
            send(json!({"action": "google"}));
        }
        if ui.link(tr(ar, "نسيت كلمة المرور", "Forgot password")).clicked() {
            self.ask(ui.ctx(), json!({"action": "reset", "user": self.form.user}));
        }
        ui.collapsing(tr(ar, "إنشاء حساب", "Create account"), |ui| {
            theme::field(ui, tr(ar, "اسم المستخدم", "Username"), &mut self.form.user, false);
            theme::field(ui, tr(ar, "البريد (اختياري)", "Email (optional)"), &mut self.form.email, false);
            theme::field(ui, tr(ar, "كلمة المرور", "Password"), &mut self.form.pass, true);
            theme::field(ui, tr(ar, "أعد كلمة المرور", "Repeat password"), &mut self.form.pass2, true);
            let same = !self.form.pass.is_empty() && self.form.pass == self.form.pass2;
            if ui.add_enabled(same, egui::Button::new(tr(ar, "إنشاء", "Create"))).clicked() {
                self.ask(ui.ctx(), json!({"action": "create", "user": self.form.user, "email": self.form.email, "pass": self.form.pass}));
            }
        });
    }

    pub fn setup_screen(&mut self, ui: &mut egui::Ui, s: &Value, ar: bool) {
        egui::ScrollArea::vertical().show(ui, |ui| {
            if ui.button(tr(ar, "اجعل هذا الكمبيوتر صندوق البيت", "Make this computer the home box")).clicked() {
                self.ask(ui.ctx(), json!({"action": "setup"}));
            }
            theme::field(ui, tr(ar, "رمز صندوق موجود", "Code of a box you have"), &mut self.form.code, false);
            if ui.button(tr(ar, "انضمام", "Join")).clicked() {
                self.ask(ui.ctx(), json!({"action": "join", "code": self.form.code}));
            }
            ui.separator();
            self.sign_in(ui, s, ar);
            ui.separator();
            if ui.button(tr(ar, "المتابعة كضيف", "Continue as guest")).clicked() {
                self.ask(ui.ctx(), json!({"action": "guest"}));
            }
        });
    }

    pub fn account(&mut self, ui: &mut egui::Ui, s: &Value, ar: bool) {
        egui::ScrollArea::vertical().show(ui, |ui| {
            let signed = s["signed"].as_str().unwrap_or("");
            if signed.is_empty() {
                theme::section(ui, tr(ar, "الحساب", "Account"), |ui| self.sign_in(ui, s, ar));
            } else {
                theme::section(ui, tr(ar, "مسجّل الدخول", "Signed in"), |ui| {
                    ui.label(signed);
                    ui.collapsing(tr(ar, "إدارة الحساب", "Manage account"), |ui| {
                        theme::field(ui, tr(ar, "كلمة المرور الحالية", "Current password"), &mut self.form.pass, true);
                        theme::field(ui, tr(ar, "القيمة الجديدة", "New value"), &mut self.form.new_value, false);
                        for (what, a, e) in [("password", "تغيير كلمة المرور", "Change password"), ("email", "تغيير البريد", "Change email"),
                                             ("username", "تغيير اسم المستخدم", "Change username")] {
                            if theme::wide(ui, tr(ar, a, e), None) {
                                self.ask(ui.ctx(), json!({"action": "manage", "what": what, "pass": self.form.pass, "value": self.form.new_value}));
                            }
                        }
                        let armed = self.sure == "account";
                        let text = if armed { tr(ar, "اضغط للتأكيد", "Press again to delete") } else { tr(ar, "حذف الحساب", "Delete account") };
                        ui.add_space(8.0);
                        let again = theme::wide(ui, text, Some(theme::RED));
                        if again {
                            self.sure = if armed { String::new() } else { "account".into() };
                        }
                        if again && armed {
                            self.ask(ui.ctx(), json!({"action": "manage", "what": "delete", "pass": self.form.pass, "value": ""}));
                        }
                    });
                });
            }
            if s["guest"].as_bool() != Some(true) {
                ui.label(egui::RichText::new(tr(ar, "الصناديق والبيوت", "Boxes and homes")).size(17.0).strong());
                for b in s["boxes"].as_array().into_iter().flatten() {
                    let id = b["id"].as_str().unwrap_or("").to_string();
                    let get = |k: &str| b[k].as_str().unwrap_or("").to_string();
                    let (mut name, mut home) = self.form.names.get(&id).cloned().unwrap_or_else(|| (get("name"), get("home")));
                    theme::card(ui, |ui| {
                        theme::field(ui, tr(ar, "اسم الصندوق", "Box name"), &mut name, false);
                        theme::field(ui, tr(ar, "اسم البيت", "Home name"), &mut home, false);
                        ui.horizontal(|ui| {
                            if ui.selectable_label(b["active"].as_bool() == Some(true), tr(ar, "استخدم", "Use")).clicked() {
                                send(json!({"action": "switch", "id": id}));
                            }
                            if ui.button(tr(ar, "حفظ", "Save")).clicked() {
                                send(json!({"action": "boxname", "id": id, "name": name, "home": home}));
                            }
                            if b["main"].as_bool() != Some(true) && self.confirmed(ui, &id, ar) {
                                send(json!({"action": "boxremove", "id": id}));
                            }
                        });
                    });
                    self.form.names.insert(id, (name, home));
                }
                theme::section(ui, tr(ar, "إضافة صندوق", "Add a box"), |ui| {
                    theme::field(ui, tr(ar, "رمز الصندوق", "Box code"), &mut self.form.code, false);
                    if theme::wide(ui, tr(ar, "إضافة", "Add"), Some(self.accent())) {
                        self.ask(ui.ctx(), json!({"action": "addbox", "code": self.form.code}));
                    }
                });
                theme::section(ui, tr(ar, "ربط جوال", "Link a phone"), |ui| {
                    if theme::wide(ui, tr(ar, "إظهار رمز QR", "Show QR code"), None) {
                        self.ask(ui.ctx(), json!({"action": "invite"}));
                    }
                    if let Some(code) = s["invite"]["code"].as_str().filter(|c| !c.is_empty()) {
                        qr(ui, &format!("WAKEBOX:{code}"));
                        ui.monospace(code);
                    }
                });
            }
        });
    }

    pub fn settings(&mut self, ui: &mut egui::Ui, s: &Value, ar: bool) {
        egui::ScrollArea::vertical().auto_shrink([false, false]).show(ui, |ui| {
            theme::section(ui, tr(ar, "المظهر", "Appearance"), |ui| {
                if theme::wide(ui, if ar { "English".to_string() } else { tr(true, "العربية", "") }, None) {
                    self.arabic = !ar;
                }
                let mut changed = ui.checkbox(&mut self.light, tr(ar, "المظهر الفاتح", "Light theme")).changed();
                changed |= ui.checkbox(&mut self.advanced, tr(ar, "الوضع المتقدم", "Advanced mode")).changed();
                theme::actions(ui, ar, |ui| {
                    for (i, (r, g, b)) in COLORS.iter().enumerate() {
                        let mark = egui::RichText::new(if self.color == i { "✔" } else { "" }).color(egui::Color32::WHITE);
                        if ui.add_sized([28.0, 28.0], egui::Button::new(mark).fill(egui::Color32::from_rgb(*r, *g, *b))).clicked() {
                            self.color = i;
                            changed = true;
                        }
                    }
                });
                ui.label(tr(ar, "حجم العرض", "Screen size"));
                theme::actions(ui, ar, |ui| {
                    for (label, step) in [("−", -0.1f32), ("+", 0.1)] {
                        if ui.add_sized([32.0, 32.0], egui::Button::new(label)).clicked() {
                            ui.ctx().set_zoom_factor((ui.ctx().zoom_factor() + step).clamp(0.5, 2.5));
                        }
                    }
                    ui.label(format!("{}%", self.zoom));
                });
                if changed {
                    self.save_look(ui.ctx());
                }
            });
            theme::section(ui, tr(ar, "إطفاء الكمبيوتر", "Shutting down"), |ui| {
                let mut off = crate::poweroff::allowed();
                if ui.checkbox(&mut off, tr(ar, "السماح بالإطفاء من الهاتف", "Let my phone shut this computer down")).changed() {
                    crate::poweroff::allow(off);
                }
            });
            theme::section(ui, tr(ar, "التشغيل", "Startup"), |ui| {
                if theme::wide(ui, tr(ar, "التشغيل مع ويندوز", "Start with Windows"), None) {
                    self.ask(ui.ctx(), json!({"action": "autostart", "on": true}));
                }
                if theme::wide(ui, tr(ar, "إيقاف التشغيل مع ويندوز", "Do not start with Windows"), None) {
                    self.ask(ui.ctx(), json!({"action": "autostart", "on": false}));
                }
            });
            if self.advanced {
                if !self.form.server_loaded {
                    self.form.server = s["backup"].as_str().unwrap_or("").to_string();
                    self.form.server_loaded = true;
                }
                theme::section(ui, tr(ar, "الاتصال", "Connection"), |ui| {
                    if s["guest"].as_bool() != Some(true) && s["main"].as_bool() == Some(true) {
                        let far = s["remote"].as_bool() == Some(true);
                        let text = if far { tr(ar, "اجعل هذا صندوق البيت", "Make this the home box") } else { tr(ar, "تحكم ببيت آخر", "Control another home") };
                        if theme::wide(ui, text, None) {
                            self.ask(ui.ctx(), json!({"action": "role", "remote": !far}));
                        }
                    }
                    theme::field(ui, tr(ar, "خادم احتياطي (فارغ = ntfy.sh)", "Backup server (empty = ntfy.sh)"), &mut self.form.server, false);
                    if theme::wide(ui, tr(ar, "حفظ الخادم", "Save server"), None) {
                        self.ask(ui.ctx(), json!({"action": "backup", "url": self.form.server}));
                    }
                });
                theme::section(ui, tr(ar, "النسخ الاحتياطي", "Backup"), |ui| {
                    theme::field(ui, tr(ar, "كلمة سر النسخة", "Backup password"), &mut self.form.backup_pass, true);
                    ui.add(egui::TextEdit::multiline(&mut self.form.backup_text).desired_rows(3).desired_width(f32::INFINITY));
                    if theme::wide(ui, tr(ar, "إنشاء نسخة", "Create backup"), None) {
                        self.ask(ui.ctx(), json!({"action": "export", "pass": self.form.backup_pass}));
                    }
                    if self.sure == "restore" {
                        ui.label(tr(ar, "ستُستبدل الأجهزة الحالية", "Your computers will be replaced"));
                    }
                    if theme::wide(ui, tr(ar, "استرجاع", "Restore"), None) {
                        if self.sure == "restore" {
                            self.sure.clear();
                            self.ask(ui.ctx(), json!({"action": "restore", "pass": self.form.backup_pass, "text": self.form.backup_text}));
                        } else {
                            self.sure = "restore".into();
                        }
                    }
                });
                let (action, answer) = self.reply.lock().unwrap().clone();
                if action == "export" {
                    if let Some(text) = answer["text"].as_str() {
                        self.form.backup_text = text.to_string();
                        self.reply.lock().unwrap().0.clear();
                    }
                }
            }
            let armed = self.sure == "logout";
            let label = if armed { tr(ar, "اضغط للتأكيد", "Press again") } else { tr(ar, "تسجيل الخروج", "Log out") };
            if theme::wide(ui, label, Some(theme::RED)) {
                if armed {
                    self.ask(ui.ctx(), json!({"action": "logout"}));
                }
                self.sure = if armed { String::new() } else { "logout".into() };
            }
        });
    }
}

fn qr(ui: &mut egui::Ui, text: &str) {
    let Ok(code) = qrcode::QrCode::new(text.as_bytes()) else { return };
    let n = code.width();
    let cell = 5.0;
    let (rect, _) = ui.allocate_exact_size(egui::vec2((n + 8) as f32 * cell, (n + 8) as f32 * cell), egui::Sense::hover());
    ui.painter().rect_filled(rect, 0.0, egui::Color32::WHITE);
    for (i, c) in code.to_colors().iter().enumerate() {
        if *c == qrcode::Color::Dark {
            let at = rect.min + egui::vec2((i % n + 4) as f32 * cell, (i / n + 4) as f32 * cell);
            ui.painter().rect_filled(egui::Rect::from_min_size(at, egui::vec2(cell, cell)), 0.0, egui::Color32::BLACK);
        }
    }
}
