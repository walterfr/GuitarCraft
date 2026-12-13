use std::collections::HashSet;

use guitarcraft_edit::ScoreEditor;
use guitarcraft_engine::{Command, Document, ParamKind, command, commands, is_enabled, run};
use serde_json::{Value, json};

fn blank() -> Document {
    Document::new(ScoreEditor::blank_score("t", 120, 3))
}

/// A blank score with a fret on the first beat, a second track (selected) and a marker on the last bar, so most commands have something to act on.
fn prepared() -> Document {
    let mut doc = blank();
    for (id, args) in [
        ("note.set_fret", json!({"fret": 3})),
        ("track.add", json!({})),
        ("bar.update", json!({"bar": 3, "marker": "Chorus"})),
        ("note.set_fret", json!({"fret": 5})),
        ("navigate.select_track", json!({"track": 2})),
    ] {
        run(&mut doc, id, &args).unwrap();
    }
    doc
}

fn sample(kind: &ParamKind, name: &str, all_params: bool) -> Value {
    match (kind, name) {
        (_, "points") => json!("0:0,50:100,100:100"),
        (_, "strings") => json!("64,59,55,50,45,40"),
        (_, "lines") => json!("1:la la"),
        (ParamKind::Integer { min, max }, _) => json!(1.clamp(*min, *max)),
        (ParamKind::Number { min, .. }, _) => json!(min),
        (ParamKind::Boolean, _) => json!(all_params),
        (ParamKind::Text, _) => json!("x"),
        (ParamKind::Choice(options), _) => json!(options[0]),
    }
}

fn sample_args(c: &Command, all_params: bool) -> Value {
    // A command with only optional params still needs one to do anything (beat.set_automation).
    let none_required = !c.params.iter().any(|p| p.required);
    let map = c
        .params
        .iter()
        .enumerate()
        .filter(|(i, p)| p.required || all_params || (none_required && *i == 0))
        .map(|(_, p)| (p.name.to_owned(), sample(&p.kind, p.name, all_params)))
        .collect();
    Value::Object(map)
}

#[test]
fn ids_are_unique_and_shaped_group_dot_action() {
    let mut seen = HashSet::new();
    for c in commands() {
        assert!(seen.insert(c.id), "duplicate id {}", c.id);
        let parts: Vec<&str> = c.id.split('.').collect();
        let snake = |s: &str| !s.is_empty() && s.chars().all(|ch| ch.is_ascii_lowercase() || ch.is_ascii_digit() || ch == '_');
        assert!(parts.len() == 2 && parts.iter().all(|p| snake(p)), "bad id {}", c.id);
        assert!(!c.label.is_empty() && !c.menu.is_empty(), "{}", c.id);
        assert_eq!(command(c.id), Some(c));
    }
    assert!(command("nope.nothing").is_none());
}

#[test]
fn params_are_well_formed() {
    for c in commands() {
        let mut names = HashSet::new();
        for p in c.params {
            assert!(names.insert(p.name), "{}: duplicate param {}", c.id, p.name);
            assert!(!p.name.is_empty() && !p.description.is_empty(), "{}", c.id);
            match p.kind {
                ParamKind::Integer { min, max } => assert!(min <= max, "{}.{}", c.id, p.name),
                ParamKind::Number { min, max } => assert!(min <= max, "{}.{}", c.id, p.name),
                ParamKind::Choice(options) => {
                    assert!(!options.is_empty(), "{}.{}", c.id, p.name);
                    assert_eq!(options.iter().collect::<HashSet<_>>().len(), options.len(), "{}.{}", c.id, p.name);
                }
                ParamKind::Boolean | ParamKind::Text => {}
            }
        }
    }
}

