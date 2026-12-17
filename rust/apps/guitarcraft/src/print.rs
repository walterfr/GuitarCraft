//! Score printing via `guitarcraft_render`, `guitarcraft_export::write_pdf` and `craft_print`.
//!
//! Printer discovery (`craft_print::printer_queues`) and job submission (`craft_print::submit`)
//! run on background threads so the UI thread never blocks on spooler or driver queries.

use crate::i18n::{tr, tr_fmt};
use craft_print::ui::{Destination, Duplex as UiDuplex, PrintPanel, Printer as UiPrinter, State as UiPrintState};
use craft_print::{Duplex, Job, Scaling, printer_queues, submit};
use craft_ui::buttons::ToggleButton;
use craft_ui::choice::Checkbox;
use craft_ui::contract::{Bind, Props as _, Show as _, ShowContainer as _};
use craft_ui::dialog::Dialog;
use craft_ui::display::{Shade, Text};
use craft_ui::layout_components::Row;
use craft_ui::sections::{DialogRole, FooterButton};
use guitarcraft_export::write_pdf;
use guitarcraft_model::Score;
use guitarcraft_render::{PageSize, render_annotated};
use std::sync::mpsc::{Receiver, TryRecvError};
use std::time::Duration;

/// How often an active background print job asks for a repaint to poll completion.
const JOB_POLL_INTERVAL: Duration = Duration::from_millis(100);

/// State of the print dialog and its background printer discovery / job submission workers.
pub struct PrintState {
    open: bool,
    score: Option<Score>,
    track: usize,
    standard: bool,
    page_size: PageSize,
    title: String,
    track_name: String,
    pdf: Vec<u8>,
    page_count: usize,
    panel: UiPrintState,
    submission: Option<Receiver<String>>,
}

impl Default for PrintState {
    fn default() -> Self {
        Self {
            open: false,
            score: None,
            track: 0,
            standard: true,
            page_size: PageSize::A4,
            title: String::new(),
            track_name: String::new(),
            pdf: Vec::new(),
            page_count: 0,
            panel: UiPrintState::default(),
            submission: None,
        }
    }
}

struct BodyActions {
    page_size: PageSize,
    standard: bool,
    refresh: bool,
}

impl PrintState {
    /// Opens the print dialog for `score` at `track`, rendering A4 PDF bytes and starting
    /// background printer queue discovery.
    pub fn open_for_score(&mut self, score: &Score, track: usize, standard: bool, title: &str) {
        self.score = Some(score.clone());
        self.track = track;
        self.standard = standard;
        self.page_size = PageSize::A4;
        self.title = if title.trim().is_empty() { tr("Untitled") } else { title.to_owned() };
        self.track_name = score.tracks.get(track).map_or_else(String::new, |t| t.name.clone());
        self.rebuild_pdf();
        self.start_discovery();
        self.open = true;
    }

    /// Closes the print dialog without cancelling an already-submitted background print job.
    #[cfg(test)]
    pub fn close(&mut self) {
        self.open = false;
    }

    /// Whether the print dialog is currently open.
    #[cfg(test)]
    pub fn is_open(&self) -> bool {
        self.open
    }

    /// Current paper size (`PageSize::A4` by default).
    #[cfg(test)]
    pub fn page_size(&self) -> PageSize {
        self.page_size
    }

    /// Updates the paper size and regenerates the print PDF when a score is loaded.
    #[cfg(test)]
    pub fn set_page_size(&mut self, page_size: PageSize) {
        if self.page_size != page_size {
            self.page_size = page_size;
            self.rebuild_pdf();
        }
    }

    /// Whether standard notation is included above the tablature.
    #[cfg(test)]
    pub fn standard_notation(&self) -> bool {
        self.standard
    }

    /// Updates whether standard notation is included and regenerates the print PDF.
    #[cfg(test)]
    pub fn set_standard_notation(&mut self, standard: bool) {
        if self.standard != standard {
            self.standard = standard;
            self.rebuild_pdf();
        }
    }

    /// Current print-ready PDF bytes.
    #[cfg(test)]
    pub fn pdf_bytes(&self) -> &[u8] {
        &self.pdf
    }

