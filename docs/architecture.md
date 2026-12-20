# Architecture and 1.3.0 data foundations

Status: 1.3.0 design record (F1-22), 2026-10-29; 1.3.1 shell/localization
sections added 2026-11-01. [`README.md`](../README.md) is the product and
architecture reference; this page records the cross-cutting contracts that
landed in 1.3.0 and 1.3.1 so later releases can build on them without
re-deriving the rules.

## Layering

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

The corpus is immutable content: the app never re-imports, rewrites, or
migrates the Bible databases. Only application state lives in Room. Compose and
ViewModels never touch SQLite or Room directly.

## Navigation shell (1.3.1)

`PovitrPustokApp` (`ui/PovitrPustokApp.kt`) owns the single `NavHostController`
and renders `PovitrPustokNavHost`, so the graph and route contract are unchanged.
`MainActivity` supplies only the theme and the shell.

The Material 3 adaptive navigation suite is visible only on
`AppDestination.TOP_LEVEL` (`home`, `books`, `more`): compact windows get the
bottom navigation bar, medium/expanded windows get the navigation rail. Detail
routes render without the suite and keep their own top bars. Tab taps use
`popUpTo(Home) { saveState = true }`, `launchSingleTop = true` and
`restoreState = true`, so tabs do not duplicate on the back stack and Back from
a tab returns Home.

`ui/adaptive/AppBreakpoints.kt` is the single source for the 600 dp
compact/medium boundary and the existing 360 dp / 480 dp height / 1.5x / 2x
screen thresholds.
The suite consumes only the navigation bar/rail inset it owns; each screen
keeps its own `safeDrawing` handling, so insets are not applied twice.

## Localization (1.3.1)

English is the complete resource set and the fallback; Romi Konkani is
`b+kok+Latn` (never bare `kok`, which is Devanagari). `res/xml/locales_config.xml`
lists `en` then `kok-Latn`, and the manifest wires the AppCompat
`autoStoreLocales` holder so per-app language works on API 30–32 as well as
33+. Settings > **APP LANGUAGE** writes through `core/locale/AppLocale.kt` to
`AppCompatDelegate.setApplicationLocales`; the delegate owns and persists the
choice, so the in-app control and Android's per-app language screen stay in
step. The generated locale is complete — every default string is emitted, with
the English text as the explicit fallback — and the worksheet in
`docs/translations/` is the source of truth. Its `scope` column distinguishes
`translate`, `deferred` (English ships now; a future manual Romi pass) and
`keep English` (deliberate legal, attribution and proper-name text), so the
future worklist is recorded without claiming the deferred strings are
translated.

## Addressable rendering (1.4)

`BibleHtmlParser` records one raw-HTML offset range per character of every
`BibleHtmlNode.Text`; whitespace collapsing and entity decoding keep the map
aligned, with a decoded entity or a collapsed run mapping to the whole source
range that produced it. `BibleHtmlRenderer.render` returns `RenderedText`:
the `AnnotatedString` plus one source span per rendered character (`null` for
the newlines the renderer inserts for `<br>` and between blocks).
`RenderedText.sourceToRendered(IntRange)` resolves a source range to rendered
coordinates, or returns null when the range contains only dropped markup.

`RenderedOverlay` applies highlight spans and link annotations in rendered
coordinates on top of the palette-mapped output, so typography, colours and
alignment never change. Highlight colours must come from a palette surface
token (`target`, `selection` or `bookmarked`), whose text contrast is verified
for both themes by `ScripturePaletteTest`; the overlay does not re-check it.
`BibleHtmlText` exposes both the document and the
already-rendered overload; the document path remembers the render for that
composition (the shared cache holds parses, not renders).

The map is the anchor for word-level TTS highlighting, inline cross-references
and text-range notes. The current reader still renders whole verses, and the
speech path still reports the spoken word in the bar; wiring the spoken range
into the overlay remains a follow-up.

## Room schema v4

`AppDatabase` (`povitr_pustok_app.db`) is version **4** with `exportSchema =
true`. The checked-in schemas are
`app/schemas/com.biblia.povitrpustok.data.app.AppDatabase/{1,2,3,4}.json`; the
debug variant carries them as test assets and `MigrationTestHelper` validates
the real migration path against them.

