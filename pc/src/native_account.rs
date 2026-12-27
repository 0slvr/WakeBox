//! Phase 3 of the new window: first-run screen, account, boxes, phone link and settings.

use crate::native::{send, tr, App};
use eframe::egui;
use serde_json::{json, Value};

pub const COLORS: [(u8, u8, u8); 8] = [(45, 212, 191), (59, 130, 246), (139, 92, 246), (236, 72, 153),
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

fn field(ui: &mut egui::Ui, label: String, text: &mut String, secret: bool) {
    ui.label(label);
    ui.add(egui::TextEdit::singleline(text).password(secret));
}

impl App {
    fn sign_in(&mut self, ui: &mut egui::Ui, s: &Value, ar: bool) {
        field(ui, tr(ar, "اسم المستخدم أو البريد", "Username or email"), &mut self.form.user, false);
        field(ui, tr(ar, "كلمة المرور", "Password"), &mut self.form.pass, true);
        if ui.button(tr(ar, "تسجيل الدخول", "Sign in")).clicked() {
            self.ask(ui.ctx(), json!({"action": "login", "user": self.form.user, "pass": self.form.pass}));
        }
        if ui.button(tr(ar, "نسيت كلمة المرور", "Forgot password")).clicked() {
            self.ask(ui.ctx(), json!({"action": "reset", "user": self.form.user}));
        }
        if !s["google"].is_null() && ui.button(tr(ar, "الدخول بحساب Google", "Sign in with Google")).clicked() {
            send(json!({"action": "google"}));
        }
        ui.collapsing(tr(ar, "إنشاء حساب", "Create account"), |ui| {
            field(ui, tr(ar, "اسم المستخدم", "Username"), &mut self.form.user, false);
            field(ui, tr(ar, "البريد (اختياري)", "Email (optional)"), &mut self.form.email, false);
            field(ui, tr(ar, "كلمة المرور", "Password"), &mut self.form.pass, true);
            field(ui, tr(ar, "أعد كلمة المرور", "Repeat password"), &mut self.form.pass2, true);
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
            field(ui, tr(ar, "رمز صندوق موجود", "Code of a box you have"), &mut self.form.code, false);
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
                self.sign_in(ui, s, ar);
            } else {
                ui.label(format!("{} {signed}", tr(ar, "الحساب:", "Signed in:")));
                ui.collapsing(tr(ar, "إدارة الحساب", "Manage account"), |ui| {
                    field(ui, tr(ar, "كلمة المرور الحالية", "Current password"), &mut self.form.pass, true);
                    field(ui, tr(ar, "القيمة الجديدة", "New value"), &mut self.form.new_value, false);
                    for (what, a, e) in [("password", "تغيير كلمة المرور", "Change password"), ("email", "تغيير البريد", "Change email"),
                                         ("username", "تغيير اسم المستخدم", "Change username")] {
                        if ui.button(tr(ar, a, e)).clicked() {
                            self.ask(ui.ctx(), json!({"action": "manage", "what": what, "pass": self.form.pass, "value": self.form.new_value}));
                        }
                    }
                    if self.confirmed(ui, "account", ar) {
                        self.ask(ui.ctx(), json!({"action": "manage", "what": "delete", "pass": self.form.pass, "value": ""}));
                    }
                });
            }
            if s["guest"].as_bool() != Some(true) {
                ui.separator();
                ui.heading(tr(ar, "الصناديق والبيوت", "Boxes and homes"));
                for b in s["boxes"].as_array().into_iter().flatten() {
                    let id = b["id"].as_str().unwrap_or("").to_string();
                    let get = |k: &str| b[k].as_str().unwrap_or("").to_string();
                    let (mut name, mut home) = self.form.names.get(&id).cloned().unwrap_or_else(|| (get("name"), get("home")));
                    ui.group(|ui| {
                        field(ui, tr(ar, "اسم الصندوق", "Box name"), &mut name, false);
                        field(ui, tr(ar, "اسم البيت", "Home name"), &mut home, false);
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
                field(ui, tr(ar, "رمز صندوق جديد", "Code of another box"), &mut self.form.code, false);
                if ui.button(tr(ar, "إضافة الصندوق", "Add box")).clicked() {
                    self.ask(ui.ctx(), json!({"action": "addbox", "code": self.form.code}));
                }
                ui.separator();
                if ui.button(tr(ar, "ربط جوال (QR)", "Link a phone (QR)")).clicked() {
                    self.ask(ui.ctx(), json!({"action": "invite"}));
                }
                if let Some(code) = s["invite"]["code"].as_str().filter(|c| !c.is_empty()) {
                    qr(ui, &format!("WAKEBOX:{code}"));
                    ui.monospace(code);
                }
            }
        });
    }

    pub fn settings(&mut self, ui: &mut egui::Ui, s: &Value, ar: bool) {
        egui::ScrollArea::vertical().show(ui, |ui| {
            let mut changed = ui.checkbox(&mut self.advanced, tr(ar, "الوضع المتقدم", "Advanced mode")).changed();
            changed |= ui.checkbox(&mut self.light, tr(ar, "المظهر الفاتح", "Light theme")).changed();
            ui.horizontal(|ui| {
                for (i, (r, g, b)) in COLORS.iter().enumerate() {
                    let mark = if self.color == i { "✔" } else { "  " };
                    if ui.add(egui::Button::new(mark).fill(egui::Color32::from_rgb(*r, *g, *b))).clicked() {
                        self.color = i;
                        changed = true;
                    }
                }
            });
            if changed {
                self.save_look(ui.ctx());
            }
            ui.separator();
            ui.horizontal(|ui| {
                if ui.button(tr(ar, "التشغيل مع ويندوز", "Start with Windows")).clicked() {
                    self.ask(ui.ctx(), json!({"action": "autostart", "on": true}));
                }
                if ui.button(tr(ar, "إيقافه", "Stop it")).clicked() {
                    self.ask(ui.ctx(), json!({"action": "autostart", "on": false}));
                }
            });
            if self.advanced {
                if !self.form.server_loaded {
                    self.form.server = s["backup"].as_str().unwrap_or("").to_string();
                    self.form.server_loaded = true;
                }
                if s["guest"].as_bool() != Some(true) && s["main"].as_bool() == Some(true) {
                    let far = s["remote"].as_bool() == Some(true);
                    let text = if far { tr(ar, "اجعل هذا صندوق البيت", "Make this the home box") } else { tr(ar, "تحكم ببيت آخر", "Control another home") };
                    if ui.button(text).clicked() {
                        self.ask(ui.ctx(), json!({"action": "role", "remote": !far}));
                    }
                }
                field(ui, tr(ar, "خادم احتياطي (فارغ = ntfy.sh)", "Backup server (empty = ntfy.sh)"), &mut self.form.server, false);
                if ui.button(tr(ar, "حفظ الخادم", "Save server")).clicked() {
                    self.ask(ui.ctx(), json!({"action": "backup", "url": self.form.server}));
                }
                ui.separator();
                field(ui, tr(ar, "كلمة سر النسخة", "Backup password"), &mut self.form.backup_pass, true);
                ui.add(egui::TextEdit::multiline(&mut self.form.backup_text).desired_rows(3));
                if ui.button(tr(ar, "إنشاء نسخة", "Create backup")).clicked() {
                    self.ask(ui.ctx(), json!({"action": "export", "pass": self.form.backup_pass}));
                }
                if self.sure == "restore" {
                    ui.label(tr(ar, "ستُستبدل الأجهزة الحالية", "Your computers will be replaced"));
                }
                if ui.button(tr(ar, "استرجاع", "Restore")).clicked() {
                    if self.sure == "restore" {
                        self.sure.clear();
                        self.ask(ui.ctx(), json!({"action": "restore", "pass": self.form.backup_pass, "text": self.form.backup_text}));
                    } else {
                        self.sure = "restore".into();
                    }
                }
                let (action, answer) = self.reply.lock().unwrap().clone();
                if action == "export" {
                    if let Some(text) = answer["text"].as_str() {
                        self.form.backup_text = text.to_string();
                        self.reply.lock().unwrap().0.clear();
                    }
                }
            }
            ui.separator();
            if self.confirmed(ui, "logout", ar) {
                self.ask(ui.ctx(), json!({"action": "logout"}));
            }
            ui.small(tr(ar, "زر الحذف أعلاه: تسجيل الخروج", "The button above signs out"));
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
