# AGENTS.md

Compact, verified guidance for working in this repository. Read `README.md` for product context.

## Project shape

- Single-module Android app (`:app`), Kotlin + Jetpack Compose + Material 3, Hilt, Room, and raw
  read-only SQLite for the Bible corpus.
- Entry point: `app/src/main/java/com/biblia/povitrpustok/MainActivity.kt`.
- Boundaries: `core/database` (corpus access), `core/html` (parser/renderer), `data/*`
  (repositories), `domain/*` (models/repositories), `feature/*` (screens/ViewModels),
  `ui/theme`.
- `app/build/generated/` and KSP output are generated; never edit them.
- Branch is `master`.
- **Make atomic commits**: one logical change per commit. Do not bundle unrelated features, tests,
  or documentation. Stage by path or with `git add -p`; each commit should build and test on its
  own.
- **Do not push without the user's explicit approval.**

## Review before committing

- After implementing a change and **before committing**, run a review of the actual diff with the
  review specialist (`oracle`). Keep the same Oracle session across changes **within the same day**
  so feedback stays continuous and prior findings can be re-checked; start a new Oracle session the
  next day.
- Verify the review against the commits/files yourself — a review summary is a claim, not
  evidence. Fix blockers and should-fix findings, or state explicitly what is deferred.
- A review complements, never replaces, the test/build gates below.

## Subagents

- Use a **new session for every task** for `@explorer`, `@designer`, `@fixer`, `@Wayfinder`, and other subagents.
  They start cold and re-load context; do not reuse their sessions across tasks.
- Only `@oracle` is reused, and only **within the same day**; start a new Oracle session the
  next day. This keeps review feedback continuous while avoiding stale context.

## Toolchain and commands

- Gradle wrapper + **JDK 25** daemon (`gradle/gradle-daemon-jvm.properties`). `compileSdk`/`targetSdk`
  are **36**; `minSdk` is 30.