| Table | Contents |
|---|---|
| `bookmarks` | App-owned UUID `id`; stable anchor (`bookId`, `chapterPosition`, `verseStart`, `verseEnd`, `startOffset`, `endOffset`); display `chapterNumber`; `createdAt`, `updatedAt`, `deletedAt`; unique index on the anchor |
| `reading_state` | Single row (id = 1) with `bookId`, `chapterPosition`, `updatedAt` |
| `liturgical_day_cache` | Cached liturgical day, **UNIQUE** on `date` |
| `liturgical_reading` | Normalised reading rows (type, reference, label, position), FK → day with cascade |
| `notes` (v4, S1-11) | App-owned UUID; the same stable anchor with a **unique** index (one note per anchor); display `chapterNumber`; `body`; tombstone timestamps. Verses use 0/0 offsets until text-range selection ships |
| `highlights` (v4, S1-11) | App-owned UUID; stable anchor with a **unique** index (one highlight per anchor — recolouring updates the row); display `chapterNumber`; `color` is a stable **palette index owned by the UI**, not an ARGB value; tombstone timestamps |
| `tags` (v4, S1-11) | App-owned UUID; `name` **UNIQUE** (case-insensitive duplicates are rejected by the repository); tombstone timestamps |
| `note_tags` (v4, S1-11) | Note ↔ tag join; composite PK (`noteId`, `tagId`), both FKs `CASCADE`. Soft deletes do **not** touch the join — the export/merge format reads the full graph; active-note queries filter `deletedAt IS NULL` |

Migrations:

* `MIGRATION_1_2` adds the two liturgical cache tables and leaves bookmarks and
  reading state untouched.
* `MIGRATION_2_3` rebuilds `bookmarks` with the UUID and anchor columns. It
  creates the unique anchor index before copying, inserts with `INSERT OR
  IGNORE` ordered oldest-first, and therefore collapses duplicate anchors
  instead of aborting the upgrade. `createdAt` is preserved, `updatedAt` starts
  at `createdAt`, `deletedAt` is `NULL`, and offsets start at 0.
* `MIGRATION_3_4` (S1-11) creates the four annotation tables empty; no existing
  row is rewritten.
* There is **no destructive fallback on upgrade**. The only destructive path is
  `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)`: installing
  an older build over a newer database must not crash, and only app state
  (bookmarks, reading position, liturgical cache, notes/highlights/tags) lives
  there. The corpus is separate and immutable. **Policy (F1-08, decided
  2026-12-06):** the destructive downgrade stays — no code runs before the OS
  applies it, so preservation there is impossible — and the loss is handled
  outside the migration: a user-visible warning on the About landing ("export
  first"), an export-first acceptance rule for the release that introduces
  notes (S1-11 + the S1-13 export UI), and a pinned production downgrade test
  (`AppDatabaseDowngradeTest.opening_a_newer_database_drops_app_state_and_recreates_v3`)
  proving the too-new file reopens clean, with app state dropped and the
  recreated schema usable.

`AppDatabaseMigrationTest` covers 1→2, 2→3, 3→4, duplicate-anchor deduplication,
and the production builder wiring to the current version;
`AppDatabaseDowngradeTest` pins the documented destructive downgrade (a real
v4 file bumped to `user_version = 5`).

### User-data export/import (S1-13)

`UserDataExporter` writes and merges a single versioned JSON document
(`format = "povitr-pustok-user-data"`, `formatVersion = 1`): reading state,
bookmarks, notes, highlights, tags and the note↔tag join, tombstones included.
Rows carry their anchor columns or app-owned UUID — never corpus row ids — so a
renumbered corpus and a wiped-and-restored database both accept the file.

* Import is a **newer-wins merge** by `updatedAt`, local-only: absent rows
  insert, present rows update only when the file's row is newer (a tombstone
  therefore beats an older edit), join rows apply only when both endpoints
  exist after the merge, and everything runs in one transaction — either the
  file applies or the database is untouched. An anchor already owned by a
  local row under a different UUID keeps the local row and reports the
  discarded import (`anchorCollisions`) rather than merging silently.
* Parsing is strict and fail-closed (same discipline as the pack manifest):
  unknown or missing top-level/row fields are rejected, and a newer
  `formatVersion` is rejected rather than guessed at.
* `AnnotationRepositoryImpl` soft-deletes (tombstones) notes, highlights and
  tags; active queries filter `deletedAt IS NULL`.

### Verse notes and highlights UI (S1-12)

The Reader consumes the annotation store through chapter-scoped flows (same
discipline as the bookmark ids: row ids are presentation state, the anchor is
identity):

* The verse action sheet gains **Add/Edit note** (the label reflects the
  persisted row) and **Highlight** (opens a palette sheet of four swatches
  matching `ScripturePalette.highlight`'s stable indexes, plus a remove entry
  when the verse is highlighted). Every swatch is a 48 dp target with a
  localized content description.
