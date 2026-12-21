#!/usr/bin/env python3
"""Coverage ratchet over the merged (JVM + instrumented) JaCoCo report.

Why a ratchet and not a fixed number
------------------------------------
The target is 100% lines and branches, with no exclusions and no ignore list. That is where this
ends. It is not where it starts: PythonBridge, the engine and the model wrappers' success path
only become measurable once the instrumented classes run on an emulator, so a 1.0 gate switched on
today would fail on code nobody has written a test for yet and would say nothing about whether
anything got worse.

A ratchet keeps the gate honest in the meantime: every file's covered line count is recorded, and
a run fails when any file covers fewer lines than its record or covers nothing at all. Coverage
can only go up, and the end state is still 1.0 rather than a lower bar someone picked once.

Per file, not only the total: a total alone lets a new file at zero hide behind a file that
improved. Each source file is checked against its own recorded figure, so a new file starts at its
real number (and fails if that number is zero) instead of disappearing into an average.

Raising the baseline
--------------------
`--update` rewrites the baseline from the report it just read. It only ever raises a figure: a run
that comes in lower is a regression, and recording it would be the same as lowering the gate.
`--force` exists for the one legitimate case - a source file was deleted or renamed and its entry
has to go - and it is meant to be used by hand, with the deletion in the same commit.
`--print-baseline` writes nothing and prints the JSON, for the run that has to hand the numbers
back to a person.

Both counters, the same way
---------------------------
Lines are not the whole story: a file can keep every line covered while losing the branches inside
those lines, and a test that stops taking one side of an if is exactly that. So the covered branch
count is recorded and ratcheted beside the line count, per file and in total, with the same three
failures: below its record, at zero, or above the record without the baseline following.

The check also fails when the report is ABOVE the record. A ratchet that only refuses to go down
is a floor, not a ratchet: it can sit still while coverage climbs and then wave through a later
drop back to the old floor. So a run that covers more lines than the baseline records is red until
the baseline is raised with `--update` and committed in the same change. That is what makes "only
ever up" true instead of remembered.

Usage
-----
    python3 tools/coverage-ratchet.py                  # check (CI)
    python3 tools/coverage-ratchet.py --update         # raise the baseline
    python3 tools/coverage-ratchet.py --print-baseline # show the JSON, write nothing

It lives beside coverage-summary.py and coverage-missed.py, the two scripts the same job runs on
the same report. The repository's Python check covers the root tools/ directory (the app's Python
side) at 100%; this is build tooling for the Android half, like device-coverage.sh.
"""

import argparse
import json
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = (
    "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
)
DEFAULT_BASELINE = "tools/coverage-baseline.json"

# The four measures the gate covers. Every one of them is ratcheted per file and in total, and a
# measure missing from either the report or the baseline fails the check: the gate's scope can only
# grow, never shrink silently.
MEASURES = (
    ("INSTRUCTION", "instructions"),
    ("BRANCH", "branches"),
    ("METHOD", "functions"),
    ("LINE", "lines"),
)


def read_report(path):
    """Covered and total counts for each measure, per source file and for the whole run."""
    root = ET.parse(path).getroot()
    covered = {label: {} for _, label in MEASURES}
    totals = {label: (0, 0) for _, label in MEASURES}
    seen = set()
    for pkg in root.iter("package"):
        pkg_name = pkg.get("name", "")
        for sf in pkg.iter("sourcefile"):
            counts = {}
            for c in sf:
                kind = c.get("type")
                if kind in dict(MEASURES):
                    counts[kind] = (
                        int(c.get("missed") or 0),
                        int(c.get("covered") or 0),
                    )
            key = pkg_name + "/" + sf.get("name")
            for kind, label in MEASURES:
                if kind not in counts:
                    continue
                seen.add(label)
                # A file with no instances of a measure carries no counter for it; it is not a
                # file at zero. Only a file that has them and covers none is.
                if sum(counts[kind]) > 0:
                    covered[label][key] = counts[kind][1]
    for c in root:
        kind = c.get("type")
        if kind in dict(MEASURES):
            totals[dict(MEASURES)[kind]] = (
                int(c.get("missed") or 0),
                int(c.get("covered") or 0),
            )
    return covered, totals, seen


def baseline_json(covered, totals):
    return (
        json.dumps(
            {
                "totals": {label: totals[label][1] for _, label in MEASURES},
                "files": {
                    label: dict(sorted(covered[label].items())) for _, label in MEASURES
                },
            },
            indent=1,
        )
        + "\n"
    )


def shortfalls(totals):
    """Every measure that is not fully covered, and by how much.

    The ratchet alone compares covered counts, so code added without a test - covered stays put, the
    total rises - would slip through it. This is the other half of the same rule: all four measures
    at 100%, no exclusions and no ignore lists, so new code arrives with its test or not at all.
    """
    out = []
    for _, label in MEASURES:
        missed, reached = totals[label]
        if missed:
            out.append(f"{label}: {missed} of {missed + reached} not covered")
    return out


