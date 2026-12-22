#!/usr/bin/env python3
"""Independent reference for time/ID fixtures (PRD 9.1 KMP 동일성).

Writes sha1.json, occurrenceId.json and plan.json expected values with the Python standard library
(hashlib, uuid, zoneinfo) instead of the Kotlin code under test, and re-checks wallTimeToUtc.json and the
hand-derived memberReducer.json serverView section and serverState-only scenarios.
Run with `python3 -I shared/fixtures/tools/reference.py` from the repository root; output is deterministic.
Planning semantics mirrored here (PRD 6.3): version k owns effectiveAt_k < plannedAt <= effectiveAt_(k+1)
(or deletedAt); a DST gap shifts forward by the gap (zoneinfo fold=0 on a non-existent time), an overlap takes
the earlier instant (fold=0); two dates resolving to one instant keep the later date.
"""
import datetime as dt
import hashlib
import json
import pathlib
import re
import sys
import uuid
from zoneinfo import ZoneInfo

ROOT = pathlib.Path(__file__).resolve().parents[1]
UTC = dt.timezone.utc
OCC_NS = uuid.uuid5(uuid.NAMESPACE_URL, "urn:letsalarm:occurrence:v1")
EFFECT_NS = uuid.uuid5(uuid.NAMESPACE_URL, "urn:letsalarm:effect:v1")
DAYS = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"]
# SPEC.md 3.2 query limits: refused, never truncated. The window is elapsed time (366 × 24 h), not calendar days,
# compared in integer nanoseconds (SPEC.md 2.3 full precision).
MAX_PLAN_WINDOW_NS = 366 * 86_400 * 10**9
MAX_NEXT_COUNT = 100
# SPEC.md 4.2: eventIds remembered, by first sighting (the oldest forgotten first).
EVENT_MEMORY = 64


