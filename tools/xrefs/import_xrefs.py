#!/usr/bin/env python3
"""Import the OpenBible.info cross-reference dataset into the app asset (S1-07).

Reads ``tools/xrefs/data/cross_references.txt`` (fetched by fetch_sources.py)
and writes the gitignored asset ``app/src/main/assets/xrefs/xrefs.sqlite``:

  xref_books  OSIS abbreviation -> exact corpus books.id, canonical ordinal,
              testament (from the checked-in osis_book_map.json; 73 rows).
  xref_refs   one row per directional reference. Negative-vote rows (readers
              voted a link down) are dropped. Every target is normalized to a
              (book, ch1, v1, book2, ch2, v2) range; a single verse keeps
              ch1==ch2 and v1==v2. Cross-book range targets keep both ordinals
              (18 such rows upstream); the app-side resolver splits ranges at
              chapter boundaries per edition.
  xref_meta   source URL/hash/date, licence, attribution, counts.

Curated deuterocanon rows come from curated_deuterocanon.tsv (project-authored,
CC0) with a fixed relevance weight; they are the only rows that reference the
seven books OpenBible does not cover.

Run fetch_sources.py first; the importer never downloads.

Usage:
    python3 tools/xrefs/import_xrefs.py [--data PATH] [--out PATH]
"""

from __future__ import annotations

import argparse
import sqlite3
import sys
import time
from pathlib import Path

from xref_common import (
    ASSET_PATH,
    ATTRIBUTION,
    CURATED_ATTRIBUTION,
    CURATED_LICENCE,
    CURATED_SOURCE,
    CURATED_VOTES,
    DATA_DIR,
    GENERATOR,
    LICENCE,
    OPENBIBLE_SOURCE,
    RAW_TXT,
    SCHEMA,
    SOURCE_SHA256,
    SOURCE_URL,
    load_book_map,
    load_curated,
    parse_ref,
    source_date_from_header,
)

BATCH = 20_000