    /// Number of rendered pages in the current PDF.
    #[cfg(test)]
    pub fn page_count(&self) -> usize {
        self.page_count
    }

    /// Polls background discovery/submission and draws the modal print dialog when open.
    /// Returns a status or error message when a background job completes or cannot start.
    pub fn show(&mut self, ctx: &egui::Context) -> Option<String> {
        let finished = self.poll(ctx);
        if !self.open {
            return finished;
        }
        let busy = self.submission.is_some();
        let discovering = self.panel.discovering();
        let summary = self.summary();
        let mut actions = BodyActions { page_size: self.page_size, standard: self.standard, refresh: false };
        let buttons =
            [FooterButton::new(tr("Print"), DialogRole::Accept).enabled(!busy && !discovering), FooterButton::new(tr("Cancel"), DialogRole::Cancel)];
        let shown = egui::Area::new(egui::Id::NULL.with("guitarcraft.print.dialog_host"))
            .fixed_pos(egui::Pos2::ZERO)
            .order(egui::Order::Background)
            .interactable(false)
            .show(ctx, |ui| {
                Dialog::new(tr("Print"))
                    .close_on_enter(true)
                    .buttons(buttons)
                    .opened(Bind::bound(&mut self.open))
                    .show(ui, |ui, _| dialog_body(ui, &mut self.panel, &summary, &mut actions))
            })
            .inner;
        if actions.page_size != self.page_size || actions.standard != self.standard {
            self.page_size = actions.page_size;
            self.standard = actions.standard;
            self.rebuild_pdf();
        }
        if actions.refresh {
            self.start_discovery();
        }
        if shown.picked == Some(0) {
            self.open = false;
            return self.submit_current(ctx).or(finished);
        }
        finished
    }

    fn summary(&self) -> String {
        let count = self.page_count.to_string();
        let args = [("title", self.title.as_str()), ("track", self.track_name.as_str()), ("count", count.as_str())];
        match (self.track_name.is_empty(), self.page_count == 1) {
            (true, true) => tr_fmt("{title} · {count} page", &args),
            (true, false) => tr_fmt("{title} · {count} pages", &args),
            (false, true) => tr_fmt("{title} · {track} · {count} page", &args),
            (false, false) => tr_fmt("{title} · {track} · {count} pages", &args),
        }
    }

    fn rebuild_pdf(&mut self) {
        let Some(score) = &self.score else {
            self.pdf.clear();
            self.page_count = 0;
            return;
        };
        let doc = render_annotated(score, self.track, self.standard, self.page_size);
        self.page_count = doc.pages.len();
        self.pdf = write_pdf(&doc);
    }

    fn start_discovery(&mut self) {
        let settings = self.panel.settings.clone();
        self.panel = UiPrintState::default();
        self.panel.settings = settings;
        let (tx, rx) = std::sync::mpsc::channel();
        if std::thread::Builder::new()
            .name("guitarcraft-printers".to_owned())
            .spawn(move || {
                let printers: Vec<UiPrinter> = printer_queues().into_iter().map(UiPrinter::from).collect();
                let _ = tx.send(printers);
            })
            .is_ok()
        {
            let _ = self.panel.listen(rx);
        }
    }

    fn poll(&mut self, ctx: &egui::Context) -> Option<String> {
        self.panel.poll(ctx);
        let receiver = self.submission.as_ref()?;
        match receiver.try_recv() {
            Ok(message) => {
                self.submission = None;
                Some(message)
            }
            Err(TryRecvError::Disconnected) => {
                self.submission = None;
                Some("Print job worker stopped.".to_owned())
            }
            Err(TryRecvError::Empty) => {
                ctx.request_repaint_after(JOB_POLL_INTERVAL);
                None
            }
        }
    }

