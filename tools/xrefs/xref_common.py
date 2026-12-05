#!/usr/bin/env python3
"""Shared helpers for the cross-reference pipeline (S1-07).

The dataset is the OpenBible.info cross-reference table: 344,799 directional
verse-to-verse references with net community vote scores, licensed CC BY 4.0
(the header line stamps both the licence and the source date). The data covers
only the 66-book Protestant canon and is expressed in KJV/Hebrew versification.

This module mirrors the roles of ``tools/editions/edition_common.py``: paths,
pins, the reference parser, the asset schema, and the manifest primitives.
Tools in this directory never import from other tool directories.
"""

from __future__ import annotations

import hashlib
import json
import re
import sqlite3
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
TOOL_DIR = Path(__file__).resolve().parent
DATA_DIR = TOOL_DIR / "data"
RAW_TXT = DATA_DIR / "cross_references.txt"
SOURCE_ZIP = DATA_DIR / "cross-references.zip"
ASSET_PATH = REPO_ROOT / "app/src/main/assets/xrefs/xrefs.sqlite"
MANIFEST_PATH = TOOL_DIR / "xrefs-manifest.json"
MAP_PATH = TOOL_DIR / "osis_book_map.json"
CURATED_PATH = TOOL_DIR / "curated_deuterocanon.tsv"
CATALOG_KT = (
    REPO_ROOT
    / "app/src/main/java/com/biblia/povitrpustok/domain/model/BibleCatalog.kt"
)

SOURCE_URL = "https://a.openbible.info/data/cross-references.zip"
SOURCE_SHA256 = "bae14b4b409c00551173115e44c0376611739849a74f3837517a7792ec7141d9"
SOURCE_BYTES = 1_984_199
GENERATOR = "tools/xrefs/import_xrefs.py"

LICENCE = "CC-BY-4.0"
ATTRIBUTION = (
    "Cross-reference data from OpenBible.info "
    "(openbible.info/labs/cross-references), used under CC BY 4.0."
)
CURATED_LICENCE = "CC0-1.0"
CURATED_ATTRIBUTION = (
    "Deuterocanon cross-reference annotations curated by the PovitrPustok "
    "project, released under CC0 1.0."
)
CURATED_VOTES = 100
CURATED_SOURCE = "curated"
OPENBIBLE_SOURCE = "openbible"

# OSIS-style reference: Book.Ch.V, optionally Book.Ch.V-Book.Ch.V. The dataset
# uses only this shape; the parser rejects anything else.
REF_RE = re.compile(
    r"^([1-3]?[A-Za-z]+)\.(\d+)\.(\d+)"
    r"(?:-([1-3]?[A-Za-z]+)\.(\d+)\.(\d+))?$"
)
# The licence/date stamp rides on the header line's fourth tab field:
# "#www.openbible.info CC-BY 2026-11-30".
HEADER_STAMP_RE = re.compile(r"^#www\.openbible\.info CC-BY (\d{4}-\d{2}-\d{2})$")

SCHEMA = """
CREATE TABLE xref_books (
    osis TEXT PRIMARY KEY,
    book_id TEXT NOT NULL UNIQUE,
    ordinal INTEGER NOT NULL UNIQUE,
    testament TEXT NOT NULL
);
-- xref_refs has no rowid alias column and no foreign keys: every ordinal is
-- derived from the checked-in osis_book_map.json at import time, and
-- validate_xrefs.py re-checks orphans on all three ordinal columns. Indexes
-- are the size driver for 343k rows; S1-08 only indexes the from-side (the
-- reader panel query). The S1-09 reverse lookup ("referenced by") adds its
-- own index when that lane lands, at roughly 6 MiB per index side.
CREATE TABLE xref_refs (
    from_ordinal INTEGER NOT NULL,
    from_chapter INTEGER NOT NULL,
    from_verse INTEGER NOT NULL,
    votes INTEGER NOT NULL,
    to_ordinal INTEGER NOT NULL,
    to_ch1 INTEGER NOT NULL,
    to_v1 INTEGER NOT NULL,
    to_ordinal2 INTEGER NOT NULL,
    to_ch2 INTEGER NOT NULL,
    to_v2 INTEGER NOT NULL,
    source TEXT NOT NULL
);
-- to_ordinal/to_ordinal2 differ only for the 18 cross-book range targets;
-- single-verse targets have to_ordinal2 == to_ordinal and ch1==ch2, v1==v2.
CREATE INDEX idx_xref_refs_from
    ON xref_refs(from_ordinal, from_chapter, from_verse, votes DESC);
CREATE TABLE xref_meta (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);
"""

EXPECTED_TABLES = ("xref_books", "xref_refs", "xref_meta")
EXPECTED_INDEXES = ("idx_xref_refs_from",)


def parse_ref(text: str) -> tuple[str, int, int, int, int, int] | None:
    """Parse an OSIS-style reference into (book, ch1, v1, book2, ch2, v2).

    A single verse yields (book, ch, v, book, ch, v). Returns None when the
    text is not a reference the dataset may contain.
    """
    match = REF_RE.match(text)
    if not match:
        return None
    book, ch1, v1 = match.group(1), int(match.group(2)), int(match.group(3))
    if match.group(4):
        book2, ch2, v2 = match.group(4), int(match.group(5)), int(match.group(6))
    else:
        book2, ch2, v2 = book, ch1, v1
    return book, ch1, v1, book2, ch2, v2


