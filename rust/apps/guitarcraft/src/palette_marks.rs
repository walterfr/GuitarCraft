//! The marks on the editing palette's buttons, drawn here from the common signs of printed notation. A button's accessible
//! name and tooltip stay its whole label.

use crate::studio_bar::pt;
use egui::epaint::{CubicBezierShape, EllipseShape};
use egui::{Align2, Color32, FontId, Painter, Rect, Response, Role, Sense, Shape, Stroke, StrokeKind, Ui, Vec2, WidgetInfo, vec2};

/// Height of a button, and its width unless its text is wider.
pub const CELL: f32 = 26.0;

/// What a button shows for a label.
#[derive(Clone, Copy)]
enum Mark {
    Text(&'static str),
    /// A note with this many flags; hollow, and without a stem, for the long ones.
    Note {
        hollow: bool,
        stem: bool,
        flags: u8,
        dots: u8,
    },
    Rest,
    /// A bracket with the number of a tuplet.
    Tuplet(&'static str),
    /// An arc, with a letter over it.
    Arc(&'static str),
    Wave,
    Arpeggio,
    Staccato,
    Tremolo,
    Swell,
    /// An arrow up or down.
    Arrow {
        up: bool,
    },
    PickDown,
    PickUp,
    /// A line from one height to the other (0 top), with a head at its start and its end.
    Slide {
        from: f32,
        to: f32,
        heads: [bool; 2],
        arc: bool,
    },
    /// A rising curve with its amount; `down` falls back, `straight` starts bent.
    Bend {
        amount: &'static str,
        down: bool,
        straight: bool,
    },
    Dip,
    Grace,
    NoteOff,
}

const fn note(hollow: bool, stem: bool, flags: u8) -> Mark {
    Mark::Note { hollow, stem, flags, dots: 0 }
}

const fn slide(from: f32, to: f32, heads: [bool; 2]) -> Mark {
    Mark::Slide { from, to, heads, arc: false }
}

const fn bend(amount: &'static str) -> Mark {
    Mark::Bend { amount, down: false, straight: false }
}

/// The mark of the button with this English label; none shows the translated label itself.
fn mark(label: &str) -> Option<Mark> {
    Some(match label {
        "1/1" => note(true, false, 0),
        "1/2" => note(true, true, 0),
        "1/4" => note(false, true, 0),
        "1/8" => note(false, true, 1),
        "1/16" => note(false, true, 2),
        "1/32" => note(false, true, 3),
        "1/64" => note(false, true, 4),
        "Dot" => Mark::Note { hollow: false, stem: true, flags: 0, dots: 1 },
        "Double dot" => Mark::Note { hollow: false, stem: true, flags: 0, dots: 2 },
        "Shorter" => Mark::Text("÷2"),
        "Longer" => Mark::Text("×2"),
        "Triplet" => Mark::Tuplet("3"),
        "Quintuplet" => Mark::Tuplet("5"),
        "Sextuplet" => Mark::Tuplet("6"),
        "Septuplet" => Mark::Tuplet("7"),
        "Nonuplet" => Mark::Tuplet("9"),
        "Rest" => Mark::Rest,
        "Accidental" => Mark::Text("#/b"),
        "Tie" => Mark::Arc(""),
        "Hammer-on / pull-off" => Mark::Arc("H"),
        "Vibrato" => Mark::Wave,
        "Palm mute" => Mark::Text("P.M."),
        "Let ring" => Mark::Text("l.r."),
        "Dead note" => Mark::Text("X"),
        "Ghost note" => Mark::Text("( )"),
        "Accent" => Mark::Text(">"),
        "Heavy accent" => Mark::Text("^"),
        "Staccato" => Mark::Staccato,
        "Trill" => Mark::Text("tr"),
        "Tremolo pick" => Mark::Tremolo,
        "Tap" => Mark::Text("T"),
        "Slap" => Mark::Text("S"),
        "Pop" => Mark::Text("P"),
        "Fade in" => Mark::Swell,
        "Arpeggio" => Mark::Arpeggio,
        "Brush ↓" => Mark::Arrow { up: false },
        "Brush ↑" => Mark::Arrow { up: true },
        "Pick ↓" => Mark::PickDown,
        "Pick ↑" => Mark::PickUp,
        "Slide" => slide(0.7, 0.3, [false, false]),
        "Shift" => slide(0.7, 0.3, [true, true]),
        "Legato" => Mark::Slide { from: 0.8, to: 0.45, heads: [true, true], arc: true },
        "In ↓" => slide(0.85, 0.4, [false, true]),
        "In ↑" => slide(0.15, 0.6, [false, true]),
        "Out ↓" => slide(0.4, 0.85, [true, false]),
        "Out ↑" => slide(0.6, 0.15, [true, false]),
        "Natural harmonic" => Mark::Text("N.H."),
        "Artificial harmonic" => Mark::Text("A.H."),
        "Pinch harmonic" => Mark::Text("P.H."),
        "Tap harmonic" => Mark::Text("T.H."),
        "Semi harmonic" => Mark::Text("S.H."),
        "Bend 1/4" => bend("¼"),
        "Bend 1/2" => bend("½"),
        "Bend full" => bend("1"),
        "Bend 1.5" => bend("1½"),
        "Bend and release" => Mark::Bend { amount: "", down: true, straight: false },
        "Pre-bend" => Mark::Bend { amount: "", down: false, straight: true },
        "Bend curve…" => Mark::Bend { amount: "…", down: false, straight: false },
        "Whammy…" => Mark::Dip,
        "Grace note…" => Mark::Grace,
        "Del note" => Mark::NoteOff,
        "No slide" | "No harmonic" | "No bend" | "Clear grace" | "Clear L" | "Clear R" => Mark::Text("×"),
        _ => return None,
    })
}

fn arrow_head(painter: &Painter, r: Rect, (x, y): (f32, f32), up: bool, stroke: Stroke) {
    let back = if up { 0.22 } else { -0.22 };
    painter.line_segment([pt(r, x - 0.16, y + back), pt(r, x, y)], stroke);
    painter.line_segment([pt(r, x + 0.16, y + back), pt(r, x, y)], stroke);
}

fn curve(painter: &Painter, r: Rect, points: [(f32, f32); 4], stroke: Stroke) {
    painter.add(CubicBezierShape::from_points_stroke(points.map(|(x, y)| pt(r, x, y)), false, Color32::TRANSPARENT, stroke));
}

/// A note head centred on (`x`, `y`), `size` of the button wide either side.
fn head(painter: &Painter, r: Rect, (x, y): (f32, f32), size: f32, hollow: bool, stroke: Stroke) {
    let radius = vec2(size, size * 0.72) * r.width();
    painter.add(if hollow { EllipseShape::stroke(pt(r, x, y), radius, stroke) } else { EllipseShape::filled(pt(r, x, y), radius, stroke.color) });
}

fn paint_note(painter: &Painter, r: Rect, (hollow, stem, flags, dots): (bool, bool, u8, u8), stroke: Stroke) {
    let x = if stem { 0.38 } else { 0.5 };
    let y = if stem { 0.82 } else { 0.5 };
    head(painter, r, (x, y), if stem { 0.17 } else { 0.24 }, hollow, stroke);
    if stem {
        painter.line_segment([pt(r, 0.55, 0.78), pt(r, 0.55, 0.02)], stroke);
    }
    for i in 0..flags {
        let top = 0.02 + f32::from(i) * 0.16;
        painter.line_segment([pt(r, 0.55, top), pt(r, 0.86, top + 0.2)], stroke);
    }
    for i in 0..dots {
        painter.circle_filled(pt(r, 0.72 + f32::from(i) * 0.2, 0.82), 1.6, stroke.color);
    }
}

/// `n` half waves from the left to the right edge, or from the top to the bottom.
fn wave(painter: &Painter, r: Rect, vertical: bool, stroke: Stroke) {
    let points = (0..=24u8).map(|i| {
        let along = f32::from(i) / 24.0;
        let across = 0.5 + 0.13 * (along * std::f32::consts::TAU * 3.0).sin();
        if vertical { pt(r, across, along) } else { pt(r, along, across) }
    });
    painter.add(Shape::line(points.collect(), stroke));
}

fn paint_bend(painter: &Painter, r: Rect, (amount, down, straight): (&str, bool, bool), stroke: Stroke) {
    if straight {
        painter.line_segment([pt(r, 0.5, 1.0), pt(r, 0.5, 0.05)], stroke);
        arrow_head(painter, r, (0.5, 0.05), true, stroke);
        return;
    }
    let x = if down { 0.45 } else { 0.4 };
    curve(painter, r, [(0.0, 0.95), (x * 0.7, 0.95), (x, 0.7), (x, 0.1)], stroke);
    arrow_head(painter, r, (x, 0.1), true, stroke);
    if down {
        curve(painter, r, [(x, 0.1), (0.75, 0.1), (0.85, 0.4), (0.85, 0.95)], stroke);
        arrow_head(painter, r, (0.85, 0.95), false, stroke);
    }
    painter.text(pt(r, 0.62, 0.6), Align2::LEFT_CENTER, amount, FontId::proportional(11.0), stroke.color);
}

fn paint_picking(painter: &Painter, r: Rect, mark: Mark, stroke: Stroke) {
    match mark {
        Mark::Arrow { up } => {
            let tip = if up { 0.05 } else { 0.95 };
            painter.line_segment([pt(r, 0.5, 0.05), pt(r, 0.5, 0.95)], stroke);
            arrow_head(painter, r, (0.5, tip), up, stroke);
        }
        Mark::PickDown => {
            painter.line_segment([pt(r, 0.2, 0.9), pt(r, 0.2, 0.2)], stroke);
            painter.line_segment([pt(r, 0.8, 0.9), pt(r, 0.8, 0.2)], stroke);
            painter.line_segment([pt(r, 0.2, 0.22), pt(r, 0.8, 0.22)], Stroke::new(3.0, stroke.color));
        }
        Mark::PickUp => {
            painter.line_segment([pt(r, 0.25, 0.1), pt(r, 0.5, 0.9)], stroke);
            painter.line_segment([pt(r, 0.5, 0.9), pt(r, 0.75, 0.1)], stroke);
        }
        Mark::Arpeggio => wave(painter, r, true, stroke),
        Mark::Wave => wave(painter, r, false, stroke),
        Mark::Swell => {
            painter.line_segment([pt(r, 0.05, 0.5), pt(r, 0.95, 0.2)], stroke);
            painter.line_segment([pt(r, 0.05, 0.5), pt(r, 0.95, 0.8)], stroke);
        }
        Mark::Tremolo => {
            painter.line_segment([pt(r, 0.5, 0.0), pt(r, 0.5, 1.0)], stroke);
            for y in [0.3, 0.5, 0.7] {
                painter.line_segment([pt(r, 0.25, y + 0.1), pt(r, 0.75, y - 0.1)], Stroke::new(2.0, stroke.color));
            }
        }
        _ => {}
    }
}

fn paint(painter: &Painter, r: Rect, mark: Mark, stroke: Stroke) {
    let text = |x: f32, y: f32, s: &str, size: f32| {
        painter.text(pt(r, x, y), Align2::CENTER_CENTER, s, FontId::proportional(size), stroke.color);
    };
    match mark {
        Mark::Text(s) => text(0.5, 0.5, s, 13.0),
        Mark::Note { hollow, stem, flags, dots } => paint_note(painter, r, (hollow, stem, flags, dots), stroke),
        Mark::Rest => {
            let bends = [(0.4, 0.05), (0.62, 0.32), (0.4, 0.52), (0.64, 0.76), (0.42, 0.7), (0.52, 0.98)];
            painter.add(Shape::line(bends.iter().map(|(x, y)| pt(r, *x, *y)).collect(), Stroke::new(2.2, stroke.color)));
        }
        Mark::Tuplet(number) => {
            for x in [0.05, 0.95] {
                painter.line_segment([pt(r, x, 0.1), pt(r, x, 0.3)], stroke);
            }
            painter.line_segment([pt(r, 0.05, 0.1), pt(r, 0.95, 0.1)], stroke);
            text(0.5, 0.65, number, 13.0);
        }
        Mark::Arc(letter) => {
            curve(painter, r, [(0.05, 0.85), (0.3, 0.45), (0.7, 0.45), (0.95, 0.85)], stroke);
            text(0.5, 0.25, letter, 11.0);
        }
        Mark::Staccato => {
            head(painter, r, (0.5, 0.35), 0.2, false, stroke);
            painter.circle_filled(pt(r, 0.5, 0.85), 1.6, stroke.color);
        }
        Mark::Slide { from, to, heads, arc } => {
            painter.line_segment([pt(r, 0.2, from), pt(r, 0.8, to)], stroke);
            for (x, y, shown) in [(0.12, from, heads[0]), (0.88, to, heads[1])] {
                if shown {
                    head(painter, r, (x, y), 0.13, false, stroke);
                }
            }
            if arc {
                curve(painter, r, [(0.1, 0.5), (0.3, 0.05), (0.7, 0.0), (0.9, 0.2)], stroke);
            }
        }
        Mark::Bend { amount, down, straight } => paint_bend(painter, r, (amount, down, straight), stroke),
        Mark::Dip => {
            let dip = [(0.0, 0.2), (0.25, 0.2), (0.5, 0.9), (0.75, 0.2), (1.0, 0.2)];
            painter.add(Shape::line(dip.iter().map(|(x, y)| pt(r, *x, *y)).collect(), stroke));
        }
        Mark::Grace => {
            let small = Rect::from_min_max(pt(r, 0.15, 0.2), pt(r, 0.85, 0.9));
            paint_note(painter, small, (false, true, 1, 0), stroke);
            painter.line_segment([pt(r, 0.3, 0.55), pt(r, 0.85, 0.2)], stroke);
        }
        Mark::NoteOff => {
            paint_note(painter, r, (false, true, 0, 0), stroke);
            painter.line_segment([pt(r, 0.68, 0.45), pt(r, 0.98, 0.75)], stroke);
            painter.line_segment([pt(r, 0.98, 0.45), pt(r, 0.68, 0.75)], stroke);
        }
        other => paint_picking(painter, r, other, stroke),
    }
}

/// A palette button for the English `label`: highlighted while `on`, which is `None` for one that only acts. `about` tells
/// apart labels that repeat ("p", "1").
pub fn cell(ui: &mut Ui, label: &str, on: Option<bool>, enabled: bool, about: &str) -> Response {
    let name = crate::i18n::tr(label);
    let shown = mark(label);
    let font = FontId::proportional(13.0);
    let text = match shown {
        Some(Mark::Text(s)) => s,
        Some(_) => "",
        None => name.as_str(),
    };
    let width = ui.painter().layout_no_wrap(text.to_owned(), font.clone(), Color32::PLACEHOLDER).size().x + 6.0;
    let sense = if enabled { Sense::click() } else { Sense::hover() };
    let (rect, response) = ui.allocate_exact_size(Vec2::new(width.max(CELL), CELL), sense);
    response.widget_info(|| match on {
        Some(on) => WidgetInfo::selected(Role::Button, enabled, on, &name),
        None => WidgetInfo::labeled(Role::Button, enabled, &name),
    });
    let about = if about.is_empty() { String::new() } else { crate::i18n::tr(about) };
    if !about.is_empty() {
        ui.ctx().accesskit_node_builder(response.id, |node| node.set_description(about.clone()));
    }
    let lit = on == Some(true);
    let visuals = ui.visuals();
    let color = if lit {
        crate::panels::INK
    } else if enabled {
        visuals.text_color()
    } else {
        visuals.weak_text_color()
    };
    if lit {
        ui.painter().rect_filled(rect, 4.0, crate::panels::AMBER);
    } else if enabled && (response.hovered() || response.has_focus()) {
        ui.painter().rect_filled(rect, 4.0, visuals.widgets.hovered.bg_fill);
    }
    if response.has_focus() {
        ui.painter().rect_stroke(rect, 4.0, visuals.selection.stroke, StrokeKind::Outside);
    }
    match shown {
        Some(shown) => paint(ui.painter(), rect.shrink2(vec2(5.0, 5.0)), shown, Stroke::new(1.4, color)),
        None => {
            ui.painter().text(rect.center(), Align2::CENTER_CENTER, &name, font, color);
        }
    }
    let tip = if about.is_empty() || about == name { name } else { format!("{about}: {name}") };
    response.on_hover_text(tip)
}