* The verse row surfaces a highlight as its background — precedence
  target > selected > highlight > bookmarked, the hues chosen in families the
  three blue/warm state surfaces cannot be confused with — and a small gutter
  dot for a note. `verseStateDescription` announces "Highlighted" and
  "Has note".
* The note editor sheet owns the body field and the tag row. Tags join the
  persisted note row, so the tag row is hidden until the note is saved once;
  saving closes the editor (and does not re-load the draft, which would
  re-open it), deleting clears the draft first and emits a destructive event
  whose snackbar action re-saves the exact body on the same anchor.
* The **Notes** screen (route `notes`, entered from the More hub) lists every
  active note with its active tags, filtered by a tag chip and searched by
  body/tag, one `@Relation`-junction query, no N+1. Row deletion offers Undo
  (a re-save of the exact body); an empty list offers browsing books.
* The About landing's data warning names notes and highlights and points at
  the export location.

### Settings DATA section (S1-13)

Settings → DATA is the user-facing half of the backup boundary. The screen
never touches the format: it opens the user-chosen file through the Storage
Access Framework (`CreateDocument("application/json")` on export,
`OpenDocument` on import) and hands the stream to `SettingsViewModel`, which
depends on the domain `UserDataTransfer` (implemented by `UserDataExporter`).
The ViewModel closes the stream, so a rotation cannot leave a half-read file
behind.

* `DataTransferUiState` is one state machine — Idle, Exporting,
  AwaitingImportConfirmation, Importing, Imported, ImportFailed. The pending
  confirmation lives in the ViewModel, so the dialog survives rotation; the
  picked URI is saved by the screen for the same reason, and dropped as soon as
  the state leaves the confirmation, because the transient SAF grant does not
  survive process death.
* Import is confirmed before the file is read, because the newer-wins merge
  can replace local entries, including deletions carried by tombstones; items
  absent from the backup are left alone. The summary reports inserted, updated,
  already-up-to-date (the reading position counts as one entry) and — only
  when present — conflicting entries and tag links that could not be restored.
* A failed parse shows the exporter's human-readable reason and leaves the
  database untouched; a file that cannot be opened is a generic failure.
  Export outcomes are one-snackbar events (a channel, buffered so a result is
  not lost across a rotation).
* Both rows disable while a transfer is in flight, and a polite live region
  announces the work — a second tap cannot start a concurrent write.

## Stable verse anchors

Corpus row ids (`chapters.id`, `verses.id`) change when the assets are
regenerated, so user-owned records never key by them.

`VerseAnchor` (`domain/model/VerseAnchor.kt`) is a pure value type:

```text
VerseAnchor(
    bookId, chapterPosition,
    verseStart, verseEnd = verseStart,
    startOffset = 0, endOffset = 0
)
```

It validates a non-blank book id, positive chapter position and verse start, a
non-decreasing range, and non-negative/non-decreasing offsets. Offsets are
reserved for future rendered-text annotations; bookmark creation uses 0/0.

`Bookmark` / `BookmarkEntity` add an app-owned UUID `id`, the anchor columns,
a display-only `chapterNumber`, `createdAt`, `updatedAt`, and a nullable
`deletedAt` tombstone reserved for the future export/merge format. The unique
index is the anchor, not a corpus row id. `BookmarkDao` inserts with
`OnConflictStrategy.IGNORE`, deletes by id or anchor, observes newest-first,
and answers `isBookmarked` by anchor.

Reading state already used `bookId` + `chapterPosition` + `updatedAt`; v3
leaves it unchanged.

Reader navigation uses the anchor's book id, chapter position, and
`verseStart` as `targetVerseNumber`; the bookmark destination carries no corpus
row ids. `BookmarkDestinationTest` proves this. `BookmarksViewModelTest`,
`ReaderBookmarkIntegrationTest`, and `ReaderViewModelTest` cover add/remove,
target coexistence, and reading-state persistence against the anchor.

## Edition seam

`Edition` (`domain/model/Edition.kt`) declares `id`, `languageTag`, `label`,
`assetPattern` (`bible/{bookId}.sqlite`), `canon`, and `licence`.

