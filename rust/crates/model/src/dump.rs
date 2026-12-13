use serde::{Serialize, Serializer};
use serde_json::Value;

use crate::Score;

/// Canonical JSON of a score, byte-identical to the Kotlin app's `dump-score` (rules in `fixtures/dumps/README.md`).
pub fn dump_score(score: &Score) -> serde_json::Result<String> {
    let mut out = String::new();
    write(&serde_json::to_value(score)?, &mut out);
    out.push('\n');
    Ok(out)
}

// Recursion depth is that of the model types, not of the input.
fn write(value: &Value, out: &mut String) {
    match value {
        Value::Number(n) if n.is_f64() => out.push_str(&format!("{:.4}", n.as_f64().unwrap_or_default())),
        Value::Null | Value::Bool(_) | Value::Number(_) => out.push_str(&value.to_string()),
        Value::String(s) => write_string(s, out),
        Value::Array(items) => {
            out.push('[');
            for (i, item) in items.iter().enumerate() {
                if i > 0 {
                    out.push(',');
                }
                if item.is_object() {
                    out.push('\n');
                }
                write(item, out);
            }
            out.push(']');
        }
        Value::Object(fields) => {
            // Sorted here: serde_json keeps insertion order when any crate in the build turns on `preserve_order`.
            let mut fields: Vec<_> = fields.iter().collect();
            fields.sort_unstable_by_key(|(key, _)| *key);
            out.push('{');
            for (i, (key, field)) in fields.into_iter().enumerate() {
                if i > 0 {
                    out.push(',');
                }
                write_string(key, out);
                out.push(':');
                write(field, out);
            }
            out.push('}');
        }
    }
}

fn write_string(s: &str, out: &mut String) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' | '\\' => out.extend(['\\', c]),
            c if c < ' ' => out.push_str(&format!("\\u{:04x}", u32::from(c))),
            c => out.push(c),
        }
    }
    out.push('"');
}

/// Serializes a set of unit-variant enums as names in alphabetical order.
pub(crate) fn sorted_names<'a, C, T, S>(set: &'a C, serializer: S) -> Result<S::Ok, S::Error>
where
    &'a C: IntoIterator<Item = &'a T>,
    T: Serialize + 'a,
    S: Serializer,
{
    let mut names = set.into_iter().map(serde_json::to_value).collect::<Result<Vec<_>, _>>().map_err(serde::ser::Error::custom)?;
    names.sort_by(|a, b| a.as_str().cmp(&b.as_str()));
    names.serialize(serializer)
}
