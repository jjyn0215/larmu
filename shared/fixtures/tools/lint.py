#!/usr/bin/env python3
"""Checks shared/fixtures against the language-neutral rules of SPEC.md, and every runner manifest against the fixture set.

Run from the repository root: `python3 -I shared/fixtures/tools/lint.py [manifest ...]`. Without arguments it checks every
tracked `fixture-manifest.json` (git ls-files). Exit 1 with one line per problem; nothing is rewritten.

- Layout (SPEC.md 1): suites are the top-level *.json; data/ holds tables a suite names; tools/, README.md and SPEC.md.
- Sections (SPEC.md 1, 7.1): each suite has exactly the sections SECTIONS lists, of the listed kind, none empty; inside them the
  item lists in NONEMPTY (steps, cases, runs …) are not empty either.
- Notation (SPEC.md 2.2): 64-bit integers are canonical decimal strings (or null), 32-bit counts are JSON integers (or null),
  instants are RFC 3339 text. FCM data maps hold strings by definition and are skipped.
- Manifests (SPEC.md 7): every suite named once; "apply", {"skip": reason} or a section split covering every section once.
"""
import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
REPO = ROOT.parents[1]

# SPEC.md 2.2: kinds by key. A key keeps one kind in every suite.
INT64 = {"version", "scheduleVersion", "revision", "membershipEpoch", "currentMembershipEpoch", "targetConsentEpoch",
         "dismissConsentEpoch", "snoozeConsentEpoch", "epoch", "current", "incoming", "actionRevision", "baseMemberRevision",
         "baseRevision", "currentRevision", "expectedRevision", "grantBase", "cursor", "sessionEpoch", "aggregateRevision",
         "eventSeq", "memberStateRevision"}
INT64_LISTS = {"versions"}  # a list of schedule versions (scalars); a list of version objects is not affected
INT64_MAPS = {"membershipEpochs"}
INT32 = {"snoozeMinutes", "ownSnoozeCount", "remoteSnoozeCount", "snoozeCount", "totalSnoozeCount", "hiddenCount", "canSnooze",
         "count", "times", "bytes", "fcmBytes", "hintBytes", "toleranceMinutes", "inactiveAfterDays", "schemaVersion", "planAlgorithmVersion"}
INSTANTS = {"plannedAt", "effectiveAt", "deletedAt", "ringableFrom", "now", "at", "from", "until", "after", "expiresAt", "snoozeUntil",
            "actionAt", "clientActionAt", "serverReceivedAt", "reportedAt", "ringingReportedAt", "acceptedAt", "joinedAt",
            "lastActiveAt", "respondedAt", "publicUpdatedAt", "retainAfter", "issuedAt", "dueAt", "nextRingAt", "utc"}
STRING_MAPS = {"fcmData", "fcmWithUnknownKey"}  # FCM data: every value a string (SPEC.md 6.3)

# SPEC.md 1 and 7.1: the sections of every suite as SPEC.md names them (list = array section, dict = object section). Runners count
# items per section, so a section must be added here and in SPEC.md before a fixture may carry it; none may be empty.
SECTIONS = {
    "consent": {"policy": list, "localConsent": list, "fanOut": list, "visibility": list, "groupView": list},
    "consentMatrix": {"cases": list},
    "draft": {"outcomes": list, "flows": list},
    "memberReducer": {"scenarios": list, "revokedRedelivery": list, "serverView": list},
    "merge": {"cases": list},
    "occurrenceId": {"namespace": dict, "effectNamespace": dict, "rfcExamples": list, "cases": list, "invalid": list, "effects": list},
    "plan": {"cases": list, "invalid": list, "invalidRules": list},
    "protocol": {"golden": list, "oversize": dict, "sizeBoundary": list, "decimal": dict, "forwardCompat": dict, "validator": dict,
                 "leftGroup": list, "priority": list, "actionRequests": dict, "instants": list},
    "reconcile": {"scenarios": list},
    "reconsent": {"base": list, "simulated": list, "adopt": list, "local": list},
    "recovery": {"cases": list},
    "revision": {"guard": list, "epochs": list, "alarmSequences": list, "prune": dict, "edits": dict, "receipts": list},
    "sha1": {"cases": list},
    "snoozeGate": {"matrix": list, "cooldown": list, "ownActions": list},
    "sound": {"constants": dict, "ids": list, "resolve": list, "resourcePath": list},
    "stringEscaping": {},
    "succession": {"cases": list},
    "sunTimes": {"cases": list, "places": list},
    "wallTimeToUtc": {"cases": list},
}

