use guitarcraft_engine::{Document, EXPORT_EXTENSIONS, export};
use guitarcraft_testkit::fixtures;

#[test]
fn every_export_extension_writes_and_gp_reads_back() {
    let score = fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score;
    for ext in EXPORT_EXTENSIONS {
        assert!(!export(&score, &ext.to_uppercase()).unwrap().is_empty(), "{ext}");
    }
    let back = Document::from_bytes(&export(&score, "gp").unwrap()).unwrap();
    assert_eq!(back.score().tracks.len(), score.tracks.len());
    assert_eq!(&export(&score, "mid").unwrap()[..4], b"MThd");
    assert_eq!(&export(&score, "wav").unwrap()[..4], b"RIFF");
    assert_eq!(&export(&score, "png").unwrap()[..8], b"\x89PNG\r\n\x1a\n");
    assert!(export(&score, "doc").is_err());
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
