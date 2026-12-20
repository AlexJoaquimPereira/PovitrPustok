# Povitr Pustok — Konkani Catholic Bible for Android

An offline-first Android reader for a **73-book Konkani Catholic Bible** corpus, built with
Kotlin, Jetpack Compose and Material 3.

The app renders a corpus of per-book SQLite databases that were generated outside this
repository from the original XML sources. The corpus is treated as **immutable content**:
the app never re-imports, rewrites or "fixes" it.

| | |
|---|---|
| **Application ID / namespace** | `com.biblia.povitrpustok` |
| **Version** | 1.5.0 (versionCode 15) |
| **Min SDK** | 30 (Android 11) — FTS5 is used when the device SQLite provides it; a scan fallback covers builds that omit it |
| **Compile SDK / Target SDK** | 36 / 36 |
| **Language / UI** | Kotlin 2.2.10 · Jetpack Compose · Material 3 |
| **Architecture** | Layered: UI → ViewModel → Repository → datasource |
| **Tests** | 875 JVM unit tests (Robolectric 4.16.1; 2 FTS5 Assumes) · 144 instrumented tests (4 FTS5-only skips on the API 35 emulator; 140 executed) |

---

> [!IMPORTANT]
> **The Bible corpus is not committed to this repository.**
> The Konkani text is © **Archdiocese of Goa and Daman**. The 73 `*.sqlite` files (≈25 MB) under
> `app/src/main/assets/bible/` are excluded by `.gitignore` (`*.sqlite`, `*.sql`). A fresh clone
> therefore **builds but cannot display Bible text** until the corpus is supplied — see
> [Obtaining the corpus](#obtaining-the-corpus).

---

## Contents

1. [Overview](#1-overview)
2. [Features](#2-features)
3. [Screens and navigation](#3-screens-and-navigation)
4. [Architecture](#4-architecture)
5. [Technology stack](#5-technology-stack)
6. [Data layer](#6-data-layer)
7. [Corpus characteristics and known data quirks](#7-corpus-characteristics-and-known-data-quirks)
8. [Project structure](#8-project-structure)
9. [Getting started](#9-getting-started)
10. [Testing](#10-testing)
11. [Build outputs](#11-build-outputs)
12. [Known limitations and roadmap](#12-known-limitations-and-roadmap)
13. [Repository conventions](#13-repository-conventions)
14. [Documentation](#14-documentation)
15. [License](#15-license-and-corpus-attribution)
16. [About and disclosure pages](#16-about-and-disclosure-pages)

---

## 1. Overview

*Povitr Pustok* ("Holy Book") is a Konkani-language Catholic Bible reader.

The engineering goals, in priority order:

1. Fast chapter opening and navigation.
2. Fast full-text Bible search across all 73 books.
3. Fast Scripture-reference lookup (`James 1:5`).
4. Faithful preservation of the source HTML formatting.
5. Correct rendering of poetic and specially formatted passages.
6. Support for introductions, multiple chapter titles, headings and irregular source structures.
7. Offline-first operation for the Bible corpus.
8. Clean separation between imported Bible content and application logic.

The Bible text is fully offline. Only the *Daily Reading* feature uses the network, and it
degrades to a local cache (see [§6.3](#63-external-liturgical-data-daily-reading)).

---

## 2. Features

### 2.1 Home
Launcher screen with entry points to **Books**, **Search**, **Go to reference**, **Bookmarks**
and **Daily Reading**, plus a **Continue reading** action that restores the last-read location
from the application database.

### 2.2 Books
* All 73 books grouped into **Old Testament** / **New Testament** in the corpus's canonical order.
* Each row shows the Konkani display name (deterministic Capitalize-Case) on the left and the
  English name on the right, ellipsised when long.
* Select a book → chapter grid, or open its **Introduction**.

### 2.3 Reader
* One chapter at a time, composed from headings and verses in source order. Book introductions
  are a separate screen (Books → Introduction), not part of the Reader.
* Source HTML is parsed into a structured representation and rendered to `AnnotatedString` —
  paragraphs, alignment, italics, bold, `<font color>`, line breaks and entities are preserved.
  Rendered text is always the canonical `verses.text`; `text_plain` is never used for display.
* **Verse ranges** (`verse_start`/`verse_end`) are preserved.
* **Poetic mode for Psalms** — a psalm verse without its own alignment renders centred, keeping
  `<br>` structure; explicit alignments are honoured.
* **Verse targeting** — the reader can open a chapter scrolled/highlighted to a specific verse or
  a requested passage (used by Search, Reference lookup, Bookmarks and Daily Reading).
* **Tap-to-select + bookmark** — tapping a verse selects it; the top-bar star toggles the
  bookmark for exactly that verse, and the subtitle shows `Chapter N · verse M`.
* **Swipe left/right** to move to the next/previous chapter (96 dp threshold, horizontal-dominance
  test, boundaries no-op); Previous/Next buttons and a chapter selector remain available.
* Malformed source HTML degrades deterministically and is reported through parser diagnostics.

### 2.4 Search
* FTS5 `MATCH` full-text search across all per-book indexes when the device SQLite provides
  FTS5, with a testament scope, an optional single-book filter and a 50-result cap.
* A double-quoted run is one FTS5 phrase (`"green pastures"`); bare words are ANDed, and an
  unclosed quote runs to the end of the input. A bare `and`/`or`/`not` is dropped — quote it to
  search the word itself. On devices whose SQLite build omits FTS5
  (observed on some API 31 OEM builds), a scan fallback applies the same rule: a phrase's words
  must be contiguous and ordered, case- and accent-insensitively. Fallback results are
  source-position-ordered rather than BM25-ranked; search never silently returns zero because a
  module is missing.
* Recent searches (up to 10) live in app-private preferences, newest first and deduplicated
  ignoring case. Submitting the field or opening a result records; tapping a recent query
  replays it; **Clear all** forgets.
* Input is sanitised into a safe FTS5 query (no raw injection into the MATCH string).
* Results show the book name, `chapter:verse` (or range) and a plain-text context snippet
  (up to 3 lines, ellipsised) — the snippet is the `text_plain` window, never raw HTML.
* Snippets are built in Kotlin (`SnippetBuilder`) — deliberately **not** with the SQL
  `snippet()` function, which is not portable across SQLite builds (see
  [§7](#7-corpus-characteristics-and-known-data-quirks)).
* Debounced, cancellation-safe query pipeline.

### 2.5 Reference lookup
* Parses common reference syntax (`James 1:5`, `1 John 3:16`, ranges) with case-insensitive
  Konkani/English book-name matching.
* Resolves to a stable internal location (`bookId` + `chapterPosition` + verse) rather than to
  chapter numbers, so duplicate chapter numbers in the corpus (e.g. Job) remain addressable.
* Ambiguous chapter matches are surfaced for the user to choose; invalid/not-found references
  produce explicit messages.

### 2.6 Bookmarks
* Bookmarks identify a **stable anchor** — book id, source chapter position, source verse range,
  and optional offsets — never corpus row ids, which change when the assets are regenerated.
* Each bookmark has an app-owned UUID and keeps the chapter number only as a display copy;
  the unique index is the anchor itself.
* List screen ordered newest-first, with removal and tap-to-open in the Reader.
* Persisted in the mutable application database; **never** written to the Bible databases.

### 2.7 Daily Reading
* The bundled Goa & Daman calendar pack (`goa-calendar-2027`, covering 29 November 2026 through
  31 December 2027) is the primary ordo. On a pack day, Daily Reading shows the packed
  celebration, a colour chip paired with visible text (for example “Liturgical colour: White”;
  `ROSE` marks Gaudete and Laetare Sundays and `BLACK` marks Good Friday and All Souls' Day by
  owner request), reading references and a source/verified provenance line, and makes **no
  network request**. Pack rows are never written to the Room cache, and Update
  never bypasses the pack.
* Dates outside the pack, or a pack that fails with a typed `ContentPackException`, fall back to
  the [Catholic Readings API](https://cpbjr.github.io/catholic-readings-api/); the actual Bible
  text always comes from the local corpus. A failed pack is latched for the process so it is not
  re-parsed on every day navigation.
* Fallback **cache-first, date-keyed** policy owned by the repository:
  * cached for that date → return cache;
  * otherwise fetch → save on success → return;
  * fetch failed + cache exists → return stale cache;
  * fetch failed + no cache → network error;
  * malformed response never overwrites a valid cache.
* **Local civil date, not UTC:** “today” is `LocalDate.now()` in the device time zone (through the
  injectable `dateProvider` seam), so the liturgical day changes at local midnight. Cache freshness
  timestamps are formatted in the device time zone.
* No polling and no background scheduling; yesterday's cache never satisfies today.
* The pack's sources, CC0 1.0 compilation licence, attribution and coverage are disclosed on
  Settings → About → Calendar pack; API & data describes the fallback feed only.

### 2.8 Theming
Material 3 light and dark themes with a blue reading-focused accent, custom typography and a
low-noise shape set. The XML `Theme.PovitrPustok` covers only the pre-Compose window.

### 2.9 Settings
Reading controls: Scripture size, the optional Atkinson Hyperlegible Scripture typeface, line
spacing, red-letter toggle, and light/dark/system theme. Each control writes through immediately to
`SharedPreferences` and applies to the next composition; the preview uses the real Scripture text
style, so it shows the chosen typeface too. **BIBLE TRANSLATION** is a reading preference rather
than a chrome setting: it picks which edition the reader opens — Konkani (Romi), World English
Bible (Catholic) or Douay-Rheims 1899 — and writes through to
`ReadingPreferences.readingEditionId`. It is a vertical radio list because the edition names cannot
hold one legible line in a segmented row at 320 dp / 200% font scale; each row is one 48 dp target
that announces its full name and selected state. Source and licence stay on the About pages, never
in Settings. A separate **APP LANGUAGE** control switches the whole
app between English and Konkani (Romi) immediately; the AppCompat delegate owns and persists that
choice. **DATA** is the home of the S1-13 backup: **Export data** saves the versioned JSON
through the Storage Access Framework, and **Import data** merges a backup only after a confirmation
that spells out the newer-wins rule. Both rows disable while work is in flight, the summary reports
what changed (the reading position counts as one entry) plus any anchor conflicts or dropped tag
links, and a failed parse leaves the database untouched. The section is also the destination the
About downgrade warning points at. Settings shows the app version and the entry to **About**.

### 2.10 More
A short hub for the secondary entries that do not need their own top-level tab: **Search**,
**Bookmarks**, **Notes**, **Daily Reading**, **Go to reference**, and **Settings & about**. It opens the
same routes as Home and does not load or duplicate any Bible content.

### 2.11 Localization
The 1.3.1 Romi UI translation covers Settings, About, reader chrome, bookmarks and the shell
labels; Home, Books, Search, Daily Reading and reference content stay English. It was translated
**manually, by hand**, by the developer, Alex Pereira, without machine translation. The worksheet
and scope rules live in `docs/translations/`; the generator is
`tools/translations/generate_romi_strings.py`; the locale is `b+kok+Latn`, with English
fallback for any key without a Romi value. Settings > **APP LANGUAGE** switches between English and
Konkani (Romi) without leaving the app; Android's per-app language screen remains a second entry
point. The **BIBLE TRANSLATION** control, the two English-edition About leads and the 1.4
English-edition labels that are in the Romi scope are translated. The cross-reference,
parallel-passage, notes, highlights, search-filter and data/backup strings added since 1.4.0 are
recorded as `deferred` in the worksheet: English ships as the explicit fallback, and a future
manual Romi pass can take them up without machine translation.

---

## 3. Screens and navigation

Navigation uses a single `NavController`/back stack (Navigation Compose). The controller is
owned by the `PovitrPustokApp` shell (`ui/PovitrPustokApp.kt`); routes are declared in
`core/navigation/AppDestination.kt` and wired in `core/navigation/PovitrPustokNavHost.kt`.
Navigation arguments are compact identifiers (book id, chapter position, optional verse target,
optional edition id) — never HTML or content objects.

The shell shows the Material 3 adaptive navigation suite only on the top-level destinations:
**Home** (`home`), **Bible** (`books`) and **More** (`more`). Compact windows use the bottom
navigation bar; medium and expanded windows use the navigation rail. Detail screens (Reader,
Search, Bookmarks, Daily Reading, Reference, Settings, About, chapters and introduction) hide
the suite and keep their existing top bar and back handling.

| Route | Screen | Arguments |
|---|---|---|
| `home` | Home launcher | — |
| `books` | Books catalogue (Bible tab) | — |
| `more` | More hub (Search, Bookmarks, Daily Reading, Reference, Settings) | — |
| `books/{bookId}` | Chapter selection | `bookId` |
| `books/{bookId}/introduction` | Book introduction | `bookId` |
| `reader/{bookId}/{chapterPosition}?verseId=&verseStart=&verseEnd=&passages=&targetVerse=&editionId=` | Reader | `bookId`, `chapterPosition`, optional verse target / passage, optional edition |
| `search?editionId=` | Search | optional edition |
| `reference` | Scripture reference entry | — |
| `daily-reading` | Daily Reading | — |
| `bookmarks` | Bookmarks | — |
| `notes` | Notes (verse notes with tag filter and search, S1-12) | — |
| `settings` | Settings (reading preferences) | — |
| `about` | About landing page | — |
| `about/source-edition` | Source edition disclosure | — |
| `about/webc` | World English Bible (Catholic) disclosure | — |
| `about/dra` | Douay-Rheims 1899 disclosure | — |
| `about/api` | API and data disclosure (fallback readings feed) | — |
| `about/calendar` | Calendar pack disclosure (sources, coverage, CC0 1.0 compilation licence) | — |
| `about/xrefs` | Cross-references disclosure (OpenBible.info dataset + curated CC0 deuterocanon) | — |
| `about/licenses` | Software licences | — |
| `about/licenses/app` | App licence (full Apache-2.0 text) | — |
| `about/licenses/typeface` | Typeface licence (full SIL OFL 1.1 text) | — |
| `about/credits` | Credits | — |

The About disclosures are under `about/…`. `settings` is the reader-preferences screen, not an
About route. `editionId` is optional everywhere and defaults to `konkani-romi`.

Back-stack behaviour: top-level tab taps pop to Home with saved state, set `launchSingleTop`
and restore the target's state, so switching tabs never piles up duplicate destinations and
Back from a tab returns Home. Detail flows keep the standard push/pop of Navigation Compose:
Books → Chapters → Introduction and Reader targets pop via `popBackStack()`.

---

## 4. Architecture

```text
Compose UI  (feature/*, ui/*)
     │  immutable UI state (StateFlow)
ViewModel   (feature/*/*ViewModel.kt)
     │  domain calls
Repository  (domain/repository ← data/*RepositoryImpl)
     │
DataSource  ├── Bible corpus: read-only SQLite assets (never written)
            ├── App state:    Room database (bookmarks, reading state, liturgy cache)
            └── Network:      Catholic Readings API (Daily Reading only)
```

Enforced rules (see implementation-plan §46 and the coding-harness rules):

* **No UI database access.** Compose and ViewModels never touch SQLite or Room directly.
* **No hard-coded Bible content.** All text comes from the corpus databases.
* **No destructive content transformations.** The corpus is never corrected or rewritten.
* **The repository is not a renderer** and the HTML parser is not a repository.
* **The HTML pipeline is Compose-free:** `BibleHtmlParser` → `BibleHtmlNode` →
  `BibleHtmlRenderer` → Compose (`BibleHtmlText`). The parser is pure Kotlin and JVM-testable.
* **No startup corpus copy or preload.** Each book is prepared lazily on first use, once per process.

### Bible editions

`Edition` / `BibleEditions` declare the edition id, language tag, label, asset pattern, canon and
licence. Three editions ship: **Konkani (Romi)** (`konkani-romi`, the default), **World English
Bible (Catholic)** (`webc`, public domain) and **Douay-Rheims American Edition 1899** (`dra`,
public domain). `BibleEditions.byId` returns `null` for an unknown id and the provider raises
`BibleEditionNotFoundException`; nothing silently falls back to another edition. The provider keys
handles by `(editionId, bookId)`; the default edition keeps the pre-seam `filesDir/bible/` path so
existing users do not recopy the corpus, while the English editions use `bible/webc/` and
`bible/dra/` and their own `filesDir/bible/<editionId>/` subtree; only opened books are copied.
**Settings > BIBLE TRANSLATION** persists `ReadingPreferences.readingEditionId`; the Reader and
Search resolve a blank route argument from it, and Books/Book Chapters follow the selected edition.
Search is edition-aware end to end: the repository searches the edition's own per-book indexes,
the book filter lists the edition's books with its names, and the same FTS5-or-scan fallback
applies per edition. Bookmarks stay edition-agnostic and are best-effort across editions because
numbering differs. The Reader and Search routes keep an optional `editionId` query parameter for
explicit callers.

The English assets are generated by `tools/editions/` from public-domain JSON (WEBC via
helloao/ebible.org `eng_webc`; DRA 1899 via helloao/ebible.org `engDRA`); the source JSON is not
committed, and metadata-only manifests record the hashes and counts. The two editions add about
**13 MiB** to the APK (release ~27 MB) and up to **46 MiB** of internal storage when every book is
opened; the provider copies only books that are opened.

### 1.3.0 data foundations

1.3.0 adds the contracts later releases depend on: **Room schema v3** with stable verse anchors,
the **edition seam**, and the **bundled content-pack format** with a build-time licence gate.
There is no visible feature change; the licences and reading-preference pages already shipped. The
design record — schema/migration rules, anchor identity, edition keying, pack validation, and the
single-module decision — is [`docs/architecture.md`](docs/architecture.md).

### English TTS boundary (1.3.1)

`core/tts` is the UI-free seam for English text-to-speech. `EnglishTextToSpeech` owns one engine
through the `TextToSpeechEngine` port, exposes a `StateFlow<TtsStatus>`, checks and selects
`Locale.ENGLISH`, and distinguishes missing language data (`-1`) from an unsupported language
(`-2`). It offers `speak`, `stop`, `shutdown`, and an optional utterance-progress sink
(`onStart`/`onRangeStart`/`onDone`/`onError`) that engines without range support simply never call.
`AudioFocusController` owns transient focus for one playback owner. The production adapters are
`AndroidTextToSpeechEngineFactory` and `AndroidAudioFocusController`; Hilt provides the factory and
an unscoped focus handle, never a controller or a live engine.

The Reader owns playback. `ReaderSpeechController` lives in the Reader ViewModel, asks for
`AUDIOFOCUS_GAIN_TRANSIENT` for the length of a verse, pauses instead of talking over another app
(or TalkBack) when focus is taken, releases focus on pause, stop, finish, or error, and calls
`shutdown()` from `onCleared`. There is no background service and no playback outside the Reader.
Pause is implemented as stop plus a resume offset, because the platform engine has no pause.

Language rule: only an English edition reaches the voice. The shipped edition is Romi Konkani, so
"Read this verse" answers with the honest "No Konkani voice is installed" notice and sends nothing
to any engine — Romi text is never pronounced by the English voice, and there is no SSML language
switching. The bundled English editions (WEBC and Douay-Rheims 1899) make the speaking path
reachable; the Konkani edition still shows the honest "No Konkani voice is installed" notice. The
renderer's source→rendered offset map (S1-01/S1-02) now makes word-level highlighting possible;
until the spoken range is wired to the overlay, the reader highlights the whole verse and shows
the word the engine reports.

### Package responsibilities

| Package | Responsibility |
|---|---|
| `core/database` | Read-only per-book SQLite handle + edition-aware asset-backed provider |
| `core/html` | Corpus HTML parser, node model, diagnostics, renderer, Compose surface, bounded document cache |
| `core/navigation` | Route contract and navigation graph |
| `core/pack` | Bundled content-pack source, manifest parser, checksum-verifying loader |
| `core/result` | `BibleDataException` and `ContentPackException` hierarchies |
| `core/tts` | English-only `TextToSpeech` controller behind an injectable engine port; utterance progress and transient audio focus; no Compose, service, or network |
| `domain/model` | Pure domain models (books, chapters, verses, headings, liturgy, bookmarks, editions, packs) |
| `domain/reference` | Book-name matcher and Scripture reference parser (pure) |
| `domain/repository` | Repository interfaces (the domain boundary) |
| `data/app` | Room database, DAOs, entities, bookmark repository |
| `data/bible` | Bible/search/title repositories, reference resolver, snippet builder |
| `data/liturgy` | Catholic Readings API client, DTOs, mappers, cache-first repository |
| `data/preferences` | Persisted reading preferences (`SharedPreferences`) |
| `data/di` | Hilt bindings |
| `feature/*` | One package per screen: `Screen`, `UiState`, `ViewModel` |
| `ui` | Home screen/ViewModel, app shell, adaptive breakpoints, shared components and the Material 3 theme |

---

## 5. Technology stack

| Area | Choice | Version |
|---|---|---|
| Language | Kotlin (AGP 9 built-in) | 2.2.10 |
| Build | Android Gradle Plugin | 9.3.1 |
| Build | Gradle wrapper | 9.5.0 |
| Build | Gradle daemon JVM toolchain | 25 |
| Build | Java source/target compatibility | 11 |
| Build | KSP | 2.2.10-2.0.2 |
| UI | Jetpack Compose BOM | 2025.11.01 |
| UI | Compose compiler plugin | 2.2.10 |
| UI | Material 3, Activity Compose | BOM / 1.10.1 |
| UI | Lifecycle (runtime + viewmodel compose) | 2.9.4 |
| Navigation | Navigation Compose | 2.9.3 |
| DI | Hilt (+ hilt-navigation-compose) | 2.60.1 / 1.3.0 |
| Persistence | Room (runtime, ktx, compiler) | 2.7.2 |
| Async | Kotlin Coroutines | 1.9.0 |
| Network | Retrofit + Gson converter | 3.0.0 |
| Testing | JUnit4 | 4.13.2 |
| Testing | Robolectric | 4.16.1 |
| Testing | AndroidX Test Core, Coroutines Test | 1.7.0, 1.9.0 |
| Instrumented | AndroidX JUnit ext, Espresso | 1.1.5, 3.5.1 |

Versions are centralised in [`gradle/libs.versions.toml`](gradle/libs.versions.toml).

Two build notes worth knowing:

* `minSdk = 30` is deliberate: it is the baseline for the app's storage/lifecycle APIs. Search
  uses the framework SQLite FTS5 module when present; because some OEM builds omit it, a
  normalized scan fallback keeps search functional (SEARCH-04).
* `android.disallowKotlinSourceSets=false` in `gradle.properties` keeps KSP working with AGP 9
  built-in Kotlin (KSP still registers generated sources through the legacy `kotlin.sourceSets` DSL).

---

## 6. Data layer

### 6.1 Immutable Bible corpus

**Location:** `app/src/main/assets/bible/<BookId>.sqlite` — 73 files, one per book (~25 MB total).

**Preparation lifecycle** (`AssetBibleDatabaseProvider`):

1. The book id is resolved against the edition-scoped static `BibleCatalog` (73 entries for
   Konkani) — rendering the catalog never opens a database. An unknown edition or a book outside
   the edition's canon is rejected before any copy.
2. On first use the APK asset is copied lazily to `filesDir/bible/<BookId>.sqlite` through a
   `.sqlite.tmp` file and an atomic rename, so a partial copy is never exposed. The shipped
   Konkani edition keeps this pre-seam path; future editions get their own
   `filesDir/bible/<editionId>/` subtree.
3. A `.version` marker holding the app's `versionCode` is written alongside; a missing, stale or
   partial copy is re-copied.
4. The database is opened with `OPEN_READONLY` and cached for the process lifetime, keyed by
   `(editionId, bookId)`.
5. `BibleEditionNotFoundException` / `BibleBookNotFoundException` /
   `BibleDatabaseNotFoundException` / `CorruptBibleDatabaseException` are raised on the
   corresponding failures.

**Schema** (identical in every book database, generated by the external import pipeline):

| Table | Purpose |
|---|---|
| `meta` | `key`/`value` metadata: source filename, schema version, language, testament, English name, display name |
| `books` | One row per database: `name`, `english_name`, `testament`, `position`, `filename` |
| `chapters` | `id`, `book_id`, `number`, `position` — `position` controls source ordering; `number` may repeat |
| `headings` | `id`, `chapter_id`, `position`, `before_verse`, `html` — multiple headings per chapter, ordered |
| `verses` | `id`, `chapter_id`, `chapter_number`, `verse_start`, `verse_end`, `text`, `text_plain` |
| `introduction_blocks` | `id`, `book_id`, `position`, `type`, `html` — separate, ordered blocks |
| `verses_fts` | FTS5 external-content index over `verses.text_plain` |

**Full-text search** uses FTS5 `MATCH` joined back to `verses`/`chapters` when the device build
provides FTS5. If the module is absent, a per-book scan normalizes case/diacritics/apostrophes and
requires every query token; results stay deterministic but are position-ordered rather than ranked.
Both paths fold diacritics (`ã`/`a`, `ñ`/`n`, `ç`/`c`, `ô`/`o`, `ê`/`e`) and treat curly and ASCII
apostrophes alike. A closed, documented variant list also equates the Romi spellings
`Konknni`/`Konkani` and `Pustok`/`Pustak`, including inflected forms such as `Pustokachem`; the
FTS5 index and tokenizer are untouched because the parser expands the query to an OR group.
Search results are
snippeted in Kotlin because the SQL `snippet()` auxiliary function is not portable across SQLite
builds when the FTS table's columns do not match the content table (see §7).

**Source fidelity rules:** `verses.text` is canonical; HTML is never stripped during import;
`text_plain` is never used for display; multiple headings and introduction blocks stay separate;
poetic line breaks must remain representable.

### 6.2 Mutable application database (Room)

`AppDatabase` (`povitr_pustok_app.db`, **version 4**, `exportSchema = true`) holds only
application state and is entirely separate from the Bible assets. Schemas `1.json`–`4.json` are
checked in under `app/schemas/`.

| Table | Contents |
|---|---|
| `bookmarks` | App-owned UUID `id`; stable anchor (`bookId`, `chapterPosition`, `verseStart`, `verseEnd`, `startOffset`, `endOffset`); display `chapterNumber`; `createdAt`/`updatedAt`/`deletedAt`; unique index on the anchor |
| `reading_state` | Single row: last-read `bookId` + `chapterPosition`, with `updatedAt` |
| `liturgical_day_cache` | Cached liturgical day, **UNIQUE** on `date` |
| `liturgical_reading` | Normalised reading rows (type, reference, label, position), FK → day with cascade |
| `notes` | Stable anchor with a **unique** index (one note per anchor); `body`; tombstone timestamps (v4, S1-11) |
| `highlights` | Stable anchor with a **unique** index (one per anchor); `color` is a UI-owned palette index; tombstones (v4, S1-11) |
| `tags` | User-managed labels, `name` **UNIQUE** (duplicates rejected case-insensitively); tombstones (v4, S1-11) |
| `note_tags` | Note ↔ tag join, composite PK, FKs `CASCADE`; survives note tombstones (v4, S1-11) |

`UserDataExporter` (S1-13) writes the versioned `povitr-pustok-user-data` JSON document —
reading state, bookmarks, notes, highlights, tags and the join, tombstones included — and imports
it as a newer-wins merge by `updatedAt` in a single transaction; an anchor already owned locally
under a different UUID keeps the local row and is reported as an anchor collision. Rows carry
anchors or app-owned UUIDs, never corpus row ids, so exports survive a renumbered corpus and a
wiped database. Parsing is strict and fail-closed: unknown or missing fields are rejected, as are
type-wrong values and newer format versions. The Settings **DATA** section opens the user-chosen
file through SAF and hands the stream to `SettingsViewModel`; import is confirmed before the file
is read, the summary reports inserted, updated, already-up-to-date and conflicting counts, and a
failed parse leaves the database untouched.

**Downgrade policy (F1-08, decided 2026-12-06):** installing an older build over a newer
database drops all tables and starts clean — no code can run before the OS applies a
downgrade, so the data cannot be preserved at that moment. Because the loss is real, the
Settings → About landing carries a user-visible warning ("export first"), the release that
ships notes (1.4) also ships the export UI (S1-13, export-first), so the warning is actionable,
and `AppDatabaseDowngradeTest.opening_a_newer_database_drops_app_state_and_recreates_v3`
pins the production wiring: no crash, all app state dropped, the recreated schema usable.

`MIGRATION_1_2` adds the two liturgical cache tables without touching bookmarks or reading state.
`MIGRATION_2_3` rebuilds `bookmarks` with the UUID and anchor columns, creates the unique anchor
index before copying, and inserts oldest-first with `INSERT OR IGNORE`, so duplicate anchors
collapse instead of aborting the upgrade. `MIGRATION_3_4` (S1-11) creates the notes, highlights,
tags and join tables empty. There is **no destructive fallback on upgrade**; the
only destructive path is the explicit downgrade fallback, because only app state lives here. See
[`docs/architecture.md`](docs/architecture.md).

### 6.3 External liturgical data (Daily Reading)

* Endpoint base: `https://cpbjr.github.io/catholic-readings-api/`
* `readings/{year}/{monthDay}.json` and `liturgical-calendar/{year}/{monthDay}.json`
* DTOs are mapped to domain models; **DTOs are never persisted** — only the normalised cache rows are.
* The API supplies *references*; the local corpus supplies the Bible text.

### 6.4 Bundled content packs

Content packs are data, not code. A pack lives under
`app/src/main/assets/packs/<pack-id>/` with a `manifest.json` declaring `id`, `type`
(`json`, `text`, `audio`, or `calendar`), `version`, `locale`, `licence`, `attribution`, optional
`territory`/`expiry`, a `checksum` map, and `files`.

`ContentPackManifestParser` rejects unknown fields, id/directory mismatches, path escapes,
non-allow-listed extensions, missing calendar territory/expiry, and expired packs.
`ContentPackLoader` verifies every declared SHA-256 and fails closed with a typed
`ContentPackException`. `LicenceManifestTest` loads every real pack with the production
parser/loader and fails on a missing licence/attribution, missing calendar territory/expiry, an
expired term, or a checksum mismatch; `RightsRegisterTest` requires a shipped rights row whose
`covers` includes every bundled pack id.

Packs ship inside the APK and are replaced only by an app update — no remote store, download
manager, or runtime replacement. The first bundled pack is `goa-calendar-2027` for the 1.5
calendar-lite work; see [`docs/content-packs.md`](docs/content-packs.md) and
[`tools/calendar/README.md`](tools/calendar/README.md). `ContentPackCalendarStore` (C1-08)
reads the bundled calendar pack lazily and answers `day(date)` / `range(from, to)` with
`LiturgicalDayInfo` rows (season, colour, rank, celebration, typed reading references,
`readingsUnavailable`, `source`, `verified`); `CalendarPackParser` strictly validates the
payload and maps the Easter Vigil `READING_1`…`READING_8` / `PSALM_1`…`PSALM_8` reading
types explicitly. `LiturgicalRepositoryImpl` (C1-11) queries the pack first on
`Dispatchers.IO` and falls back to the API + Room only on a pack miss or typed
`ContentPackException`; a failed pack is latched for the process, pack rows never touch Room or
the network, and Update never bypasses a pack day. Daily Reading surfaces the pack's
`source`/`verified` flag, and Settings → About → Calendar pack discloses the source link,
coverage, CC0 1.0 compilation licence, attribution and no-ecclesiastical-review note. Pack
Version `2027.3` carries the `2027.2` corpus-compatible reference mapping (all 1,287 references
resolve through the real-corpus sweep, `CalendarPackCorpusResolutionTest`), overrides Good
Friday and All Souls' Day to `BLACK` per the owner's pre-Vatican II request, and marks Gaudete
and Laetare Sundays `ROSE`.

---

## 7. Corpus characteristics and known data quirks

These are **corpus facts**, verified against the real databases and intentionally *not* corrected
in the app:

| Observation | Handling |
|---|---|
| **John 1 starts at verse 1** after the prefix repair; **Psalm 92** is the only psalm with no verse-1 record. | Verified by `JohnChapterOneDataTest` and `PsalmRealDataTest`; the app applies no offset. |
| **23 chapters start after verse 1** in the source numbering (e.g. Daniel 6, Esther 5, Jeremias 3/4/5/17/50, Job 26/24, Psalm 92, Acts 2/4/7/8/15, Galatians 1, Revelation 13, 2 Corinthians 12, Luke 1/4, Matthew 27, Romans 1, Titus 1). | Rendered verbatim; `tools/corpus/audit_corpus.py` reports the full set. |
| **Two chapters have all headings anchored to verse 1** (John 5 and John 15). | Headings render at the source anchor; no guessed positions. Reported by `tools/corpus/audit_corpus.py`. |
| **`korintkarant1/2` have short display names** in the corpus. | Not silently corrected; display names are Capitalize-Cased only. |
| **`books.position` follows importer filename order**, not the Catholic canonical order. | Canonical ordering comes from the explicit `BibleCanonicalOrder`, not from `books.position`. |
| **Duplicate chapter numbers** (e.g. Job) and repeated/chapter-1 anomalies. | Chapters are addressed by `position`, never by `number`. |
| **SQL `snippet()` over `verses_fts`** is non-portable: the external-content FTS table is declared over a single `text_plain` column while the content table `verses` has 8 columns. | `snippet()` was removed; snippets are built in Kotlin. FTS5 `MATCH` is retained. |
| **Corpus HTML vocabulary** is small and irregular (spaced tags such as `<p align=center >`, malformed `font` colours such as `ff#0000`). | Covered by an explicit node model with a deterministic `Unknown` fallback that preserves content and emits diagnostics rather than discarding markup. |

---

## 8. Project structure

```text
PovitrPustok/
├── app/
│   ├── build.gradle.kts
│   ├── schemas/                         # exported Room schemas (v1–v3)
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── assets/{bible,licenses,packs}/  # corpus (git-ignored), licence texts, pack manifests
│       │   ├── java/com/biblia/povitrpustok/
│       │   │   ├── BibleApplication.kt  # @HiltAndroidApp
│       │   │   ├── MainActivity.kt
│       │   │   ├── core/{database,html,navigation,pack,result}
│       │   │   ├── data/{app,bible,di,liturgy,preferences}
│       │   │   ├── domain/{model,reference,repository}
│       │   │   ├── feature/{about,bookmarks,books,common,dailyreading,more,reader,reference,search,settings}
│       │   │   └── ui/{adaptive,theme,components, AppVersion, HomeScreen, HomeViewModel, PovitrPustokApp}
│       │   └── res/                     # strings, themes, adaptive launcher icons
│       ├── test/                        # 875 JVM unit tests + HTML fixtures
│       └── androidTest/                 # 144 instrumented tests
├── docs/                                 # architecture, rights, content-pack, performance and release documentation
├── tools/{corpus,release}/               # corpus importer/audit, release packaging
├── gradle/libs.versions.toml            # version catalog
├── build.gradle.kts, settings.gradle.kts, gradle.properties
├── gradlew, gradlew.bat, gradle/wrapper/
├── LICENSE, NOTICE
└── README.md
```

---

## 9. Getting started

### Prerequisites

* **Android Studio** (recent stable) or a command-line Android SDK.
* **JDK 25** for the Gradle daemon (declared in `gradle/gradle-daemon-jvm.properties`; provisioned
  automatically by the Foojay toolchain resolver).
* **Android SDK Platform 36** (compileSdk/targetSdk) and platform tools.
* Network access on first build (Gradle downloads dependencies and the wrapper).

### Obtaining the corpus

The Konkani Bible text is **copyrighted** and is **not** distributed with this repository. Every
checkout must supply it locally, or CI must fetch it from a private artifact store. The tooling and
a checksum manifest live in [`tools/corpus/`](tools/corpus/README.md); the manifest contains only
hashes and counts, never scripture.

If you have lawful access to the source XML:

```bash
python3 tools/corpus/import_corpus.py --source /path/to/private/xml \
  --out app/src/main/assets/bible
python3 tools/corpus/generate_manifest.py
python3 tools/corpus/generate_manifest.py --check
```

For an authorised local build, place the 73 `.sqlite` files in
`app/src/main/assets/bible/` and run the manifest check. Never commit, redistribute, or publish the
source XML or the SQLite files. A built APK may be distributed only with the rights holder's
permission.

Without the corpus, unit tests can be run with `-PskipCorpusTests`; the 154 corpus-dependent tests
are then reported as skipped. CI uses the same switch when the private-artifact secrets are
absent. See `tools/corpus/README.md` for the `CORPUS_ARCHIVE_*` secrets.

The file names must match `databaseAsset` in
[`BibleCatalog.kt`](app/src/main/java/com/biblia/povitrpustok/domain/model/BibleCatalog.kt)
exactly. The catalog is the single source of truth for book id ⇄ asset mapping.

Note that a built APK embeds the corpus in readable form; the private artifact store protects the
source, not the installed app. Ensure you have distribution permission before publishing an APK.

<details>
<summary>Required asset names (73)</summary>

**Tagged Old Testament (48):**
`Amos`, `Barukachem_Pustak`, `Daniel`, `Dusri_Somurt`, `Esther`, `Ezekiel`, `Ezrachem_Pustok`,
`Fuddareanchem_Pustok`, `Gitantlem_Git`, `Habakuk`, `Haggai`, `Hosea`, `Itihasachem_Dusrem_Pustok`,
`Itihasachem_Poilem_Pustok`, `Izaias`, `Jeremias`, `Jobachem_Pustok`, `Joel`, `Jonas`,
`Joshuachem_Pustok`, `Judit`, `Levi_Xastr`, `Lokgonnti`, `Makabeusachem_Dusrem_Pustok`,
`Makabeusachem_Poilem_Pustok`, `Malaki`, `Mhonnneo`, `Mika`, `Nahum`, `Nehemiasachem_Pustok`,
`Obadia`, `Razanchem_Dusrem_Pustok`, `Razanchem_Poilem_Pustok`, `Ruthachem_Pustok`,
`Samuelachem_Dusrem_Pustok`, `Samuelachem_Poilem_Pustok`, `Sirakachem_Pustok`,
`Stotranchem_Pustok`, `Suttka`, `Tobit`, `Upodexok`, `Utpoti`, `Vilap`, `Zannvaiechem_Pustok`,
`Zefania`, `Zekaria`, `tesalonikarank1`, `tesalonikarank2`

**Tagged New Testament (25):**
`dhormdutancho_itihas`, `efezkarank`, `filemonak`, `filipkarank`, `galasiekarank`, `hebrevank`,
`jakob`, `juanv`, `juanv1`, `juanv2`, `juanv3`, `juanvak_prokasovnni`, `judas`, `koloskarank`,
`korintkarant1`, `korintkarant2`, `lukas`, `mark`, `matev`, `pedru1`, `pedru2`, `romkarank`,
`tilak`, `timotak1`, `timotak2`

</details>

### Installing and updating (Obtainium)

Povitr Pustok is distributed through **GitHub Releases + Obtainium**; there is no Play Store or
F-Droid build.

1. Install Obtainium.
2. Add `https://github.com/AlexJoaquimPereira/PovitrPustok`.
3. The repository is public, so Obtainium can refresh it without a token. If the repository is
   made private again, configure a GitHub token with read access (fine-grained token:
   **Contents: Read**) before refreshing.
4. Obtainium checks releases and offers updates. You can also download the APK from a release and
   verify it against the attached `SHA256SUMS`.

Requires Android 11 (API 30) or newer.

### Building

```bash
# Debug build
./gradlew :app:assembleDebug

# Release build (unsigned unless keystore.properties is present)
./gradlew :app:assembleRelease

# Unit tests
./gradlew :app:testDebugUnitTest

# Unit tests without the private corpus
./gradlew :app:testDebugUnitTest -PskipCorpusTests

# Compile instrumented tests (running them needs a device/emulator)
./gradlew :app:assembleDebugAndroidTest

# Lint
./gradlew :app:lintDebug

# Install on a connected device
./gradlew :app:installDebug
```

### Release signing

Release signing is configured from `keystore.properties` at the repository root. **This file and
all keystores are git-ignored and must never be committed.** Release APKs are signed with APK
Signature Scheme v3 (`minSdk` is 30, so every supported device verifies it).

```properties
storeFile=/absolute/or/relative/path/to/keystore.jks
storePassword=…
keyAlias=…
keyPassword=…
```

If the file is absent, the release signing config is simply left unset and the project still builds
(producing an unsigned release artifact). Follow [`docs/release-checklist.md`](docs/release-checklist.md)
before publishing; [`tools/release/package_release.sh`](tools/release/package_release.sh) builds the
signed APK/AAB, verifies the corpus payload, and writes `SHA256SUMS`. CI never publishes release
artifacts. The repository is public, so Obtainium can read releases without a token. If it is
made private again, Obtainium needs a GitHub token with read access.

---

## 10. Testing

| Suite | Count | Runner | Notes |
|---|---|---|---|
| JVM unit tests | **875** | JUnit4 + Robolectric | Run with `:app:testDebugUnitTest`; 2 skip when the host SQLite lacks FTS5 |
| Instrumented tests | **144** | AndroidJUnitRunner | Compile with `:app:assembleDebugAndroidTest`; require an API 30+ device. On the API 35 emulator: 140 executed / 0 failed / 4 skips (FTS5-only); the network-dependent Daily Reading test can also skip when offline and no pack covers the device date |

50 unit-test classes use `RobolectricTestRunner` because they exercise real Android resources,
assets or Room. Room migrations are validated by `MigrationTestHelper` against the checked-in
`app/schemas/` JSON; the debug variant carries those schemas as test assets, the release APK does
not. The migration suite runs under `testDebugUnitTest`; `testReleaseUnitTest` is not a supported
schema-test target.

**Robolectric configuration**

* `app/src/test/resources/robolectric.properties` pins `sdk=35` (the provisioned
  `android-all-instrumented` jar; targetSdk 36 has no matching local jar).
* `app/build.gradle.kts` maps the `ROBOLECTRIC_USER_HOME` environment variable onto the test
  `user.home`, for hosts where `$HOME` is read-only. Robolectric resolves `android-all` jars from
  `$HOME/.m2` and writes a download lock there, so point it at a writable directory:

```bash
export ROBOLECTRIC_USER_HOME=/path/to/robolectric-home   # containing .m2/repository android-all jars
./gradlew :app:testDebugUnitTest
```

**Real-content tests.** Most data-layer and reader tests run against the **real corpus assets**,
not synthetic fixtures, and assert semantic preservation rather than exact serialisation.

**Connected tests need the corpus.** The instrumented suite also uses the real corpus; without
`app/src/main/assets/bible`, a `connectedDebugAndroidTest` run fails rather than skipping. CI
only runs the instrumented job when the private corpus secret is present.

**Documented skips.** Corpus-dependent tests use `CorpusAvailabilityRule` and skip when
`-PskipCorpusTests` is set. `BibleDatabaseProviderTest` and `CorpusGateTest` additionally call
`Assume.assumeTrue(...)` to skip the FTS5-`MATCH` parity check under Robolectric (desktop SQLite
does not provide the same FTS5 build); `BibleSearchRepositoryTest` uses the same corpus guard for
its real-hit fallback test. On devices without FTS5 the three `BibleFtsInstrumentedTest` cases skip
as well; the search path is still covered by the scan fallback tests.

**Instrumented coverage.** `BibleFtsInstrumentedTest` verifies FTS5 on devices whose SQLite
provides it, including a full-path `MATCH` test. On builds without FTS5 these three tests skip;
the repository/search instrumented tests still run through the scan fallback.
`FirstUsePerformanceTest` logs the first-use baseline (Books, search, chapter); run it isolated
after clearing app data. See [`docs/performance.md`](docs/performance.md).

**Device gate (required).** The on-device FTS5 suite is not part of the JVM suite and cannot be
replaced by Robolectric:

```bash
./gradlew :app:assembleDebugAndroidTest
./gradlew :app:connectedDebugAndroidTest   # API 30+; FTS5-only cases skip if the build lacks the module
```

CI must either provision such a device/emulator or require a documented pre-release device run.
Robolectric's `Assume` skip for FTS5 must never be counted as a passed `MATCH` test.

HTML regression fixtures under `app/src/test/resources/html/` are extracted verbatim from the real
corpus (James, Job, Esther, Leviticus, Psalms, Jeremias, 1 Kings, Genesis).

---

## 11. Build outputs

Artifacts are produced by Gradle under `app/build/outputs/` (never committed):

| Task | Output |
|---|---|
| `:app:assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk` |
| `:app:assembleRelease` | `app/build/outputs/apk/release/app-release.apk` (signed only when `keystore.properties` exists; otherwise `app-release-unsigned.apk`) |
| `:app:bundleRelease` | `app/build/outputs/bundle/release/app-release.aab` |
| `tools/release/package_release.sh` | `app/build/outputs/release/<name>/` with the versioned APK/AAB, `SHA256SUMS`, and `BUILD-INFO.txt` |

Release builds are R8-optimized (`optimization.enable = true`): the signed APK is ≈**12.2 MB**
(down from ≈38.0 MB unminified). `app/build/outputs/mapping/release/mapping.txt` is kept locally
for deobfuscation; it is not committed.

The old `dist/` folder was removed in REPO-01: it held stale, divergent APKs that did not match the
current corpus. Build the artifact you need from source instead.

---

## 12. Known limitations and roadmap

**Release status.** 1.5.0 is the current release line: it bundles the Goa & Daman 2027
liturgical calendar pack (Advent 2026 through December 2027), makes Daily Reading pack-first
with the Catholic Readings API and Room cache as fallback, and adds the liturgical colour chip,
source/verified provenance and the Calendar pack disclosure page. 1.4.1 completed the 1.4 study
scope (World English Bible and Douay-Rheims, cross-references, notes/highlights/export and
phrase/filter/history search); 1.3.0 supplied the data foundations and 1.3.1 the adaptive shell,
English TTS, optional typeface and partial Romi UI. The next planned release is **1.6 BYOK study
lab** (cloud provider integration, citations, refusal and offline cache).

**Known limitations**

* The on-device FTS5 `MATCH` path is verified only on hardware whose SQLite includes FTS5.
  The API 35 emulator and many OEM builds do not, so their three FTS5-only tests skip; search there
  uses the scan fallback (SEARCH-04). This does not affect the shipped fallback behavior.
* Release-variant instrumentation is not runnable because R8 shrinks test-runner dependencies; the
  R8 release is covered by app-level smoke tests instead. Debug instrumentation remains the UI gate.
* The corpus is copyrighted and not committed. CI runs without it unless the private
  `CORPUS_ARCHIVE_*` secrets are configured; a locally built APK requires the private corpus.
* Lint reports 0 errors; warnings are dependency/target-SDK notices and Modifier-parameter style
  warnings.
* 23 chapters start after verse 1 in the source numbering, and John 5/15 headings are all anchored
  to verse 1. These are source quirks, deliberately not "fixed" — see
  [§7](#7-corpus-characteristics-and-known-data-quirks).

**Not implemented yet**

* BYOK explanations (planned 1.6): no on-device model, developer key or backend; future
  explanations will use a user-selected direct HTTPS provider, explicit consent, citations and
  an offline cache.
* The 2028 calendar pack and generator generalisation are deferred to the 2028 Ordo trigger;
  the bundled `goa-calendar-2027` pack expires on 31 December 2027 (local civil date), after
  which Daily Reading falls back to the Catholic Readings API and local Goan corrections.

**Not implemented by design:** polling / background synchronisation for liturgical data
(no WorkManager scheduling), a general-purpose HTML engine, and any mutation or re-import of the
Bible corpus from inside the app.

---

## 13. Repository conventions

* **Layering is enforced** — UI → ViewModel → Repository → datasource. No UI database access, no
  Bible content in code.
* **The corpus is read-only** — never modified by the app or by migrations.
* **`.gitignore` excludes** build outputs, `.gradle`, `local.properties`, `keystore.properties`,
  `*.jks`, `*.keystore`, `google-services.json`, `.idea`, `.artifacts`, and the corpus
  (`*.sqlite`, `*.sql`).
* **Commit history** is granular: one logical change per commit, with a scoped subject
  (`feat(reader): …`, `test(data): …`, `chore(build): …`).

---

## 14. Documentation

* The authoritative engineering reference is
  **`Konkani_Bible_Android_Implementation_Plan.md`** (repository root). It defines the corpus
  schema, architecture rules, per-feature requirements, performance targets and the phase order.
  *Note: this working document is currently **not** tracked by git, so it will be absent from a
  fresh clone.*
* Section references of the form "implementation plan §N" in source KDoc point into that document.
* [`docs/architecture.md`](docs/architecture.md) records the 1.3.0 data foundations: Room
  schema v3 and migrations, stable verse anchors, the edition seam, the content-pack contract,
  and the single-module decision.
* [`docs/content-packs.md`](docs/content-packs.md) defines the bundled content-pack format, the
  licence/expiry gate, and the ship-in-APK lifecycle; the first bundled pack is
  `goa-calendar-2027` for the 1.5 calendar-lite work.
* [`docs/rights.md`](docs/rights.md) is the rights register for every shipped or planned text,
  data set, and content pack; `RightsRegisterTest` enforces coverage and expiry.
* [`docs/performance.md`](docs/performance.md) records the F1-21 first-use baseline, budgets, and
  the parser-cache result.
* [`docs/release-checklist.md`](docs/release-checklist.md) and
  [`docs/release-notes-template.md`](docs/release-notes-template.md) define the GitHub
  Releases/Obtainium release procedure; [`docs/releases/`](docs/releases) holds dry-run records.
* Earlier releases are tagged in git (`v1.0.0` through `v1.3.1`); release notes are published in
  the corresponding GitHub releases.

---

## 15. License and corpus attribution

The application code is licensed under the **Apache License, Version 2.0**. See [`LICENSE`](LICENSE)
and [`NOTICE`](NOTICE); the license text is also bundled in the APK under `assets/licenses/` and is
shown in full on the in-app **Settings > About > Software licences > App licence** page.

**Bible corpus:** the Konkani Bible text, the source XML, and the derived SQLite databases are
© **Archdiocese of Goa and Daman**. All rights reserved by the rights holder. They are used with
the permission of the rights holder and are **not** covered by the Apache License. They are not
distributed with this repository; see [Obtaining the corpus](#obtaining-the-corpus). Any use or distribution of the
text — including inside a built APK — requires the Archdiocese's permission. The in-app
**Source edition** page carries this diocesan acknowledgement and copyright notice.

**Bundled typeface:** Atkinson Hyperlegible 1.006 (regular and bold) is included under the **SIL
Open Font License, Version 1.1**, © 2020 Braille Institute of America, Inc. The files are
unmodified upstream releases, so the licence's Reserved Font Name clause is not triggered. The
complete licence ships in `assets/licenses/OFL-1.1.txt` and is shown on the in-app **Typeface
licence** page under Settings > About > Software licences. The typeface is optional, applies to
Scripture text only, and is not a dyslexia treatment. `docs/typeface-1.3.1.md` records the glyph
coverage, the one corpus character that falls back, and the verification run.

---

## 16. About and disclosure pages

Settings > About opens a landing page; every disclosure type has its own page under
`feature/about`, so the landing page never becomes a wall of mixed legal text.

**Required pages**

| Page | Content |
|---|---|
| Source edition | Diocesan acknowledgement and copyright for the Konkani corpus |
| World English Bible | The WEBC edition: source and build source, public-domain licence, the unmodified-redistribution and trademark statements, and the eBible.org non-affiliation note |
| Douay-Rheims 1899 | The American Edition 1899: source and build source, public-domain licence, and the Vulgate-based numbering note (Vulgate Psalm 22 = Hebrew Psalm 23) |
| API & data | Fallback source for dates outside the bundled calendar pack (or a pack load failure): links to the source website, repository and licence, and the statement that pack days send nothing |
| Calendar pack | The bundled Goa & Daman 2027 calendar pack: coverage, source link, CC0 1.0 compilation-only licence, manifest attribution and the no-ecclesiastical-review note |
| Cross-references | The bundled OpenBible.info dataset: source and data links, CC BY 4.0 licence and attribution, the KJV-versification caveat, and the project-curated CC0 deuterocanon annotation attribution |
| Software licences | Third-party licence links, plus the entry to the App licence page with the complete Apache-2.0 text |
| Typeface licence | The bundled Atkinson Hyperlegible face and the complete SIL OFL 1.1 text, reached from the TYPEFACES section of Software licences |
| Credits | Project page: maintainer GitHub link, the manual Romi translation attribution, and the API non-affiliation note. Specific source/API/licence acknowledgements live on their own pages. |

**Rules**

* Any new API, data source, licence or acknowledgement must get a **dedicated page** with a source
  link, its licence/attribution, and tests. Do not fold new disclosures into an existing page.
* Credits is a project page, not a second disclosure index. Do not repeat source-edition, API or
  licence text there; the About landing is the directory.
* The app's own licence page must **always show the complete licence text**, never a link or a
  summary.
* A bundled typeface is shipped content, not a runtime library: list it under TYPEFACES on the
  Software licences page and give it a page with the complete licence text.
* UI/UX research and Figma files were removed in 1.2.3 and must not be reintroduced.
