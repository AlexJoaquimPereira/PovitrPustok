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
PACK_VERSION = "2027.3"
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

# Corpus-compatible reading references (2027.2, 2026-12-20 resolution sweep).
#
# The Ordo/lectionary cites Psalms with their superscriptions counted and Joel
# by the Vulgate chapter numbering, while the app's Konkani corpus omits Psalm
# superscriptions and follows the four-chapter Joel numbering; a few corpus
# chapters also merge or split verse labels. These are 70 of the 71 base-day
# references that failed the 398-day real-corpus resolver sweep, mapped to the
# closest resolvable corpus labels while preserving the reading's scope where
# the corpus allows it; the 71st (22 Sep bare "13:") is corrected to Tobit 13
# at import. Goan overlay references are already corpus-compatible and are not
# listed.
#
# Psalms 51 and 54 are the only -2 maps: the Ordo/lectionary counts their
# two-verse superscriptions before the first content verse (their citations
# start at 3 / 3-4), while the corpus starts at the first content verse as
# label 1; all other mapped Psalms have a one-verse title offset (or none).
# Esther 4:17m-z is a documented substitute anchor: the corpus holds the
# appointed Addition B prayer fragments as 10 rows all labelled verse 17, so
# the resolver cannot start there (AmbiguousVerse); Esther 4:1-17 is the
# nearest resolvable passage and includes those rows. Romans 1:1's corpus row
# is mislabelled 7 at position 0, so 1:2-7 is the tightest resolvable range.
CORPUS_REFERENCE_MAP: dict[str, str] = {
    # Psalms: remove the NAB title offset, and merge/split verse labels so
    # the resolver's start verse is unique.
    "Psalm 4:2, 4, 7, 9": "Psalm 4:1, 3, 6, 8",
    "Psalm 7:2-3, 9bc-10, 11-12": "Psalm 7:1-2, 8-12",
    "Psalm 13:4-5, 6-7": "Psalm 13:3-5",
    "Psalm 13:6, 7a": "Psalm 13:5",
    "Psalm 18:2-3a, 3bc-4, 47 and 51ab": "Psalm 18:1-3, 46, 50",
    "Psalm 19:8, 9, 10, 15": "Psalm 19:7-9, 14",
    "Psalm 22:26b-27, 28 and 30, 31-32": "Psalm 22:25-27, 29-31",
    "Psalm 25:2-3, 4-5ab, 6 and 7cd, 8-9": "Psalm 25:2-9",
    "Psalm 25:4-5ab, 6 and 7bc, 8-9": "Psalm 25:4-9",
    "Psalm 25:4-5ab, 6 and 7cd, 8-9": "Psalm 25:4-9",
    "Psalm 30:2 and 4, 5-6, 11-12a and 13b": "Psalm 30:1, 3-5, 10-12",
    "Psalm 30:2 and 4, 5-6, 11-12a, 13b": "Psalm 30:1, 3-5, 10-12",
    "Psalm 31:2 and 6, 12-13, 15-16, 17 and 25": "Psalm 31:1, 5, 11-12, 14-16, 24",
    "Psalm 34:17-18, 19-20, 21 and 23": "Psalm 34:16-20, 22",
    "Psalm 34:2-3, 16-17, 18-19, 20-21, 22-23": "Psalm 34:1-2, 15-22",
    "Psalm 34:2-3, 6-7, 17-18, 19 and 23": "Psalm 34:1-2, 5-6, 16-18, 22",
    "Psalm 40:2 and 4ab, 7-8a, 8b-9, 10": "Psalm 40:1, 3, 6-9",
    "Psalm 40:5, 7-8a, 8b-9, 10": "Psalm 40:4, 6-9",
    "Psalm 40:7-8a, 8b-9, 10, 11": "Psalm 40:6-10",
    "Psalm 40:7-8a, 8b-9, 10, 17": "Psalm 40:6-9, 16",
    "Psalm 46:2-3, 5-6, 8-9": "Psalm 46:1-2, 4-5, 7-8",
    "Psalm 47:2-3, 8-9, 10": "Psalm 47:1-2, 7-8, 9",
    "Psalm 50:8-9, 16bc-17, 21 and 23": "Psalm 50:8-9, 16-17, 20-23",
    "Psalm 51:3-4, 18-19, 20-21ab": "Psalm 51:1-2, 16-19",
    "Psalm 52:10, 11": "Psalm 52:8-9",
    "Psalm 54:3-4, 5, 6 and 8": "Psalm 54:1-4, 6",
    "Psalm 54:3-4, 6 and 8": "Psalm 54:1-2, 4, 6",
    "Psalm 57:8-9, 10-12": "Psalm 57:7-11",
    "Psalm 67:2-3, 5, 6 and 8": "Psalm 67:1-2, 4-5, 7",
    "Psalm 67:2-3, 5, 7-8": "Psalm 67:1-2, 4, 6-7",
    "Psalm 68:29-30, 33-35a, 35b-36c": "Psalm 68:27-29, 32-35",
    "Psalm 81:12-13, 14-15, 16-17": "Psalm 81:11-16",
    "Psalm 81:6c-8a, 8bc-9, 10-11ab, 14 and 17": "Psalm 81:5-10, 13, 16",
    "Psalm 85:8 and 10, 11-12, 13-14": "Psalm 85:7, 9-13",
    "Psalm 85:9, 11-12, 13-14": "Psalm 85:8, 10-13",
    "Psalm 85:9ab and 10, 11-12, 13-14": "Psalm 85:8-13",
    "Psalm 85:9ab, 10, 11-12, 13-14": "Psalm 85:8-13",
    "Psalm 92:2-3, 13-14, 15-16": "Psalm 92:2, 12-15",
    "Psalm 96:1 and 3, 4-5, 11-12, 13": "Psalm 96:1, 3-5, 11-13",
    "Psalm 96:1-2, 11-12, 13": "Psalm 96:1-2, 11-13",
    "Psalm 98:1, 7-8, 9": "Psalm 98:1, 7-9",
    "Psalm 102:16-18, 19-21, 22-23, 29": "Psalm 102:15-22, 28",
    "Psalm 103:1-2, 13-14, 17-18a": "Psalm 103:1-2, 13-14, 16-18",
    "Psalm 103:13-14, 15-16, 17-18a": "Psalm 103:13-18",
    "Psalm 106:19-20, 21-22, 23": "Psalm 106:19-23",
    "Psalm 106:6-7ab, 13-14, 21-22, 23": "Psalm 106:6-7, 13-14, 20-23",
    "Psalm 128:1-2, 3, 4, 5": "Psalm 128:1-5",
    "Psalm 146:1b-2, 5-6ab, 6c-7, 8-9a": "Psalm 146:1-2, 5-9",
    "Psalm 146:5-6ab, 6c-7, 8-9a, 9bc-10": "Psalm 146:5-10",
    "Psalm 146:6c-7, 8-9a, 9bc-10": "Psalm 146:6-10",
    # Non-Psalm corpus gaps/label merges.
    "1 Timothy 6:2c-12": "1 Timothy 6:1-12",
    "2 Corinthians 12:1-10": "2 Corinthians 12:2-10",
    "Acts 15:1-6": "Acts 15:3-6",
    "Acts 2:1-11": "Acts 2:3-11",
    "Acts 4:1-12": "Acts 4:3-12",
    "Acts 7:51-8:1a": "Acts 7:51-8:3",
    "Acts 8:1b-8": "Acts 8:3-8",
    "Daniel 3:75, 76, 77, 78, 79, 80, 81": "Daniel 3:75-81",
    "Esther 4:17m, 17o-17q, 17x-17z": "Esther 4:1-17",
    "Genesis 32:23-33": "Genesis 32:23-32",
    "Jeremiah 17:5-10": "Jeremiah 17:5-9",
    "Jeremiah 31:7-9": "Jeremiah 31:8-9",
    "Joel 3:12-21": "Joel 4:12-21",
    "Jonah 1:1-17; 2:1, 10": "Jonah 1:1-16; 2:1, 10",
    "Luke 1:69-70, 71-72, 73-75": "Luke 1:69-75",
    "Luke 2:22-35": "Luke 2:21-35",
    "Luke 2:22-40": "Luke 2:21-40",
    "Mark 11:11-26": "Mark 11:11-25",
    "Matthew 6:1-6, 16-18": "Matthew 6:1-6, 16-17",
    "Romans 1:1-7": "Romans 1:2-7",
}