#[test]
fn every_command_runs_when_enabled_and_one_undo_restores_the_score() {
    for c in commands() {
        for all_params in [false, true] {
            let args = sample_args(c, all_params);
            for mut doc in [blank(), prepared()] {
                let (before, enabled) = (doc.score().clone(), is_enabled(&doc, c.id));
                let result = run(&mut doc, c.id, &args);
                if enabled {
                    assert!(result.is_ok(), "{} {args}: {result:?}", c.id);
                }
                if matches!(c.id, "edit.undo" | "edit.redo") || doc.score() == &before {
                    continue;
                }
                assert!(run(&mut doc, "edit.undo", &json!({})).is_ok(), "{}", c.id);
                assert_eq!(doc.score(), &before, "one undo must restore the score after {} {args}", c.id);
            }
        }
    }
}

#[test]
fn bad_arguments_are_refused_and_change_nothing() {
    for c in commands() {
        let mut bad: Vec<Value> = vec![json!({"no_such_param": 1}), json!(5), json!([1])];
        if c.params.iter().any(|p| p.required) {
            bad.push(json!({}));
        }
        for p in c.params {
            let good = sample_args(c, true);
            let with = |v: Value| {
                let mut args = good.clone();
                args[p.name] = v;
                args
            };
            bad.push(match p.kind {
                ParamKind::Integer { max, .. } => with(json!(max + 1)),
                ParamKind::Number { max, .. } => with(json!(max + 1.0)),
                ParamKind::Boolean | ParamKind::Choice(_) => with(json!("zzz")),
                ParamKind::Text => with(json!(7)),
            });
            if matches!(p.kind, ParamKind::Integer { .. } | ParamKind::Number { .. }) {
                bad.push(with(json!("one")));
            }
        }
        for args in bad {
            let mut doc = prepared();
            let before = doc.score().clone();
            assert!(run(&mut doc, c.id, &args).is_err(), "{} should refuse {args}", c.id);
            assert_eq!(doc.score(), &before, "{} {args}", c.id);
        }
    }
}

#[test]
fn bad_text_syntax_is_refused_and_changes_nothing() {
    let cases = [
        ("note.set_bend_points", json!({"points": "0:0,abc"})),
        ("note.set_bend_points", json!({"points": "0:0,200:100"})),
        ("beat.set_tremolo_bar", json!({"points": "50"})),
        ("track.add", json!({"strings": "64,x"})),
        ("track.add", json!({"strings": "64,200"})),
        ("track.update", json!({"strings": ""})),
        ("track.set_lyrics", json!({"lines": "no bar here"})),
        ("track.set_lyrics", json!({"lines": "0:zero based"})),
        ("bar.update", json!({"time_denominator": 6})),
        ("bar.set_width", json!({"scale": 1.0, "from_bar": 3, "to_bar": 2})),
        ("beat.set_automation", json!({})),
    ];
    for (id, args) in cases {
        let mut doc = prepared();
        let before = doc.score().clone();
        assert!(run(&mut doc, id, &args).is_err(), "{id} {args}");
        assert_eq!(doc.score(), &before, "{id} {args}");
    }
    assert!(run(&mut prepared(), "no.such_command", &json!({})).is_err());
}

#[test]
fn enabled_follows_history_clipboard_and_track_count() {
    let mut doc = blank();
    assert!(!is_enabled(&doc, "edit.undo") && !is_enabled(&doc, "edit.redo"));
    assert!(!is_enabled(&doc, "edit.paste") && !is_enabled(&doc, "bar.paste"));
    assert!(!is_enabled(&doc, "track.delete") && is_enabled(&doc, "bar.delete"));
    assert!(!is_enabled(&doc, "note.toggle_tie"), "no note under the cursor");
    assert!(!is_enabled(&doc, "does.not_exist"));

    run(&mut doc, "note.set_fret", &json!({"fret": 2})).unwrap();
    assert!(is_enabled(&doc, "edit.undo") && is_enabled(&doc, "note.toggle_tie"));
    run(&mut doc, "edit.undo", &json!({})).unwrap();
    assert!(!is_enabled(&doc, "edit.undo") && is_enabled(&doc, "edit.redo"));
    assert!(run(&mut doc, "edit.undo", &json!({})).is_err(), "nothing left to undo");

    run(&mut doc, "edit.copy", &json!({})).unwrap();
    run(&mut doc, "bar.copy", &json!({})).unwrap();
    assert!(is_enabled(&doc, "edit.paste") && is_enabled(&doc, "bar.paste"));

    run(&mut doc, "track.add", &json!({})).unwrap();
    assert!(is_enabled(&doc, "track.delete") && is_enabled(&doc, "track.move_up") && !is_enabled(&doc, "track.move_down"));
    run(&mut doc, "track.delete", &json!({})).unwrap();
    assert!(!is_enabled(&doc, "track.delete"));
    assert!(run(&mut doc, "track.delete", &json!({})).is_err());
}

