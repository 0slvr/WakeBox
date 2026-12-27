//! The phone app's look: colors, cards, rows and the round power button.
use eframe::egui::{self, vec2, Align2, Color32, FontId, Rounding, Sense, Stroke};

pub const GREEN: Color32 = Color32::from_rgb(74, 222, 128);
pub const ORANGE: Color32 = Color32::from_rgb(255, 180, 84);
pub const RED: Color32 = Color32::from_rgb(255, 107, 107);

pub fn apply(ctx: &egui::Context, light: bool, accent: Color32) {
    let mut v = if light { egui::Visuals::light() } else { egui::Visuals::dark() };
    let rgb = Color32::from_rgb;
    let (bg, card, soft, line, text) = if light {
        (rgb(244, 246, 250), rgb(255, 255, 255), rgb(232, 236, 243), rgb(218, 223, 232), rgb(20, 24, 32))
    } else {
        (rgb(12, 15, 23), rgb(23, 27, 36), rgb(33, 38, 52), rgb(37, 44, 57), rgb(232, 234, 240))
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
        w.rounding = Rounding::same(14.0);
        w.bg_fill = soft;
        w.weak_bg_fill = soft;
        w.bg_stroke = Stroke::new(1.0, line);
    }
    v.widgets.hovered.bg_stroke = Stroke::new(1.5, accent);
    ctx.set_visuals(v);
    ctx.style_mut(|s| {
        s.spacing.button_padding = vec2(16.0, 9.0);
        s.spacing.item_spacing = vec2(10.0, 10.0);
        s.spacing.interact_size.y = 34.0;
        s.spacing.icon_width = 20.0;
    });
}

pub fn card<R>(ui: &mut egui::Ui, add: impl FnOnce(&mut egui::Ui) -> R) -> R {
    let v = ui.visuals();
    egui::Frame::none()
        .fill(v.window_fill)
        .stroke(v.widgets.noninteractive.bg_stroke)
        .rounding(22.0)
        .inner_margin(16.0)
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            add(ui)
        })
        .inner
}

/// A card that is pressed as a whole, with a title, a line under it and an arrow.
pub fn row(ui: &mut egui::Ui, title: &str, sub: &str, arabic: bool) -> bool {
    let (rect, r) = ui.allocate_exact_size(vec2(ui.available_width(), 68.0), Sense::click());
    let v = ui.visuals().clone();
    let stroke = if r.hovered() || r.has_focus() { v.widgets.hovered.bg_stroke } else { v.widgets.noninteractive.bg_stroke };
    let p = ui.painter();
    p.rect(rect, Rounding::same(22.0), v.window_fill, stroke);
    let text = v.override_text_color.unwrap_or(Color32::GRAY);
    let (start, end, near, far, arrow) = if arabic {
        (rect.right() - 20.0, rect.left() + 20.0, Align2::RIGHT_CENTER, Align2::LEFT_CENTER, "‹")
    } else {
        (rect.left() + 20.0, rect.right() - 20.0, Align2::LEFT_CENTER, Align2::RIGHT_CENTER, "›")
    };
    let y = rect.center().y;
    let lift = if sub.is_empty() { 0.0 } else { 11.0 };
    p.text(egui::pos2(start, y - lift), near, title, FontId::proportional(17.0), text);
    if !sub.is_empty() {
        p.text(egui::pos2(start, y + 13.0), near, sub, FontId::proportional(13.0), text.gamma_multiply(0.6));
    }
    p.text(egui::pos2(end, y), far, arrow, FontId::proportional(24.0), text.gamma_multiply(0.6));
    r.clicked()
}

pub fn power(ui: &mut egui::Ui, accent: Color32) -> bool {
    let (rect, r) = ui.allocate_exact_size(vec2(240.0, 240.0), Sense::click());
    let c = rect.center();
    let p = ui.painter();
    let grow = if r.is_pointer_button_down_on() { -4.0 } else if r.hovered() || r.has_focus() { 3.0 } else { 0.0 };
    p.circle_filled(c, 116.0 + grow, accent.gamma_multiply(0.14));
    p.circle_filled(c, 96.0 + grow, accent.gamma_multiply(0.38));
    p.circle_filled(c, 74.0, accent);
    // the power sign: a ring open at the top, and a bar
    let ink = Stroke::new(9.0, Color32::from_rgb(14, 18, 26));
    let ring: Vec<egui::Pos2> = (0..=48)
        .map(|i| {
            let a = (-55.0 + 290.0 * i as f32 / 48.0).to_radians();
            c + vec2(a.cos(), a.sin()) * 30.0
        })
        .collect();
    p.add(egui::Shape::line(ring, ink));
    p.line_segment([c + vec2(0.0, -37.0), c + vec2(0.0, -4.0)], ink);
    r.clicked()
}
