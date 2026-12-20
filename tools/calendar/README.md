# Calendar pipeline (1.5)

Builds and verifies the bundled `goa-calendar-2027` content pack: the India
base calendar facts from the CCBI Liturgical Calendar (Ordo) 2027, plus the
Goa & Daman particular-calendar overlay.

The source Ordo PDF is a published work and is **not committed** (local
research copy: outside the repository). Only the extracted facts — dates,
celebration names, ranks, colours and Scripture reading references — are
committed. No Lectionary, Missal or Ordo prose is reproduced.

## Files

| File | Role |
|---|---|
| `calendar_common.py` | Movable-date arithmetic (Easter, Advent, Epiphany, Baptism, Lent, Holy Week, Eastertide) and season rules |
| `import_ordo.py` | Extracts the 2026-11-29…2027-12-31 daily facts from the local CCBI Ordo 2027 PDF into `sources/india-2027.json` |
| `sources/india-2027.json` | Committed source facts extracted from the Ordo (source hash, corrections, daily India calendar) |
| `generate_calendar.py` | Applies the Goan overlay, seasons, source/verified flags and pack checks; writes the pack payload and manifest |
| `../../app/src/main/assets/packs/goa-calendar-2027/` | Bundled pack (`calendar.json` + `manifest.json`) |

## Usage

From the repository root:

```bash
# Only when rebuilding the extracted source from the private PDF
python3 tools/calendar/import_ordo.py \
  --pdf "/path/to/CCBI Ordo 2027.pdf"

# Regenerate the pack payload and manifest
python3 tools/calendar/generate_calendar.py

# CI/drift check: fail if the committed pack differs from a fresh generation
python3 tools/calendar/generate_calendar.py --check
```

`import_ordo.py` needs poppler's `pdftotext`. Normal generation and the
`--check` path need only Python 3.

## Facts covered

- **Range:** 29 November 2026 (First Sunday of Advent) through 31 December 2027
  (398 days). This is the coverage of the CCBI Ordo 2027, which starts with
  Advent 2026.
- **Seasons:** `Advent`, `Christmas`, `Ordinary Time`, `Lent`, `Holy Week`,
  `Eastertide`, computed from the India/Goa rules (Epiphany Sunday 2–8 January;
  Baptism Sunday or Monday; Ascension and Corpus Christi on Sunday).
- **Colours:** `PURPLE`, `WHITE`, `GREEN`, `RED`, `BLACK`, `ROSE` (by the
  owner's 2026-12-20 request, Good Friday 26 March and All Souls' Day 2 November
  use `BLACK` for the pre-Vatican II convention, and Gaudete Sundays 13 December
  2026 / 12 December 2027 plus Laetare Sunday 7 March 2027 use `ROSE`).
- **Ranks:** `SUNDAY`, `SOLEMNITY`, `FEAST`, `MEMORIAL`, `FERIA`, `TRIDUUM`,
  `COMMEMORATION`. Optional memorials (`Or:` lines) are left as the ferial
  weekday; the day's main celebration and readings are encoded.
- **Readings:** full book names and parser-safe reference syntax. Normal days
  use `FIRST_READING`, `RESPONSORIAL_PSALM`, optional `SECOND_READING`, and
  `GOSPEL` in order. The Easter Vigil (`2027-03-27`) stores its eight readings
  and eight psalms as `READING_1`…`READING_8`, `PSALM_1`…`PSALM_8`, then
  `GOSPEL`. Where the Ordo offers alternative readings/psalms, the primary
  option is encoded.

## Pack payload schema

`schemaVersion: 1`; top-level fields:

| Field | Meaning |
|---|---|
| `schemaVersion` | `1` |
| `calendarId` | `goa-daman` |
| `title`, `locale`, `year`, `covers` | Human title, `en-IN`, 2027 and the covered dates |
| `sources` | Source ids/metadata (CCBI Ordo and project overlay) |
| `days` | Ordered array of 398 day objects |

Each day object:

