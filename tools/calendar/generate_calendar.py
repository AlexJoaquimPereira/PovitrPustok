#!/usr/bin/env python3
"""Generate the 2027 Goa & Daman calendar pack from the extracted Ordo facts.

Applies the hand-curated Goan particular-calendar overlay, adds seasons and
source/verified flags, checks required rows and writes the pack payload and
manifest. ``--check`` regenerates in memory and fails if the committed pack
files have drifted.

Usage:
    python3 tools/calendar/generate_calendar.py
    python3 tools/calendar/generate_calendar.py --check
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from datetime import date, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from calendar_common import liturgical_season  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "tools/calendar/sources/india-2027.json"
PACK_ID = "goa-calendar-2027"
PACK_DIR = ROOT / "app/src/main/assets/packs" / PACK_ID
CALENDAR_FILE = PACK_DIR / "calendar.json"
MANIFEST_FILE = PACK_DIR / "manifest.json"
PACK_VERSION = "2027.1"
EXPIRY = "2027-12-31"
ATTRIBUTION = (
    "Calendar dates and reading references compiled from the CCBI Liturgical "
    "Calendar (Ordo) 2027 and the Archdiocese of Goa and Daman particular "
    "calendar; no Lectionary or Missal text is reproduced."
)


def r(reading_type: str, reference: str) -> dict[str, str]:
    return {"type": reading_type, "reference": reference}


def readings(*entries: tuple[str, str]) -> list[dict[str, str]]:
    return [r(kind, reference) for kind, reference in entries]


# Goa & Daman particular calendar (fixed month/day). A collision with Sunday
# raises below until the year-specific precedence/transfer rules are encoded.
GOA_OVERLAY: dict[tuple[int, int], dict] = {
    (1, 16): {
        "celebration": "Saint Joseph Vaz, Patron of the Archdiocese",
        "rank": "SOLEMNITY",
        "colour": "WHITE",
        "readings": readings(
            ("FIRST_READING", "Jeremiah 1:4-10"),
            ("RESPONSORIAL_PSALM", "Psalm 112:1-2, 3-4, 5-6"),
            ("SECOND_READING", "1 Corinthians 9:19-23"),
            ("GOSPEL", "Luke 10:1-9"),
        ),
    },
    (2, 4): {
        "celebration": "Saint John de Britto, Martyr",
        "rank": "FEAST",
        "colour": "RED",
        "readings": readings(
            ("FIRST_READING", "1 Corinthians 9:19-27"),
            ("RESPONSORIAL_PSALM", "Psalm 68:27-29, 32-34a, 34b-35d"),
            ("GOSPEL", "John 12:20-32"),
        ),
    },
    (2, 6): {
        "celebration": "Dedication of the Cathedral",
        "rank": "FEAST",
        "colour": "WHITE",
        "readings": readings(
            ("FIRST_READING", "Isaiah 56:1, 6-7"),
            ("RESPONSORIAL_PSALM", "Psalm 84:2-4, 9-10"),
            ("SECOND_READING", "Ephesians 2:19-22"),
            ("GOSPEL", "John 2:13-22"),
        ),
    },
    (7, 3): {
        "celebration": "Saint Thomas, Apostle of India",
        "rank": "SOLEMNITY",
        "colour": "RED",
        "readings": readings(
            ("FIRST_READING", "Acts 10:24-35"),
            ("RESPONSORIAL_PSALM", "Psalm 42:2-3; 43:3-4"),
            ("SECOND_READING", "1 Peter 1:3-9"),
            ("GOSPEL", "John 20:24-29"),
        ),
    },
    (7, 27): {
        "celebration": "Blessed Rudolph Acquaviva and Companions, Priests and Martyrs",
        "rank": "MEMORIAL",
        "colour": "RED",
        "readings": [],
        "readingsUnavailable": True,
    },
    (10, 1): {
        "celebration": "Saint Therese of the Child Jesus, Virgin and Doctor, Joint Principal Patroness of the Missions",
        "rank": "SOLEMNITY",
        "colour": "WHITE",
        "readings": readings(
            ("FIRST_READING", "Isaiah 66:10-14c"),
            ("RESPONSORIAL_PSALM", "Psalm 131:1-2, 3"),
            ("SECOND_READING", "1 Corinthians 7:25-35"),
            ("GOSPEL", "Matthew 18:1-5"),
        ),
    },
    (11, 25): {
        "celebration": "Saint Catherine of Alexandria, Virgin and Martyr",
        "rank": "MEMORIAL",
        "colour": "RED",
        "readings": readings(
            ("FIRST_READING", "Wisdom 3:1-9"),
            ("RESPONSORIAL_PSALM", "Psalm 126:1-2ab, 2cd-3, 4-5, 6"),
            ("SECOND_READING", "2 Corinthians 10:17-11:2"),
            ("GOSPEL", "Matthew 10:28-33"),
        ),
    },
    (11, 27): {
        "celebration": "The Holy Crucifix",
        "rank": "MEMORIAL",
        "colour": "RED",
        "readings": readings(
            ("FIRST_READING", "Numbers 21:4b-9"),
            ("RESPONSORIAL_PSALM", "Psalm 78:1-2, 34-35, 36-37, 38"),
            ("GOSPEL", "John 3:13-17"),
        ),
    },
    (12, 3): {
        "celebration": "Saint Francis Xavier, Patron of India, Priest",
        "rank": "SOLEMNITY",
        "colour": "WHITE",
        "readings": readings(
            ("FIRST_READING", "Jeremiah 1:4-9"),
            ("RESPONSORIAL_PSALM", "Psalm 71:1-2, 5-6, 8-9, 14-15ab"),
            ("SECOND_READING", "2 Corinthians 4:7-15"),
            ("GOSPEL", "Luke 10:1-16"),
        ),
    },
}

VALID_COLOURS = {"PURPLE", "WHITE", "GREEN", "RED", "ROSE"}
VALID_RANKS = {
    "SUNDAY",
    "SOLEMNITY",
    "FEAST",
    "MEMORIAL",
    "FERIA",
    "TRIDUUM",
    "COMMEMORATION",
}


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def build_pack(source: dict) -> dict:
    days = source["days"]
    required_dates = []
    cursor = date.fromisoformat(source["covers"]["from"])
    last = date.fromisoformat(source["covers"]["to"])
    while cursor <= last:
        required_dates.append(cursor)
        cursor += timedelta(days=1)
    if len(days) != len(required_dates):
        raise SystemExit(
            f"source has {len(days)} days, expected {len(required_dates)}"
        )
    if [day["date"] for day in days] != [d.isoformat() for d in required_dates]:
        raise SystemExit("source days are not contiguous and ordered")

    out_days = []
    overlay_seen: set[tuple[int, int]] = set()
    for raw in days:
        current_date = date.fromisoformat(raw["date"])
        season = liturgical_season(current_date)
        day = {
            "date": raw["date"],
            "season": season,
            "colour": raw["colour"],
            "rank": raw["rank"],
            "celebration": raw["celebration"],
            "readings": raw["readings"],
            "source": source["source"],
            "verified": True,
        }
        key = (current_date.month, current_date.day)
        overlay = GOA_OVERLAY.get(key)
        if overlay:
            if current_date.weekday() == 6:
                raise SystemExit(
                    f"Goa overlay date {raw['date']} falls on Sunday; "
                    "encode the precedence/transfer rule for this year before generating"
                )
            day = {
                "date": raw["date"],
                "season": season,
                "colour": overlay["colour"],
                "rank": overlay["rank"],
                "celebration": overlay["celebration"],
                "readings": overlay["readings"],
                "source": "goa-overlay",
                "verified": True,
            }
            if overlay.get("readingsUnavailable"):
                day["readingsUnavailable"] = True
            overlay_seen.add(key)
        if day["colour"] not in VALID_COLOURS:
            raise SystemExit(f"invalid colour {day['colour']} on {day['date']}")
        if day["rank"] not in VALID_RANKS:
            raise SystemExit(f"invalid rank {day['rank']} on {day['date']}")
        if not day["celebration"]:
            raise SystemExit(f"empty celebration on {day['date']}")
        if not day["readings"] and not day.get("readingsUnavailable"):
            raise SystemExit(f"empty readings without unavailable flag on {day['date']}")
        out_days.append(day)

    missing_overlay = set(GOA_OVERLAY) - overlay_seen
    if missing_overlay:
        raise SystemExit(f"Goa overlay dates missing from source: {sorted(missing_overlay)}")

    pack = {
        "schemaVersion": 1,
        "calendarId": "goa-daman",
        "title": "Goa and Daman liturgical calendar 2027",
        "locale": "en-IN",
        "year": source["year"],
        "covers": source["covers"],
        "sources": [
            {
                "id": source["source"],
                "title": "2027 Liturgical Calendar (CCBI Ordo)",
                "publisher": source["sourceDocument"]["publisher"],
                "url": source["sourceDocument"]["url"],
                "sha256": source["sourceDocument"]["sha256"],
            },
            {
                "id": "goa-overlay",
                "title": "Goa and Daman particular-calendar overlay",
                "note": "Project-compiled dates, ranks, colours and reading references; no source prose reproduced.",
            },
        ],
        "days": out_days,
    }
    validate_pack(pack)
    return pack


def by_date(pack: dict) -> dict[str, dict]:
    return {day["date"]: day for day in pack["days"]}


def validate_pack(pack: dict) -> None:
    days = by_date(pack)
    if len(days) != len(pack["days"]) or len(days) != 398:
        raise SystemExit("calendar must have 398 unique days")

    # Required Goan celebrations.
    expected = {
        "2026-12-03": ("SOLEMNITY", "WHITE", 4),
        "2027-01-16": ("SOLEMNITY", "WHITE", 4),
        "2027-02-04": ("FEAST", "RED", 3),
        "2027-02-06": ("FEAST", "WHITE", 4),
        "2027-07-03": ("SOLEMNITY", "RED", 4),
        "2027-07-27": ("MEMORIAL", "RED", 0),
        "2027-10-01": ("SOLEMNITY", "WHITE", 4),
        "2027-11-25": ("MEMORIAL", "RED", 4),
        "2027-11-27": ("MEMORIAL", "RED", 3),
        "2027-12-03": ("SOLEMNITY", "WHITE", 4),
    }
    for iso, (rank, colour, count) in expected.items():
        day = days[iso]
        if day["rank"] != rank or day["colour"] != colour:
            raise SystemExit(f"{iso}: expected {rank}/{colour}, got {day['rank']}/{day['colour']}")
        if day["source"] != "goa-overlay":
            raise SystemExit(f"{iso}: missing Goa overlay source")
        if len(day["readings"]) != count:
            raise SystemExit(f"{iso}: expected {count} readings, got {len(day['readings'])}")
        if iso == "2027-07-27":
            if not day.get("readingsUnavailable"):
                raise SystemExit("2027-07-27 must mark readings unavailable")
        else:
            if day.get("readingsUnavailable"):
                raise SystemExit(f"{iso}: unexpected readingsUnavailable")

    # Ascension is kept on its transferred Sunday with its readings. The 2027
    # Ordo uses the Year B set (Ephesians 4:1-13, not the Year A Eph 1:17-23).
    ascension = days["2027-05-09"]
    if ascension["celebration"] != "The Ascension of the Lord":
        raise SystemExit("2027-05-09 must be the Ascension of the Lord")
    expected_ascension = [
        "Acts 1:1-11",
        "Psalm 47:2-3, 6-7, 8-9",
        "Ephesians 4:1-13",
        "Mark 16:15-20",
    ]
    if [reading["reference"] for reading in ascension["readings"]] != expected_ascension:
        raise SystemExit("2027-05-09 must keep the full Ascension Sunday readings")

    # No US Thanksgiving day may leak into the Goan calendar.
    for day in pack["days"]:
        if "Thanksgiving" in day["celebration"]:
            raise SystemExit(f"US Thanksgiving leaked into {day['date']}")

    # Every season agrees with the calendar rules.
    for day in pack["days"]:
        expected_season = liturgical_season(date.fromisoformat(day["date"]))
        if day["season"] != expected_season:
            raise SystemExit(
                f"{day['date']}: season {day['season']} != {expected_season}"
            )


def render_manifest(calendar_bytes: bytes) -> str:
    manifest = {
        "id": PACK_ID,
        "type": "calendar",
        "version": PACK_VERSION,
        "locale": "en-IN",
        "licence": "CC0-1.0",
        "attribution": ATTRIBUTION,
        "territory": ["IN"],
        "expiry": EXPIRY,
        "checksum": {"calendar.json": sha256_hex(calendar_bytes)},
        "files": ["calendar.json"],
    }
    return json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check",
        action="store_true",
        help="verify the committed pack matches a fresh generation",
    )
    args = parser.parse_args()

    source = json.loads(SOURCE.read_text(encoding="utf-8"))
    pack = build_pack(source)
    calendar_text = json.dumps(pack, ensure_ascii=False, indent=2) + "\n"
    calendar_bytes = calendar_text.encode("utf-8")
    manifest_text = render_manifest(calendar_bytes)

    if args.check:
        if not CALENDAR_FILE.is_file() or CALENDAR_FILE.read_text(encoding="utf-8") != calendar_text:
            raise SystemExit(f"{CALENDAR_FILE} is stale; regenerate the pack")
        if not MANIFEST_FILE.is_file() or MANIFEST_FILE.read_text(encoding="utf-8") != manifest_text:
            raise SystemExit(f"{MANIFEST_FILE} is stale; regenerate the pack")
        print("calendar pack is up to date")
        return 0

    PACK_DIR.mkdir(parents=True, exist_ok=True)
    CALENDAR_FILE.write_text(calendar_text, encoding="utf-8")
    MANIFEST_FILE.write_text(manifest_text, encoding="utf-8")
    print(f"wrote {CALENDAR_FILE.relative_to(ROOT)} ({len(calendar_bytes)} bytes)")
    print(f"wrote {MANIFEST_FILE.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
