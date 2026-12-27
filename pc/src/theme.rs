//! The phone app's look: colors, cards, rows and the round power button.
use eframe::egui::{self, vec2, Align2, Color32, FontId, Rounding, Sense, Stroke};

pub const GREEN: Color32 = Color32::from_rgb(74, 222, 128);
pub const ORANGE: Color32 = Color32::from_rgb(255, 180, 84);
pub const RED: Color32 = Color32::from_rgb(255, 107, 107);

pub fn apply(ctx: &egui::Context, light: bool, accent: Color32) {
    let mut v = if light { egui::Visuals::light() } else { egui::Visuals::dark() };
    let rgb = Color32::from_rgb;
    let (bg, card, soft, line, text) = if light {
        (rgb(243, 243, 243), rgb(255, 255, 255), rgb(234, 234, 234), rgb(222, 222, 222), rgb(27, 27, 27))
    } else {
        (rgb(14, 14, 14), rgb(18, 18, 18), rgb(27, 27, 27), rgb(34, 34, 34), rgb(240, 240, 240))
    };
    v.panel_fill = bg;
    v.window_fill = card;
    v.faint_bg_color = card;
    v.extreme_bg_color = soft;
    v.override_text_color = Some(text);
    v.selection.bg_fill = accent.gamma_multiply(0.45);
    v.selection.stroke = Stroke::new(1.0, accent);
    v.hyperlink_color = accent;
    for w in [&mut v.widgets.noninteractive, &mut v.widgets.inactive, &mut v.widgets.hovered, &mut v.widgets.active, &mut v.widgets.open] {
        w.rounding = Rounding::same(8.0);
        w.bg_fill = soft;
        w.weak_bg_fill = soft;
        w.bg_stroke = Stroke::new(1.0, line);
    }
    // flat: buttons are an outline on the background, tinted under the pointer
    for w in [&mut v.widgets.noninteractive, &mut v.widgets.inactive] {
        w.weak_bg_fill = Color32::TRANSPARENT;
    }
    for w in [&mut v.widgets.hovered, &mut v.widgets.active, &mut v.widgets.open] {
        w.weak_bg_fill = accent.gamma_multiply(0.16);
    }
    v.widgets.hovered.bg_stroke = Stroke::new(1.5, accent);
    ctx.set_visuals(v);
    ctx.style_mut(|s| {
        s.spacing.button_padding = vec2(12.0, 5.0);
        s.spacing.item_spacing = vec2(8.0, 7.0);
        s.spacing.interact_size = vec2(96.0, 32.0);
        s.spacing.icon_width = 16.0;
    });
}

pub fn card<R>(ui: &mut egui::Ui, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    let out = egui::Frame::none()
        .inner_margin(egui::Margin::symmetric(4.0, 10.0))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            add(ui)
        });
    let line = ui.visuals().widgets.noninteractive.bg_stroke;
    let r = out.response.rect;
    ui.painter().hline(r.x_range(), r.bottom(), line);
    out.inner
}

/// A card that is pressed as a whole, with a title, a line under it and an arrow.
pub fn row(ui: &mut egui::Ui, title: &str, sub: &str, arabic: bool) -> bool {
    let (rect, r) = ui.allocate_exact_size(vec2(ui.available_width(), 52.0), Sense::click());
    let v = ui.visuals().clone();
    let p = ui.painter();
    if r.hovered() || r.has_focus() {
        p.rect_filled(rect, Rounding::same(8.0), v.widgets.hovered.weak_bg_fill);
    }
    p.hline(rect.x_range(), rect.bottom(), v.widgets.noninteractive.bg_stroke);
    let text = v.override_text_color.unwrap_or(Color32::GRAY);
    let (start, end, near, far, arrow) = if arabic {
        (rect.right() - 20.0, rect.left() + 20.0, Align2::RIGHT_CENTER, Align2::LEFT_CENTER, "‹")
    } else {
        (rect.left() + 20.0, rect.right() - 20.0, Align2::LEFT_CENTER, Align2::RIGHT_CENTER, "›")
    };
    let y = rect.center().y;
    let lift = if sub.is_empty() { 0.0 } else { 9.0 };
    p.text(egui::pos2(start, y - lift), near, title, FontId::proportional(14.0), text);
    if !sub.is_empty() {
        p.text(egui::pos2(start, y + 10.0), near, sub, FontId::proportional(11.5), text.gamma_multiply(0.6));
    }
    p.text(egui::pos2(end, y), far, arrow, FontId::proportional(18.0), text.gamma_multiply(0.6));
    r.clicked()
}

