"""Shared liturgical-year date rules for the calendar tools.

The calendar pack is generated from a base India calendar (CCBI Ordo) plus the
Goan particular-calendar overlay. This module owns the movable-date arithmetic
and season boundaries so the importer, generator and self-checks agree.

Only dates and boundaries are computed here; no liturgical text is stored.
"""

from __future__ import annotations

from datetime import date, timedelta


def easter_sunday(year: int) -> date:
    """Gregorian Easter Sunday (anonymous Gregorian / Meeus-Jones-Butcher)."""
    a = year % 19
    b = year // 100
    c = year % 100
    d = b // 4
    e = b % 4
    f = (b + 8) // 25
    g = (b - f + 1) // 3
    h = (19 * a + b - d - g + 15) % 30
    i = c // 4
    k = c % 4
    l = (32 + 2 * e + 2 * i - h - k) % 7
    m = (a + 11 * h + 22 * l) // 451
    month = (h + l - 7 * m + 114) // 31
    day = ((h + l - 7 * m + 114) % 31) + 1
    return date(year, month, day)


def ash_wednesday(year: int) -> date:
    return easter_sunday(year) - timedelta(days=46)


def palm_sunday(year: int) -> date:
    return easter_sunday(year) - timedelta(days=7)


def holy_thursday(year: int) -> date:
    return easter_sunday(year) - timedelta(days=3)


def good_friday(year: int) -> date:
    return easter_sunday(year) - timedelta(days=2)


def holy_saturday(year: int) -> date:
    return easter_sunday(year) - timedelta(days=1)


def pentecost_sunday(year: int) -> date:
    return easter_sunday(year) + timedelta(days=49)


def trinity_sunday(year: int) -> date:
    return easter_sunday(year) + timedelta(days=56)


def corpus_christi_sunday(year: int) -> date:
    """India/Goa transfer Corpus Christi to the Sunday after Trinity."""
    return trinity_sunday(year) + timedelta(days=7)


def first_sunday_of_advent(year: int) -> date:
    """Sunday between 27 November and 3 December inclusive."""
    d = date(year, 11, 27)
    while d.weekday() != 6:
        d += timedelta(days=1)
    return d


def epiphany_sunday(year: int) -> date:
    """India/Goa transfer Epiphany to the Sunday between 2 and 8 January."""
    d = date(year, 1, 2)
    while d.weekday() != 6:
        d += timedelta(days=1)
    return d


def baptism_of_the_lord(year: int) -> date:
    """Sunday after Epiphany, or the Monday after when Epiphany is 7/8 Jan."""
    epiphany = epiphany_sunday(year)
    if epiphany.day in (7, 8):
        return epiphany + timedelta(days=1)
    return epiphany + timedelta(days=7)


def liturgical_season(day: date) -> str:
    """Season name used by the calendar store and existing daily readings."""
    year = day.year
    if first_sunday_of_advent(year) <= day <= date(year, 12, 24):
        return "Advent"
    if day >= date(year, 12, 25) or day <= baptism_of_the_lord(year):
        return "Christmas"
    if ash_wednesday(year) <= day < palm_sunday(year):
        return "Lent"
    if palm_sunday(year) <= day <= holy_saturday(year):
        return "Holy Week"
    if easter_sunday(year) <= day <= pentecost_sunday(year):
        return "Eastertide"
    return "Ordinary Time"


def daterange(first: date, last: date):
    current = first
    while current <= last:
        yield current
        current += timedelta(days=1)