- Run from the repository root:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:testDebugUnitTest --tests 'com.biblia.povitrpustok.data.bible.JohnChapterOneDataTest'
./gradlew :app:assembleDebug :app:lintDebug
./gradlew :app:assembleDebugAndroidTest
./gradlew :app:assembleRelease
```

- Configuration cache is enabled. If a flag changes, Gradle handles invalidation; do not disable it.
- `assembleRelease` is signed only when a gitignored `keystore.properties` exists; otherwise it
  produces an unsigned artifact. Never commit keystore material.
- R8 is enabled for release (`optimization.enable = true`); release build failures are usually
  missing keep rules, not debug-code bugs.

## Corpus is private and required for most tests

- The 73 `app/src/main/assets/bible/*.sqlite` files are **gitignored and copyrighted**
  (© Archdiocese of Goa and Daman). Never commit them or source XML.
- A fresh clone has no corpus. Most data/reader tests need it; without assets, use:

```bash
./gradlew :app:testDebugUnitTest -PskipCorpusTests
```

  Corpus-dependent tests then skip explicitly. Never treat those skips as passing coverage.
- Corpus tooling: `tools/corpus/README.md`.
  - Regenerate: `python3 tools/corpus/import_corpus.py --source <private-xml> --out app/src/main/assets/bible`
  - Verify/update metadata: `python3 tools/corpus/generate_manifest.py [--check]`
- Any corpus change requires regenerating `tools/corpus/corpus-manifest.json`; `CorpusManifestTest`
  will fail on hash/count drift. Do not hand-edit `.sqlite` files.
- CI uses private `CORPUS_ARCHIVE_*` secrets. Without them it runs the skip path and does not build
  a release APK.

## Data invariants (easy to break)

- `books.id` is **TEXT**. Never read it with `getLong`/`getInt`; bind `storedBookId` as a string.
- Navigate chapters by **`position`**, never `number`: source numbers repeat (Job 26).
- `verse_end` is NULL for ordinary single verses; coalesce to `verse_start`. Keep real source
  ranges intact.
- Do not reorder verses by `verse_start`; source order is `position, id`.
- Imported corpus rows are immutable. Never write to a corpus database.
- Search uses FTS5 only when the device SQLite provides it; otherwise it uses the normalized scan
  fallback. Do not assume FTS5 exists. Android phones and the bundled emulator both lack it.
- Non-continuous references are ordered segments, not one span. Preserve `segments`;
  cross-chapter passages carry one chapter per segment.
- Good Friday and All Souls' Day are `BLACK` in the 2027 pack by the owner's request
  (pre-Vatican II convention), and Gaudete (Third Sunday of Advent) and Laetare (Fourth Sunday
  of Lent) Sundays are `ROSE`, deliberately overriding the Ordo's Red/Purple in
  `COLOUR_OVERRIDES`; `sources/india-2027.json` keeps the extracted source colours.

## Tests and device/emulator quirks

- JVM baseline is JUnit4 + Robolectric; `app/src/test/resources/robolectric.properties` pins
  `sdk=35` because that android-all jar is provisioned. Do not bump it without checking `~/.m2`.
- Two tests skip FTS5 parity under Robolectric via `Assume`; three `BibleFtsInstrumentedTest` cases
  skip on devices/emulators without FTS5. This is expected, not a failure.
- Use a focused filter while iterating; run the full JVM suite before committing.
- Compose UI tests live under `app/src/androidTest`; they require a device/emulator. Existing tests
  use both visible text and test tags, so preserve labels unless deliberately migrating tests.

### Working emulator

The AVD is `Pixel_8_Pro_API_35` (x86_64, KVM). Default/SwiftShader GPU backends SIGSEGV in
`libGLESv2.so`; **`-gpu angle_indirect` works**:

```bash
"$ANDROID_HOME/emulator/emulator" -avd Pixel_8_Pro_API_35 \
  -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu angle_indirect -feature -Vulkan \
  -camera-back none -camera-front none
```

Wait for `emulator-5554`, then target it explicitly if a phone is also attached:

```bash
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
```

The emulator boots in ~16 s. Its system image also lacks FTS5, so it closes UI/device regression
testing but **not** the FTS5 verification item.

- If an install fails with `INSTALL_FAILED_INSUFFICIENT_STORAGE`, the AVD's 5.8 GB data
  partition has filled up from repeated test installs; relaunch the AVD with `-wipe-data`.
- On some OEM phones, Gradle's default install fails with a signature/user-profile conflict; use
  `adb install --user 0 -r -t app/build/outputs/apk/debug/app-debug.apk` first.
- `adb devices` may list multiple transports; always set `ANDROID_SERIAL` for deterministic runs.

## Releases

- Follow `docs/release-checklist.md`; use `docs/release-notes-template.md` for GitHub release notes.
- Build signed artifacts locally with `tools/release/package_release.sh`. CI never publishes an
  APK/AAB and must not produce a release artifact without the private corpus.
- Attach the versioned APK, AAB, and `SHA256SUMS`; never attach corpus files, source XML, debug/test
  APKs, mapping files, or keystore material.
- Verify the signer certificate and the 73 Konkani + 73 WEBC + 73 DRA edition assets before publishing (219 in total). Push only after the
  owner's explicit approval.
- Tag the commit that **records** the release (the docs commit), not the version-bump commit;
  see the `v1.3.0`/`v1.3.1` precedent.
- The repository is public; Obtainium can read releases anonymously. The corpus is not in git
  history, so visibility is an access-control choice, not a corpus-protection requirement.

## GitHub MCP

- Scoping is per-agent via the OMO `mcps` list (`~/.config/opencode/oh-my-opencode-slim.json`);
  only `wayfinder` connects the `github` server. Do not add a global `tools` filter or a global
  `github_*` permission deny — both hide the tools from the agents allowed to use them.
- The repository is public; releases go out through GitHub Releases + Obtainium.

## Rights and licensing

- `docs/rights.md` is the rights register. Every shipped text, data set, and content pack needs a
  row; `RightsRegisterTest` fails on a missing row, uncovered edition/pack, or expired term.
- Never add a content pack without a `shipped` rights row whose `covers` includes the pack id.
- The corpus is used with permission and is not Apache-2.0. Do not imply diocesan production or
  relicense the corpus.

## Performance

- `docs/performance.md` records the first-use baseline and budgets. Re-run
  `FirstUsePerformanceTest` isolated after clearing app data; do not compare a single run.
- The reader and book-introduction rendering use `BibleHtmlDocumentCache` (bounded LRU) so
  scroll-back/recomposition does not reparse the same HTML. Keep the cache bounded.

## Documentation and local-only files

- `README.md` is the product/architecture reference.
- `docs/architecture.md` records the 1.3.0 schema/anchor/edition/pack design and the
  single-module decision; keep it in step with schema or seam changes.
- `TODO.md` and `AUDIT_REPORT.md` are **gitignored local working documents**; do not assume a fresh
  clone contains them. Do not rewrite `AUDIT_REPORT.md` as fixes land.
- Release notes are published in GitHub releases, not committed as a file.
- UI/UX research and Figma files were removed in 1.2.3 and must not be reintroduced.

## Disclosure pages

- Settings > About is a **landing page**; every disclosure type has its own page under
  `feature/about` (Source edition, World English Bible, Douay-Rheims, API & data,
  Calendar pack, Cross-references, Software licences, App licence, Typeface licence).
  Credits is a project/maintainer page, not a disclosure index. It also carries the manual Romi UI
  translation attribution (the developer's own work); that is a project fact, not a disclosure page.
- The **Calendar pack** page (`AboutCalendarScreen`, route `about/calendar`) is the disclosure for
  the bundled `goa-calendar-2027` pack: coverage, CCBI Ordo source link, CC0 1.0 compilation-only
  licence, manifest attribution and the statement that it is self-checked and not produced,
  reviewed or approved by an ecclesiastical authority. The **API & data** page describes the
  Catholic Readings API as the fallback for dates outside the pack (or a pack load failure) and
  states that pack days make no request; never let it imply API-only Daily Reading.
- The two bundled English editions are separate disclosures, not variants of the Konkani Source
  edition page: `AboutWebcScreen` (`about/webc`) and `AboutDraScreen` (`about/dra`) each carry their
  own source link, build source, public-domain licence and attribution. Settings names the editions
  and points to About; it never repeats licence text.
- Every new API, data source, licence or acknowledgement gets its **own page** with a source link,
  repository link and licence/attribution — do not append it to an existing page. The
  Cross-references page (`about/xrefs`) follows this rule for the OpenBible.info dataset (CC BY 4.0)
  and names the project-curated CC0 deuterocanon annotations separately.
- The app's own licence page must show the **complete** licence text (Apache-2.0), not a link.
- A bundled typeface is shipped content, not a runtime library: list it in the **TYPEFACES**
  section of Software licences and give it a page with the **complete** licence text
  (`AboutTypefaceLicenseScreen` for Atkinson Hyperlegible / SIL OFL 1.1). Do not add it to the
  runtime-library list.
- When adding or changing a disclosure, update `README.md` and this file, and add tests.
- Do not repeat source-edition, API or licence text on Credits; the About landing is the directory.