/// The screen fades to near black at the bottom, like the phone app.
pub fn backdrop(ui: &egui::Ui, light: bool) {
    let rect = ui.ctx().screen_rect();
    let (top, bottom) = if light { (Color32::from_rgb(243, 243, 243), Color32::from_rgb(228, 228, 228)) } else { (Color32::from_rgb(16, 16, 16), Color32::from_rgb(2, 2, 2)) };
    let mut mesh = egui::Mesh::default();
    for (pos, color) in [(rect.left_top(), top), (rect.right_top(), top), (rect.left_bottom(), bottom), (rect.right_bottom(), bottom)] {
        mesh.colored_vertex(pos, color);
    }
    mesh.add_triangle(0, 1, 2);
    mesh.add_triangle(2, 1, 3);
    ui.painter().add(egui::Shape::mesh(mesh));
}

/// The round power button of the phone's home screen.
pub fn power(ui: &mut egui::Ui, accent: Color32) -> bool {
    let (rect, r) = ui.allocate_exact_size(vec2(180.0, 180.0), Sense::click());
    let p = ui.painter();
    let c = rect.center();
    p.circle_filled(c, 86.0, accent.gamma_multiply(0.15));
    p.circle_filled(c, 72.0, accent.gamma_multiply(0.32));
    p.circle_filled(c, if r.is_pointer_button_down_on() { 52.0 } else { 56.0 }, accent);
    let pen = Stroke::new(6.0, Color32::WHITE);
    // an open ring with a line through the gap
    let ring: Vec<egui::Pos2> = (0..=30).map(|i| {
        let a = (-60.0 + 10.0 * i as f32).to_radians();
        c + vec2(a.cos(), a.sin()) * 22.0
    }).collect();
    p.add(egui::Shape::line(ring, pen));
    p.line_segment([c - vec2(0.0, 28.0), c - vec2(0.0, 2.0)], pen);
    r.clicked()
}

/// A card with a title: one group of things that belong together.
pub fn section(ui: &mut egui::Ui, title: String, add: impl FnOnce(&mut egui::Ui)) {
    card(ui, |ui| {
        if !title.is_empty() {
            ui.label(egui::RichText::new(title).size(14.0).strong());
        }
        add(ui);
    });
}

/// The buttons under a card, starting on the side the language reads from.
pub fn actions(ui: &mut egui::Ui, arabic: bool, add: impl FnOnce(&mut egui::Ui)) {
    let layout = if arabic { egui::Layout::right_to_left(egui::Align::Center) } else { egui::Layout::left_to_right(egui::Align::Center) };
    ui.allocate_ui_with_layout(vec2(ui.available_width(), 32.0), layout, add);
}

/// A full-width button. `fill` marks the main one, or a chosen one.
pub fn wide(ui: &mut egui::Ui, text: String, fill: Option<Color32>) -> bool {
    let mut text = egui::RichText::new(text).size(13.5);
    let mut button_fill = None;
    if let Some(c) = fill {
        text = text.color(Color32::WHITE).strong();
        button_fill = Some(c);
    }
    let mut b = egui::Button::new(text);
    if let Some(c) = button_fill {
        b = b.fill(c);
    }
    ui.add_sized(vec2(ui.available_width(), 32.0), b).clicked()
}

pub fn field(ui: &mut egui::Ui, label: String, text: &mut String, secret: bool) {
    ui.label(egui::RichText::new(label).weak());
    let align = ui.layout().horizontal_align();
    ui.add(egui::TextEdit::singleline(text).password(secret).desired_width(f32::INFINITY).margin(vec2(10.0, 6.0)).horizontal_align(align));
}
