#!/usr/bin/env python3
"""Coverage gate over the JaCoCo report.

Every measure at 100, tests included
------------------------------------
Instructions, branches, functions and lines, all four, over everything this repository writes -
product code and its tests alike, since the tests are code too and nothing here is out of checks.
No exclusions, no ignore lists, no baseline to sit on. A run that leaves anything uncovered fails
and names the measure and the count.

Two figures, one check
----------------------
The gate holds the total, tests included. It also prints the product-only figure beside it, from
the same report and the same pass, so the two can never disagree: a movement in the total is
attributable to a movement in one of them, and a gap is described in the product number, which is
the one that says what the app itself leaves unproven.

What is counted
---------------
Only source files this repository has on disk, under its own source roots. JaCoCo attributes
inlined library code to the library's own source file - a Compose or Kotlin stdlib inline function
compiled into one of our classes shows up as LazyDsl.kt or _Collections.kt, inside one of our
packages, and no file of that name exists here - so those bodies are not counted, and the skipped
names are printed on every run.

Usage
-----
    python3 tools/coverage-ratchet.py
    python3 tools/coverage-ratchet.py --report path/to/jacocoTestReport.xml
"""

import argparse
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = "app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"

MEASURES = (
    ("INSTRUCTION", "instructions"),
    ("BRANCH", "branches"),
    ("METHOD", "functions"),
    ("LINE", "lines"),
)

# Every place this repository keeps source it writes: the app, its unit tests and its instrumented
# tests. The gate covers all of them.
SOURCE_ROOTS = ('app/src/androidTest/java', 'app/src/main/java', 'app/src/test/java', 'probe/src/main/java')

# The subset that is the product itself. Reported beside the total, never instead of it.
PRODUCT_ROOTS = ('app/src/main/java', 'probe/src/main/java')

# Files measured somewhere other than a JVM test, named because the platform needs a phone: they
# are counted by the instrumented run in CI, which is a different run, not an exemption.
NATIVE_ONLY = ()


def native_only(pkg_name, file_name):
    return (pkg_name + "/" + file_name) in NATIVE_ONLY


def own_source(pkg_name, file_name):
    return any(
        os.path.exists(os.path.join(root, pkg_name, file_name)) for root in SOURCE_ROOTS
    )


def is_product(pkg_name, file_name):
    return any(
        os.path.exists(os.path.join(root, pkg_name, file_name)) for root in PRODUCT_ROOTS
    )


def read_report(path):
    """Covered and total counts per measure: every owned file, and the product subset."""
    root = ET.parse(path).getroot()
    skipped = []
    native = []
    totals = {label: [0, 0] for _, label in MEASURES}
    product = {label: [0, 0] for _, label in MEASURES}
    files = 0
    for pkg in root.iter("package"):
        pkg_name = pkg.get("name", "")
        for sf in pkg.iter("sourcefile"):
            name = sf.get("name", "")
            if not own_source(pkg_name, name):
                skipped.append(pkg_name + "/" + name)
                continue
            if native_only(pkg_name, name):
                native.append(pkg_name + "/" + name)
                continue
            files += 1
            for kind, label in MEASURES:
                for c in sf.iter("counter"):
                    if c.get("type") != kind:
                        continue
                    missed = int(c.get("missed") or 0)
                    covered = int(c.get("covered") or 0)
                    totals[label][0] += missed
                    totals[label][1] += covered
                    if is_product(pkg_name, name):
                        product[label][0] += missed
                        product[label][1] += covered
    return totals, product, skipped, native, files


def line(label, counts):
    missed, covered = counts[label]
    total = missed + covered
    share = 100.0 if total == 0 else 100.0 * covered / total
    return f"{covered}/{total} {label} ({share:.2f}%)"


def summary(counts):
    return ", ".join(line(label, counts) for _, label in MEASURES)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", default=DEFAULT_REPORT)
    args = ap.parse_args()

    totals, product, skipped, native, files = read_report(args.report)
    for name in native:
        print(f"measured by the instrumented run, not a JVM test: {name}")
    if skipped:
        print(
            "not this repository's code, so not counted (inlined library bodies): "
            + ", ".join(sorted(skipped))
        )

    print(f"all sources ({files} files): {summary(totals)}")
    print(f"product only:           {summary(product)}")

    def shortfalls(counts):
        return [
            f"{label}: {counts[label][0]} of {sum(counts[label])} not covered"
            for _, label in MEASURES
            if counts[label][0]
        ]

    failed = False
    for name, counts in (("all sources, tests included", totals), ("product only", product)):
        short = shortfalls(counts)
        if short:
            failed = True
            print(f"coverage gate FAILED on {name}: not every measure is fully covered")
            for message in short:
                print("  " + message)
    if failed:
        print(
            "Both figures are required at 100 - every file this repository writes, tests included, "
            "and the product on its own: write the test, or delete the code a test cannot reach."
        )
        return 1
    print("coverage gate ok: every measure is fully covered, in both figures")
    return 0


if __name__ == "__main__":
    sys.exit(main())
