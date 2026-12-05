#!/usr/bin/env python3
"""Read-only validation of the generated cross-reference asset (S1-07).

Checks that the generated ``xrefs.sqlite`` is internally consistent and
consistent with the app's expectations, and prints an APK size estimate.
Corpus-derived checks (ordinal agreement with books.position) run only when
the private Konkani corpus is present and are skipped otherwise.

Usage:
    python3 tools/xrefs/validate_xrefs.py
"""

from __future__ import annotations

import glob
import json
import sqlite3
import sys
from pathlib import Path

from xref_common import (
    ASSET_PATH,
    CURATED_PATH,
    EXPECTED_INDEXES,
    EXPECTED_TABLES,
    MANIFEST_PATH,
    REPO_ROOT,
    load_book_map,
    load_catalog_ids,
    load_curated,
    parse_ref,
    sha256_file,
)

DEUTEROCANON_OSIS = {"Tob", "Jdt", "Wis", "Sir", "Bar", "1Macc", "2Macc"}


def fail(message: str) -> None:
    print(f"FAIL {message}", file=sys.stderr)
    raise SystemExit(1)


def main() -> int:
    if not ASSET_PATH.is_file():
        print(f"Missing asset {ASSET_PATH}; nothing to validate.")
        return 0
    if not MANIFEST_PATH.is_file():
        fail(f"missing committed manifest {MANIFEST_PATH}")

    conn = sqlite3.connect(f"file:{ASSET_PATH}?mode=ro", uri=True)
    try:
        quick = conn.execute("PRAGMA quick_check").fetchone()[0]
        if quick != "ok":
            fail(f"quick_check: {quick}")

        tables = {
            row[0]
            for row in conn.execute(
                "SELECT name FROM sqlite_master WHERE type = 'table' "
                "AND name NOT LIKE 'sqlite_%'"
            )
        }
        for table in EXPECTED_TABLES:
            if table not in tables:
                fail(f"missing table {table}")
        indexes = {
            row[0]
            for row in conn.execute(
                "SELECT name FROM sqlite_master WHERE type = 'index'"
            )
        }
        for index in EXPECTED_INDEXES:
            if index not in indexes:
                fail(f"missing index {index}")

        books = conn.execute(
            "SELECT osis, book_id, ordinal, testament FROM xref_books "
            "ORDER BY ordinal"
        ).fetchall()
        if len(books) != 73:
            fail(f"xref_books has {len(books)} rows, expected 73")
        if [row[2] for row in books] != list(range(1, 74)):
            fail("xref_books ordinals are not 1..73")
        if not all(row[3] in ("old", "new") for row in books):
            fail("xref_books testament values are invalid")

        catalog_ids = load_catalog_ids()
        book_ids = {row[1] for row in books}
        if book_ids != catalog_ids:
            fail(
                "xref_books book_ids do not match BibleCatalog: "
                f"missing={sorted(catalog_ids - book_ids)} "
                f"extra={sorted(book_ids - catalog_ids)}"
            )
        if not all(row[1] == row[1].strip() and row[0] for row in books):
            fail("xref_books has blank osis or padded book_id")

        by_osis = {row[0]: row[2] for row in books}

        total = conn.execute("SELECT COUNT(*) FROM xref_refs").fetchone()[0]
        negative = conn.execute("SELECT COUNT(*) FROM xref_refs WHERE votes < 0").fetchone()[0]
        sources = {
            row[0]
            for row in conn.execute("SELECT DISTINCT source FROM xref_refs")
        }
        if negative != 0:
            fail(f"{negative} negative-vote rows survived the import")
        if sources != {"openbible", "curated"}:
            fail(f"unexpected source labels: {sorted(sources)}")

        orphan = conn.execute(
            "SELECT COUNT(*) FROM xref_refs r LEFT JOIN xref_books b "
            "ON r.from_ordinal = b.ordinal WHERE b.ordinal IS NULL"
        ).fetchone()[0]
        if orphan:
            fail(f"{orphan} refs have an unknown from-book")
        for column, label in (("to_ordinal", "to"), ("to_ordinal2", "to-end")):
            orphan = conn.execute(
                f"SELECT COUNT(*) FROM xref_refs r LEFT JOIN xref_books b "
                f"ON r.{column} = b.ordinal WHERE b.ordinal IS NULL"
            ).fetchone()[0]
            if orphan:
                fail(f"{orphan} refs have an unknown {label}-book")

        malformed = conn.execute(
            "SELECT COUNT(*) FROM xref_refs WHERE to_ordinal = to_ordinal2 AND "
            "(to_ch1 > to_ch2 OR (to_ch1 = to_ch2 AND to_v1 > to_v2))"
        ).fetchone()[0]
        if malformed:
            fail(f"{malformed} refs have an inverted within-book range")
        # Cross-book range direction is not comparable (the end book's
        # chapters are a different sequence); the 18 upstream rows were
        # verified forward during the S1-07 import.
        degenerate = conn.execute(
            "SELECT COUNT(*) FROM xref_refs WHERE to_ordinal = to_ordinal2 AND "
            "to_ch1 = to_ch2 AND to_v1 = to_v2"
        ).fetchone()[0]
        print(
            f"refs: {total:,} total, {negative} negative, "
            f"{degenerate:,} single-verse targets "
            f"({total - degenerate:,} multi-verse ranges)"
        )

        # Every OpenBible from-address book is in the 66-book canon.
        openbible_books = {
            row[0]
            for row in conn.execute(
                "SELECT DISTINCT b.osis FROM xref_refs r "
                "JOIN xref_books b ON r.from_ordinal = b.ordinal "
                "WHERE r.source = 'openbible'"
            )
        }
        if len(openbible_books) != 66:
            fail(f"openbible rows cover {len(openbible_books)} books, expected 66")
        if openbible_books & DEUTEROCANON_OSIS:
            fail("openbible rows unexpectedly reference a deuterocanonical book")

        # Spot references from the verified upstream sample.
        def ref_row(ref: str) -> tuple[int, int, int, int, int, int]:
            parsed = parse_ref(ref)
            assert parsed is not None
            return (
                by_osis[parsed[0]], parsed[1], parsed[2],
                by_osis[parsed[3]], parsed[4], parsed[5],
            )

        gen = ref_row("Gen.1.1")
        isa = ref_row("Isa.45.18")
        row = conn.execute(
            "SELECT votes FROM xref_refs WHERE from_ordinal = ? AND from_chapter = ? "
            "AND from_verse = ? AND to_ordinal = ? AND to_ch1 = ? AND to_v1 = ? "
            "AND source = 'openbible'",
            (gen[0], gen[1], gen[2], isa[3], isa[4], isa[5]),
        ).fetchone()
        if row is None:
            fail("spot ref Gen.1.1 -> Isa.45.18 is missing")
        print(f"spot ref Gen.1.1 -> Isa.45.18 present (votes {row[0]})")

        range_row = conn.execute(
            "SELECT COUNT(*) FROM xref_refs WHERE from_ordinal = ? AND "
            "to_ch1 <> to_ch2 AND source = 'openbible'",
            (gen[0],),
        ).fetchone()[0]
        if range_row == 0:
            fail("no range targets from Genesis; range handling would be untested")

        curated = conn.execute(
            "SELECT COUNT(*) FROM xref_refs WHERE source = 'curated'"
        ).fetchone()[0]
        curated_tsv_count = len(load_curated())
        if curated != curated_tsv_count:
            fail(f"asset has {curated} curated rows, TSV has {curated_tsv_count}")
        deut_curated = conn.execute(
            "SELECT COUNT(*) FROM xref_refs r JOIN xref_books b ON r.from_ordinal = b.ordinal "
            "WHERE r.source = 'curated' AND b.osis IN ('Tob','Jdt','Wis','Sir','Bar','1Macc','2Macc')"
        ).fetchone()[0]
        if deut_curated == 0:
            fail("no curated row originates from a deuterocanonical book")
        print(f"curated rows: {curated} (asset) vs {curated_tsv_count} (TSV)")

        counts = dict(conn.execute("SELECT key, value FROM xref_meta").fetchall())
        if int(counts["total_rows"]) != total:
            fail("xref_meta total_rows disagrees with the asset")
        for key in ("source_url", "source_date", "licence", "attribution",
                    "curated_licence", "curated_attribution"):
            if not counts.get(key):
                fail(f"xref_meta lacks {key}")
        print(f"meta: source date {counts['source_date']}, licence {counts['licence']}")
    finally:
        conn.close()

    # Manifest agreement (hash/bytes/counts).
    manifest = json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))
    if manifest["sha256"] != sha256_file(ASSET_PATH):
        fail("manifest sha256 disagrees with the asset")
    if manifest["bytes"] != ASSET_PATH.stat().st_size:
        fail("manifest bytes disagree with the asset")
    if manifest["total_rows"] != total:
        fail("manifest total_rows disagrees with the asset")
    print("manifest agrees with the asset")

    # Ordinals must equal the corpus's own books.position when the corpus exists.
    corpus_dir = REPO_ROOT / "app/src/main/assets/bible"
    corpus_files = sorted(glob.glob(str(corpus_dir / "*.sqlite")))
    if corpus_files:
        corpus_positions: dict[str, int] = {}
        for path in corpus_files:
            with sqlite3.connect(f"file:{path}?mode=ro", uri=True) as book_conn:
                book_id, position = book_conn.execute(
                    "SELECT id, position FROM books LIMIT 1"
                ).fetchone()
            corpus_positions[book_id] = position
        conn = sqlite3.connect(f"file:{ASSET_PATH}?mode=ro", uri=True)
        try:
            for book_id, ordinal in conn.execute(
                "SELECT book_id, ordinal FROM xref_books"
            ):
                if corpus_positions.get(book_id) not in (None, ordinal):
                    fail(
                        f"xref ordinal {ordinal} for {book_id} disagrees with "
                        f"corpus books.position {corpus_positions[book_id]}"
                    )
        finally:
            conn.close()
        print(f"ordinals agree with the corpus books.position ({len(corpus_files)} books)")
    else:
        print("corpus absent; ordinal/position agreement not checked")

    size_mb = ASSET_PATH.stat().st_size / (1024 * 1024)
    print(f"APK impact estimate: ~{size_mb:.1f} MiB for {ASSET_PATH.name}")
    print("validate_xrefs: OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
