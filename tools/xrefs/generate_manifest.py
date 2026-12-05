#!/usr/bin/env python3
"""Generate or verify the committed metadata manifest for the xref asset.

The manifest holds hashes, counts, licence and attribution - never references
in bulk. It lets a checkout detect a missing, stale, or tampered xref asset
without committing the (gitignored) SQLite file, and it carries the
attribution/source-date facts the CC BY 4.0 licence requires us to keep.

A sibling of ``tools/editions/generate_manifest.py``.

Usage:
    python3 tools/xrefs/generate_manifest.py
    python3 tools/xrefs/generate_manifest.py --check
"""

from __future__ import annotations

import argparse
import json
import sqlite3
import sys
from pathlib import Path

from xref_common import (
    ASSET_PATH,
    ATTRIBUTION,
    CURATED_ATTRIBUTION,
    CURATED_LICENCE,
    GENERATOR,
    LICENCE,
    MANIFEST_PATH,
    SOURCE_SHA256,
    SOURCE_URL,
    aggregate_sha256,
    schema_fingerprint,
    sha256_file,
)


def build_manifest(asset: Path) -> dict:
    if not asset.is_file():
        raise SystemExit(f"Missing asset {asset}. Run tools/xrefs/import_xrefs.py first.")
    with sqlite3.connect(f"file:{asset}?mode=ro", uri=True) as conn:
        meta = dict(conn.execute("SELECT key, value FROM xref_meta").fetchall())
        book_count = conn.execute("SELECT COUNT(*) FROM xref_books").fetchone()[0]
        openbible_rows = conn.execute(
            "SELECT COUNT(*) FROM xref_refs WHERE source = 'openbible'"
        ).fetchone()[0]
        curated_rows = conn.execute(
            "SELECT COUNT(*) FROM xref_refs WHERE source = 'curated'"
        ).fetchone()[0]
        user_version = conn.execute("PRAGMA user_version").fetchone()[0]

    total_rows = openbible_rows + curated_rows
    if int(meta.get("total_rows", "-1")) != total_rows:
        raise SystemExit("xref_meta total_rows disagrees with the actual row counts")
    digest = sha256_file(asset)
    entries = [(asset.name, digest)]
    return {
        "format": 1,
        "asset": asset.name,
        "source_url": SOURCE_URL,
        "source_sha256": SOURCE_SHA256,
        "source_date": meta["source_date"],
        "licence": LICENCE,
        "attribution": ATTRIBUTION,
        "curated_licence": CURATED_LICENCE,
        "curated_attribution": CURATED_ATTRIBUTION,
        "generator": GENERATOR,
        "book_count": book_count,
        "openbible_rows": openbible_rows,
        "curated_rows": curated_rows,
        "filtered_negative_rows": int(meta["filtered_negative_rows"]),
        "total_rows": total_rows,
        "cross_book_range_targets": int(meta["cross_book_range_targets"]),
        "bytes": asset.stat().st_size,
        "sha256": digest,
        "aggregate_sha256": aggregate_sha256(entries),
        "schema_fingerprint": schema_fingerprint(asset),
        "user_version": user_version,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    manifest = build_manifest(ASSET_PATH)
    rendered = json.dumps(manifest, indent=2, sort_keys=False) + "\n"

    if args.check:
        if not MANIFEST_PATH.is_file():
            print(f"Missing manifest: {MANIFEST_PATH}", file=sys.stderr)
            return 1
        if MANIFEST_PATH.read_text() != rendered:
            print(
                "xrefs: asset manifest drift against "
                f"{MANIFEST_PATH.name}. Regenerate only after reviewing the "
                "source change.",
                file=sys.stderr,
            )
            return 1
        print(
            f"xrefs: manifest OK ({manifest['total_rows']:,} rows: "
            f"{manifest['openbible_rows']:,} openbible + "
            f"{manifest['curated_rows']:,} curated; source date "
            f"{manifest['source_date']})."
        )
        return 0

    MANIFEST_PATH.write_text(rendered)
    print(
        f"Wrote {MANIFEST_PATH} ({manifest['total_rows']:,} rows, "
        f"{manifest['bytes']:,} bytes)."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