`BibleEditions` ships three editions, all with the 73-book canon:
**Konkani (Romi)** (`konkani-romi`, `kok-Latn`, `bible/{bookId}.sqlite`),
**World English Bible (Catholic)** (`webc`, `en`, `bible/webc/{bookId}.sqlite`)
and **Douay-Rheims American Edition 1899** (`dra`, `en`,
`bible/dra/{bookId}.sqlite`). `BibleEditions.DEFAULT` stays Konkani. `byId`
returns `null` for an unknown id; the provider throws
`BibleEditionNotFoundException` rather than silently falling back to another
edition.

`BibleCatalog` is edition-scoped: `byId(bookId, editionId)` returns a book only
when the id is in that edition's canon, and `displayNameFor(bookId, editionId)`
returns the English name for English editions. `AssetBibleDatabaseProvider`
keys open handles by `(editionId, bookId)` and includes the edition in the copy
path (`filesDir/bible/<editionId>/` for non-default editions), while keeping the
pre-seam `filesDir/bible/` path for Konkani so existing users do not recopy the
corpus. Only opened books are copied. The English assets are generated from public-domain
JSON by `tools/editions/` (WEBC `eng_webc`, DRA 1899 `engDRA`); source JSON is
gitignored and metadata-only manifests are committed. The two editions add about
13 MiB to the APK and up to 46 MiB of internal storage when every book is opened.

`ReadingPreferences.readingEditionId` is the persisted reading choice; the
Reader and Search resolve a blank route argument from that preference (an
explicit edition still wins, and a preference change re-runs an implicit
request), and the Books/Book Chapters screens list and name the selected
edition. Search is edition-aware end to end: `BibleSearchRepository` opens the
edition's per-book indexes, `BibleCatalog.forEdition` scopes the corpus and the
book filter, and the same FTS5-or-scan fallback applies per edition. English
editions make the English TTS path reachable, and the reader hides the 29 WEBC
note-only verses (empty source text) so no blank rows render. Room is
unchanged: bookmarks remain edition-agnostic `VerseAnchor`s and opening one in
another edition is best-effort because verse numbering differs (for example the
DRA follows Vulgate numbering). Edition tests: `BibleEditionTest`,
`AssetBibleDatabaseProviderEditionTest`, `BibleRepositoryEditionTest`,
`EditionManifestTest`, `BibleSearchRepositoryTest`.

### Search (S1-14, S1-15)

`BibleSearchQueryParser` turns raw input into a safe FTS5 expression: a
double-quoted run becomes one phrase, bare words are ANDed, an unclosed quote
runs to the end, and embedded quotes/specials cannot inject FTS syntax. A bare
`and`/`or`/`not` is dropped so both search paths agree; quoted, it is literal
content. The
50-result cap is `SEARCH_RESULT_LIMIT`, shared by the repository call and the
UI count line.

Filters: the testament scope (`Testament?`) resolves to the edition's
canonical book ids in `SearchViewModel`; a single book wins over the
testament. The query, testament and book are all in `SavedStateHandle`, so a
process recreation re-runs the same scoped search. Choosing the other
testament clears a book that no longer belongs to the scope.

History: `SearchHistoryRepository` (app-private preferences, no Room) keeps
the ten most recent queries, newest first and deduplicated ignoring case.
Recording happens only on explicit intent — IME Search or opening a result —
so typing does not fill it with prefixes. A blank query shows the history with
one-tap replay and Clear all.

The no-FTS5 scan fallback (`ScanQueryMatcher`) mirrors phrases: a one-token
group keeps the historical substring test, while a multi-token phrase requires
a contiguous, ordered token sequence with the same case/diacritic folding as
unicode61. `dil'lo`, edge punctuation and quoted phrases therefore work
offline. The instrumented suite checks a filtered phrase search over the WEBC
Psalms (five runs, 95th percentile under a 5 s guard).

**Romi tolerance (S1-15).** `RomiSearchText` is the single normalization for
all three consumers (query parser, scan matcher, snippet locator): NFD, every
combining mark removed, lowercase, curly apostrophes folded to ASCII. The
corpus index already behaves this way through unicode61 `remove_diacritics`;
the object makes the scan fallback and snippet window agree instead of keeping
their own copies. On top of that, a closed `VARIANT_STEMS` list equates the
Romi spellings `pustok`/`pustak` and `konknni`/`konkani`; the stem is replaced
at the start of a token and the suffix is preserved, so `Pustakachem` matches
`Pustokachem`. The parser emits a one-token OR group for a bare variant
(`("pustak" OR "pustok")`) and the cross-product of variant phrases for a
quoted run, capped at eight combinations (above the cap the user's phrase is
left unexpanded). `ScanQueryMatcher` parses those one-level groups as
alternatives of one term, and `SnippetBuilder.termsFrom` collects only quoted
content, so `OR`/parentheses never become snippet terms. There is no edit
distance and no general vowel folding: unrelated words cannot collide, and the
existing one-token scan substring quirk is unchanged. The FTS index and
tokenizer are untouched; expansion is query-side, so FTS5 keeps its normal
phrase/AND/OR semantics. The golden fixture
(`app/src/test/resources/search/romi-golden-queries.json`) runs every
documented case through the real parser into the scan fallback and the snippet
locator; a corpus-backed fallback test and a device test pin `Pustak`/`Pustok`
and `sorg`/`sôrg` against real verses.