def corpus_readings(entries: list[dict[str, str]]) -> list[dict[str, str]]:
    """Map each reading reference to its corpus-compatible form."""
    return [
        {
            "type": entry["type"],
            "reference": CORPUS_REFERENCE_MAP.get(entry["reference"], entry["reference"]),
        }
        for entry in entries
    ]


VALID_COLOURS = {"PURPLE", "WHITE", "GREEN", "RED", "BLACK", "ROSE"}
# Liturgical-colour overrides applied after the Ordo extraction and Goa overlay.
# Owner request 2026-12-20: keep Good Friday and All Souls' Day black in line
# with the pre-Vatican II convention, and keep Gaudete (Third Sunday of Advent)
# and Laetare (Fourth Sunday of Lent) rose. These are deliberate content
# decisions, not claims about the colours printed in the 2027 Ordo.
COLOUR_OVERRIDES: dict[date, str] = {
    date(2027, 3, 26): "BLACK",  # Good Friday
    date(2027, 11, 2): "BLACK",  # All Souls' Day
    date(2026, 12, 13): "ROSE",  # Gaudete Sunday (Advent 2026)
    date(2027, 3, 7): "ROSE",  # Laetare Sunday (Lent 2027)
    date(2027, 12, 12): "ROSE",  # Gaudete Sunday (Advent 2027)
}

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
    source_refs = {reading["reference"] for day in days for reading in day["readings"]}
    stale_map_keys = sorted(set(CORPUS_REFERENCE_MAP) - source_refs)
    if stale_map_keys:
        raise SystemExit(f"CORPUS_REFERENCE_MAP has unused key(s): {stale_map_keys}")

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
            "readings": corpus_readings(raw["readings"]),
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
                "readings": corpus_readings(overlay["readings"]),
                "source": "goa-overlay",
                "verified": True,
            }
            if overlay.get("readingsUnavailable"):
                day["readingsUnavailable"] = True
            overlay_seen.add(key)
        override_colour = COLOUR_OVERRIDES.get(current_date)
        if override_colour is not None:
            day["colour"] = override_colour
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

    # Owner-requested colour overrides: black for Good Friday and All Souls'
    # Day, rose for Gaudete (Third Sunday of Advent) and Laetare (Fourth Sunday
    # of Lent) Sundays.
    for iso, celebration, expected_colour in (
        ("2027-03-26", "Good Friday of the Passion of the Lord", "BLACK"),
        ("2027-11-02", "The Commemoration of All the Faithful Departed (All Souls' Day)", "BLACK"),
        ("2026-12-13", "Third Sunday of Advent", "ROSE"),
        ("2027-03-07", "Fourth Sunday of Lent", "ROSE"),
        ("2027-12-12", "Third Sunday of Advent", "ROSE"),
    ):
        day = days[iso]
        if day["celebration"] != celebration:
            raise SystemExit(f"{iso}: unexpected celebration {day['celebration']!r}")
        if day["colour"] != expected_colour:
            raise SystemExit(f"{iso}: expected {expected_colour}, got {day['colour']}")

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
