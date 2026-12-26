## Summary
Briefly describe what this PR changes and why.

## Checklist
- [ ] Clean-room policy respected (open specs & open assets only, `:core` commonMain pure Kotlin)
- [ ] Added or updated unit tests in `core/src/jvmTest`
- [ ] Ran verification gate locally: `./gradlew :core:jvmTest :composeApp:desktopTest :androidApp:assembleDebug :cli:test` and, for `rust/`, `cargo xtask ci`
