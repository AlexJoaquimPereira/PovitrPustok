# Content packs

Status: the format and licence gate are implemented in 1.3.0 (F1-18/F1-19).
The first bundled pack is `goa-calendar-2027` (1.5 calendar-lite); the same
format is intended for commentary and other data later.

## Lifecycle

A pack is ordinary data inside the APK:

1. It is authored and reviewed outside the app, then committed under
   `app/src/main/assets/packs/<pack-id>/`.
2. It ships in the APK and is read from the read-only assets.
3. It is replaced **only by an app update**. There is no remote pack store, no
   download manager, no resumable download, and no runtime replacement.
4. A calendar pack is regenerated yearly, before its `expiry` date. The new
   pack gets a new `version`, new checksums, and ships in the next app update.
5. Removing a pack is also an app update: delete its directory and any code
   that reads it.

This keeps the offline, no-backend contract: the APK is the complete content
bundle, and a pack cannot change after installation.

## Directory layout

```text
app/src/main/assets/packs/
└── <pack-id>/
    ├── manifest.json
    ├── data.json
    └── audio/track.mp3
```

The directory name must equal the manifest `id`. `manifest.json` is metadata
only; it is never listed as a payload file.

## Manifest

```json
{
  "id": "example-calendar",
  "type": "calendar",
  "version": "2027.1",
  "locale": "en-IN",
  "licence": "CC0-1.0",
  "attribution": "Example calendar data",
  "territory": ["IN"],
  "expiry": "2027-12-31",
  "checksum": {
    "calendar.json": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
  },
  "files": ["calendar.json"]
}
```

| Field | Required | Meaning |
| --- | --- | --- |
| `id` | yes | Lowercase hyphenated pack id; must match the directory. |
| `type` | yes | `json`, `text`, `audio`, or `calendar`. |
| `version` | yes | Pack version, e.g. `2027.1`; bump on every content change. |
| `locale` | yes | BCP-47 tag of the content, e.g. `en-IN`, `kok-Latn`. |
| `licence` | yes | Licence identifier (SPDX where one applies). |
| `attribution` | yes | Human-readable credit shown with the content. |
| `territory` | calendar | ISO 3166-1 alpha-2 codes; absent/empty means worldwide. |
| `expiry` | calendar | Last valid day, inclusive (`yyyy-MM-dd`). |
| `checksum` | yes | Map of every payload path to its lowercase SHA-256 digest. |
| `files` | yes | Payload paths; must match the `checksum` keys exactly. |

`calendar` is a JSON payload (for example `calendar.json`) whose annual
regeneration makes `territory` and `expiry` mandatory. The other types do not require them, but
may declare them when the licence is time- or place-limited.

## Validation rules

`ContentPackManifestParser` and `ContentPackLoader` reject:

* malformed JSON, a non-object root, or trailing content;
* unknown top-level fields (a misspelled `expiryy` cannot disable expiry);
* a manifest `id` that differs from its directory;
* missing/blank `licence` or `attribution`;
* unsupported `type` values;
* payload paths that are absolute, contain `..`/`.`/empty segments, contain
  backslashes or control characters, or name `manifest.json`;
* payload extensions outside the type's allow-list — `.json` for `json` and
  `calendar`, `.txt`/`.md` for `text`, and `.mp3`/`.ogg`/`.opus`/`.wav`/`.m4a`
  for `audio`. Executable or archive content (`.apk`, `.dex`, `.so`, `.jar`,
  `.sh`, …) is never accepted;
* a `files`/`checksum` set mismatch, duplicate paths, or a digest that is not
  a lowercase 64-character SHA-256;
* a calendar pack without a territory or expiry;
* an expired pack.

Expiry is inclusive: a pack expiring `2027-12-31` is valid on that date and
rejected from `2028-01-01`. Loading is fail-closed; a bad pack aborts the load
with a `ContentPackException` subtype rather than serving partial content.

## Adding a pack

1. Create `app/src/main/assets/packs/<pack-id>/`.
2. Add the payload files.
3. Compute the digest of each payload (paths in the manifest are relative to
   the pack directory):

   ```bash
   find app/src/main/assets/packs/<pack-id> -type f ! -name manifest.json \
     -exec sha256sum {} +
   ```

4. Write `manifest.json` with the exact relative paths and digests.
5. Add a `shipped` row to `docs/rights.md` whose `covers` includes the pack id, and run
   `RightsRegisterTest`.
6. Run the licence gate:

   ```bash
   ./gradlew :app:testDebugUnitTest \
     --tests 'com.biblia.povitrpustok.core.pack.LicenceManifestTest'
   ```

7. Run the full JVM suite and lint before committing.

