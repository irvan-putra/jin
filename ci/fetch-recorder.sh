#!/bin/sh
# Fetch the one coverage recorder from patuh, at the commit RATCHET_REF names.
#
# The recorder is not carried in this repository. It is one file, in patuh, fetched at run time, so
# the point this repository writes is the same shape as every other repository's: a scope, a source
# hash over the paths it measured, the figures, and the counts the page reads.
#
# Writes $RUNNER_TEMP/coverage_point.py (or /tmp outside Actions) and prints the sha it fetched, so
# a run's log says which recorder wrote its point. A fetch that fails exits non-zero: a run whose
# point could not be recorded must not read as a run that recorded one.
set -eu

ref="${RATCHET_REF:?RATCHET_REF is not set; the pin lives in the workflow that records this repository}"
out="${RUNNER_TEMP:-/tmp}/coverage_point.py"
url="https://raw.githubusercontent.com/irvan-putra/patuh/$ref/tools/coverage_point.py"

curl -fsSL --retry 3 --retry-delay 2 "$url" -o "$out"
echo "recorder $(sha256sum "$out" | cut -c1-12) from patuh $ref"