    fn submit_current(&mut self, ctx: &egui::Context) -> Option<String> {
        if self.pdf.is_empty() {
            return Some("Nothing to print".to_owned());
        }
        let Some((printer_name, printer_label)) = selected_printer(&self.panel) else {
            return Some("No printers available".to_owned());
        };
        let job = build_job(&self.panel, &printer_name, &self.title);
        let pdf = self.pdf.clone();
        let title = self.title.clone();
        let (tx, rx) = std::sync::mpsc::channel();
        match std::thread::Builder::new().name("guitarcraft-print".to_owned()).spawn(move || {
            let status = match submit(&pdf, &job) {
                Ok(_) => format!("Sent {title} to {printer_label}"),
                Err(err) => format!("Cannot print {title} on {printer_label}: {err}"),
            };
            let _ = tx.send(status);
        }) {
            Ok(_) => {
                self.submission = Some(rx);
                ctx.request_repaint_after(JOB_POLL_INTERVAL);
                None
            }
            Err(err) => Some(format!("Cannot start print job: {err}")),
        }
    }
}

fn dialog_body(ui: &mut egui::Ui, panel: &mut UiPrintState, summary: &str, actions: &mut BodyActions) {
    ui.set_min_width(420.0);
    let discovering = panel.discovering();
    let busy = panel.busy();
    Text::new(summary.to_owned()).shade(Shade::Muted).show(ui);
    Row::new().show(ui, |ui, _| {
        Text::new(tr("Paper size")).show(ui);
        let mut a4 = actions.page_size == PageSize::A4;
        if ToggleButton::new("A4", Bind::bound(&mut a4)).enabled(!busy).show(ui).clicks > 0 {
            actions.page_size = PageSize::A4;
        }
        let mut letter = actions.page_size == PageSize::Letter;
        if ToggleButton::new("Letter", Bind::bound(&mut letter)).enabled(!busy).show(ui).clicks > 0 {
            actions.page_size = PageSize::Letter;
        }
    });
    Checkbox::new(Bind::bound(&mut actions.standard)).label(tr("Standard notation")).enabled(!busy).show(ui);
    let panel_out = PrintPanel::new(Bind::bound(&mut panel.settings), &panel.printers).discovering(discovering).busy(busy).show(ui);
    if panel_out.refresh {
        actions.refresh = true;
    }
    if busy {
        Text::new(tr("Sending print job…")).shade(Shade::Muted).show(ui);
    } else if discovering {
        Text::new(tr("Finding printers…")).shade(Shade::Muted).show(ui);
    } else if panel.printers.is_empty() {
        Text::new(tr("No printers available.")).shade(Shade::Muted).show(ui);
    }
}

fn printer_label(printer: &UiPrinter) -> String {
    if printer.label.trim().is_empty() { printer.name.clone() } else { printer.label.clone() }
}

fn selected_printer(panel: &UiPrintState) -> Option<(String, String)> {
    let chosen = match &panel.settings.destination {
        Destination::Printer(name) if !name.is_empty() => panel.printers.iter().find(|p| p.name == *name),
        _ => None,
    };
    let printer = chosen.or_else(|| panel.printers.iter().find(|p| p.default)).or_else(|| panel.printers.first())?;
    Some((printer.name.clone(), printer_label(printer)))
}

fn build_job(panel: &UiPrintState, printer_name: &str, title: &str) -> Job {
    let settings = &panel.settings;
    let duplex = settings.duplex.map(|mode| match mode {
        UiDuplex::Off => Duplex::Off,
        UiDuplex::LongEdge => Duplex::LongEdge,
        UiDuplex::ShortEdge => Duplex::ShortEdge,
        _ => Duplex::Off,
    });
    Job {
        printer: Some(printer_name.to_owned()),
        copies: settings.copies.clamp(1, 999),
        collate: settings.collate,
        duplex,
        scaling: Scaling::ShrinkToFit,
        grayscale: settings.grayscale,
        title: title.to_owned(),
        ..Job::default()
    }
}

#[cfg(test)]
mod tests {
    use super::{PageSize, PrintState, UiDuplex, UiPrinter, build_job, selected_printer};
    use craft_ui::runtime::access::Role;
    use craft_ui::testing::Fixture;
    use egui::{Key, Modifiers, Vec2};
    use guitarcraft_edit::ScoreEditor;
    use std::cell::RefCell;
    use std::rc::Rc;