def source_date_from_header(header_line: str) -> str | None:
    """Extract the upstream source date from the dataset header line."""
    for field in header_line.split("\t"):
        match = HEADER_STAMP_RE.match(field.strip())
        if match:
            return match.group(1)
    return None


def load_book_map(path: Path = MAP_PATH) -> list[dict]:
    """Load and validate the checked-in OSIS -> books.id map."""
    with path.open("r", encoding="utf-8") as handle:
        document = json.load(handle)
    if document.get("format") != 1:
        raise SystemExit(f"{path}: unsupported map format {document.get('format')!r}")
    books = document.get("books", [])
    ordinals = [entry["ordinal"] for entry in books]
    book_ids = [entry["book_id"] for entry in books]
    osises = [entry["osis"] for entry in books]
    if len(books) != 73:
        raise SystemExit(f"{path}: {len(books)} books, expected 73")
    if sorted(ordinals) != list(range(1, 74)):
        raise SystemExit(f"{path}: ordinals must be exactly 1..73")
    if len(set(book_ids)) != len(book_ids) or len(set(osises)) != len(osises):
        raise SystemExit(f"{path}: duplicate book_id or osis entry")
    if any(not entry["testament"] in ("old", "new") for entry in books):
        raise SystemExit(f"{path}: testament must be 'old' or 'new'")
    return books


def load_catalog_ids(path: Path = CATALOG_KT) -> set[str]:
    """Parse the 73 BibleBook ids from BibleCatalog.kt (edition_common-style)."""
    ids = set(re.findall(r'BibleBook\(\s*id\s*=\s*"([^"]+)"', path.read_text(encoding="utf-8")))
    if len(ids) != 73:
        raise SystemExit(f"{path}: parsed {len(ids)} book ids, expected 73")
    return ids


def load_curated(path: Path = CURATED_PATH) -> list[tuple[tuple[int, int, int, int, int, int, int, int, int], int]]:
    """Load curated deuterocanon rows as ((f_ord, fc, fv, t_ord, c1, v1, t_ord2, c2, v2), votes).

    Each row must involve at least one deuterocanonical book on one side.
    """
    import csv

    books = load_book_map()
    by_osis = {entry["osis"]: entry for entry in books}
    deuterocanon = {"Tob", "Jdt", "Wis", "Sir", "Bar", "1Macc", "2Macc"}
    rows: list[tuple[tuple[int, int, int, int, int, int, int, int], int]] = []
    with path.open("r", encoding="utf-8", newline="") as handle:
        reader = csv.reader(handle, delimiter="\t")
        header = next(reader)
        if header[:3] != ["from_ref", "to_ref", "votes"]:
            raise SystemExit(f"{path}: unexpected header {header[:3]}")
        for line_no, fields in enumerate(reader, start=2):
            if not fields or all(not cell.strip() for cell in fields):
                continue
            if fields[0].lstrip().startswith("#"):
                continue
            if len(fields) < 2:
                raise SystemExit(f"{path}:{line_no}: need at least from_ref and to_ref")
            votes = int(fields[2]) if len(fields) > 2 and fields[2].strip() else CURATED_VOTES
            source = parse_ref(fields[0].strip())
            target = parse_ref(fields[1].strip())
            if source is None or target is None:
                raise SystemExit(f"{path}:{line_no}: unparseable reference")
            if source[0] not in by_osis or source[3] not in by_osis:
                raise SystemExit(f"{path}:{line_no}: unknown OSIS book in {fields[0]!r}")
            if target[0] not in by_osis or target[3] not in by_osis:
                raise SystemExit(f"{path}:{line_no}: unknown OSIS book in {fields[1]!r}")
            if not ({source[0], source[3]} & deuterocanon or {target[0], target[3]} & deuterocanon):
                raise SystemExit(
                    f"{path}:{line_no}: curated rows must involve a deuterocanonical book"
                )
            s = by_osis[source[0]]
            t = by_osis[target[0]]
            t2 = by_osis[target[3]]
            rows.append(
                (
                    (
                        s["ordinal"], source[1], source[2],
                        t["ordinal"], target[1], target[2],
                        t2["ordinal"], target[4], target[5],
                    ),
                    votes,
                )
            )
    return rows


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def schema_fingerprint(database: Path) -> str:
    """Same fingerprint algorithm as tools/corpus/generate_manifest.py."""
    parts: list[str] = []
    with sqlite3.connect(f"file:{database}?mode=ro", uri=True) as conn:
        tables = [
            row[0]
            for row in conn.execute(
                "SELECT name FROM sqlite_master "
                "WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name"
            )
        ]
        for table in tables:
            columns = conn.execute(f'PRAGMA table_info("{table}")').fetchall()
            for cid, name, col_type, notnull, default, pk in columns:
                parts.append(f"{table}:{cid}:{name}:{col_type}:{notnull}:{default}:{pk}")
    return hashlib.sha256("\n".join(parts).encode()).hexdigest()


def aggregate_sha256(entries: list[tuple[str, str]]) -> str:
    """Same aggregate formula as the corpus/editions manifests."""
    joined = "".join(f"{name}:{digest}\n" for name, digest in sorted(entries))
    return hashlib.sha256(joined.encode()).hexdigest()