## Cross-references (1.4)

The bundled cross-reference feature (S1-07/S1-08) has two halves.

**Data (S1-07).** `tools/xrefs/` imports the OpenBible.info dataset
(https://a.openbible.info/data/cross-references.zip, CC BY 4.0; primarily the
public-domain Treasury of Scripture Knowledge with community vote scores) into
`assets/xrefs/xrefs.sqlite` — a gitignored, manifest-verified asset like the
editions. The dataset covers the 66-book Protestant canon in KJV/Hebrew
versification; negative-vote rows (readers voted the link down) are dropped and
votes rank results. `tools/xrefs/osis_book_map.json` is the checked-in OSIS →
`books.id` map with canonical ordinals copied from the corpus's own
`books.position`; the seven deuterocanonical books are referenced only by
`curated_deuterocanon.tsv` (32 project-authored CC0 links). Attribution travels
with the asset (`xref_meta`), the committed manifest, `docs/rights.md` and
Settings › About › Cross-references. The asset adds about 18 MiB to the APK.

**Resolution (S1-08).** `CrossReferenceRepository.refsFrom(anchor, editionId)`
returns `List<CrossReference>` — votes, source, the OSIS notation of the target
and the resolved targets as stable `VerseAnchor`s. Rules: chapters resolve by
`position`, and a verse-anchored chapter lookup is **coverage-aware among
duplicates** — the corpus's Job splits chapters across duplicate-numbered
records (number 24 at positions 24 and 29 holding verses 1-17+25 and 18-24;
number 26 at positions 26 and 27 holding 5-14 and 1-4), so the resolver picks
the record that actually covers the verse; verse-less lookups (range middles)
take the first record carrying the number, and the 72 books where
`number == position` are unaffected. Verse coverage is
`verse_start <= v <= COALESCE(verse_end, verse_start)`; a range target's start
verse must be covered, its end verse is clamped to the record's largest covered
verse; ranges split into one segment per OSIS chapter (and fan out over the
records covering a range inside one duplicated number), and the 18 cross-book
ranges yield a tail segment plus a head segment. **Every reference resolves or
is explicitly skipped**: an unknown book, a chapter number absent from the
edition (the DRA Vulgate psalms, the WEBC Greek Esther/Daniel chapters), or an
uncovered start verse drops the reference instead of resolving to a wrong
address — the same best-effort policy as bookmarks across editions. The
from-side index is the only one S1-08 needs; the S1-09 reverse lookup adds its
own. Tests: `CrossReferenceResolverTest` (hand-built databases, no corpus),
`XrefManifestTest`, `CrossReferenceInstrumentedTest` (real corpus: Job 24/26
coverage-aware splits, the Genesis 1:1 hub, Eph.4.32–5.1, 2Chr.36.22–Ezra.1.3,
curated Tobit rows).

## Related verses (1.4)

S1-09 attaches the cross-reference graph to the reader. `ReaderUiState` now
carries the **loaded edition id** (`editionId`, the resolved edition — never the
possibly-blank route argument), and `ReaderViewModel` takes
`CrossReferenceRepository` with the domain `CrossReferenceRepository.NONE`
default so the 47 ViewModel-test construction sites stay untouched; production
binds the real implementation in `DataModule`.

**Panel.** A `Related verses` action in the verse action sheet opens
`RelatedVersesSheet` (`reader.related`): rows ranked by votes, each an
edition-aware label built by the ViewModel from the resolver's
`chapterNumbers` + `BookNameRepository` ("Isaiah 45:18-20"; the corpus's own
book titles, so Job-duplicate targets display their source chapter number),
with a cross-testament flag. Chips filter All vs **NT ↔ OT** (cross-testament
only). `null` means loading; empty covers both "no references" and "no xref
asset" — the empty state never implies an error.

