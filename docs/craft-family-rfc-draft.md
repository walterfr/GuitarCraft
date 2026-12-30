# RFC-NNNN: Add GuitarCraft to the Craft apps (draft)

> Sent on 2026-12-07 as https://github.com/storytold/craft-contrib/pull/115 (RFC-0115). The text in that pull request is the current one; this draft is kept for history.
> Closed on 2026-12-09: a Kotlin app cannot share code with the family. The desktop app is in Rust on `craft-libs` since then, and new apps now join through the Beta programme (<https://getartcraft.com/beta>), not through an RFC.
> When it is opened as a pull request in `storytold/craft-contrib`, it becomes `rfcs/NNNN-add-guitarcraft.md`, where NNNN is that pull request's number (RFC-0000 §1.1). Adding an app has a 7-day comment period (RFC-0000 §3.1).

## 1. Summary

1. GuitarCraft is an open-source (MIT OR Apache-2.0) guitar tablature and score editor and player for Android and Windows desktop: <https://github.com/walterfr/GuitarCraft>.
2. This RFC proposes that GuitarCraft join the Craft apps as an **exception to the Rust-only rule** (app-agents.md §11), with a written list of which family standards it follows now, which it cannot follow, and what would close each gap.

## 2. What the app does

1. Opens `.gp3`, `.gp4`, `.gp5`, `.gpx`, `.gp`, MusicXML (`.musicxml`, `.xml`, `.mxl`) and its own `.json` tabs. Saves `.gp` and MusicXML, and exports MIDI, PDF, SVG, PNG, ASCII text tab and WAV.
2. Edits tabs from the keyboard and the mouse or touch: notes, durations, effects, bends, lyrics, tunings, bar widths, an automatic fingering optimizer, and undo and redo.
3. Plays scores with a 960-PPQ sequencer: an SF2 SoundFont on desktop, a built-in plucked-string synthesizer on Android, and per-track EQ, overdrive and reverb.
4. Includes a tuner, a metronome, a fretboard, a piano keyboard and a drum pad.

## 3. Why the family

1. There is no music-notation app in the family. GuitarCraft would be the first one for musicians.
2. It already follows the family's clean-room approach. Formats are implemented from public specifications, never from another implementation's source and never from the commercial app's binary. Notation uses the SMuFL Bravura font (SIL OFL).
3. Its `AGENTS.md` §9 already adopts the parts of the standards that fit a Kotlin project: instructions as data, one change per pull request, honesty in the UI, naming (RFC-0029), accessibility goals, licences and tests.

## 4. Standards: where GuitarCraft stands

| Standard | Status | Note |
| --- | --- | --- |
| app-agents.md §11, Rust only | **Not met** | Kotlin Multiplatform + Compose Multiplatform. A Rust port is not planned (§5). |
| egui / AccessKit UI, `egui_kittest` tests | **Not met** | The UI is Compose: semantics instead of AccessKit, and Compose UI tests (`runComposeUiTest`) instead of kittest. |
| §9–10, shared code in `craft-libs` | **Not met** | Parsers are pure Kotlin in `:core`. Nothing is shared with Rust apps. |
| §16, translations through `craft-i18n` | Partly met | All UI text goes through `tr()` with English keys and a pt-BR table (`docs/translations.md`). Not yet wired to craft-i18n itself, which is Rust/Fluent-based. |
| §18, `<app>-cli mcp` automation roots | Met | `guitarcraft-cli mcp --automation-read-root R --automation-write-root W` refuses to start without both roots and refuses paths outside them (`docs/automation.md`). |
| naming.md / RFC-0029 | Met for current labels | Borrowed names were renamed (`docs/feature-names.md`). File-format names stay as compatibility names. The rule 4 register search has not been run yet. |
| clean-room.md, code | Met | Specifications only. The commercial binary is never inspected. |
| clean-room.md, fixtures and assets | Met | Test files are generated in code; the bundled sample is our own arrangement of a public-domain tune; every asset is listed in `ATTRIBUTION.md`. Older commits still contain the removed third-party files. |
| licences.md | Met for dependencies | Apache-2.0 / MIT / SIL OFL only. Each one must be checked against the family list. |
| accessibility.md (goals) | Partly met | Keyboard paths, labels and contrast are followed. There is no screen-reader audit on Android TalkBack or Windows Narrator yet. |
| testing.md, pull-requests.md | Met in spirit | Tests guard behaviour, and the full gate runs before every push. |

## 5. The exception asked for

1. **Language and UI toolkit.** GuitarCraft stays Kotlin + Compose Multiplatform, because Android is a first-class target and a rewrite would stop feature work for a long time. Standards that name egui, AccessKit or kittest are met with their Compose equivalents and the same intent (§4).
2. **Shared libraries.** GuitarCraft depends on no Craft crate, and no Craft app depends on it. If a Rust app later needs Guitar Pro or MusicXML parsing, the Kotlin readers can serve as a clean-room reference written by the same project. Because they are our own code, this does not break clean-room.md §5.
3. **Everything else applies as written**: naming, clean room, licences, honesty, the pull-request rules and the decision process.

## 6. What changes if accepted

1. Done before this proposal: generated fixtures, our own sample, `ATTRIBUTION.md`, the translation layer, the automation entry point and the feature-name record.
2. Still open: run the trademark register search on our feature names.
3. Repository location (owner's decision): either move it to `storytold/guitarcraft`, or keep it at `walterfr/GuitarCraft` and list it as a family member. A maintainer for the app is named in `craft-app-team`.
4. Translations: connect the English-keyed table to craft-i18n if maintainers want a non-Rust app to use it.

## 7. Alternatives

1. **Do not add it.** GuitarCraft stays independent and keeps following the standards it already adopted. Nothing changes for the family.
2. **"Related project" listing only.** It is linked from craft-contrib without being a member: no exception to §11, and no maintainer obligations.
3. **Rust rewrite.** This meets §11 fully, but it is the costliest option and puts the Android app at risk.

## 8. Open questions for maintainers

1. Is a non-Rust member acceptable at all, or would §7.2 (related project) fit the family better?
2. Should the app move under the storytold organization?
3. Which Compose-based checks count as equal to the egui/AccessKit accessibility requirements?