```json
{
  "date": "2027-01-16",
  "season": "Ordinary Time",
  "colour": "WHITE",
  "rank": "SOLEMNITY",
  "celebration": "Saint Joseph Vaz, Patron of the Archdiocese",
  "readings": [
    {"type": "FIRST_READING", "reference": "Jeremiah 1:4-10"},
    {"type": "RESPONSORIAL_PSALM", "reference": "Psalm 112:1-2, 3-4, 5-6"},
    {"type": "SECOND_READING", "reference": "1 Corinthians 9:19-23"},
    {"type": "GOSPEL", "reference": "Luke 10:1-9"}
  ],
  "source": "goa-overlay",
  "verified": true
}
```

- `source` is `ccbi-ordo-2027` for base days and `goa-overlay` for Goan proper
  days.
- `verified` is `true` on every encoded row: the row was extracted from the
  named source and self-checked on 2026-12-19 (machine-checked against the Ordo
  and public Goan sources). It is not a claim of external ecclesiastical
  review, which remains on hold per the owner decision of 2026-12-18.
- `readingsUnavailable: true` appears only where the celebration is known but
  proper readings are deliberately not supplied; `readings` is then `[]`.
  In 2027 this is only Bl. Rudolph Acquaviva and Companions (27 July).

## Goa & Daman overlay

| Date | Celebration | Rank | Colour | Readings |
|---|---|---|---|---|
| 16 Jan | Saint Joseph Vaz, Patron of the Archdiocese | SOLEMNITY | WHITE | Jer 1:4-10; Ps 112:1-2,3-4,5-6; 1 Cor 9:19-23; Lk 10:1-9 |
| 4 Feb | Saint John de Britto, Martyr | FEAST | RED | 1 Cor 9:19-27; Ps 68:27-29,32-34a,34b-35d; Jn 12:20-32 |
| 6 Feb | Dedication of the Cathedral | FEAST | WHITE | Is 56:1,6-7; Ps 84:2-4,9-10; Eph 2:19-22; Jn 2:13-22 |
| 3 Jul | Saint Thomas, Apostle of India | SOLEMNITY | RED | Acts 10:24-35; Ps 42:2-3; 43:3-4; 1 Pet 1:3-9; Jn 20:24-29 |
| 27 Jul | Bl. Rudolph Acquaviva and Companions, Priests and Martyrs | MEMORIAL | RED | explicit unavailable |
| 1 Oct | Saint Therese of the Child Jesus, Virgin and Doctor, Joint Principal Patroness of the Missions | SOLEMNITY | WHITE | Is 66:10-14c; Ps 131:1-2,3; 1 Cor 7:25-35; Mt 18:1-5 |
| 25 Nov | Saint Catherine of Alexandria, Virgin and Martyr | MEMORIAL | RED | Wis 3:1-9; Ps 126:1-2ab,2cd-3,4-5,6; 2 Cor 10:17-11:2; Mt 10:28-33 |
| 27 Nov | The Holy Crucifix | MEMORIAL | RED | Num 21:4b-9; Ps 78:1-2,34-35,36-37,38; Jn 3:13-17 |
| 3 Dec | Saint Francis Xavier, Patron of India, Priest | SOLEMNITY | WHITE | Jer 1:4-9; Ps 71:1-2,5-6,8-9,14-15ab; 2 Cor 4:7-15; Lk 10:1-16 |

Notes:

- The Ordo and Sé Cathedral bulletins generally cite Psalms in NAB/Lectionary
  numbering, while the app's Konkani corpus omits Psalm superscriptions and uses
  the four-chapter Joel numbering. A real-corpus resolver sweep on 2026-12-20
  found 90 failing reference occurrences out of 1,287 (71 unique references).
  `generate_calendar.py` applies `CORPUS_REFERENCE_MAP` to 70 of those
  base-day references (removing the Psalm title offset, merging split verse
  labels, and mapping Joel 3 to Joel 4); the 71st (22 September's bare `13:`
  responsorial) is corrected to `Tobit 13` at import. Psalms 51 and 54 carry a
  two-verse superscription in the Ordo citation, hence their -2 offset; the
  other mapped Psalms are -1 or exact. `Esther 4:17m-z` is a documented
  substitute anchor: the corpus keeps those prayer fragments as 10 rows all
  labelled verse 17 (unaddressable as a start because of `AmbiguousVerse`), so
  `Esther 4:1-17` is the nearest resolvable passage. The Goan proper-day
  overlay already uses corpus-compatible references. The pack version was
  therefore bumped to `2027.2` for the mapping and `2027.3` for the Good Friday/All Souls
  `BLACK` override. The sweep is pinned by `CalendarPackCorpusResolutionTest`.
