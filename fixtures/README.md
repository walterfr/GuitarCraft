# Fixtures

This directory holds no third-party score files. `dumps/` holds reference JSON made from the generated ones (see `dumps/README.md`).
`formats/` holds small JSON tab and MusicXML samples we wrote ourselves for the tests (the same text as in
`JsonTabReaderTest` and `MusicXmlReaderWriterTest`).

All GP3/GP4/GP5/GPX test files are generated in code by the test-only writers in
`core/src/jvmTest/kotlin/com/guitarcraft/fixtures/` (`GeneratedFixtures`, `ScoreGenerator`,
`GpBinaryWriter`, `GpxContainerWriter`). The music is original (scales, arpeggios, fixed rhythm cells),
so no third-party recording, tab or licence is involved. Real-world files are exercised only through the
optional external corpus (`GUITARCRAFT_CORPUS_DIR`, see `CorpusStressTest`), which is never committed.
