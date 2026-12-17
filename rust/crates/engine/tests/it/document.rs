use guitarcraft_engine::{Document, EXPORT_EXTENSIONS, ExportOptions, export};
use guitarcraft_testkit::fixtures;

#[test]
fn every_export_extension_writes_and_gp_reads_back() {
    let score = fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score;
    for ext in EXPORT_EXTENSIONS {
        assert!(!export(&score, &ext.to_uppercase(), &ExportOptions::default()).unwrap().is_empty(), "{ext}");
    }
    let back = Document::from_bytes(&export(&score, "gp", &ExportOptions::default()).unwrap()).unwrap();
    assert_eq!(back.score().tracks.len(), score.tracks.len());
    assert_eq!(&export(&score, "mid", &ExportOptions::default()).unwrap()[..4], b"MThd");
    assert_eq!(&export(&score, "wav", &ExportOptions::default()).unwrap()[..4], b"RIFF");
    assert_eq!(&export(&score, "png", &ExportOptions::default()).unwrap()[..8], b"\x89PNG\r\n\x1a\n");
    assert!(export(&score, "doc", &ExportOptions::default()).is_err());
}

#[test]
fn dirty_follows_edits_undo_and_save() {
    let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 1));
    assert!(!doc.is_dirty());
    doc.editor_mut().set_fret(3);
    assert!(doc.is_dirty());
    doc.editor_mut().undo();
    assert!(!doc.is_dirty());
    doc.editor_mut().redo();
    doc.mark_saved();
    assert!(!doc.is_dirty());
}

#[test]
fn export_options_pick_the_track_and_reject_bad_values() {
    let score = fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score;
    let at = |track| ExportOptions { track, ..ExportOptions::default() };
    assert_ne!(export(&score, "txt", &at(0)).unwrap(), export(&score, "txt", &at(1)).unwrap());
    assert_ne!(export(&score, "svg", &at(0)).unwrap(), export(&score, "svg", &at(1)).unwrap());
    assert!(export(&score, "pdf", &at(score.tracks.len())).is_err());
    assert!(export(&score, "gp", &at(score.tracks.len())).is_ok());
    let tempo = |tempo_scale| ExportOptions { tempo_scale, ..ExportOptions::default() };
    assert!(export(&score, "wav", &tempo(0.0)).is_err());
    assert!(export(&score, "wav", &tempo(f32::NAN)).is_err());
    assert!(export(&score, "wav", &tempo(1e-9)).is_err(), "would be hours of audio");
    assert!(export(&score, "wav", &tempo(2.0)).unwrap().len() < export(&score, "wav", &tempo(1.0)).unwrap().len());
    let mut muted = ExportOptions::default();
    muted.mix.muted_tracks.extend(0..score.tracks.len() as i32);
    let silent = export(&score, "wav", &muted).unwrap();
    assert!(silent[44..].iter().all(|b| *b == 0));
}