#[test]
fn commands_do_what_they_say() {
    let mut doc = blank();
    run(&mut doc, "note.set_fret", &json!({"fret": 7})).unwrap();
    let note = &doc.score().tracks[0].bars[0].voices[0].beats[0].notes[0];
    assert_eq!((note.string, note.fret), (1, 7));

    run(&mut doc, "song.transpose", &json!({"semitones": 2})).unwrap();
    assert_eq!(doc.score().tracks[0].bars[0].voices[0].beats[0].notes[0].fret, 9);

    run(&mut doc, "bar.append", &json!({})).unwrap();
    assert_eq!(doc.score().master_bars.len(), 4);
    assert_eq!(doc.editor().cursor().bar_index, 3, "the cursor moves to the new bar");

    run(&mut doc, "navigate.go_to", &json!({"bar": 1})).unwrap();
    run(&mut doc, "beat.set_duration", &json!({"duration": "eighth"})).unwrap();
    run(&mut doc, "beat.toggle_dot", &json!({})).unwrap();
    let beat = &doc.score().tracks[0].bars[0].voices[0].beats[0];
    assert!(beat.is_dotted && beat.duration == guitarcraft_model::Duration::Eighth);

    run(&mut doc, "bar.update", &json!({"bar": 2, "time_numerator": 3, "barline": "double"})).unwrap();
    let master = &doc.score().master_bars[1];
    assert_eq!((master.time_signature.numerator, master.time_signature.denominator), (3, 4), "the denominator stays");
    assert!(master.is_double_bar);
}

#[test]
fn copy_and_paste_by_id_move_beats_between_bars() {
    let mut doc = blank();
    run(&mut doc, "note.set_fret", &json!({"fret": 4})).unwrap();
    run(&mut doc, "edit.copy", &json!({})).unwrap();
    run(&mut doc, "navigate.go_to", &json!({"bar": 2})).unwrap();
    run(&mut doc, "edit.paste", &json!({})).unwrap();
    assert_eq!(doc.score().tracks[0].bars[1].voices[0].beats[0].notes[0].fret, 4);

    run(&mut doc, "bar.copy", &json!({})).unwrap();
    run(&mut doc, "bar.paste", &json!({"bar": 3})).unwrap();
    assert_eq!(doc.score().tracks[0].bars[2].voices[0].beats[0].notes[0].fret, 4);

    run(&mut doc, "select.extend_right", &json!({})).unwrap();
    run(&mut doc, "edit.cut", &json!({})).unwrap();
    assert!(doc.score().tracks[0].bars[2].voices[0].beats[0].is_rest || doc.score().tracks[0].bars[1].voices[0].beats[0].is_rest);
}

#[test]
fn text_valued_lists_apply() {
    let mut doc = blank();
    run(&mut doc, "track.set_lyrics", &json!({"lines": "2:hel-lo world\n\n3:again"})).unwrap();
    let lyrics = &doc.score().tracks[0].lyrics;
    assert_eq!((lyrics.len(), lyrics[0].start_bar, lyrics[1].start_bar), (2, 1, 2));

    run(&mut doc, "note.set_fret", &json!({"fret": 3})).unwrap();
    run(&mut doc, "note.set_bend_points", &json!({"points": "100:50, 0:0"})).unwrap();
    let points = &doc.score().tracks[0].bars[0].voices[0].beats[0].notes[0].effects.bend_points;
    assert_eq!(points.iter().map(|p| p.position).collect::<Vec<_>>(), [0, 100], "sorted by the editor");
}