- The 25 November set is the Sé Cathedral (Old Goa) solemnity set; the overlay
  keeps the Goa & Daman **Memorial** rank. An Old Goa special-calendar variant
  is a separate product decision and is not encoded here.
- **Colour overrides (owner request 2026-12-20):** Good Friday (26 March 2027)
  and All Souls' Day (2 November 2027) use `BLACK` in the pack, following the
  pre-Vatican II convention; Gaudete Sunday (Third Sunday of Advent, 13 December
  2026 and 12 December 2027) and Laetare Sunday (Fourth Sunday of Lent, 7 March
  2027) use `ROSE`. The extracted source keeps the Ordo's printed colours
  (Red/Purple); `COLOUR_OVERRIDES` in `generate_calendar.py` applies the pack
  values and `validate_pack` pins every overridden day.
- The 2027 base source includes national India celebrations; the overlay
  replaces the national entries for the nine Goan proper dates (including
  3 December 2026 in the covered range).
- For 2027, none of the fixed overlay dates falls on a Sunday. The generator
  refuses a Sunday collision until year-specific precedence/transfer rules are
  encoded (known future cases: 1 Oct 2028/2034 supersedes Sunday in Ordinary
  Time; 3 Dec 2028/2034 transfers to Monday 4 December; feasts and memorials
  are omitted on Sundays).
- Ascension Sunday 2027 keeps the Ordo's Year B set: Acts 1:1-11;
  Ps 47:2-3, 6-7, 8-9; Eph 4:1-13; Mk 16:15-20. (The older US feed returned
  the Year A second reading, Eph 1:17-23, on the same day.)
- Easter Vigil types `READING_1`…`PSALM_8` are a pack-schema addition; a future
  runtime calendar store must map them explicitly (the existing `ReadingType`
  enum only covers first/psalm/second/gospel/other).

## Ordo extraction corrections

`import_ordo.py` extracts the daily rows and `sources/india-2027.json` records
the list of factual repairs in its `corrections` array: missing book names
(Genesis/Daniel), the missing 30 June Gospel (Matthew 8:28-34), the missing book
on 22 September's responsorial canticle (restored as Tobit 13:1b-2, 3-4a,
6efgh, 6ij, 8 from the weekday lectionary), Palm Sunday day readings
selection, Holy Thursday evening Mass selection, the mis-headed Easter Vigil
page, the 3 May heading, and mixed-chapter reference syntax.
The source document SHA-256 is stored there so a future re-import can verify it
worked from the same PDF.

## Self-checks

- `generate_calendar.py` always validates date continuity, seasons, enum
  values, required Goan days, the Ascension Sunday readings, the unavailable
  Acquaviva row, and absence of US Thanksgiving.
- `CalendarPackAssetTest` (JVM) parses the committed payload, checks all 398
  days, every reading reference parses, all required Goan days, the transfer
  Sundays (Epiphany, Ascension, Corpus Christi), 8 December, 25 December and
  the season boundaries.
- `CalendarPackCorpusResolutionTest` (JVM, Robolectric) resolves all 1,287
  reading references through `ScriptureReferenceResolver` against the real
  corpus and skips cleanly under `-PskipCorpusTests`.
- `LicenceManifestTest` / `RightsRegisterTest` load the actual pack and verify
  its manifest, territory, expiry, checksum and shipped rights row.

## Annual regeneration

1. When the next CCBI Ordo is published, pass its PDF to `import_ordo.py` with
   a new year's source path (or extend the importer to a new range) and commit
   the extracted source facts.
2. Update the year-hardcoded spots: the range and `SPECIAL_DAYS`/correction
   tables in `import_ordo.py`; `SOURCE`, `PACK_ID`, `PACK_VERSION`, `EXPIRY`
   and the manifest attribution in `generate_calendar.py`; and the 398-day/
   required-day assertions, the `2027-05-09` Ascension pin and the season/
   overlay expectations in `generate_calendar.py` and `CalendarPackAssetTest.kt`.
3. Re-check the Goan fixed-day Sunday collisions for that year and add the
   year's transfer/omission handling before generating.
4. Bump the pack id/version and expiry, regenerate `manifest.json`, update the
   rights register expiry, and run `--check` plus the full JVM suite.
