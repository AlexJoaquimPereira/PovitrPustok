# Cross-reference pipeline (S1-07)

Builds the bundled cross-reference asset from the OpenBible.info dataset.

- **Dataset**: https://a.openbible.info/data/cross-references.zip — 344,799
  directional verse-to-verse references with net community vote scores. The
  header line stamps the licence (CC BY) and the source date; the primary
  upstream is the public-domain Treasury of Scripture Knowledge. Attribution
  travels with the asset (`xref_meta`), the committed manifest, the rights
  register and the in-app About page.
- **Coverage**: the 66-book Protestant canon only, expressed in KJV/Hebrew
  versification. The corpus is 73 books; the seven deuterocanonical books are
  referenced only by `curated_deuterocanon.tsv` (project-authored, CC0).

## Files

| File | Role |
|---|---|
| `xref_common.py` | Paths, pins, the OSIS reference parser, the asset schema, manifest primitives |
| `fetch_sources.py` | Download + SHA-256 pin the zip, unzip `cross_references.txt` |
| `import_xrefs.py` | TSV → `app/src/main/assets/xrefs/xrefs.sqlite` |
| `generate_manifest.py` | Write/verify the committed metadata-only `xrefs-manifest.json` |
| `validate_xrefs.py` | Read-only asset validation + corpus ordinal agreement + APK size estimate |
| `osis_book_map.json` | Checked-in OSIS → exact corpus `books.id` map with canonical ordinals |
| `curated_deuterocanon.tsv` | Project-curated CC0 deuterocanon annotations |
| `xrefs-manifest.json` | Committed manifest (hashes/counts/licence/attribution) |

## Usage

```bash
python3 tools/xrefs/fetch_sources.py
python3 tools/xrefs/import_xrefs.py
python3 tools/xrefs/generate_manifest.py
python3 tools/xrefs/validate_xrefs.py
# CI / drift check:
python3 tools/xrefs/generate_manifest.py --check
```

The importer drops negative-vote rows (readers voted the link down; 1,192 in
the verified snapshot), keeps zero-vote rows, and normalizes every target to a
`(book, ch1, v1, book2, ch2, v2)` range. Cross-book range targets keep both
book ordinals; the app-side resolver (S1-08) splits ranges at chapter
boundaries per edition. The asset is `*.sqlite` and therefore gitignored,
exactly like the Bible editions; the manifest is the committed record.

The About page's data-meta line hardcodes the source date
(`about_xrefs_data_meta` in `strings.xml`); when re-pinning a newer dataset,
update that string together with the regenerated manifest so the two never
drift.

## Data notes

- References are directional and single-verse on the *from* side.
- Votes are a net crowd score: keep ≥ 0, rank descending, treat ≥ 4 as the
  "well-supported" tier (~45% of rows).
- All references stay within the KJV/Hebrew versification; editions whose
  numbering differs (DRA Vulgate Psalms, WEBC Greek Esther/Daniel) resolve
  best-effort and are skipped cleanly when a chapter number does not exist.
- Job has duplicate source chapter numbers (number 24 at positions 24 and 29,
  number 26 at positions 26 and 27); the app resolves chapters by `position`,
  taking the first record whose `number` matches, which maps every OSIS Job
  chapter to the corpus record carrying that number first.