DECIMAL = re.compile(r"0|[1-9][0-9]*")
INSTANT = re.compile(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d{1,9})?(Z|[+-]\d\d:\d\d)")
SUITE_NAME = re.compile(r"[a-z][A-Za-z0-9]*")

problems = []


def problem(where, text):
    problems.append(f"{where}: {text}")


def is_int(v):
    return isinstance(v, int) and not isinstance(v, bool)


def walk(value, where, suite, key=None):
    if isinstance(value, dict):
        for k, v in value.items():
            here = f"{where}.{k}"
            if k in STRING_MAPS:
                if not isinstance(v, dict) or not all(isinstance(x, str) for x in v.values()):
                    problem(here, "FCM data values must all be strings")
                continue
            if k in INT64 and not (v is None or (isinstance(v, str) and DECIMAL.fullmatch(v))):
                problem(here, f"64-bit integer must be a canonical decimal string or null, was {json.dumps(v)}")
            if k in INT32 and not (v is None or is_int(v)):
                problem(here, f"32-bit integer must be a JSON integer or null, was {json.dumps(v)}")
            if k in INSTANTS and not (v is None or (isinstance(v, str) and INSTANT.fullmatch(v))):
                problem(here, f"instant must be RFC 3339 text or null, was {json.dumps(v)}")
            if k in INT64_LISTS and isinstance(v, list) and all(not isinstance(x, (dict, list)) for x in v):
                for i, x in enumerate(v):
                    if not (isinstance(x, str) and DECIMAL.fullmatch(x)):
                        problem(f"{here}[{i}]", f"64-bit integer must be a canonical decimal string, was {json.dumps(x)}")
            if k in NONEMPTY and where != suite and v == []:
                problem(here, "empty item list (nothing would be judged)")
            if k in INT64_MAPS and isinstance(v, dict):
                for g, x in v.items():
                    if not (isinstance(x, str) and DECIMAL.fullmatch(x)):
                        problem(f"{here}.{g}", f"64-bit integer must be a canonical decimal string, was {json.dumps(x)}")
            walk(v, here, suite, k)
    elif isinstance(value, list):
        for i, v in enumerate(value):
            walk(v, f"{where}[{i}]", suite, key)


def sections(root):
    """SPEC.md 1: a section is a top-level key holding an array or an object; scalars are parameters."""
    return [k for k, v in root.items() if isinstance(v, (list, dict))]


# SPEC.md 1: lists inside a section that hold the items a runner judges. An empty one would pass with nothing compared.
NONEMPTY = {"steps", "cases", "runs", "views", "ops", "valid", "invalid"}


def check_sections(suites):
    for suite, root in suites.items():
        expected = SECTIONS.get(suite)
        if expected is None:
            problem(suite, "suite has no section list (add it to SECTIONS and SPEC.md)")
            continue
        own = sections(root)
        for x in own:
            if x not in expected:
                problem(f"{suite}.{x}", "unknown section (not in SECTIONS/SPEC.md)")
            elif not isinstance(root[x], expected[x]):
                problem(f"{suite}.{x}", f"section must be an {'array' if expected[x] is list else 'object'}")
            elif not root[x]:
                problem(f"{suite}.{x}", "empty section")
        for x in expected:
            if x not in root:
                problem(f"{suite}.{x}", "section missing")
            elif x not in own:
                problem(f"{suite}.{x}", f"section must be an {'array' if expected[x] is list else 'object'}")


