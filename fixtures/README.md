# Fixtures

This directory holds no third-party score files.

- `formats/`: JSON tab and MusicXML samples we wrote ourselves for the tests. `json_voices.json` has voices 1 to 4 and dynamics, `musicxml_crowded.musicxml` crowded lyrics, grace notes and accidentals at the start of bars; the others are the same text as in `JsonTabReaderTest` and `MusicXmlReaderWriterTest`.
- `dumps/`: reference output for the Rust port (scores, layouts and hashes of exports), made from the generated fixtures and the samples above (see `dumps/README.md`). Regenerate with `GUITARCRAFT_WRITE_DUMPS=1` when running `:core:jvmTest`.

All GP3/GP4/GP5/GPX test files are generated in code, in Kotlin by the test-only writers in
`core/src/jvmTest/kotlin/com/guitarcraft/fixtures/` (`GeneratedFixtures`, `ScoreGenerator`,
`GpBinaryWriter`, `GpxContainerWriter`) and in Rust by `rust/crates/testkit/`, which writes the same bytes. The music is original (scales, arpeggios, fixed rhythm cells),
so no third-party recording, tab or licence is involved. Real-world files are exercised only through the
optional external corpus (`GUITARCRAFT_CORPUS_DIR`, see `CorpusStressTest`), which is never committed.