def utc_text(t: dt.datetime) -> str:
    return t.astimezone(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


EPOCH = dt.datetime(1970, 1, 1, tzinfo=UTC)
INSTANT = re.compile(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.(\d{1,9}))?(Z|[+-]\d{2}:\d{2})")


def instant_ns(s: str) -> int:
    """SPEC.md 2.3: an RFC 3339 instant as integer nanoseconds since the epoch, every fraction digit kept.

    datetime holds microseconds and fromisoformat drops digits 7..9 without a word, so the fraction is read here."""
    m = INSTANT.fullmatch(s)
    if not m:
        raise ValueError(f"not an RFC 3339 instant: {s}")
    whole = dt.datetime.fromisoformat(s[:19] + ("+00:00" if m[2] == "Z" else m[2]))
    return (whole - EPOCH) // dt.timedelta(seconds=1) * 10**9 + int((m[1] or "").ljust(9, "0"))


def ns_of(t: dt.datetime) -> int:
    return (t - EPOCH) // dt.timedelta(microseconds=1) * 1000


def parse_utc(s: str) -> dt.datetime:
    """An instant as datetime; refuses one that datetime cannot hold exactly instead of truncating it."""
    ns = instant_ns(s)
    if ns % 1000 != 0:
        raise ValueError(f"{s} needs nanoseconds; compare with instant_ns")
    return EPOCH + dt.timedelta(microseconds=ns // 1000)


def resolve(date: dt.date, hhmm: str, zone: str) -> dt.datetime:
    h, m = map(int, hhmm.split(":"))
    return dt.datetime(date.year, date.month, date.day, h, m, tzinfo=ZoneInfo(zone), fold=0).astimezone(UTC)


def occurrence_name(alarm_id: str, version: int, planned: dt.datetime) -> str:
    return f"{alarm_id.lower()}|{version}|{utc_text(planned)}"


def occurrence_id(alarm_id: str, version: int, planned: dt.datetime) -> str:
    return str(uuid.uuid5(OCC_NS, occurrence_name(alarm_id, version, planned)))


class QueryRefused(ValueError):
    """A query outside the SPEC.md 3.2 limits (kept apart from a malformed input so plan.json "invalid" tests only the limits)."""


class RuleRefused(ValueError):
    """A schedule version no implementation may build (SPEC.md 3.2 규칙, 5.7 유효한 규칙): plan.json "invalidRules"."""


def check_rule(v):
    """SPEC.md 3.2/5.7: a one-time version (no weekdays) has no endDate, and an endDate is not before startDate."""
    if v.get("endDate") is None:
        return
    if not v["weekdays"]:
        raise RuleRefused(f"version {v['version']}: a one-time rule has no endDate ({v['endDate']})")
    if dt.date.fromisoformat(v["endDate"]) < dt.date.fromisoformat(v["startDate"]):
        raise RuleRefused(f"version {v['version']}: endDate {v['endDate']} is before startDate {v['startDate']}")


def check_query(q):
    """SPEC.md 3.2 limits: a plan window of 0..366 days (from <= until), a next count of 0..100; QueryRefused otherwise."""
    if q["kind"] == "plan":
        lo, hi = instant_ns(q["from"]), instant_ns(q["until"])
        if lo > hi or hi - lo > MAX_PLAN_WINDOW_NS:
            raise QueryRefused(f"plan window {q['from']} .. {q['until']} is not 0..366 days")
    elif q["kind"] == "next":
        if not 0 <= q["count"] <= MAX_NEXT_COUNT:
            raise QueryRefused(f"next count {q['count']} is not 0..{MAX_NEXT_COUNT}")
    else:
        raise ValueError(f"unknown query kind {q['kind']}")


def plan(case):
    for v in case["versions"]:
        check_rule(v)
    check_query(case["query"])
    versions = sorted(case["versions"], key=lambda v: int(v["version"]))
    # Instants are integers here and the epoch is 0, so presence is "is not None", never truthiness.
    deleted = instant_ns(case["deletedAt"]) if case.get("deletedAt") is not None else None
    q = case["query"]
    out = []
    for i, v in enumerate(versions):
        lower = instant_ns(v["effectiveAt"])
        uppers = [instant_ns(versions[i + 1]["effectiveAt"])] if i + 1 < len(versions) else []
        if deleted is not None:
            uppers.append(deleted)
        upper = min(uppers) if uppers else None
        if not v["enabled"]:
            continue
        start = dt.date.fromisoformat(v["startDate"])
        end = dt.date.fromisoformat(v["endDate"]) if v.get("endDate") is not None else None
        one_time = not v["weekdays"]
        if one_time:
            end = start  # check_rule refused an endDate here
        days = {DAYS.index(d) for d in v["weekdays"]}
        found = []
        d = start
        limit = end if end is not None else start + dt.timedelta(days=4000)
        while d <= limit:
            if one_time or d.weekday() in days:
                at = resolve(d, v["localTime"], v["zoneId"])
                if ns_of(at) > lower and (upper is None or ns_of(at) <= upper):
                    if found and found[-1][0] == at:
                        found[-1] = (at, d)
                    else:
                        found.append((at, d))
            d += dt.timedelta(days=1)
        for at, d in found:
            out.append({"scheduleVersion": int(v["version"]), "plannedAt": at, "localDate": d.isoformat()})
    out.sort(key=lambda o: o["plannedAt"])
    if q["kind"] == "plan":
        lo, hi = instant_ns(q["from"]), instant_ns(q["until"])
        out = [o for o in out if lo <= ns_of(o["plannedAt"]) < hi]
    else:
        after = instant_ns(q["after"])
        out = [o for o in out if ns_of(o["plannedAt"]) > after][: q["count"]]
    result = []
    for o in out:
        entry = {
            "id": occurrence_id(case["alarmId"], o["scheduleVersion"], o["plannedAt"]),
            "scheduleVersion": str(o["scheduleVersion"]),  # 64-bit integers are decimal strings (SPEC.md 2.2)
            "plannedAt": utc_text(o["plannedAt"]),
            "localDate": o["localDate"],
        }
        if case.get("display"):
            entry["display"] = {z: o["plannedAt"].astimezone(ZoneInfo(z)).strftime("%Y-%m-%dT%H:%M") for z in case["display"]}
        result.append(entry)
    return result


A1 = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
A2 = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
A3 = "9b2d6e4a-1f3c-4b8a-8e2d-5c6f7a8b9c0d"
WEEKDAYS = ["MON", "TUE", "WED", "THU", "FRI"]
EVERY = DAYS


def v(version, effective, time, weekdays, zone, start, end=None, enabled=True):
    return {"version": str(version), "effectiveAt": effective, "localTime": time, "weekdays": weekdays, "zoneId": zone,
            "startDate": start, "endDate": end, "enabled": enabled}


PLAN_CASES = [
    {"name": "seoul-weekdays-0700", "note": "FR-017 weekly MON-FRI, display in LA/Kolkata only changes labels",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", WEEKDAYS, "Asia/Seoul", "2026-10-12")],
     "query": {"kind": "plan", "from": "2026-10-11T00:00:00Z", "until": "2026-10-19T00:00:00Z"},
     "display": ["America/Los_Angeles", "Asia/Kolkata"]},
    {"name": "seoul-midnight-sunday", "note": "00:00 local Sunday is Saturday in UTC; weekday is the alarm-zone date",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "00:00", ["SUN"], "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-10T00:00:00Z", "until": "2026-10-25T00:00:00Z"}},
    {"name": "la-dst-start-gap", "note": "2026-03-08 02:30 does not exist -> 03:30 PDT",
     "alarmId": A2, "versions": [v(1, "2026-03-01T00:00:00Z", "02:30", EVERY, "America/Los_Angeles", "2026-03-07", "2026-03-09")],
     "query": {"kind": "plan", "from": "2026-03-01T00:00:00Z", "until": "2026-03-31T00:00:00Z"}},
    {"name": "la-dst-end-overlap", "note": "2026-11-01 01:30 happens twice -> earlier (PDT) only",
     "alarmId": A2, "versions": [v(1, "2026-10-01T00:00:00Z", "01:30", EVERY, "America/Los_Angeles", "2026-10-31", "2026-11-02")],
     "query": {"kind": "plan", "from": "2026-10-01T00:00:00Z", "until": "2026-11-30T00:00:00Z"}},
    {"name": "london-dst-start-gap", "note": "2026-03-29 01:30 does not exist -> 02:30 BST",
     "alarmId": A2, "versions": [v(1, "2026-03-01T00:00:00Z", "01:30", EVERY, "Europe/London", "2026-03-28", "2026-03-30")],
     "query": {"kind": "plan", "from": "2026-03-01T00:00:00Z", "until": "2026-03-31T00:00:00Z"}},
    {"name": "london-dst-end-overlap", "note": "2026-10-25 01:30 twice -> earlier (BST)",
     "alarmId": A2, "versions": [v(1, "2026-10-01T00:00:00Z", "01:30", EVERY, "Europe/London", "2026-10-24", "2026-10-26")],
     "query": {"kind": "plan", "from": "2026-10-01T00:00:00Z", "until": "2026-10-31T00:00:00Z"}},
    {"name": "kolkata-half-hour-local-date", "note": "+05:30: 00:15 MON local is Sunday 18:45Z",
     "alarmId": A3, "versions": [v(1, "2026-10-01T00:00:00Z", "00:15", ["MON"], "Asia/Kolkata", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-10T00:00:00Z", "until": "2026-10-27T00:00:00Z"},
     "display": ["Asia/Seoul"]},
    {"name": "kathmandu-45-minutes", "note": "+05:45: 05:30 local is previous UTC day 23:45Z",
     "alarmId": A3, "versions": [v(1, "2026-10-01T00:00:00Z", "05:30", ["MON", "THU"], "Asia/Kathmandu", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-11T00:00:00Z", "until": "2026-10-20T00:00:00Z"}},
    {"name": "leap-day-weekly", "note": "2028-02-29 is a Tuesday",
     "alarmId": A1, "versions": [v(1, "2028-01-01T00:00:00Z", "07:00", ["TUE"], "Asia/Seoul", "2028-02-27", "2028-03-08")],
     "query": {"kind": "plan", "from": "2028-01-01T00:00:00Z", "until": "2028-12-31T00:00:00Z"}},
    {"name": "leap-day-one-time", "note": "one-time rule: empty weekdays, fires on startDate only",
     "alarmId": A1, "versions": [v(1, "2028-01-01T00:00:00Z", "09:00", [], "Europe/London", "2028-02-29")],
     "query": {"kind": "plan", "from": "2028-01-01T00:00:00Z", "until": "2028-12-31T00:00:00Z"}},
    {"name": "one-time-before-effective", "note": "created after the one-time instant: nothing (no back-fill)",
     "alarmId": A1, "versions": [v(1, "2026-10-12T22:00:01Z", "07:00", [], "Asia/Seoul", "2026-10-13")],
     "query": {"kind": "plan", "from": "2026-10-01T00:00:00Z", "until": "2026-11-01T00:00:00Z"}},
    {"name": "created-exactly-at-occurrence", "note": "effectiveAt is exclusive: an occurrence at the acceptance instant belongs to nobody",
     "alarmId": A1, "versions": [v(1, "2026-10-12T22:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "next", "after": "2026-10-12T21:00:00Z", "count": 2}},
    {"name": "edit-exactly-at-occurrence", "note": "v2 accepted at 07:00 KST: the 07:00 occurrence is v1's (its upper bound is inclusive), v2 starts at 07:30",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01"),
                                 v(2, "2026-10-12T22:00:00Z", "07:30", EVERY, "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-14T00:00:00Z"}},
    {"name": "end-date-inclusive", "alarmId": A1,
     "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-12", "2026-10-14")],
     "query": {"kind": "plan", "from": "2026-10-01T00:00:00Z", "until": "2026-11-01T00:00:00Z"}},
    {"name": "disabled-version", "note": "enabled=false plans nothing",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01", enabled=False)],
     "query": {"kind": "plan", "from": "2026-10-01T00:00:00Z", "until": "2026-11-01T00:00:00Z"}},
    {"name": "same-day-edit-later", "note": "07:00 rang; edit at 07:30 KST to 08:00 creates a new occurrence today (no lastTriggeredDate)",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01"),
                                 v(2, "2026-10-12T22:30:00Z", "08:00", EVERY, "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-15T00:00:00Z"}},
    {"name": "same-day-edit-earlier", "note": "edit at 07:30 KST to 06:30: today's 06:30 already passed -> next is tomorrow",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01"),
                                 v(2, "2026-10-12T22:30:00Z", "06:30", EVERY, "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-15T00:00:00Z"}},
    {"name": "edit-before-ring", "note": "edit at 06:00 KST to 07:30: today's v1 07:00 is superseded, v2 07:30 owns today",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01"),
                                 v(2, "2026-10-12T21:00:00Z", "07:30", EVERY, "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-14T00:00:00Z"}},
    {"name": "disable-then-reenable", "note": "re-enable is a new version: same wall time gets a new ID",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01"),
                                 v(2, "2026-10-12T21:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01", enabled=False),
                                 v(3, "2026-10-12T21:30:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-14T00:00:00Z"}},
    {"name": "delete-tombstone", "note": "deleted 07:02 KST: today's 07:00 stays (in progress), later ones are gone",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01")],
     "deletedAt": "2026-10-12T22:02:00Z",
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-20T00:00:00Z"}},
    {"name": "deleted-exactly-at-occurrence", "note": "deletedAt is an inclusive upper bound: deleted at 07:00 KST, today's 07:00 stays",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01")],
     "deletedAt": "2026-10-12T22:00:00Z",
     "query": {"kind": "plan", "from": "2026-10-12T00:00:00Z", "until": "2026-10-20T00:00:00Z"}},
    {"name": "deleted-at-epoch-zero", "note": "deletedAt 1970-01-01T00:00:00Z is instant 0 and still a bound: the only occurrence (1970-01-02 07:00 KST) lies after it, so none",
     "alarmId": A1, "versions": [v(1, "1969-12-31T00:00:00Z", "07:00", [], "Asia/Seoul", "1970-01-02")],
     "deletedAt": "1970-01-01T00:00:00Z",
     "query": {"kind": "plan", "from": "1969-12-31T00:00:00Z", "until": "1970-01-31T00:00:00Z"}},
    {"name": "next-two-across-versions", "note": "Android keeps the next two armed; crosses the v1->v2 boundary",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-01"),
                                 v(2, "2026-10-13T12:00:00Z", "09:00", ["SAT", "SUN"], "Asia/Seoul", "2026-10-01")],
     "query": {"kind": "next", "after": "2026-10-12T21:00:00Z", "count": 2}},
    {"name": "next-weekly-after-now", "alarmId": A2,
     "versions": [v(1, "2026-10-01T00:00:00Z", "06:45", ["WED"], "America/Los_Angeles", "2026-10-01")],
     "query": {"kind": "next", "after": "2026-10-28T13:45:00Z", "count": 3}},
    {"name": "apia-skipped-day", "note": "Pacific/Apia skipped 2011-12-30: one occurrence per instant, later date kept",
     "alarmId": A3, "versions": [v(1, "2011-12-01T00:00:00Z", "07:00", EVERY, "Pacific/Apia", "2011-12-29", "2012-01-01")],
     "query": {"kind": "plan", "from": "2011-12-01T00:00:00Z", "until": "2012-02-01T00:00:00Z"}},
    # SPEC.md 3.2 limits, the values that pass (the refused ones are PLAN_INVALID).
    {"name": "window-exactly-366-days", "note": "until - from = 366 x 24 h passes; the occurrence lies past the 365th day, so nothing was cut short",
     "alarmId": A1, "versions": [v(1, "2026-12-01T00:00:00Z", "23:00", [], "Asia/Seoul", "2028-01-01")],
     "query": {"kind": "plan", "from": "2027-01-01T00:00:00Z", "until": "2028-01-02T00:00:00Z"}},
    {"name": "window-empty", "note": "from = until is a window of 0: nothing, not even an occurrence at that instant",
     "alarmId": A1, "versions": [v(1, "2026-12-01T00:00:00Z", "23:00", [], "Asia/Seoul", "2028-01-01")],
     "query": {"kind": "plan", "from": "2028-01-01T14:00:00Z", "until": "2028-01-01T14:00:00Z"}},
    {"name": "next-count-zero", "note": "count 0 is allowed and finds nothing",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-12", "2026-10-14")],
     "query": {"kind": "next", "after": "2026-10-01T00:00:00Z", "count": 0}},
    {"name": "next-count-100", "note": "count 100 is allowed; the rule ends after three days, so three",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-12", "2026-10-14")],
     "query": {"kind": "next", "after": "2026-10-01T00:00:00Z", "count": 100}},
]

# SPEC.md 3.2 limits: queries every implementation refuses (plan.json "invalid").
PLAN_INVALID = [
    {"name": "window-366-days-and-1ms", "note": "one millisecond over 366 x 24 h",
     "alarmId": A1, "versions": [v(1, "2026-12-01T00:00:00Z", "23:00", [], "Asia/Seoul", "2028-01-01")],
     "query": {"kind": "plan", "from": "2027-01-01T00:00:00Z", "until": "2028-01-02T00:00:00.001Z"}},
    {"name": "window-366-days-and-1ns", "note": "one nanosecond over 366 x 24 h: the window is compared at full precision",
     "alarmId": A1, "versions": [v(1, "2026-12-01T00:00:00Z", "23:00", [], "Asia/Seoul", "2028-01-01")],
     "query": {"kind": "plan", "from": "2027-01-01T00:00:00Z", "until": "2028-01-02T00:00:00.000000001Z"}},
    {"name": "window-reversed", "note": "until one millisecond before from",
     "alarmId": A1, "versions": [v(1, "2026-12-01T00:00:00Z", "23:00", [], "Asia/Seoul", "2028-01-01")],
     "query": {"kind": "plan", "from": "2027-01-01T00:00:00.001Z", "until": "2027-01-01T00:00:00Z"}},
    {"name": "window-reversed-1ns", "note": "until one nanosecond before from",
     "alarmId": A1, "versions": [v(1, "2026-12-01T00:00:00Z", "23:00", [], "Asia/Seoul", "2028-01-01")],
     "query": {"kind": "plan", "from": "2027-01-01T00:00:00.000000001Z", "until": "2027-01-01T00:00:00Z"}},
    {"name": "next-count-101", "note": "one over the largest count",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-12", "2026-10-14")],
     "query": {"kind": "next", "after": "2026-10-01T00:00:00Z", "count": 101}},
    {"name": "next-count-negative", "note": "a negative count",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-12", "2026-10-14")],
     "query": {"kind": "next", "after": "2026-10-01T00:00:00Z", "count": -1}},
]


# SPEC.md 3.2 규칙: versions every implementation refuses to build (plan.json "invalidRules", no query: building is refused).
PLAN_INVALID_RULES = [
    {"name": "one-time-with-end-date", "note": "a one-time rule (no weekdays) with an endDate after its startDate",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", [], "Asia/Seoul", "2026-10-12", "2026-10-14")]},
    {"name": "one-time-with-end-date-same-day", "note": "a one-time rule whose endDate is its startDate is refused too: one-time has no endDate at all",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", [], "Asia/Seoul", "2026-10-12", "2026-10-12")]},
    {"name": "later-version-one-time-with-end-date", "note": "version 1 is valid, version 2 is one-time with an endDate: every version is checked",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", WEEKDAYS, "Asia/Seoul", "2026-10-12"),
                                 v(2, "2026-10-05T00:00:00Z", "07:00", [], "Asia/Seoul", "2026-10-12", "2026-10-13")]},
    {"name": "end-date-before-start-date", "note": "a repeating rule whose endDate is the day before its startDate",
     "alarmId": A1, "versions": [v(1, "2026-10-01T00:00:00Z", "07:00", EVERY, "Asia/Seoul", "2026-10-14", "2026-10-13")]},
]


def write(name, data):
    (ROOT / name).write_text(json.dumps(data, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


def sha1_fixture():
    texts = [("empty", ""), ("abc", "abc"),
             ("fips-448-bit", "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
             ("fips-896-bit", "abcdefghbcdefghicdefghijdefghijkefghijklfghijklmghijklmnhijklmnoijklmnopjklmnopqklmnopqrlmnopqrsmnopqrstnopqrstu"),
             ("pad-55", "a" * 55), ("pad-56", "a" * 56), ("pad-63", "a" * 63), ("pad-64", "a" * 64), ("pad-65", "a" * 65),
             ("utf8-multibyte", "한글 ✓ 😀")]
    cases = [{"name": n, "utf8": t, "sha1": hashlib.sha1(t.encode()).hexdigest()} for n, t in texts]
    cases.append({"name": "fips-million-a", "repeat": "a", "times": 1000000, "sha1": hashlib.sha1(b"a" * 1000000).hexdigest()})
    write("sha1.json", {"description": "FIPS 180 SHA-1 vectors + padding boundaries (UUIDv5 base). Generated by tools/reference.py (hashlib).", "cases": cases})


def occurrence_fixture():
    rows = [
        (A1.upper(), 1, "2026-10-12T22:00:00Z", "uppercase alarmId is lowercased"),
        (A1, 1, "2026-10-13T07:00:00+09:00", "offset input normalizes to UTC Z"),
        (A1, 12, "2026-10-12T22:00:00Z", "multi-digit version, no padding"),
        (A2, 1, "2026-03-08T10:30:00Z", "LA DST gap occurrence"),
        (A3, 3, "2011-12-30T17:00:00Z", "Apia skipped-day instant"),
        (A3, 9007199254740993, "2028-02-29T00:00:00Z", "64-bit version beyond JS safe integer"),
    ]
    cases = []
    for alarm, version, planned, note in rows:
        t = dt.datetime.fromisoformat(planned.replace("Z", "+00:00"))
        name = occurrence_name(alarm, version, t)
        cases.append({"note": note, "alarmId": alarm, "scheduleVersion": str(version), "plannedAt": planned,
                      "name": name, "nameHex": name.encode().hex(), "id": occurrence_id(alarm, version, t)})
    invalid = [
        {"note": "not a UUID", "alarmId": "sample", "scheduleVersion": "1", "plannedAt": "2026-10-12T22:00:00Z"},
        {"note": "braced UUID", "alarmId": "{" + A1 + "}", "scheduleVersion": "1", "plannedAt": "2026-10-12T22:00:00Z"},
        {"note": "compact UUID", "alarmId": A1.replace("-", ""), "scheduleVersion": "1", "plannedAt": "2026-10-12T22:00:00Z"},
        {"note": "zero version", "alarmId": A1, "scheduleVersion": "0", "plannedAt": "2026-10-12T22:00:00Z"},
        {"note": "sub-second instant", "alarmId": A1, "scheduleVersion": "1", "plannedAt": "2026-10-12T22:00:00.500Z"},
    ]
    effects = []
    for origin, target, kind in [("0f8fad5b-d9cb-469f-a165-70867728950e", A2, "SNOOZE"), ("0f8fad5b-d9cb-469f-a165-70867728950e", A2, "DISMISS"),
                                 ("0F8FAD5B-D9CB-469F-A165-70867728950E", A3, "DISMISS")]:
        effects.append({"originActionId": origin, "targetUserId": target, "type": kind,
                        "id": str(uuid.uuid5(EFFECT_NS, f"{origin.lower()}|{target.lower()}|{kind}"))})
    write("occurrenceId.json", {
        "description": "PRD 6.3.1 occurrence ID = uuid5(namespace, '<alarmId>|<scheduleVersion>|<plannedAt UTC seconds>'). Generated by tools/reference.py (uuid).",
        "namespace": {"base": str(uuid.NAMESPACE_URL), "name": "urn:letsalarm:occurrence:v1", "uuid": str(OCC_NS)},
        "effectNamespace": {"base": str(uuid.NAMESPACE_URL), "name": "urn:letsalarm:effect:v1", "uuid": str(EFFECT_NS)},
        "rfcExamples": [{"namespace": str(uuid.NAMESPACE_DNS), "name": "python.org", "uuid": str(uuid.uuid5(uuid.NAMESPACE_DNS, "python.org"))},
                        {"namespace": str(uuid.NAMESPACE_URL), "name": "https://www.example.com/", "uuid": str(uuid.uuid5(uuid.NAMESPACE_URL, "https://www.example.com/"))}],
        "cases": cases, "invalid": invalid, "effects": effects})


# Hand-derived plannedAt lists the generator must reproduce (not written to plan.json): the deletion bound, where a slip in
# this reference would otherwise only rewrite the expected values.
PLAN_HAND = {
    "delete-tombstone": ["2026-10-12T22:00:00Z"],  # 10-13 07:00 KST is before the 07:02 deletion, the next days after it
    "deleted-exactly-at-occurrence": ["2026-10-12T22:00:00Z"],  # the upper bound is closed
    "deleted-at-epoch-zero": [],  # 1970-01-02 07:00 KST = 1970-01-01T22:00Z, after the deletion at instant 0
}


def plan_fixture():
    cases = []
    for c in PLAN_CASES:
        c = dict(c)
        c.setdefault("deletedAt", None)
        c["expected"] = plan(c)
        if c["name"] in PLAN_HAND and [e["plannedAt"] for e in c["expected"]] != PLAN_HAND[c["name"]]:
            raise SystemExit(f"plan case {c['name']}: {[e['plannedAt'] for e in c['expected']]} is not the hand-derived {PLAN_HAND[c['name']]}")
        cases.append(c)
    if missing := set(PLAN_HAND) - {c["name"] for c in PLAN_CASES}:
        raise SystemExit(f"PLAN_HAND names no case: {sorted(missing)}")
    invalid = []
    for c in PLAN_INVALID:
        c = dict(c)
        c.setdefault("deletedAt", None)
        try:
            plan(c)
        except QueryRefused:
            invalid.append(c)
        else:
            raise SystemExit(f"plan invalid case {c['name']} was not refused")
    invalid_rules = []
    for c in PLAN_INVALID_RULES:
        c = dict(c)
        c.setdefault("deletedAt", None)
        try:
            for x in c["versions"]:
                check_rule(x)
        except RuleRefused:
            invalid_rules.append(c)
        else:
            raise SystemExit(f"plan invalidRules case {c['name']} was not refused")
    write("plan.json", {"description": "PRD 6.3 occurrence planning across schedule versions. Expected values from tools/reference.py (zoneinfo).",
                        "cases": cases, "invalid": invalid, "invalidRules": invalid_rules})


def check_wall_time():
    data = json.loads((ROOT / "wallTimeToUtc.json").read_text(encoding="utf-8"))
    bad = []
    for c in data["cases"]:
        local = dt.datetime.fromisoformat(c["local"])
        got = utc_text(local.replace(tzinfo=ZoneInfo(c["zone"]), fold=0))
        if got != c["utc"]:
            bad.append((c["name"], got, c["utc"]))
    return bad


if __name__ == "__main__":
    sha1_fixture()
    occurrence_fixture()
    plan_fixture()
    mismatches = check_wall_time()
    if mismatches:
        print("wallTimeToUtc mismatches:", mismatches)
        sys.exit(1)


# ---- protocol.json: wire bytes are produced here with explicit field order (PRD 7.3) ----
U1 = "11111111-1111-4111-8111-111111111111"
U2 = "22222222-2222-4222-8222-222222222222"
D1 = "d1d1d1d1-0000-4000-8000-000000000001"
G1 = "99999999-9999-4999-8999-999999999999"
OCC1 = "5f1d2c3b-4a59-4e6f-8a7b-9c0d1e2f3a4b"
E1 = "e0e0e0e0-0000-4000-8000-000000000001"
ACT1 = "0f8fad5b-d9cb-469f-a165-70867728950e"


def dumps(o):
    return json.dumps(o, ensure_ascii=False, separators=(",", ":"))


def strip_none(d):
    return {k: v for k, v in d.items() if v is not None}


def envelope(**f):
    order = ["schemaVersion", "eventId", "channel", "type", "planAlgorithmVersion", "engineCapabilities", "targetUserId",
             "targetDeviceId", "sessionEpoch", "groupId", "membershipEpoch", "aggregateId", "aggregateRevision", "eventSeq",
             "effectId", "originActionId", "source", "targetConsentEpoch", "issuedAt", "effectiveAt", "expiresAt", "payload"]
    base = {"schemaVersion": 1, "planAlgorithmVersion": 1, "engineCapabilities": [], "sessionEpoch": "4",
            "targetUserId": U1, "targetDeviceId": D1}
    base.update(f)
    return strip_none({k: base.get(k) for k in order})


def fcm_data(env):
    return {k: (v if isinstance(v, str) else dumps(v)) for k, v in env.items()}


def size(data):
    return len(dumps(data).encode("utf-8"))


def upsert_payload(title, own_states=1, effects=1):
    definition = {"alarmId": A1, "scope": "GROUP", "groupId": G1, "title": title, "revision": "9007199254740993",
                  "schedule": {"scheduleVersion": "3", "effectiveAt": "2026-10-12T21:00:00Z", "localTime": "07:00", "weekdays": 31,
                               "zoneId": "America/Argentina/Buenos_Aires", "startDate": "2026-10-01", "endDate": "2027-12-31", "enabled": True}}
    participation = {"alarmId": A1, "userId": U1, "optedIn": True, "revision": "12", "membershipEpoch": "7", "snoozeMinutes": 15,
                     "dismissScope": "CONSENTED_GROUP", "snoozeScope": "CONSENTED_GROUP", "allowRemoteDismiss": True, "allowRemoteSnooze": True,
                     "dismissConsentEpoch": "5", "snoozeConsentEpoch": "6", "sound": "larmu_electronic_alarm"}  # the longest sound id
    binding = {"deviceId": D1, "alarmId": A1, "enabled": True, "revision": "2"}
    own = [{"occurrenceId": OCC1, "kind": "SNOOZED", "snoozeUntil": "2026-10-12T22:15:00Z", "ownSnoozeCount": 1, "remoteSnoozeCount": 1,
            "revision": "8", "actionAt": "2026-10-12T22:00:00.123Z", "lastActionId": ACT1}] * own_states
    eff = [{"effectId": E1, "originActionId": ACT1, "occurrenceId": OCC1, "type": "SNOOZE", "targetConsentEpoch": "6",
            "expiresAt": "2026-10-12T22:02:00Z", "snoozeUntil": "2026-10-12T22:15:00Z", "snoozeCount": 2, "remoteSnoozeCount": 1,
            "ringingCycleId": "c-0001", "actorUserId": U2}] * effects
    return {"type": "ALARM_UPSERT", "definition": definition, "participation": participation, "binding": binding, "ownStates": own, "effects": eff}


def upsert_envelope(payload, event_id="aaaaaaaa-0000-4000-8000-000000000001"):
    return envelope(eventId=event_id, channel="STATE", type="ALARM_UPSERT", groupId=G1, membershipEpoch="7", aggregateId=A1,
                    aggregateRevision="9007199254740993", eventSeq="18446744", issuedAt="2026-10-12T21:00:00.500Z",
                    effectiveAt="2026-10-12T21:00:00Z", payload=dumps(payload))


def stop_envelope():
    payload = {"type": "STOP_OCCURRENCE", "alarmId": A1, "occurrenceId": OCC1, "memberStateRevision": "3",
               "effect": {"effectId": E1, "originActionId": ACT1, "occurrenceId": OCC1, "type": "DISMISS", "targetConsentEpoch": "5",
                          "expiresAt": "2026-10-12T22:02:00Z"}}
    return envelope(eventId="aaaaaaaa-0000-4000-8000-000000000002", channel="COMMAND", type="STOP_OCCURRENCE", groupId=G1,
                    membershipEpoch="7", aggregateId=OCC1, aggregateRevision="3", eventSeq="19", effectId=E1, originActionId=ACT1,
                    source="GROUP_REMOTE", targetConsentEpoch="5", issuedAt="2026-10-12T22:00:00Z", expiresAt="2026-10-12T22:02:00Z",
                    payload=dumps(payload))


def protocol_fixture():
    emoji_title = "😀" * 80  # 80 characters, 320 UTF-8 bytes (PRD 6.4 제목80자 최대 멀티바이트)
    golden = []
    for name, env in [("alarm-upsert-worst-case", upsert_envelope(upsert_payload(emoji_title))), ("stop-compact-command", stop_envelope()),
                      ("escaping-title", upsert_envelope(upsert_payload('quote " backslash \\ newline \n $x ${y} 한글'), "aaaaaaaa-0000-4000-8000-000000000003"))]:
        data = fcm_data(env)
        golden.append({"name": name, "wire": dumps(env), "fcmBytes": size(data), "fcmData": data})
    big = upsert_envelope(upsert_payload(emoji_title, own_states=4, effects=4), "aaaaaaaa-0000-4000-8000-000000000004")
    big_size = size(fcm_data(big))
    hint_payload = {"type": "SYNC_FETCH_HINT", "aggregateId": A1, "revision": "9007199254740993", "cursor": "18446744", "reason": "PAYLOAD_TOO_LARGE"}
    hint = envelope(eventId="aaaaaaaa-0000-4000-8000-000000000004", channel="STATE", type="SYNC_FETCH_HINT", groupId=G1, membershipEpoch="7",
                    aggregateId=A1, aggregateRevision="9007199254740993", eventSeq="18446744", issuedAt="2026-10-12T21:00:00.500Z",
                    payload=dumps(hint_payload))
    boundary = []
    for label, value in [("ascii", "a" * 3492), ("ascii", "a" * 3493), ("hangul-3-bytes", "한" * 1164), ("hangul-3-bytes", "한" * 1164 + "a"),
                         ("quote-escaped-2-bytes", '"' * 1746), ("quote-escaped-2-bytes", '"' * 1746 + "a"), ("emoji-4-bytes", "😀" * 873)]:
        data = {"k": value}
        boundary.append({"label": label, "char": value[0], "count": len(value) - (1 if value.endswith("a") and value[0] != "a" else 0),
                         "suffix": "a" if value.endswith("a") and value[0] != "a" else "", "bytes": size(data), "fits": size(data) <= 3500})
    stop = json.loads(dumps(stop_envelope()))
    ctx = {"userId": U1, "deviceId": D1, "sessionEpoch": "4", "membershipEpochs": {G1: "7"}}
    validator = [
        {"name": "accepted", "now": "2026-10-12T22:01:00Z", "expect": None},
        {"name": "schema-newer", "set": {"schemaVersion": 2}, "now": "2026-10-12T22:01:00Z", "expect": "UNSUPPORTED", "reason": "SCHEMA_VERSION"},
        {"name": "plan-algorithm", "set": {"planAlgorithmVersion": 2}, "now": "2026-10-12T22:01:00Z", "expect": "UNSUPPORTED", "reason": "PLAN_ALGORITHM"},
        {"name": "channel-mismatch", "set": {"channel": "STATE"}, "now": "2026-10-12T22:01:00Z", "expect": "FAILED", "reason": "CHANNEL_MISMATCH"},
        {"name": "command-without-ttl", "remove": ["expiresAt"], "now": "2026-10-12T22:01:00Z", "expect": "FAILED", "reason": "COMMAND_TTL_MISSING"},
        {"name": "command-ttl-121s", "set": {"expiresAt": "2026-10-12T22:02:01Z"}, "now": "2026-10-12T22:01:00Z", "expect": "FAILED", "reason": "COMMAND_TTL_TOO_LONG"},
        {"name": "other-install", "set": {"targetDeviceId": "d1d1d1d1-0000-4000-8000-000000000002"}, "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "TARGET_MISMATCH"},
        {"name": "other-user", "set": {"targetUserId": U2}, "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "TARGET_MISMATCH"},
        {"name": "old-session", "set": {"sessionEpoch": "3"}, "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "SESSION_EPOCH"},
        {"name": "old-membership", "set": {"membershipEpoch": "6"}, "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "MEMBERSHIP_EPOCH"},
        {"name": "left-group", "ctx": {"membershipEpochs": {}}, "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "MEMBERSHIP_EPOCH"},
        {"name": "ttl-passed", "now": "2026-10-12T22:02:00Z", "expect": "STALE", "reason": "EXPIRED"},
        {"name": "in-group-epoch-omitted", "remove": ["membershipEpoch"], "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "MEMBERSHIP_EPOCH"},
        # The 120-second limit is a command's (PRD 7.3 제어 TTL); a STATE message with a longer expiresAt is taken until it expires.
        {"name": "state-ttl-is-not-a-command-ttl", "set": {"channel": "STATE", "type": "SYNC_FETCH_HINT", "expiresAt": "2026-10-12T22:10:00Z",
                                                            "payload": dumps({"type": "SYNC_FETCH_HINT", "aggregateId": OCC1, "revision": "3", "cursor": "19", "reason": "PAYLOAD_TOO_LARGE"})},
         "remove": ["effectId", "originActionId", "source", "targetConsentEpoch"], "now": "2026-10-12T22:05:00Z", "expect": None},
    ]
    # SPEC 6.3: a group message for a group this device is not in is refused even when the envelope leaves its epoch out
    # (validator's base and ctx; the frozen Kotlin validator compares null with null here and takes it).
    left_group = [
        {"name": "left-group-epoch-omitted", "remove": ["membershipEpoch"], "ctx": {"membershipEpochs": {}}, "now": "2026-10-12T22:01:00Z",
         "expect": "STALE", "reason": "MEMBERSHIP_EPOCH"},
        {"name": "only-another-group-epoch-omitted", "remove": ["membershipEpoch"], "ctx": {"membershipEpochs": {"88888888-8888-4888-8888-888888888888": "7"}},
         "now": "2026-10-12T22:01:00Z", "expect": "STALE", "reason": "MEMBERSHIP_EPOCH"},
    ]
    priority = [{"type": "STOP_OCCURRENCE", "ringing": True, "expect": "HIGH"}, {"type": "STOP_OCCURRENCE", "ringing": False, "expect": "NORMAL"},
                {"type": "SNOOZE_OCCURRENCE", "ringing": True, "expect": "HIGH"}, {"type": "ALARM_UPSERT", "ringing": True, "expect": "NORMAL"},
                {"type": "MEMBER_STATE_CHANGED", "ringing": True, "expect": "NORMAL"}, {"type": "SYNC_FETCH_HINT", "ringing": True, "expect": "NORMAL"}]
    request = {"actionId": ACT1, "type": "SNOOZE", "requestedScope": "CONSENTED_GROUP", "baseMemberRevision": "3",
               "clientActionAt": "2026-10-12T22:01:00Z", "snoozeUntil": "2026-10-12T22:06:00Z"}
    requests = {"valid": [dumps(request)],
                "invalid": [dumps(dict(request, targetUserIds=[U2])), dumps(dict(request, baseMemberRevision=3)), dumps(dict(request, baseMemberRevision="03"))]}
    # Review M1 #1: optional fields added inside the same schemaVersion must not break older clients.
    stop_env = stop_envelope()
    stop_payload = json.loads(stop_env["payload"])
    future_payload = dict(stop_payload, futurePayloadField=1)
    future_payload["effect"] = dict(stop_payload["effect"], futureEffectField=True)
    future_env = dict(stop_env, futureEnvelopeField="x", payload=dumps(future_payload))
    future_type = envelope(eventId="aaaaaaaa-0000-4000-8000-000000000009", channel="STATE", type="FUTURE_TYPE", aggregateId=A1,
                           aggregateRevision="1", eventSeq="20", issuedAt="2026-10-12T22:00:00Z", payload=dumps({"type": "FUTURE_TYPE"}))
    forward = {
        "base": dumps(stop_env),
        "withUnknownFields": dumps(future_env),
        "fcmWithUnknownKey": dict(fcm_data(stop_env), futureKey="v"),
        "newerSchema": dumps(dict(future_type, schemaVersion=2)),
        "unknownTypeSameSchema": dumps(future_type),
        "notAnObject": "[1]",
        "notJson": '{"schemaVersion":',
    }
    write("protocol.json", {
        "description": "PRD 7.3 wire format. Golden bytes produced by tools/reference.py with explicit field order; Kotlin must encode identically.",
        "golden": golden,
        "oversize": {"wire": dumps(big), "fcmBytes": big_size, "cursor": "18446744", "hintWire": dumps(hint), "hintBytes": size(fcm_data(hint))},
        "sizeBoundary": boundary,
        "decimal": {"valid": ["0", "1", "9007199254740993", "9223372036854775807"],
                    "invalid": ["", "01", "+1", "-1", "1e3", "1.0", " 1", "9223372036854775808", "0x10"]},
        "forwardCompat": forward,
        "validator": {"base": stop, "ctx": ctx, "cases": validator},
        "leftGroup": left_group,
        "priority": priority,
        "actionRequests": requests,
        "instants": [{"in": "2026-10-13T07:00:00+09:00", "out": "2026-10-12T22:00:00Z"}, {"in": "2026-10-12T22:00:00.5Z", "out": "2026-10-12T22:00:00.500Z"},
                     {"in": "2026-10-12T22:00:00.000001Z", "out": "2026-10-12T22:00:00.000001000Z"}],
    })


if __name__ == "__main__":
    protocol_fixture()


# ---- consentMatrix.json: PRD 9.1 행동별 동의 조합, expectation by an independent formula ----
def consent_matrix():
    actor, target = U1, U2
    actor_states = [("off", False, "SELF_DEVICES"), ("allow-self", True, "SELF_DEVICES"), ("allow-group", True, "CONSENTED_GROUP")]
    cases = []
    for kind in ["DISMISS", "SNOOZE"]:
        for label, allow, scope in actor_states:
            for requested in ["SELF_DEVICES", "CONSENTED_GROUP"]:
                for rd in [False, True]:
                    for rs in [False, True]:
                        for share in [False, True]:
                            if requested == "SELF_DEVICES":
                                no = "SELF_SCOPE"
                            elif not allow:
                                no = "ACTOR_CONSENT_OFF"
                            elif scope != "CONSENTED_GROUP":
                                no = "ACTOR_SCOPE_SELF"
                            else:
                                no = None
                            recipient_allows = rd if kind == "DISMISS" else rs
                            targeted = no is None and recipient_allows
                            skipped = None if no is not None or recipient_allows else "CONSENT_OFF"
                            cases.append({"type": kind, "actor": label, "actorAllow": allow, "actorScope": scope, "requested": requested,
                                          "recipientAllowDismiss": rd, "recipientAllowSnooze": rs, "shareResponse": share,
                                          "noFanOut": no, "targeted": targeted, "skipped": skipped,
                                          "visibleActorId": actor if targeted and share else None})
    write("consentMatrix.json", {
        "description": "PRD 9.1 행동별 동의 조합: type x actor consent/scope x requested scope x recipient dismiss/snooze consent x shareResponse. Target is ringing with fresh evidence and an empty gate, so only consent/scope decide. Generated by tools/reference.py from an independent formula.",
        "alarm": A1, "actor": actor, "target": target, "plannedAt": "2026-10-13T07:00:00Z", "clientActionAt": "2026-10-13T07:01:00Z",
        "serverReceivedAt": "2026-10-13T07:01:01Z", "ringingReportedAt": "2026-10-13T07:00:55Z", "cases": cases})


if __name__ == "__main__":
    consent_matrix()


# ---- memberReducer.json serverView: the server's row projection, re-checked with an independent formula (SPEC.md 4.2) ----
def server_view(planned, own, applied, now):
    kind = (own or {}).get("kind", "NONE")
    if kind == "DISMISSED":
        source = "SELF"
    elif any(e["type"] == "DISMISS" for e in applied):
        source = "GROUP_APPLIED"
    else:
        source = None
    if source is not None:
        return "DISMISSED", source
    if now >= planned + dt.timedelta(minutes=60):  # occurrence expiry (SPEC.md 2.6)
        return "EXPIRED", None
    if kind == "SNOOZED" or any(e["type"] == "SNOOZE" for e in applied):
        return "SNOOZED", None
    return "SCHEDULED", None


def check_server_view():
    data = json.loads((ROOT / "memberReducer.json").read_text(encoding="utf-8"))
    planned = parse_utc(data["plannedAt"])
    bad = []
    for c in data["serverView"]:
        for view in c["views"]:
            got = server_view(planned, c.get("own"), c["applied"], parse_utc(view["now"]))
            if got != (view["status"], view["dismissSource"]):
                bad.append((c["name"], view["now"], got))
    return bad


# ---- memberReducer.json scenarios made only of serverState events: an independent model of the confirmed-state rules (SPEC.md 4.2) ----
def server_state_scenario(planned, sc):
    """Replays serverState events: seen eventIds first, then membership epoch, revision guard, terminal rule. Returns mismatches."""
    expiry = planned + dt.timedelta(minutes=60)
    epoch = sc.get("membershipEpoch")
    seen, own, learned, bad = [], {"kind": "NONE"}, None, []
    for i, step in enumerate(sc["steps"]):
        if "check" in step:
            c = step["check"]
            now = parse_utc(c["at"])
            kind = own.get("kind", "NONE")
            until = parse_utc(own["snoozeUntil"]) if kind == "SNOOZED" else None
            status = "DISMISSED" if kind == "DISMISSED" else "EXPIRED" if now >= expiry else "SNOOZED" if until is not None else "SCHEDULED"
            ring = planned if status == "SCHEDULED" else until if status == "SNOOZED" and learned < until < expiry else None
            got = {"status": status, "ownKind": kind, "dismissSource": "SELF" if kind == "DISMISSED" else None,
                   "nextRingAt": utc_text(ring) if ring is not None else None}
            for k, v in c.items():
                if k == "at":
                    continue
                if k not in got:
                    bad.append((sc["name"], i, f"check key {k} not modelled"))
                elif got[k] != v:
                    bad.append((sc["name"], i, k, got[k]))
            continue
        assert step["event"] == "serverState"
        if step["eventId"] in seen:
            outcome = ("DUPLICATE", None)  # a replay does not move it in the memory
        else:
            seen.append(step["eventId"])
            if len(seen) > EVENT_MEMORY:
                seen.pop(0)
            state = step["state"]
            current = int(own.get("revision", "0"))
            incoming = int(state.get("revision", "0"))
            if step.get("membershipEpoch", epoch) != epoch:
                outcome = ("REJECTED", "MEMBERSHIP_EPOCH")
            elif current > 0 and incoming == current:
                outcome = ("DUPLICATE", None)
            elif current > 0 and incoming < current:
                outcome = ("STALE", None)
            elif own.get("kind") == "DISMISSED" and state.get("kind", "NONE") != "DISMISSED":
                outcome = ("REJECTED", "TERMINAL")
            else:
                own, learned, outcome = state, parse_utc(step["at"]), ("APPLIED", None)
        if outcome[0] != step["expect"] or ("reason" in step and outcome[1] != step["reason"]):
            bad.append((sc["name"], i, outcome))
    return bad


def check_server_state_scenarios():
    data = json.loads((ROOT / "memberReducer.json").read_text(encoding="utf-8"))
    planned = parse_utc(data["plannedAt"])
    bad, checked = [], 0
    for sc in data["scenarios"]:
        if all("check" in st or st.get("event") == "serverState" for st in sc["steps"]):
            bad += server_state_scenario(planned, sc)
            checked += 1
    if not checked:
        bad.append(("no serverState-only scenario to check",))
    return bad


if __name__ == "__main__":
    mismatches = check_server_view() + check_server_state_scenarios()
    if mismatches:
        print("memberReducer mismatches:", mismatches)
        sys.exit(1)
    print("ok")