def compare(now, now_total, record, recorded_total, label):
    """What fell below its record, and what rose without the record following."""
    fell = []
    behind = []
    for name in sorted(now):
        value = now[name]
        recorded = record.get(name)
        if value == 0:
            fell.append(f"{name}: 0 covered {label}")
        elif recorded is not None and value < recorded:
            fell.append(f"{name}: {recorded} -> {value} covered {label}")
    if now_total < recorded_total:
        fell.append(f"total: {recorded_total} -> {now_total} covered {label}")

    for name in sorted(now):
        value = now[name]
        recorded = record.get(name)
        if recorded is None:
            behind.append(f"{name}: not in the baseline ({value} covered {label})")
        elif value > recorded:
            behind.append(f"{name}: {recorded} -> {value} covered {label}")
    if now_total > recorded_total:
        behind.append(f"total: {recorded_total} -> {now_total} covered {label}")
    return fell, behind


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", default=DEFAULT_REPORT)
    ap.add_argument("--baseline", default=DEFAULT_BASELINE)
    ap.add_argument("--update", action="store_true")
    ap.add_argument("--force", action="store_true")
    ap.add_argument("--print-baseline", action="store_true")
    args = ap.parse_args()

    if not os.path.exists(args.report):
        print(
            f"no merged report at {args.report}: the device step produced nothing to check"
        )
        return 1
    covered, totals, seen = read_report(args.report)
    missing = [label for _, label in MEASURES if label not in seen]
    if missing:
        print(
            "the report has no " + ", ".join(missing) + " measure: the gate lost part of its scope"
        )
        return 1

    if args.print_baseline:
        sys.stdout.write(baseline_json(covered, totals))
        return 0

    if args.update:
        try:
            with open(args.baseline) as fh:
                old = json.load(fh)
        except FileNotFoundError:
            old = {"totals": {}, "files": {}}
        old_totals = old.get("totals", {})
        old_files = old.get("files", {})
        absent = [label for _, label in MEASURES if label not in old_totals]
        if absent:
            print(
                "the baseline has no "
                + ", ".join(absent)
                + " record: the gate's scope cannot shrink, so this is a failure, not an update"
            )
            return 1
        fell = []
        for _, label in MEASURES:
            measure_fell, _ = compare(
                covered[label],
                totals[label][1],
                old_files.get(label, {}),
                old_totals[label],
                label,
            )
            fell += measure_fell
        gone = [n for n in old_files.get("lines", {}) if n not in covered["lines"]]
        if (fell or gone) and not args.force:
            for message in fell:
                print(f"refusing to lower {message}")
            for name in gone:
                print(
                    f"{name} is gone from the report; --force if it was deleted on purpose"
                )
            print(
                "A ratchet only goes up. Fix the regression, or use --force for a deletion."
            )
            return 1
        short = shortfalls(totals)
        if short:
            print("refusing to record a baseline that is not fully covered:")
            for message in short:
                print("  " + message)
            print(
                "The record may only ever say 100% of what exists: write the test, or delete the "
                "code a test cannot reach."
            )
            return 1
        with open(args.baseline, "w") as fh:
            fh.write(baseline_json(covered, totals))
        print(
            "baseline written: "
            + ", ".join(
                f"{totals[label][1]}/{sum(totals[label])} {label}" for _, label in MEASURES
            )
            + f", {len(covered['lines'])} files"
        )
        return 0

    try:
        with open(args.baseline) as fh:
            base = json.load(fh)
    except FileNotFoundError:
        print(f"no baseline at {args.baseline}: run with --update once, deliberately")
        return 1
    base_totals = base.get("totals", {})
    base_files = base.get("files", {})
    absent = [label for _, label in MEASURES if label not in base_totals]
    if absent:
        print(
            "the baseline has no "
            + ", ".join(absent)
            + " record: the gate's scope cannot shrink, so this run fails until it is recorded"
        )
        return 1

    fell = []
    behind = []
    for _, label in MEASURES:
        measure_fell, measure_behind = compare(
            covered[label],
            totals[label][1],
            base_files.get(label, {}),
            base_totals[label],
            label,
        )
        fell += measure_fell
        behind += measure_behind

    summary = ", ".join(
        f"{totals[label][1]}/{sum(totals[label])} {label}" for _, label in MEASURES
    )
    short = shortfalls(totals)
    if short:
        print(f"coverage gate FAILED ({summary} now): not every measure is fully covered")
        for message in short:
            print("  " + message)
        print(
            "All four measures are required at 100%, with no exclusions and no ignore lists: "
            "write the test, or delete the code a test cannot reach."
        )
        return 1
    if fell:
        print(f"coverage ratchet FAILED ({summary} now, against the record)")
        for message in fell:
            print("  " + message)
        print("Nothing may drop and nothing may sit at zero. Raise it, do not lower the gate.")
        return 1
    if behind:
        print(f"coverage ratchet did not rise ({summary} now, against the record)")
        for message in behind:
            print("  " + message)
        print(
            "Coverage went up and the record did not follow. Run "
            "tools/coverage-ratchet.py --update and commit "
            "android/tools/coverage-baseline.json in the same change."
        )
        return 1

    print(
        f"coverage ratchet ok: {summary}, {len(covered['lines'])} files, "
        "every measure at or above its record"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
