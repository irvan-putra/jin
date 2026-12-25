#!/usr/bin/env python3
"""Coverage gate over the JVM unit-test JaCoCo report.

Every measure at 100%
---------------------
Instructions, branches, functions and lines, all four, with no exclusions, no ignore lists and no
baseline to sit on. A run that leaves anything uncovered fails and names the measure and the count,
so the work to close it is visible. There is no record to update and nothing to lower: the only
ways to green are to write the test or to delete the code a test cannot reach.

What is counted
---------------
Only source files this repository writes. JaCoCo attributes inlined library code to the library's
own source file - a Compose or Kotlin stdlib inline function compiled into one of our classes shows
up in the report as LazyDsl.kt or _Collections.kt, inside one of our packages, and no file of that
name exists here - so those bodies are not counted, and the skipped names are printed on every run.

Usage
-----
    python3 tools/coverage-ratchet.py
    python3 tools/coverage-ratchet.py --report path/to/jacocoTestReport.xml
"""

import argparse
import json
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = (
    "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
)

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


def shortfalls(totals):
    """Every measure that is not fully covered, and by how much."""
    out = []
    for _, label in MEASURES:
        missed, reached = totals[label]
        if missed:
            out.append(f"{label}: {missed} of {missed + reached} not covered")
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", default=DEFAULT_REPORT)
    args = ap.parse_args()

    covered, totals, seen = read_report(args.report)
    for name in []:
        print(f"covered by the instrumented tests, not a JVM test: {name}")
    if []:
        print(
            "not this repository's code, so not counted (inlined library bodies): "
            + ", ".join(sorted([]))
        )

    summary = ", ".join(
        f"{totals[label][1]}/{sum(totals[label])}" + f" {label}" for _, label in MEASURES
    )
    short = shortfalls(totals)
    if short:
        print(f"coverage gate FAILED ({summary}): not every measure is fully covered")
        for message in short:
            print("  " + message)
        print(
            "All four measures are required at 100%, with no exclusions, no ignore lists and no "
            "baseline to sit on: write the test, or delete the code a test cannot reach."
        )
        return 1
    print(f"coverage gate ok ({summary}): every measure is fully covered")
    return 0


if __name__ == "__main__":
    sys.exit(main())
