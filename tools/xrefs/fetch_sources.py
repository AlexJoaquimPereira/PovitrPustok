#!/usr/bin/env python3
"""Download and verify the OpenBible.info cross-reference dataset (S1-07).

Source: https://a.openbible.info/data/cross-references.zip - the official
download behind openbible.info/labs/cross-references/. The archive holds one
tab-separated table of 344,799 directional references with vote scores,
licensed CC BY 4.0; the header line stamps the licence and the source date.

The download is pinned by SHA-256; a mismatch aborts without touching the
existing file. The zip lands in ``tools/xrefs/data/cross-references.zip`` and
is unzipped to ``cross_references.txt``, both gitignored: they are
reproducible from the pinned URL + hash.

Usage:
    python3 tools/xrefs/fetch_sources.py
    python3 tools/xrefs/fetch_sources.py --force   # re-download a valid file
"""

from __future__ import annotations

import argparse
import os
import sys
import tempfile
import urllib.request
import zipfile
from pathlib import Path

from xref_common import (
    DATA_DIR,
    RAW_TXT,
    SOURCE_BYTES,
    SOURCE_SHA256,
    SOURCE_URL,
    SOURCE_ZIP,
    sha256_file,
)

CHUNK = 1024 * 1024
USER_AGENT = "PovitrPustok-xref-fetcher/1.0 (+https://github.com/povitrpustok)"


def download(url: str, destination: Path) -> None:
    """Download to a temp file next to the target, then rename."""
    destination.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(
        dir=str(destination.parent), prefix=destination.name + ".", suffix=".part"
    )
    try:
        with os.fdopen(fd, "wb") as output, urllib.request.urlopen(
            urllib.request.Request(url, headers={"User-Agent": USER_AGENT}),
            timeout=120,
        ) as response:
            for block in iter(lambda: response.read(CHUNK), b""):
                output.write(block)
        os.replace(temp_name, destination)
    except BaseException:
        Path(temp_name).unlink(missing_ok=True)
        raise


def extract_zip(archive: Path, destination: Path) -> None:
    """Unzip the single cross_references.txt entry from the archive."""
    with zipfile.ZipFile(archive) as bundle:
        names = bundle.namelist()
        if "cross_references.txt" not in names:
            raise SystemExit(f"{archive}: no cross_references.txt entry in {names}")
        destination.parent.mkdir(parents=True, exist_ok=True)
        bundle.extract("cross_references.txt", destination.parent)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--force", action="store_true", help="Re-download a valid file")
    args = parser.parse_args()

    DATA_DIR.mkdir(parents=True, exist_ok=True)

    valid = False
    downloaded = False
    if SOURCE_ZIP.is_file() and SOURCE_ZIP.stat().st_size == SOURCE_BYTES:
        digest = sha256_file(SOURCE_ZIP)
        if digest == SOURCE_SHA256:
            valid = True
        else:
            print(
                f"Existing {SOURCE_ZIP.name} hash mismatch ({digest[:12]}…); "
                "re-downloading.",
                file=sys.stderr,
            )

    if not valid or args.force:
        print(f"Downloading {SOURCE_URL} …")
        download(SOURCE_URL, SOURCE_ZIP)
        downloaded = True
        digest = sha256_file(SOURCE_ZIP)
        if digest != SOURCE_SHA256:
            SOURCE_ZIP.unlink(missing_ok=True)
            print(
                f"Download hash mismatch: expected {SOURCE_SHA256}, got {digest}",
                file=sys.stderr,
            )
            return 1

    # Re-extract whenever the archive was (re-)downloaded so a stale
    # cross_references.txt from the old zip can never survive alongside the
    # new one; otherwise extract only when the text file is missing.
    if downloaded or args.force or not RAW_TXT.is_file():
        extract_zip(SOURCE_ZIP, RAW_TXT)
    if not RAW_TXT.is_file():
        print(f"Missing {RAW_TXT} after extraction", file=sys.stderr)
        return 1

    print(f"OK: {SOURCE_ZIP.name} ({SOURCE_ZIP.stat().st_size:,} bytes) and "
          f"{RAW_TXT.name} ({RAW_TXT.stat().st_size:,} bytes).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
