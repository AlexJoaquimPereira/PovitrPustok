# 1.3.1 Romi UI translation worksheet

Status: refreshed 2026-12-20. The worksheet has **315 rows**:

- **125 `translate` rows — all filled.** The 1.3.1 base plus the 1.4 English-edition UI that
  was translated by hand.
- **128 `deferred` rows — English for now.** The 1.4 study UI (notes, highlights, export/import,
  cross-references, related/parallel passages, search filters) plus the two edition "Build
  source" labels, the DRA disclosure, the About API note, the 16 Easter Vigil reading labels
  and the 1.5 pack-first provenance, calendar-pack disclosure and Daily Reading colour-chip strings. These are the future
  manual Romi worklist; their `romi` cells are intentionally empty.
- **62 `keep English` rows.** Legal/licence/attribution wording, URLs and file names, proper
  names and edition names, and short universal labels. These stay English by decision.

The generated locale is **392 strings (125 translated) plus 2 plurals**; the remaining 267
strings are explicit English fallbacks (the 190 worksheet `deferred`/`keep English` rows plus the
77 Home/Books/Search/Daily/reference strings that are outside the Romi scope). The rewritten
About API lead/body are deliberately `deferred` rather than carrying their old Romi wording,
which described the pre-1.5 API-only behaviour.

## Choosing the language in the app

Settings > **APP LANGUAGE** offers English and Konkani (Romi) and applies the choice
immediately through the AppCompat delegate, so it works on every supported release. The
manifest's `autoStoreLocales` holder persists it, and Android's own per-app language screen
stays a second entry point — the two always agree because both read the same delegate.

The F2-14 language names (`settings_language_english`,
`settings_language_konkani`, `settings_language_konkani_spoken`) remain `keep
English`; the section label, the scope caption and the translation attribution
were translated in the 1.4 pass.

## Provenance

The translated cells (1.3.1 base and the 1.4 English-edition additions) were produced
**manually, by hand**, by the app's developer, Alex Pereira. No machine translation was used.
The worksheet is the complete record of that work; the `deferred` rows are an explicit future
worklist, not a claim that they were translated.

Scope for 1.3.1: **Settings, About, reader chrome, bookmarks, and the new shell labels**.
Home, Books, Search, Daily Reading, and reference-entry content stay English for this release.

The `scope` column marks:

- `translate` — UI chrome; fill the `romi` column.
- `deferred` — UI chrome that ships its English fallback for now and is queued for a future
  manual Romi pass. Same rules as `translate`; a future pass fills the `romi` cell and changes
  the scope to `translate`. Never machine-translate.
- `review` — proper names/link labels; owner decides. (Historical value; no current rows.)
- `keep English` — legal text, copyright/attribution, URLs, licence and edition names, and
  deliberate English. Do not translate without a deliberate review; an inaccurate legal
  translation is worse than English.

Rules for the `romi` column:

- Keep every placeholder (`%1$s`, `%1$d`, `%2$d`, `%3$d`) exactly once. Reorder only by moving
  the `$n` position markers (e.g. `%2$d-acho %1$d-vo`), never by swapping bare `%s`/`%d`.
- Keep punctuation that carries meaning (`·`, `–`, `—`, `…`) and the `%` placeholders.
- Do not translate `Povitr Pustok`, `GitHub`, `Apache`, `MIT`, `Universalis Goa`, or URLs.
- Romi Konkani uses Latin script; do not switch to Devanagari.
- When a line is intentionally left English, leave the `romi` cell empty; the generator emits
  the English text as an explicit fallback.

## Deferred ledger (future Romi pass)

`scope=deferred` in `docs/translations/1.3.1-romi.csv` is the authoritative worklist. The rows
group as follows:

| Lane | Rows | Representative keys |
|---|---|---|
| Notes/highlights/tags (S1-12) | 35 | `reader_add_note`, `reader_highlight_purple`, `notes_title` |
| Export/import (S1-13) | 25 | `settings_data_caption`, `settings_data_export_title`, `settings_data_import_title` |
| Cross-references (1.4) | 14 | `about_xrefs_title`, `about_xrefs_licence`, `about_xrefs_attribution` |
| Related/parallel passages (1.4) | 10 | `reader_related_verses`, `reader_parallel_title` |
| Search filters/history (S1-14) | 6 | `search_testament_label`, `search_history_title` |
| Edition labels/disclosure (1.4) | 3 | `about_webc_build_label`, `about_dra_build_label`, `about_dra_body` |
| Calendar-lite Easter Vigil labels (1.5) | 16 | `reading_1`…`reading_8`, `reading_psalm_1`…`reading_psalm_8` |
| Calendar-lite pack provenance + disclosure (1.5) | 11 | `about_api_lead`, `about_api_body`, `daily_source_checked`…`daily_source_unspecified`, `about_calendar_title`, `about_calendar_lead`, `about_calendar_body`, `about_calendar_licence_label`, `about_calendar_links_label`, `about_calendar_note` |
| Calendar-lite Daily Reading colour chip (1.5) | 7 | `daily_colour_chip`, `daily_colour_white`…`daily_colour_rose`, `daily_colour_black` |

A future pass edits only the `romi` cells, changes those rows' scope to `translate`, and runs
`python3 tools/translations/generate_romi_strings.py`, `AppLocaleFallbackTest` and the normal
gates. The generator ignores `scope`; it reads only the cell, so a partially completed pass
still ships the English fallback for the untouched rows.

The worksheet is complete as a **locale**: `values-b+kok+Latn/strings.xml` is generated from
**every** default `<string>` — a filled `romi` cell is used, and an empty cell emits the English
text. Plurals are copied as English until the worksheet supports them. The generated locale is
therefore complete, so a partially filled worksheet is shippable and lint-clean; a partial
locale would otherwise fail `MissingTranslation`.

The CSV is the editable source of truth. Do not hand-edit a generated `strings.xml` later;
regenerate it from the CSV so keys cannot drift.

## Keys added after 1.3.1

The Bible translation control (`settings_section_edition`, `settings_edition_caption`) was
translated. Edition names and subtitles, licence/attribution wording, `complete.json` file names
and the WebC attribution stay English; the two "Build source" labels and the DRA disclosure are
`deferred`. The two English-edition About pages (`about_webc_*`, `about_dra_*`) follow the same
split — see each row's scope in the CSV.