**Jump.** A row navigates via `ReaderScreen.onOpenReaderDestination` →
`AppDestination.reader(...)`: a single-segment target opens the whole chapter
and highlights its verse (`targetVerseNumber`, the bookmark precedent);
a multi-segment target opens passage mode (`passages`, the Daily-Reading/
reference precedent). The jump carries the edition the panel was opened from,
so a WEBC panel jumps to a WEBC target.

**Back.** Reader→reader entries already push (Navigation back stack) and the
retained entry's `LazyListState` survives via `SaveableStateHolder`; what was
lost was the reload flash — the `LaunchedEffect` re-ran `load()` on return.
`load()` now has a **returning-entry guard**: when the retained ViewModel's
`lastRequest` matches the incoming route arguments and the state is loaded,
the reload is skipped and selection/highlight persist. A fresh entry (new
back-stack entry, new ViewModel) always loads, and retry still forces a
reload (the guard only skips on an error-free loaded state).

Tests: `ReaderRelatedVersesTest` (JVM: labels, edition, empty, the guard, the
reset), `ReaderRelatedVersesUiTest` (end-to-end on device: long-press → panel
→ filter chips → jump to John 1 → back to a retained Genesis reader).

## Parallel passages at section heads (1.4)

S1-10 reuses the same graph at section level. `CrossReferenceRepository
.refsFromRange(bookId, chapterPosition, verseStart, verseEnd)` queries the
from-side index by its `(from_ordinal, from_chapter, from_verse)` prefix — an
index range, not a table scan — and deduplicates targets by address keeping
the highest votes, so a section's many verse-level links collapse to one row
per target. The reader VM derives the section's verse span from the heading's
`beforeVerse` (clamped to ≥ 1) through the next heading's `beforeVerse` minus
one (chapter end for the last heading), and `loadParallel` feeds the rows
through the same label/flag mapping as the verse panel.

UI: every section head carries a compact `Parallel passages` affordance
(`reader.section.parallel`) that opens the panel titled "Parallel passages"
(the same sheet component, parametrized title/loading/empty strings, the
same filter chips and the same jump route — single-book multi-segment rows
use passage mode, cross-book rows jump to their first segment). Back
returns to the retained reader like the verse panel. Empty semantics cover
sections without references and builds without the xref asset alike.

Tests: the resolver range fixtures (dedup + ranking, clamping), the VM span
mapping + chapter-change reset, and the end-to-end section-head flow.

## Content packs

Packs are bundled data, never code. The directory layout is
`app/src/main/assets/packs/<pack-id>/manifest.json` plus declared payloads.

`ContentPack` / `ContentPackType` (`domain/model/ContentPack.kt`) support
`json`, `text`, `audio`, and `calendar` payloads. A manifest declares `id`,
`type`, `version`, `locale`, `licence`, `attribution`, optional `territory` and
`expiry`, a `checksum` map, and `files`.

Validation is strict and fail-closed (`ContentPackManifestParser`,
`ContentPackLoader`):

* unknown top-level fields are rejected;
* the manifest id must match its directory;
* payload paths are relative, stay inside the pack, and use an extension
  allowed by the type — executable/archive content is never accepted;
* `files` and `checksum` must describe exactly the same paths with lowercase
  SHA-256 digests;
* calendar packs require a territory and expiry, and an expired pack is
  rejected at parse time;
* a missing or mismatched checksum aborts the load with a typed
  `ContentPackException`.

`LicenceManifestTest` is the build-time gate: it loads every real pack with the
production parser and loader and fails on a missing licence/attribution, missing
calendar territory/expiry, an expired term, or a checksum mismatch.
`RightsRegisterTest` additionally requires a shipped row in
[`docs/rights.md`](rights.md) whose `covers` includes every bundled pack id.

Packs ship inside the APK and are replaced only by an app update. There is no
remote store, download manager, resumable download, or runtime replacement; a
calendar pack is regenerated yearly before its expiry. The first bundled pack
is `goa-calendar-2027` (1.5 calendar-lite); the format and lifecycle are
documented in [`docs/content-packs.md`](content-packs.md).

## Bundled calendar store (C1-08)

`ContentPackCalendarStore` (`data/calendar`) implements `LiturgicalCalendar`
(`domain/repository`) over the bundled `calendar` packs. It discovers packs
through `ContentPackLoader` (manifest and SHA-256 gate), reads `calendar.json`
lazily on the first query (construction never touches assets or fails on an
expiring pack), and answers `day(date)` / `range(from, to)` with
`LiturgicalDayInfo(date, season, colour, rank, celebration, readingsRefs,
readingsUnavailable, source, verified)`. Queries are synchronous and may do
asset IO/parsing on the first call (or retry after a failed load), so callers
dispatch off the main thread. It is read-only and never a network cache — the
pack is the ordo.