The gate (`LicenceManifestTest`) loads every real pack with the production
parser and loader. It fails on a missing licence/attribution row, a calendar
without territory or expiry, an expired term, or a checksum mismatch. Fixtures
in the same test prove each failure mode. The test does not need the private
Bible corpus, so it also runs with `-PskipCorpusTests`.

## Runtime loading

`ContentPackCalendarStore` loads every bundled pack with `type: calendar`
through `ContentPackLoader`, parses its declared `calendar.json` with
`CalendarPackParser` on the first query, and exposes `day(date)` and
`range(from, to)` as `LiturgicalDayInfo` rows (season, colour, rank,
celebration, typed reading references, `readingsUnavailable`, `source`,
`verified`). Construction is lazy and never reads assets.

Payload validation is fail-closed: schema version 1, contiguous ordered days
exactly covering `covers`, known season/colour/rank values, declared source
ids, and parseable catalog references with Psalm chapters in 1–150. Every
reading type is mapped explicitly, including the Easter Vigil `READING_1`…`READING_8`
and `PSALM_1`…`PSALM_8` slots (never the `OTHER` fallback);
`readingsUnavailable: true` requires an empty readings list and an available day
requires the standard 3- or 4-reading shape (first, psalm, optional second,
Gospel) or the full 17-slot Easter Vigil sequence. The payload locale must match
the manifest locale, coverage may not extend past the manifest expiry, and two
bundled calendar packs may not overlap a date. Queries are synchronous and may
read/parse APK assets on the first call (retrying after a failed load), so call
them off the main thread. Expiry is evaluated on the local civil date
(`LocalDate.now()` in the device zone), matching Daily Reading's “today”: on
local 2028-01-01 the 2027 pack is expired even while UTC is still 2027-12-31.

Daily Reading consumes the store through `LiturgicalRepositoryImpl` (C1-11),
pack-first on `Dispatchers.IO`. A pack hit makes no API request, writes no Room
row and ignores forced refresh; a pack miss or typed `ContentPackException`
falls back to the API + Room path, and a pack failure is latched for the process
so a broken pack is not reloaded on every navigation. Pack rows surface their
`source`/`verified` provenance on Daily Reading; the pack's sources, coverage,
CC0 1.0 compilation licence, attribution and no-ecclesiastical-review note are
disclosed on `AboutCalendarScreen` (`about/calendar`), while `AboutApiScreen`
describes the API as fallback only. A future 2028 pack must replace or skip the
expired 2027 pack, because the store fails closed across all calendar packs.

## Current packs

### `goa-calendar-2027`

- **Type:** `calendar`; `version` `2027.3`, `locale` `en-IN`, `territory` `["IN"]`,
  `expiry` `2027-12-31`, `licence` `CC0-1.0` (the project compilation only).
- **Payload:** `calendar.json` — 398 days from **29 November 2026** (First Sunday
  of Advent) through **31 December 2027**, with `season`, `colour`, `rank`,
  `celebration`, ordered `readings` (`type` + `reference`), `source` and
  `verified`; `readingsUnavailable: true` marks a celebration whose proper
  readings are intentionally not supplied (Bl. Rudolph Acquaviva, 27 July).
  Version `2027.3` carries the corpus-compatible references from `2027.2`
  (`CORPUS_REFERENCE_MAP`: Psalm superscription offsets, split verse labels,
  Joel 3→4 numbering, plus the 22 September `Tobit 13` import correction), so
  all 1,287 reading references resolve in the app's Konkani corpus, and applies
  the owner-requested colour overrides: pre-Vatican II `BLACK` for Good Friday
  (26 March) and All Souls' Day (2 November), and `ROSE` for Gaudete Sunday
  (Third Sunday of Advent, 13 December 2026 and 12 December 2027) and Laetare
  Sunday (Fourth Sunday of Lent, 7 March 2027). The Ordo's printed
  Red/Purple stay in the source extraction and `COLOUR_OVERRIDES` applies the
  pack values.
  `Esther 4:17m-z` is a documented substitute anchor (`Esther 4:1-17`) because
  those fragments share verse label 17 in the corpus.
- **Pipeline:** facts are extracted from the CCBI Ordo 2027 and the Goan
  particular-calendar overlay by `tools/calendar/`; the private Ordo PDF is not
  committed. See [`tools/calendar/README.md`](../tools/calendar/README.md) for
  the payload schema, self-check and annual-regeneration steps.
- **Rights:** references and celebration metadata only; no Lectionary, Missal
  or Ordo prose is bundled. Written permission/reviewer is on hold per the
  owner decision of 2026-12-18; `docs/rights.md` records the evidence.

## Sign-off

F1-20 requires owner sign-off on this lifecycle. Owner: Alex Pereira.
Sign-off: Alex Pereira, 2026-11-01.
