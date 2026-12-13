//! Running engine commands by id, shared by `guitarcraft-cli edit` and the `edit` automation tool.

use guitarcraft_engine::{Document, ParamKind, command, commands, run};
use serde_json::{Map, Value, json};

/// Runs `steps` (`[{"command": id, "args": {...}}]`, `args` optional) in order on `doc`; stops at the first failure, naming the step.
pub fn run_steps(doc: &mut Document, steps: &Value) -> Result<usize, String> {
    let steps = steps.as_array().filter(|s| !s.is_empty()).ok_or("'steps' must be a non-empty list of {command, args}")?;
    for (i, step) in steps.iter().enumerate() {
        let n = i + 1;
        let id = step["command"].as_str().ok_or_else(|| format!("Step {n}: missing string 'command'"))?;
        if command(id).is_none() {
            return Err(format!("Step {n}: unknown command '{id}' (list_commands lists them)"));
        }
        run(doc, id, &step["args"]).map_err(|e| format!("Step {n} ({id}): {e}"))?;
    }
    Ok(steps.len())
}

/// Every command with its parameters, as JSON for people and agents.
pub fn command_list() -> Value {
    let list: Vec<Value> = commands()
        .iter()
        .map(|c| {
            let params: Vec<Value> = c
                .params
                .iter()
                .map(|p| {
                    let mut out = json!({"name": p.name, "required": p.required, "description": p.description});
                    let extra = match p.kind {
                        ParamKind::Integer { min, max } => json!({"type": "integer", "min": min, "max": max}),
                        ParamKind::Number { min, max } => json!({"type": "number", "min": min, "max": max}),
                        ParamKind::Boolean => json!({"type": "boolean"}),
                        ParamKind::Text => json!({"type": "string"}),
                        ParamKind::Choice(options) => json!({"type": "string", "choices": options}),
                    };
                    if let (Some(out), Value::Object(extra)) = (out.as_object_mut(), extra) {
                        out.extend(extra);
                    }
                    out
                })
                .collect();
            json!({"id": c.id, "label": c.label, "menu": c.menu, "shortcut": c.shortcut, "params": params})
        })
        .collect();
    Value::Array(list)
}

/// Steps from command-line words: `<command> [name=value]... [-- <command> [name=value]...]...`; values take the parameter's type.
pub fn steps_from_words(words: &[&str]) -> Result<Value, String> {
    let mut steps = Vec::new();
    for group in words.split(|w| *w == "--") {
        let Some((id, pairs)) = group.split_first() else { return Err("Empty step between '--'".into()) };
        let cmd = command(id).ok_or_else(|| format!("Unknown command '{id}' (guitarcraft-cli commands lists them)"))?;
        let mut args = Map::new();
        for pair in pairs {
            let (name, raw) = pair.split_once('=').ok_or_else(|| format!("Expected name=value, got '{pair}'"))?;
            let kind = cmd.params.iter().find(|p| p.name == name).map(|p| p.kind);
            let value = match kind {
                Some(ParamKind::Integer { .. }) => raw.parse::<i64>().map(Value::from).map_err(|_| format!("'{name}' must be a whole number"))?,
                Some(ParamKind::Number { .. }) => raw.parse::<f64>().map(Value::from).map_err(|_| format!("'{name}' must be a number"))?,
                Some(ParamKind::Boolean) => raw.parse::<bool>().map(Value::from).map_err(|_| format!("'{name}' must be true or false"))?,
                // unknown names go through as text so the engine reports them
                _ => Value::from(raw),
            };
            args.insert(name.to_owned(), value);
        }
        steps.push(json!({"command": id, "args": args}));
    }
    Ok(Value::Array(steps))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn words_become_typed_steps_and_run() {
        let steps = steps_from_words(&["note.set_fret", "fret=7", "--", "bar.append"]).unwrap();
        assert_eq!(steps[0]["args"]["fret"], 7);
        let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 1));
        assert_eq!(run_steps(&mut doc, &steps), Ok(2));
        assert_eq!(doc.score().tracks[0].bars[0].voices[0].beats[0].notes[0].fret, 7);
        assert_eq!(doc.score().master_bars.len(), 2);
    }

    #[test]
    fn bad_steps_name_the_failing_step() {
        assert!(steps_from_words(&["no.such"]).is_err());
        assert!(steps_from_words(&["note.set_fret", "fret=x"]).is_err());
        assert!(steps_from_words(&["note.set_fret", "fret"]).is_err());
        assert!(steps_from_words(&["bar.append", "--"]).is_err());
        let mut doc = Document::new(guitarcraft_edit::ScoreEditor::blank_score("t", 120, 1));
        let err = run_steps(&mut doc, &json!([{"command": "bar.append"}, {"command": "note.set_fret", "args": {"fret": 999}}])).unwrap_err();
        assert!(err.starts_with("Step 2 (note.set_fret)"), "{err}");
        assert!(run_steps(&mut doc, &json!([])).is_err());
    }

    #[test]
    fn the_list_has_every_command_with_typed_params() {
        let list = command_list();
        assert_eq!(list.as_array().map(Vec::len), Some(commands().len()));
        assert!(list.as_array().into_iter().flatten().flat_map(|c| c["params"].as_array().into_iter().flatten()).all(|p| p["type"].is_string()));
    }
}