`CalendarPackParser` (`core/calendar`) validates the payload fail-closed:
strict JSON with no unknown fields, schema version 1, BCP-47 locale, contiguous
ordered days exactly covering `covers`, declared source ids, validated
season/colour/rank values, and every reference parsed against the reference
grammar with a catalog book (or `Psalm`, chapter 1–150). Reading types are
mapped explicitly, including the Easter Vigil `READING_1`…`READING_8` and
`PSALM_1`…`PSALM_8` slots added to `ReadingType` (never `OTHER`).
`readingsUnavailable` requires an empty readings list; available days require at
least one reading. Reading-set shape is enforced: the standard 3- or 4-reading
set (first, psalm, optional second, Gospel) or the full 17-slot Easter Vigil
sequence ending in the Gospel. The store cross-checks payload locale against the
manifest locale, rejects coverage extending past the manifest expiry, and
rejects overlapping dates across packs; all failures are typed
`ContentPackException`s. Queries are synchronous and may perform asset IO on
the first call (and retry after failure), so callers dispatch off the main
thread.

### Pack-first Daily Reading (C1-11)

`LiturgicalRepositoryImpl` receives the `LiturgicalCalendar` store and queries
`calendar.day(date)` first, inside `Dispatchers.IO` because the store's first
query reads and parses APK assets. A hit is mapped by `CalendarPackMapper` to
`LiturgicalDay` with `season`, `celebrationName`, `celebrationType` (the rank
name), reading references, `properReadingsUnavailable`, and the pack's `colour`,
`source` and `verified` fields. The result is `Success(cachedAt = null,
refreshFailed = false)`; no API request is made, no Room row is written, and a
forced refresh never bypasses the pack.

Only a pack miss (null for that date) or a typed `ContentPackException` falls
back to the existing API + Room path; fallback rows keep `colour`/`source`/
`verified` as `null`, and Room remains the fallback cache only. The repository
latches a typed pack-load failure for its singleton lifetime (`calendarUnavailable`,
double-checked under a lock) so a broken or expired pack is not re-read and
re-parsed on every day navigation; a process restart or app update retries.
Because the store is fail-closed across all bundled calendar packs, a future
2028 pack must replace or deliberately skip an expired 2027 pack rather than
coexisting with it.

`DailyReadingProvenance` turns a pack row's `source` id into a readable label
(`ccbi-ordo-2027` → “CCBI Ordo 2027”, `goa-overlay` → “Goa and Daman particular
calendar”, unknown ids verbatim) and its `verified` flag into the provenance line
shown under the day identity (`daily.provenance`). The pack's `colour` renders as
`DayColourChip` (`daily.colour`): a theme-aware swatch disc from
`LiturgicalColourTokens` plus the visible label “Liturgical colour: White/Red/
Green/Purple/Black/Rose”, so colour is never the sole signal and TalkBack reads
the colour name; `ROSE` marks Gaudete (Third Sunday of Advent) and Laetare
(Fourth Sunday of Lent) Sundays and `BLACK` marks Good Friday and All Souls' Day
by the owner's 2026-12-20 request, while API fallback days show no chip. `AboutCalendarScreen`
(`about/calendar`) is the pack's own disclosure page; `AboutApiScreen` now
describes the API as fallback only and states that pack days make no request.

The 2027 pack's reading references are corpus-compatible (introduced in `2027.2`; current pack `2027.3`):
`CORPUS_REFERENCE_MAP` in `tools/calendar/generate_calendar.py` maps 70 of the
71 unique base-day citations that failed the 398-day resolver sweep (90
occurrences out of 1,287) for Psalm superscription/numbering offsets, split
verse labels, Joel 3→4, and a few corpus omissions; the 71st (22 September's
bare `13:`) is corrected to `Tobit 13` at import. Esther 4:17m-z is a
documented substitute anchor (`Esther 4:1-17`) because the corpus stores those
fragments as ten rows all labelled verse 17; the map's comments record this and
the two-verse Psalm 51/54 offsets. `CalendarPackCorpusResolutionTest` resolves
every reference through `ScriptureReferenceResolver` against the real corpus
(skipping cleanly without assets), and `CalendarPackAssetTest` pins the Epiphany,
Ascension and Corpus Christi Sundays plus 8 and 25 December. Version `2027.3`
overrides Good Friday and All Souls' Day to `BLACK` (pre-Vatican II convention)
and Gaudete/Laetare Sundays to `ROSE` via `COLOUR_OVERRIDES` in
`generate_calendar.py`, keeping the extracted Ordo colours in the source while
the pack and UI follow the owner's convention.

