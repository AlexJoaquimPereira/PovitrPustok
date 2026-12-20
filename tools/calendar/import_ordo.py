#!/usr/bin/env python3
"""Extract the 2027 India calendar facts from the CCBI Ordo PDF.

The private PDF is not committed. This importer converts the daily calendar
entries (Advent 2026 through December 2027) into the project's own JSON source
format: dates, seasons/ranks, celebration names, colours and reading
references, with full book names and parser-safe reference syntax. It does not
copy Ordo notes, prose or any Lectionary/Missal text.

Usage:
    python3 tools/calendar/import_ordo.py --pdf "/path/CCBI Ordo 2027.pdf"
    python3 tools/calendar/import_ordo.py --pdf ... --out PATH

Requires poppler's ``pdftotext`` on PATH.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import unicodedata
from collections import defaultdict
from datetime import date, timedelta
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_OUT = ROOT / "tools/calendar/sources/india-2027.json"

MONTHS = {
    name.upper(): number
    for number, name in enumerate(
        [
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December",
        ],
        1,
    )
}
MONTH_RE = re.compile(
    r"^\s*(?:\d+\s+)?(JANUARY|FEBRUARY|MARCH|APRIL|MAY|JUNE|JULY|AUGUST|"
    r"SEPTEMBER|OCTOBER|NOVEMBER|DECEMBER)\s+(2026|2027)\s*$"
)
DAY_RE = re.compile(r"^(\d{1,2})\s+(Purple|White|Green|Red|Rose|Violet|Black)\b(.*)$")
PAGE_NUM_RE = re.compile(r"^\s*\d{1,3}\s*$")

READ_LABEL = re.compile(
    r"^\s*(?P<label>(?:[1-8]\s*R|R\s*[1-8]|[1-8]R|Resp\.?|Gos\.?|Alle\.?))"
    r"\s*[:.]\s*(?P<val>.*)$"
)

# Prefixes that mean the celebration-name block has ended.
STOP_NAME = re.compile(
    r"""^\s*(?:
    \(Psalter | LH\b | Mass\b | Office\b | Morning\s+Mass|Evening\s+Mass|
    Liturgy\b | The\s+(?:Readings|Liturgy)\b | Weekday\b | Weekdays\b |
    Or\s*:| Or\s+(?:White|Red|Green|Purple|Rose|Violet)\b |
    First\s+Vespers|Second\s+Vespers|Vespers\b|Compline\b|Antiphons\b|Proper\b|Preface\b|
    Other\s+celebrations|Masses\s+of\s+the\s+Dead|No\s+[a-z]|Today,|
    For\s+the\b|At\s+Mid|At\s+the\b|In\s+the\b|On\s+the\b|From\s+the\b|
    R\s*[1-8]\b|[1-8]\s*R\b|Resp\b|Gos\b|Alle\b|Sequence\b|
    \d+\.\s|_+|\[|
    \d+\s*(?:st|nd|rd|th)?\.?\s+Week\b |
    (?:Ordinary|Christmas|Easter|Lent|Advent)\s+Time\b |
    Papal\s+Intention|PAPAL\s+INTENTION
)\s*""",
    re.I | re.X,
)

BOOK_MAP = [
    ("Genesis", "Genesis"), ("Gen", "Genesis"), ("Gn", "Genesis"),
    ("Exodus", "Exodus"), ("Exod", "Exodus"), ("Ex", "Exodus"),
    ("Leviticus", "Leviticus"), ("Lev", "Leviticus"), ("Lv", "Leviticus"),
    ("Numbers", "Numbers"), ("Num", "Numbers"), ("Nm", "Numbers"),
    ("Deuteronomy", "Deuteronomy"), ("Deut", "Deuteronomy"), ("Dt", "Deuteronomy"),
    ("Joshua", "Joshua"), ("Jos", "Joshua"), ("Js", "Joshua"),
    ("Judges", "Judges"), ("Jgs", "Judges"), ("Judg", "Judges"),
    ("Ruth", "Ruth"), ("Ru", "Ruth"),
    ("1 Samuel", "1 Samuel"), ("1 Sam", "1 Samuel"), ("1 Sm", "1 Samuel"),
    ("2 Samuel", "2 Samuel"), ("2 Sam", "2 Samuel"), ("2 Sm", "2 Samuel"),
    ("1 Kings", "1 Kings"), ("1 Kgs", "1 Kings"), ("1 Kg", "1 Kings"),
    ("2 Kings", "2 Kings"), ("2 Kgs", "2 Kings"), ("2 Kg", "2 Kings"),
    ("1 Chronicles", "1 Chronicles"), ("1 Chr", "1 Chronicles"),
    ("2 Chronicles", "2 Chronicles"), ("2 Chr", "2 Chronicles"),
    ("Ezra", "Ezra"), ("Ezr", "Ezra"),
    ("Nehemiah", "Nehemiah"), ("Neh", "Nehemiah"),
    ("Tobit", "Tobit"), ("Tb", "Tobit"), ("Tob", "Tobit"),
    ("Judith", "Judith"), ("Jdt", "Judith"), ("Jth", "Judith"),
    ("Esther", "Esther"), ("Est", "Esther"),
    ("1 Maccabees", "1 Maccabees"), ("1 Mc", "1 Maccabees"), ("1 Macc", "1 Maccabees"),
    ("2 Maccabees", "2 Maccabees"), ("2 Mc", "2 Maccabees"), ("2 Macc", "2 Maccabees"),
    ("Job", "Job"), ("Jb", "Job"),
    ("Psalm", "Psalm"), ("Psalms", "Psalm"), ("Ps", "Psalm"),
    ("Proverbs", "Proverbs"), ("Prov", "Proverbs"), ("Prv", "Proverbs"),
    ("Ecclesiastes", "Ecclesiastes"), ("Eccl", "Ecclesiastes"),
    ("Qoheleth", "Qoheleth"),
    ("Song of Songs", "Song of Songs"), ("Song", "Song of Songs"), ("Sg", "Song of Songs"),
    ("Wisdom", "Wisdom"), ("Wis", "Wisdom"),
    ("Sirach", "Sirach"), ("Sir", "Sirach"), ("Ecclus", "Sirach"),
    ("Isaiah", "Isaiah"), ("Is", "Isaiah"), ("Isa", "Isaiah"),
    ("Jeremiah", "Jeremiah"), ("Jer", "Jeremiah"),
    ("Lamentations", "Lamentations"), ("Lam", "Lamentations"),
    ("Baruch", "Baruch"), ("Bar", "Baruch"),
    ("Ezekiel", "Ezekiel"), ("Ezek", "Ezekiel"), ("Ez", "Ezekiel"),
    ("Daniel", "Daniel"), ("Dan", "Daniel"), ("Dn", "Daniel"),
    ("Hosea", "Hosea"), ("Hos", "Hosea"),
    ("Joel", "Joel"), ("Jl", "Joel"),
    ("Amos", "Amos"), ("Am", "Amos"),
    ("Obadiah", "Obadiah"), ("Obad", "Obadiah"), ("Ob", "Obadiah"),
    ("Jonah", "Jonah"), ("Jon", "Jonah"), ("Jona", "Jonah"),
    ("Micah", "Micah"), ("Mic", "Micah"),
    ("Nahum", "Nahum"), ("Nah", "Nahum"),
    ("Habakkuk", "Habakkuk"), ("Hab", "Habakkuk"),
    ("Zephaniah", "Zephaniah"), ("Zeph", "Zephaniah"), ("Zep", "Zephaniah"),
    ("Haggai", "Haggai"), ("Hag", "Haggai"), ("Hg", "Haggai"),
    ("Zechariah", "Zechariah"), ("Zech", "Zechariah"), ("Zec", "Zechariah"),
    ("Malachi", "Malachi"), ("Mal", "Malachi"),
    ("Matthew", "Matthew"), ("Matt", "Matthew"), ("Mt", "Matthew"),
    ("Mark", "Mark"), ("Mk", "Mark"),
    ("Luke", "Luke"), ("Lk", "Luke"),
    ("John", "John"), ("Jn", "John"),
    ("Acts", "Acts"), ("Act", "Acts"),
    ("Romans", "Romans"), ("Rom", "Romans"), ("Rm", "Romans"),
    ("1 Corinthians", "1 Corinthians"), ("1 Cor", "1 Corinthians"), ("1Cor", "1 Corinthians"),
    ("2 Corinthians", "2 Corinthians"), ("2 Cor", "2 Corinthians"), ("2Cor", "2 Corinthians"),
    ("Galatians", "Galatians"), ("Gal", "Galatians"),
    ("Ephesians", "Ephesians"), ("Eph", "Ephesians"),
    ("Philippians", "Philippians"), ("Phil", "Philippians"), ("Php", "Philippians"),
    ("Ph", "Philippians"),
    ("Colossians", "Colossians"), ("Col", "Colossians"),
    ("1 Thessalonians", "1 Thessalonians"), ("1 Thes", "1 Thessalonians"),
    ("2 Thessalonians", "2 Thessalonians"), ("2 Thes", "2 Thessalonians"),
    ("1 Timothy", "1 Timothy"), ("1 Tim", "1 Timothy"), ("1 Tm", "1 Timothy"),
    ("2 Timothy", "2 Timothy"), ("2 Tim", "2 Timothy"), ("2 Tm", "2 Timothy"),
    ("Titus", "Titus"), ("Tit", "Titus"),
    ("Philemon", "Philemon"), ("Phlm", "Philemon"), ("Phm", "Philemon"),
    ("Hebrews", "Hebrews"), ("Hebr", "Hebrews"), ("Heb", "Hebrews"), ("Hb", "Hebrews"),
    ("James", "James"), ("Jas", "James"),
    ("1 Peter", "1 Peter"), ("1 Pet", "1 Peter"), ("1 Pt", "1 Peter"),
    ("2 Peter", "2 Peter"), ("2 Pet", "2 Peter"), ("2 Pt", "2 Peter"),
    ("1 John", "1 John"), ("1 Jn", "1 John"),
    ("2 John", "2 John"), ("2 Jn", "2 John"),
    ("3 John", "3 John"), ("3 Jn", "3 John"),
    ("Jude", "Jude"),
    ("Revelation", "Revelation"), ("Rev", "Revelation"), ("Rv", "Revelation"),
]
BOOK_MAP_SORTED = sorted(BOOK_MAP, key=lambda pair: len(pair[0]), reverse=True)

# Ordo errors/omissions found while extracting the 2027 PDF. Each fix is a
# factual citation repair, not a new reading.
READING_CORRECTIONS = {
    (date(2027, 2, 9), "1R"): "Genesis 1:20-2:4a",
    (date(2027, 6, 30), "Gos"): "Matthew 8:28-34",
    (date(2027, 7, 7), "1R"): "Genesis 41:55-57; 42:5-7a, 17-24a",
    (date(2027, 7, 10), "1R"): "Genesis 49:29-33; 50:15-26a",
    (date(2027, 9, 22), "Resp"): "Tobit 13:1b-2, 3-4a, 6efgh, 6ij, 8",
    (date(2027, 11, 25), "1R"): "Daniel 6:11-27",
}

# Malformed/mixed-verse references normalized to the app parser's grammar.
REF_FIXES = {
    "Acts 17:15, 22-18:1": "Acts 17:15; 17:22-18:1",
    "Baruch 3:9-15, 32-4:4": "Baruch 3:9-15; 3:32-4:4",
    "Numbers 13:1-2, 25-14:1, 26-29, 34-35":
        "Numbers 13:1-2; 13:25-14:1; 14:26-29, 34-35",
    "Psalm 102:16-18, 19-21, 29 and 22-23": "Psalm 102:16-18, 19-21, 22-23, 29",
    "Psalm 136:1 and 23-24, 10-12, 13-15": "Psalm 136:1, 10-12, 13-15, 23-24",
    "Psalm 1:12, 3, 4 and 6": "Psalm 1:1-2, 3, 4, 6",
    "Psalm 165, 168, 171, 172, 174, 175": "Psalm 119:165, 168, 171, 172, 174, 175",
    "Psalm 40:6a-d, 9, 10, 11ab": "Psalm 40:6, 9, 10, 11ab",
    "Psalm 8:8:2ab and 5, 6-7a, 7b-9": "Psalm 8:2ab and 5, 6-7a, 7b-9",
    "Psalm 93:1abc, 1d-2, 5-93:1-2, 5": "Psalm 93:1abc, 1d-2, 5",
    "Psalm 9:2-3, 6 and 16, 8-9": "Psalm 9:2-3, 6, 8-9, 16",
    "Malachi 3:1-4; 4:5-6": "Malachi 3:1-4, 23-24",
}

# Dates whose title/rank needs an explicit normalized value (solemnities,
# feasts, Triduum, and Ordo headline formatting quirks).
SPECIAL_DAYS = {
    date(2026, 11, 29): ("First Sunday of Advent", "SUNDAY"),
    date(2026, 12, 25): ("Christmas Day", "SOLEMNITY"),
    date(2027, 1, 1): ("Mary, the Holy Mother of God", "SOLEMNITY"),
    date(2027, 1, 3): ("The Epiphany of the Lord", "SOLEMNITY"),
    date(2027, 1, 10): ("The Baptism of the Lord", "FEAST"),
    date(2027, 2, 2): ("The Presentation of the Lord", "FEAST"),
    date(2027, 2, 10): ("Ash Wednesday", "FERIA"),
    date(2027, 3, 19): ("Saint Joseph, Spouse of the Blessed Virgin Mary", "SOLEMNITY"),
    date(2027, 3, 21): ("Palm Sunday of the Passion of the Lord", "SUNDAY"),
    date(2027, 3, 25): ("Holy Thursday", "TRIDUUM"),
    date(2027, 3, 26): ("Good Friday of the Passion of the Lord", "TRIDUUM"),
    date(2027, 3, 27): ("Holy Saturday (Easter Vigil)", "TRIDUUM"),
    date(2027, 3, 28): ("Easter Sunday", "SOLEMNITY"),
    date(2027, 4, 4): ("Second Sunday of Easter (Sunday of Divine Mercy)", "SUNDAY"),
    date(2027, 5, 3): ("Saints Philip and James, Apostles", "FEAST"),
    date(2027, 5, 9): ("The Ascension of the Lord", "SOLEMNITY"),
    date(2027, 5, 16): ("Pentecost Sunday", "SOLEMNITY"),
    date(2027, 5, 23): ("The Most Holy Trinity", "SOLEMNITY"),
    date(2027, 5, 30): ("The Most Holy Body and Blood of Christ", "SOLEMNITY"),
    date(2027, 6, 4): ("The Most Sacred Heart of Jesus", "SOLEMNITY"),
    date(2027, 6, 24): ("The Nativity of Saint John the Baptist", "SOLEMNITY"),
    date(2027, 6, 29): ("Saints Peter and Paul, Apostles", "SOLEMNITY"),
    date(2027, 8, 15): (
        "The Assumption of the Blessed Virgin Mary, Patroness of India",
        "SOLEMNITY",
    ),
    date(2027, 11, 1): ("All Saints", "SOLEMNITY"),
    date(2027, 11, 2): (
        "The Commemoration of All the Faithful Departed (All Souls' Day)",
        "COMMEMORATION",
    ),
    date(2027, 11, 21): ("Our Lord Jesus Christ, King of the Universe", "SOLEMNITY"),
    date(2027, 12, 8): ("Immaculate Conception of the Blessed Virgin Mary", "SOLEMNITY"),
    date(2027, 12, 25): ("Christmas Day", "SOLEMNITY"),
}

CORRECTIONS = [
    {
        "date": "2027-02-09",
        "field": "readings.first",
        "reason": "Ordo omits the book name; restored Genesis from the weekday lectionary.",
    },
    {
        "date": "2027-03-21",
        "field": "readings",
        "reason": "Selected the Mass of the Sunday readings after the blessing of palms.",
    },
    {
        "date": "2027-03-25",
        "field": "day",
        "reason": "Selected the evening Mass of the Lord's Supper block for Holy Thursday.",
    },
    {
        "date": "2027-03-27",
        "field": "day",
        "reason": "Encoded the Easter Vigil as Holy Saturday; the Ordo page heading repeats the Easter title.",
    },
    {
        "date": "2027-05-03",
        "field": "celebration",
        "reason": "Corrected the Ordo heading containing two weekday prefixes to Saints Philip and James, Apostles.",
    },
    {
        "date": "2027-05-19",
        "field": "readings.psalm",
        "reason": "Ordo omits the Psalm number before the verse list; restored Psalm 119 from the weekday lectionary.",
    },
    {
        "date": "2027-06-30",
        "field": "readings.gospel",
        "reason": "Ordo omits the Gospel after the psalm; restored Matthew 8:28-34 from the weekday lectionary.",
    },
    {
        "date": "2027-07-07",
        "field": "readings.first",
        "reason": "Ordo omits the book name; restored Genesis from the weekday lectionary.",
    },
    {
        "date": "2027-07-10",
        "field": "readings.first",
        "reason": "Ordo omits the book name; restored Genesis from the weekday lectionary.",
    },
    {
        "date": "2027-09-05",
        "field": "readings",
        "reason": "Selected the primary Laudato Si Sunday readings; the alternate 23rd Sunday set is not encoded.",
    },
    {
        "date": "2027-09-22",
        "field": "readings.psalm",
        "reason": "Ordo prints the verse list without the book; restored Tobit 13 from the weekday lectionary.",
    },
    {
        "date": "2027-11-25",
        "field": "readings.first",
        "reason": "Ordo omits the book name; restored Daniel from the weekday lectionary.",
    },
    {
        "date": "2027-12-05",
        "field": "readings.second",
        "reason": "Expanded the Ordo abbreviation Ph to the full book name Philippians.",
    },
]


def load_lines(pdf: Path) -> list[str]:
    try:
        text = subprocess.check_output(
            ["pdftotext", "-layout", str(pdf), "-"],
            stderr=subprocess.DEVNULL,
        ).decode("utf-8")
    except FileNotFoundError as exc:
        raise SystemExit("pdftotext is required (poppler-utils)") from exc
    return text.splitlines()


def extract_entries(lines: list[str]) -> list[dict]:
    start = next(
        i for i, line in enumerate(lines)
        if MONTH_RE.match(line) and "NOVEMBER 2026" in line and i > 1000
    )
    end = next(
        i for i, line in enumerate(lines)
        if "TABLE OF PRINCIPAL CELEBRATIONS" in line
    )
    month = year = None
    entries: list[dict] = []
    current: dict | None = None
    for index in range(start, end):
        line = lines[index].replace("\x0c", "")
        match = MONTH_RE.match(line)
        if match:
            month = MONTHS[match.group(1)]
            year = int(match.group(2))
            continue
        day_match = DAY_RE.match(line)
        if day_match and month and year:
            if current:
                entries.append(current)
            current = {
                "date": date(year, month, int(day_match.group(1))),
                "colour": day_match.group(2).lower(),
                "rest": day_match.group(3).strip(),
                "lines": [],
            }
            continue
        if current is not None:
            if not line.strip():
                continue
            if PAGE_NUM_RE.match(line) or MONTH_RE.match(line):
                continue
            current["lines"].append(line.rstrip())
    if current:
        entries.append(current)
    return entries


def truncate_inline(text: str) -> str:
    match = re.search(
        r"\s*[,.;:]?\s+(?:LH\s+of|Mass\s+of|Office\s+proper|Morning\s+Mass|"
        r"Evening\s+Mass|At\s+Mid|From\s+the\s+Lectionary|Liturgy\s+of)\b",
        text,
        flags=re.I,
    )
    return text[: match.start()] if match else text


def clean_name(raw: str) -> tuple[str, str | None]:
    text = unicodedata.normalize("NFC", raw)
    text = re.sub(r"\s+", " ", text).strip()
    text = re.sub(r"\(Psalter[^)]*\)", "", text, flags=re.I)
    text = re.sub(r"\s+", " ", text)
    rank = None
    match = re.search(r"[,\s]+(solemnity|feast|memorial)\b", text, flags=re.I)
    if match:
        rank = match.group(1).lower()
        text = text[: match.start()]
    text = truncate_inline(text).strip(" ,.;:")
    text = re.sub(r"[,\s]*In\s+the\s+Evening\s*:?\s*$", "", text, flags=re.I)
    text = text.strip(" ,.;:")

    weekday_match = re.match(
        r"^(Sunday|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday),?\s*(.*)$",
        text,
    )
    if weekday_match:
        weekday, rest = weekday_match.group(1), weekday_match.group(2).strip()
        week_match = re.match(
            r"^(\d+)\s*(st|nd|rd|th)?\.?\s+Week\s*(?:,\s*|of\s+)(.+)$",
            rest,
            flags=re.I,
        )
        if week_match:
            ordinal = week_match.group(1) + (
                week_match.group(2).lower() if week_match.group(2) else ""
            )
            season = week_match.group(3).strip()
            if season.lower() == "ordinary time":
                season = "Ordinary Time"
            elif season.lower() in ("advent", "lent"):
                season = season.capitalize()
            text = f"{weekday} of the {ordinal} week of {season}"
        elif rest.lower() in ("ordinary time", "advent", "lent", "easter"):
            text = f"{weekday} of {rest}"
        elif rest.startswith(("after ", "before ", "of ", "within ")):
            text = f"{weekday} {rest}"
        elif rest:
            text = rest
        else:
            text = weekday

    text = re.sub(r"\bStAlphonsa\b", "Saint Alphonsa", text)
    text = re.sub(r"\bB\.?\s*V\.?\s*M\.?", "Blessed Virgin Mary", text, flags=re.I)
    text = re.sub(r"\b(?:SS|Ss|Sts)\.?\s+", "Saints ", text, flags=re.I)
    text = re.sub(r"\bSt\.?\s+", "Saint ", text, flags=re.I)
    text = re.sub(r"\bSt\b\.?", "Saint", text, flags=re.I)
    text = re.sub(r"\bJt\.?\s+", "Joint ", text)
    text = text.replace(" & ", " and ")
    text = text.replace("\u2019", "'")

    # Title-case any remaining ALL-CAPS words (some Ordo titles are all caps).
    small = {"of", "the", "and", "in", "on", "for", "to", "a", "an", "by", "with", "or"}
    words = text.split(" ")
    fixed = []
    for index, word in enumerate(words):
        core = word.strip(",;:")
        if core.isupper() and any(c.isalpha() for c in core) and core not in ("I", "II", "III", "IV"):
            lowercase = "-".join(part[:1].upper() + part[1:].lower() for part in word.split("-"))
            if index > 0 and core.lower() in small:
                lowercase = core.lower()
            fixed.append(lowercase)
        else:
            fixed.append(word)
    text = " ".join(fixed)

    text = re.sub(r"\bThe Lord\b", "the Lord", text)
    text = text.replace("Saint Andrew Apostle", "Saint Andrew, Apostle")
    text = text.replace("Saint Mathias, Apostle", "Saint Matthias, Apostle")
    text = text.replace("Saint Mathew, Apostle and Evangelist", "Saint Matthew, Apostle and Evangelist")
    text = text.replace("Saint Catharine of Siena", "Saint Catherine of Siena")
    text = text.replace("Saint Maximillian Kolbe", "Saint Maximilian Kolbe")
    text = text.replace("Chair of Saint Peter, The Apostle", "Chair of Saint Peter, Apostle")
    text = text.replace(
        "Our Lord Jesus Christ, The Eternal High Priest",
        "Our Lord Jesus Christ, the Eternal High Priest",
    )
    text = text.replace(
        "Saint Therese of the Child Jesus, Virgin and Doctor, and Patroness of the Mission",
        "Saint Therese of the Child Jesus, Virgin and Doctor, Patroness of the Mission",
    )
    text = text.replace(
        "Saints Andrew Kim Tae-gon, Priest, and Paul Chong Ha-sang, and Companions, Martyrs",
        "Saints Andrew Kim Tae-gon, Paul Chong Ha-sang, and Companions, Martyrs",
    )
    text = text.replace("Transfiguration of the Lord", "The Transfiguration of the Lord")
    text = text[:1].upper() + text[1:]
    return text, rank


def normalize_book(reference: str) -> str:
    for abbreviation, full in BOOK_MAP_SORTED:
        match = re.match(r"^" + re.escape(abbreviation) + r"\.?\s+", reference)
        if match:
            return full + " " + reference[match.end():]
    return reference


def clean_ref(value: str, is_psalm: bool = False) -> str:
    text = unicodedata.normalize("NFC", value)
    text = re.sub(r"\s+", " ", text).strip()
    text = re.sub(r"\[[^\]]*\]", "", text)
    text = re.sub(r"\([^)]*\)", "", text)
    text = re.split(r"\s+(?:or|Or)\s+", text, maxsplit=1)[0].strip()
    text = text.replace("\u2013", "-").replace("\u2014", "-")
    text = re.sub(r"\s*-\s*", "-", text)
    text = text.replace(" & ", " and ")
    text = re.sub(r"(\d)\.\s+(?=\d)", r"\1, ", text)
    text = re.sub(r"\s*,\s*", ", ", text)
    text = re.sub(r"\s*;\s*", "; ", text)
    text = re.sub(r"\s*:\s*", ":", text)
    text = re.sub(r",\s*and\s+", ", ", text, flags=re.I)
    text = re.sub(r"\s+and\s+", " and ", text, flags=re.I)
    text = re.sub(r"(\d)\s+(?=[a-h]{1,8}(?:[,;\s]|$))", r"\1", text)
    text = re.sub(r"\s+", " ", text).strip(" ,;.")
    if is_psalm and re.match(r"^\d+\s*:", text):
        text = "Psalm " + text
    text = normalize_book(text)
    text = re.sub(r"(\d)\s+(\d+:\d)", r"\1-\2", text)
    return REF_FIXES.get(text, text)


def slice_for_special(entry: dict) -> list[str]:
    lines = list(entry["lines"])
    day = entry["date"]
    if (day.month, day.day) == (3, 21):
        for index, line in enumerate(lines):
            if re.search(r"Mass\s+of\s+the\s+Sunday", line):
                return lines[index:]
    if (day.month, day.day) == (12, 25):
        for index, line in enumerate(lines):
            if re.search(r"Mass\s+during\s+the\s+Day", line):
                return lines[index:]
    return lines


def read_value_continuation(lines: list[str], index: int, value: str) -> tuple[str, int]:
    j = index + 1
    while j < len(lines):
        nxt = lines[j].strip()
        if not nxt:
            break
        if READ_LABEL.match(lines[j]) or STOP_NAME.match(nxt) or nxt == "Or" or re.match(
            r"^(?:or|Or)\b", nxt
        ):
            break
        if re.match(r"^[\d(]", nxt) or value.endswith((",", "-", ";", "or", "Or")):
            value += " " + nxt
            j += 1
        else:
            break
    return value.rstrip(), j


def parse_readings(entry: dict) -> tuple[dict[str, str], dict[str, list[str]]]:
    """Return a dict of primary readings and a dict of all response values."""
    lines = slice_for_special(entry)
    if entry["date"] == date(2027, 3, 27):
        return parse_easter_vigil(lines)
    readings: dict[str, str] = {}
    all_responses: dict[str, list[str]] = defaultdict(list)
    start = 0
    for index, line in enumerate(lines):
        match = READ_LABEL.match(line)
        if match:
            label = re.sub(r"\s+", "", match.group("label")).replace(".", "")
            if re.fullmatch(r"R[1-8]", label):
                label = label[1] + "R"
            if label == "1R":
                start = index
                break
    lines = lines[start:]
    i = 0
    while i < len(lines):
        line = lines[i]
        if re.match(r"^\s*Or\b", line):
            i += 1
            continue
        match = READ_LABEL.match(line)
        if not match:
            i += 1
            continue
        label = re.sub(r"\s+", "", match.group("label")).replace(".", "")
        if re.fullmatch(r"R[1-8]", label):
            label = label[1] + "R"
        if label in ("Resp", "Alle"):
            note = re.sub(r"\s+", "", match.group("label")).replace(".", "")
            if note == "Resp":
                value, next_index = read_value_continuation(lines, i, match.group("val").strip())
                cleaned = clean_ref(value, is_psalm=True)
                cleaned = re.sub(r"\s+(?:Or|or)\s*$", "", cleaned).strip()
                all_responses[label].append(cleaned)
                readings.setdefault(label, cleaned)
                i = next_index
                continue
            i += 1
            continue
        if label in readings:
            i += 1
            continue
        value, next_index = read_value_continuation(lines, i, match.group("val").strip())
        cleaned = clean_ref(value, is_psalm=False)
        readings[label] = cleaned
        i = next_index
        if label == "Gos":
            break
    return readings, all_responses


def parse_easter_vigil(lines: list[str]) -> tuple[dict[str, str], dict[str, list[str]]]:
    start = next(i for i, line in enumerate(lines) if re.match(r"^\s*1R\s*:", line))
    sequence: list[tuple[str, str]] = []
    i = start
    while i < len(lines):
        line = lines[i]
        text = line.strip()
        if re.match(r"^(?:or|Or)\b", text):
            i += 1
            continue
        match = READ_LABEL.match(line)
        if match:
            label = re.sub(r"\s+", "", match.group("label")).replace(".", "")
            value, next_index = read_value_continuation(lines, i, match.group("val").strip())
            cleaned = clean_ref(value, is_psalm=(label == "Resp"))
            cleaned = re.sub(r"\s+(?:Or|or)\s*$", "", cleaned).strip()
            sequence.append((label, cleaned))
            i = next_index
            if label == "Gos":
                break
            continue
        i += 1
    readings: dict[str, str] = {}
    responses: dict[str, list[str]] = defaultdict(list)
    for label, reference in sequence:
        if re.fullmatch(r"[1-8]R", label):
            readings[label] = reference
        elif label == "Resp":
            responses[label].append(reference)
        elif label == "Gos":
            readings["Gos"] = reference
    return readings, responses


def classify_rank(day: date, name: str, explicit_rank: str | None) -> str:
    if day in SPECIAL_DAYS:
        return SPECIAL_DAYS[day][1]
    if explicit_rank:
        return {
            "solemnity": "SOLEMNITY",
            "feast": "FEAST",
            "memorial": "MEMORIAL",
        }[explicit_rank]
    if day.weekday() == 6 or "Sunday" in name:
        return "SUNDAY"
    return "FERIA"


def build_day(entry: dict) -> tuple[dict, str]:
    raw_parts = []
    if entry["rest"]:
        raw_parts.append(entry["rest"])
    for line in entry["lines"]:
        text = line.strip()
        if not text:
            continue
        if READ_LABEL.match(line):
            break
        current = " ".join(raw_parts).strip()
        if re.fullmatch(
            r"(?:Sunday|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday),?", current
        ) and re.match(r"^\d+\s*(?:st|nd|rd|th)?\.?\s+Week\b", text):
            raw_parts.append(text)
            break
        if STOP_NAME.match(text):
            break
        raw_parts.append(text)
        if len(raw_parts) > 6:
            break
    raw_name = " ".join(raw_parts)
    name, explicit_rank = clean_name(raw_name)
    if entry["date"] in SPECIAL_DAYS:
        name = SPECIAL_DAYS[entry["date"]][0]
    rank = classify_rank(entry["date"], name, explicit_rank)
    readings, all_responses = parse_readings(entry)
    for (fix_date, label), reference in READING_CORRECTIONS.items():
        if fix_date == entry["date"]:
            readings[label] = reference
    if entry["date"] != date(2027, 3, 27):
        for required in ("1R", "Resp", "Gos"):
            if required not in readings:
                raise SystemExit(
                    f"{entry['date']}: missing {required} reading (name={name!r})"
                )
    day = {
        "date": entry["date"].isoformat(),
        "colour": entry["colour"].upper(),
        "rank": rank,
        "celebration": name,
        "readings": [],
    }
    if entry["date"] == date(2027, 3, 27):
        response_values = all_responses["Resp"]
        if len(response_values) < 8:
            raise SystemExit("Easter Vigil is missing a responsorial psalm")
        for number in range(1, 9):
            day["readings"].append(
                {"type": f"READING_{number}", "reference": readings[f"{number}R"]}
            )
            day["readings"].append(
                {"type": f"PSALM_{number}", "reference": response_values[number - 1]}
            )
        day["readings"].append({"type": "GOSPEL", "reference": readings["Gos"]})
    else:
        mapping = (
            ("1R", "FIRST_READING"),
            ("Resp", "RESPONSORIAL_PSALM"),
            ("2R", "SECOND_READING"),
            ("Gos", "GOSPEL"),
        )
        for label, reading_type in mapping:
            if label in readings:
                day["readings"].append(
                    {"type": reading_type, "reference": readings[label]}
                )
    return day, raw_name


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pdf", required=True, type=Path, help="CCBI Ordo 2027 PDF")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="output JSON source path")
    args = parser.parse_args()

    if not args.pdf.is_file():
        raise SystemExit(f"missing Ordo PDF: {args.pdf}")
    lines = load_lines(args.pdf)
    entries = extract_entries(lines)
    by_date: dict[date, list[dict]] = defaultdict(list)
    for entry in entries:
        by_date[entry["date"]].append(entry)

    expected_start, expected_end = date(2026, 11, 29), date(2027, 12, 31)
    expected_dates = []
    cursor = expected_start
    while cursor <= expected_end:
        expected_dates.append(cursor)
        cursor += timedelta(days=1)
    if sorted(by_date) != expected_dates:
        raise SystemExit("Ordo date coverage is not contiguous 2026-11-29..2027-12-31")

    days = []
    for day in expected_dates:
        blocks = by_date[day]
        if len(blocks) > 1:
            if (day.month, day.day) == (3, 25):
                entry = blocks[1]  # evening Mass of the Lord's Supper
            else:
                entry = blocks[0]  # keep the day, skip anticipated vigil blocks
        else:
            entry = blocks[0]
        built, _ = build_day(entry)
        days.append(built)

    source = {
        "schemaVersion": 1,
        "year": 2027,
        "covers": {"from": expected_start.isoformat(), "to": expected_end.isoformat()},
        "source": "ccbi-ordo-2027",
        "sourceDocument": {
            "title": "2027 Liturgical Calendar — Order for the Celebration of Holy Mass and the Liturgy of the Hours",
            "publisher": "CCBI General Secretariat",
            "url": "https://www.ccbi.in/post/liturgical-calendar-ordo-for-the-year-2026-2027",
            "sha256": hashlib.sha256(args.pdf.read_bytes()).hexdigest(),
        },
        "corrections": CORRECTIONS,
        "days": days,
    }
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(source, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {args.out} ({len(days)} days)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