def read_dataset(path: Path) -> tuple[str, list[tuple[str, str, int, int]]]:
    """Read the dataset: (source_date, [(from, to, votes, line_no), ...])."""
    if not path.is_file():
        raise SystemExit(f"Missing dataset {path}. Run tools/xrefs/fetch_sources.py first.")
    source_date: str | None = None
    rows: list[tuple[str, str, int, int]] = []
    with path.open("r", encoding="utf-8") as handle:
        header = handle.readline().rstrip("\n")
        source_date = source_date_from_header(header)
        if source_date is None:
            raise SystemExit(f"{path}: header lacks the licence/date stamp: {header!r}")
        for line_no, line in enumerate(handle, start=2):
            line = line.rstrip("\n")
            if not line:
                continue
            fields = line.split("\t")
            if len(fields) != 3:
                raise SystemExit(f"{path}:{line_no}: expected 3 tab fields, got {len(fields)}")
            from_ref, to_ref, votes_text = fields
            votes = int(votes_text)
            rows.append((from_ref, to_ref, votes, line_no))
    return source_date, rows


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data", type=Path, default=RAW_TXT, help="Dataset TSV path")
    parser.add_argument("--out", type=Path, default=ASSET_PATH, help="Asset output path")
    args = parser.parse_args()

    books = load_book_map()
    by_osis = {entry["osis"]: entry for entry in books}
    source_date, rows = read_dataset(args.data)
    curated = load_curated()

    started = time.monotonic()
    kept = filtered_negative = 0
    cross_book_ranges = 0
    parsed: list[tuple[tuple[int, int, int, int, int, int, int, int, int], int, str]] = []
    for from_ref, to_ref, votes, line_no in rows:
        if votes < 0:
            filtered_negative += 1
            continue
        source = parse_ref(from_ref.strip())
        target = parse_ref(to_ref.strip())
        if source is None:
            raise SystemExit(f"{args.data}:{line_no}: unparseable from-ref {from_ref!r}")
        if target is None:
            raise SystemExit(f"{args.data}:{line_no}: unparseable to-ref {to_ref!r}")
        if source[0] not in by_osis or source[3] not in by_osis:
            raise SystemExit(f"{args.data}:{line_no}: unknown OSIS book in {from_ref!r}")
        if target[0] not in by_osis or target[3] not in by_osis:
            raise SystemExit(f"{args.data}:{line_no}: unknown OSIS book in {to_ref!r}")
        if source[1] != source[4] or source[2] != source[5]:
            raise SystemExit(
                f"{args.data}:{line_no}: from-ref must be a single verse, got {from_ref!r}"
            )
        to_ord = by_osis[target[0]]["ordinal"]
        to_ord2 = by_osis[target[3]]["ordinal"]
        if to_ord2 != to_ord:
            cross_book_ranges += 1
        parsed.append(
            (
                (
                    by_osis[source[0]]["ordinal"], source[1], source[2],
                    to_ord, target[1], target[2],
                    to_ord2, target[4], target[5],
                ),
                votes,
                OPENBIBLE_SOURCE,
            )
        )
        kept += 1

    # From-addresses must be resolvable: same check the app resolver relies on.
    openbible_ordinals = {row[0][0] for row in parsed}
    if len(openbible_ordinals) != 66:
        raise SystemExit(
            f"OpenBible rows cover {len(openbible_ordinals)} books, expected 66"
        )

    args.out.parent.mkdir(parents=True, exist_ok=True)
    if args.out.exists():
        args.out.unlink()
    conn = sqlite3.connect(args.out)
    try:
        conn.executescript(SCHEMA)
        conn.executemany(
            "INSERT INTO xref_books(osis, book_id, ordinal, testament) VALUES (?, ?, ?, ?)",
            [
                (entry["osis"], entry["book_id"], entry["ordinal"], entry["testament"])
                for entry in books
            ],
        )
        with conn:
            for start in range(0, len(parsed), BATCH):
                batch = parsed[start : start + BATCH]
                conn.executemany(
                    "INSERT INTO xref_refs("
                    "from_ordinal, from_chapter, from_verse, "
                    "to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, "
                    "votes, source) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    [
                        (row[0], row[1], row[2], row[3], row[4], row[5],
                         row[6], row[7], row[8], votes, source_label)
                        for row, votes, source_label in batch
                    ],
                )
            conn.executemany(
                "INSERT INTO xref_refs("
                "from_ordinal, from_chapter, from_verse, "
                "to_ordinal, to_ch1, to_v1, to_ordinal2, to_ch2, to_v2, "
                "votes, source) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                [
                    (row[0], row[1], row[2], row[3], row[4], row[5],
                     row[6], row[7], row[8], votes, CURATED_SOURCE)
                    for row, votes in curated
                ],
            )
        meta = {
            "schema_version": "1",
            "source_url": SOURCE_URL,
            "source_sha256": SOURCE_SHA256,
            "source_date": source_date,
            "licence": LICENCE,
            "attribution": ATTRIBUTION,
            "curated_licence": CURATED_LICENCE,
            "curated_attribution": CURATED_ATTRIBUTION,
            "generator": GENERATOR,
            "openbible_rows": str(kept),
            "filtered_negative_rows": str(filtered_negative),
            "curated_rows": str(len(curated)),
            "total_rows": str(kept + len(curated)),
            "cross_book_range_targets": str(cross_book_ranges),
        }
        with conn:
            conn.executemany(
                "INSERT INTO xref_meta(key, value) VALUES (?, ?)", meta.items()
            )
        quick = conn.execute("PRAGMA quick_check").fetchone()[0]
        if quick != "ok":
            raise SystemExit(f"quick_check failed: {quick}")
    finally:
        conn.close()

    elapsed = time.monotonic() - started
    size = args.out.stat().st_size
    print(
        f"Wrote {args.out} ({size:,} bytes in {elapsed:.1f}s): "
        f"{kept:,} openbible rows ({filtered_negative:,} negative filtered), "
        f"{len(curated):,} curated rows, "
        f"{cross_book_ranges:,} cross-book range targets."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