### Liturgical date and timezone (C1-09)

The liturgical date is the device's local civil date. `DataModule` provides
`{ LocalDate.now() }` as `dateProvider`, `DailyReadingViewModel` compares only
zone-free `LocalDate` values, the repository/cache key and pack lookup take
`LocalDate`, and `ContentPackManifestParser` judges pack expiry with the local
`LocalDate` too. “Today” therefore changes at local midnight, never at UTC
midnight. `DailyReadingDates.formatFreshness` formats cached timestamps in the
same device zone (`ZoneId.systemDefault()`). A 2027 pack is expired on local
2028-01-01 even where UTC is still 2027-12-31; that follows the same local-date
rule and is intentional. Fixtures pin the Toronto/Gulf boundaries and
`Asia/Kolkata` (+05:30)/`America/Toronto` freshness formatting. No
`Clock`/`ZoneId` abstraction is needed unless a later feature needs an
injectable instant.

## English TTS boundary

F2-10 adds `core/tts` as a Compose-free seam. `EnglishTextToSpeech` owns one
`TextToSpeechEngine` and exposes `StateFlow<TtsStatus>`; it checks
`isLanguageAvailable(Locale.ENGLISH)` and then selects English, reporting
`MissingLanguageData` (`-1`) and `LanguageNotSupported` (`-2`) as distinct
states. Initialization failure keeps the platform error code. The port exposes
language checks/selection, `speak`, `stop`, and `shutdown`, plus an optional
utterance listener with a no-op default, so tests drive a fake engine without a
device and an engine that cannot report `onRangeStart` still works.

F2-11 puts playback in the Reader. `ReaderSpeechController` is owned by
`ReaderViewModel`: it holds the one `EnglishTextToSpeech`, asks
`AudioFocusController` for `AUDIOFOCUS_GAIN_TRANSIENT` per verse, pauses on a
focus loss instead of talking over another app or TalkBack, releases focus on
pause/stop/finish, and calls `shutdown()` from `onCleared`. `TextToSpeech` has
no pause, so pause is stop plus a resume offset taken from the last
`onRangeStart`. The Reader scrolls the spoken verse through its existing
one-shot target and keeps that verse highlighted while playback is active; the
spoken word itself is shown in the speech bar, because highlighting inside the
verse text needs addressable rendering (S1-02).

`AndroidTextToSpeechEngineFactory` and `AndroidAudioFocusController` are the
production adapters. Hilt provides the factory (singleton) and an unscoped
focus handle, never a controller or engine. There is no background service,
SSML language switching, or network use.

F2-12 keeps the English voice away from Romi Konkani. `ReaderSpeechController`
speaks only when the loaded edition's language tag is English; any other
edition produces `ReaderSpeechIssue.NoKonkaniVoice` and never creates an
engine, speaks, or takes focus. The shipped Konkani edition therefore shows the
"No Konkani voice is installed" notice, and the speaking path activates when an
English edition ships in 1.4.

## Module boundary

1.3.0 stays a single `:app` module (F1-23). Do not modularize for its own sake.
Revisit only when incremental build exceeds roughly 90 seconds, a subsystem
needs its own runtime/test (calendar generator, packs), or two developers work
in parallel. The likely first extractions are `:core:content` (packs +
licences) and `:feature:liturgy` (calendar); keep the reader in `:app` until
annotations force a split.

## Verification map

| Contract | Tests |
|---|---|
| Room v3 schema and migrations | `AppDatabaseMigrationTest`, `AppDatabaseTest` |
| Stable anchors and bookmark identity | `BookmarkDestinationTest`, `BookmarksViewModelTest`, `ReaderBookmarkIntegrationTest`, `ReaderViewModelTest` |
| Edition seam | `BibleEditionTest`, `AssetBibleDatabaseProviderEditionTest`, `BibleRepositoryEditionTest` |
| Content-pack format and licence gate | `ContentPackTest`, `ContentPackManifestParserTest`, `ContentPackLoaderTest`, `LicenceManifestTest` |
| English TTS wrapper | `EnglishTextToSpeechTest` |
| Reader playback, audio focus, Konkani rule | `ReaderSpeechControllerTest`, `ReaderTtsViewModelTest`, `AndroidAudioFocusControllerTest`, `ReaderTtsUiTest` |
| Rights register | `RightsRegisterTest` |