    #[test]
    fn open_for_score_builds_valid_a4_pdf_and_close_resets_is_open() {
        let score = ScoreEditor::blank_score("Test Song", 120, 2);
        let mut state = PrintState::default();
        assert!(!state.is_open());

        state.open_for_score(&score, 0, true, "Test Song");
        assert!(state.is_open());
        assert_eq!(state.page_size(), PageSize::A4);
        assert!(state.standard_notation());
        assert!(state.page_count() >= 1);
        assert!(state.pdf_bytes().starts_with(b"%PDF-1.4\n"));
        assert!(state.pdf_bytes().ends_with(b"%%EOF\n"));

        state.close();
        assert!(!state.is_open());
    }

    #[test]
    fn toggling_page_size_and_standard_notation_regenerates_valid_pdf() {
        let score = ScoreEditor::blank_score("Page Size Test", 120, 4);
        let mut state = PrintState::default();
        state.open_for_score(&score, 0, true, "Page Size Test");
        let a4_pdf = state.pdf_bytes().to_vec();

        state.set_page_size(PageSize::Letter);
        assert_eq!(state.page_size(), PageSize::Letter);
        let letter_pdf = state.pdf_bytes().to_vec();
        assert!(letter_pdf.starts_with(b"%PDF-1.4\n"));
        assert!(letter_pdf.ends_with(b"%%EOF\n"));
        assert_ne!(a4_pdf, letter_pdf, "Letter MediaBox/layout differs from A4");

        state.set_page_size(PageSize::A4);
        assert_eq!(state.pdf_bytes(), a4_pdf.as_slice());

        state.set_standard_notation(false);
        assert!(!state.standard_notation());
        let tab_only_pdf = state.pdf_bytes().to_vec();
        assert!(tab_only_pdf.starts_with(b"%PDF-1.4\n"));
        assert_ne!(a4_pdf, tab_only_pdf, "hiding standard notation changes rendered PDF");
    }

    #[test]
    fn selected_printer_and_build_job_map_defaults_and_options() {
        let mut state = PrintState::default();
        assert_eq!(selected_printer(&state.panel), None);

        state.panel.printers =
            vec![UiPrinter::new("office_q").label("Office Printer"), UiPrinter::new("home_q").label("Home Printer").is_default(true)];
        assert_eq!(selected_printer(&state.panel), Some(("home_q".to_owned(), "Home Printer".to_owned())));

        state.panel.settings.copies = 3;
        state.panel.settings.collate = false;
        state.panel.settings.grayscale = true;
        state.panel.settings.duplex = Some(UiDuplex::LongEdge);

        let job = build_job(&state.panel, "home_q", "Etude");
        assert_eq!(job.printer.as_deref(), Some("home_q"));
        assert_eq!(job.copies, 3);
        assert!(!job.collate);
        assert!(job.grayscale);
        assert_eq!(job.duplex, Some(craft_print::Duplex::LongEdge));
        assert_eq!(job.title, "Etude");
    }

    #[test]
    fn dialog_renders_controls_and_closes_on_escape() {
        crate::i18n::set_thread_language(Some(crate::i18n::LanguageChoice::En));
        let score = ScoreEditor::blank_score("Dialog Test", 120, 2);
        let state = Rc::new(RefCell::new(PrintState::default()));
        state.borrow_mut().open_for_score(&score, 0, true, "Dialog Test");

        let shown = Rc::clone(&state);
        let mut fixture = Fixture::new(move |ui| {
            shown.borrow_mut().show(ui.ctx());
        });
        fixture.room(Vec2::new(900.0, 700.0)).settle();

        assert!(!fixture.by_role(Role::DIALOG).is_empty(), "Print dialog renders");
        for label in ["Print", "Cancel", "A4", "Letter", "Standard notation"] {
            assert!(fixture.by_label(label).is_some(), "missing {label}");
        }

        fixture.key(Key::Escape, Modifiers::NONE).settle();
        assert!(!state.borrow().is_open(), "Escape closes Print dialog");
        assert!(fixture.by_role(Role::DIALOG).is_empty(), "dialog layer disappears after Escape");
    }
}