def load_suites():
    suites = {}
    for entry in sorted(ROOT.iterdir()):
        name = entry.name
        if entry.is_dir():
            if name not in ("data", "tools", "__pycache__"):
                problem(name, "unexpected directory (suites are top-level *.json; tables go in data/)")
            continue
        if name in ("README.md", "SPEC.md"):
            continue
        if entry.suffix != ".json":
            problem(name, "unexpected file")
            continue
        if not SUITE_NAME.fullmatch(entry.stem):
            problem(name, "suite names are lowerCamelCase")
        try:
            root = json.loads(entry.read_text(encoding="utf-8"))
        except ValueError as e:
            problem(name, f"not JSON: {e}")
            continue
        if not isinstance(root, dict):
            problem(name, "a suite is a JSON object")
            continue
        suites[entry.stem] = root
    return suites


def check_data(suites):
    named = set()
    for suite, root in suites.items():
        for k, v in root.items():
            if isinstance(v, str) and v.startswith("data/"):
                named.add(v)
                if not (ROOT / v).is_file():
                    problem(f"{suite}.{k}", f"names missing data file {v}")
    for f in sorted((ROOT / "data").glob("*")):
        rel = f"data/{f.name}"
        if rel not in named:
            problem(rel, "no suite names this data file")
        elif f.suffix == ".json":
            try:
                json.loads(f.read_text(encoding="utf-8"))
            except ValueError as e:
                problem(rel, f"not JSON: {e}")


def check_manifest(path, suites):
    where = str(path.relative_to(REPO)) if path.is_relative_to(REPO) else str(path)
    try:
        m = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        problem(where, f"unreadable: {e}")
        return
    if not isinstance(m, dict) or set(m) - {"runner", "description", "suites"}:
        problem(where, "keys are runner, description, suites")
        return
    if not isinstance(m.get("runner"), str) or not m["runner"].strip():
        problem(where, "runner must name the runner")
    declared = m.get("suites")
    if not isinstance(declared, dict):
        problem(where, "suites must be an object")
        return
    for s in sorted(set(suites) - set(declared)):
        problem(where, f"suite {s} is not declared")
    for s in sorted(set(declared) - set(suites)):
        problem(where, f"suite {s} has no fixture file")
    for s, v in declared.items():
        if s not in suites:
            continue
        here = f"{where}: {s}"
        if v == "apply":
            continue
        if not isinstance(v, dict):
            problem(here, 'must be "apply", {"skip": reason} or {"apply": [sections], "skip": {section: reason}}')
            continue
        if set(v) == {"skip"} and isinstance(v["skip"], str):
            if not v["skip"].strip():
                problem(here, "a skipped suite needs a reason")
            continue
        if set(v) != {"apply", "skip"} or not isinstance(v["apply"], list) or not isinstance(v["skip"], dict):
            problem(here, 'a section split is {"apply": [sections], "skip": {section: reason}}')
            continue
        own = sections(suites[s])
        named = list(v["apply"]) + list(v["skip"])
        if not v["apply"] or not v["skip"]:
            problem(here, 'a split needs sections on both sides (else use "apply" or {"skip": reason})')
        for x in sorted(set(own) - set(named)):
            problem(here, f"section {x} is neither applied nor skipped")
        for x in sorted(set(named) - set(own)):
            problem(here, f"section {x} does not exist")
        if len(named) != len(set(named)):
            problem(here, "a section is named twice")
        for x, reason in v["skip"].items():
            if not isinstance(reason, str) or not reason.strip():
                problem(here, f"skipped section {x} needs a reason")


def main(args):
    suites = load_suites()
    for suite, root in suites.items():
        walk(root, suite, suite)
    check_sections(suites)
    check_data(suites)
    if args:
        manifests = [pathlib.Path(a).resolve() for a in args]
    else:
        listed = subprocess.run(["git", "ls-files", "--", "*fixture-manifest.json"], cwd=REPO, capture_output=True, text=True, check=True)
        manifests = [REPO / line for line in listed.stdout.splitlines() if line]
        if not manifests:
            problem("manifests", "no fixture-manifest.json is tracked")
    for path in manifests:
        check_manifest(path, suites)
    for p in problems:
        print(p)
    if problems:
        sys.exit(1)
    print(f"ok: {len(suites)} suites, {len(manifests)} manifest(s)")


if __name__ == "__main__":
    main(sys.argv[1:])
