#!/bin/sh
# Record this run's coverage point in coverage-history.json and push it, without losing to a
# second writer of the same file.
#
#     ci/record-coverage.sh python3 tools/coverage_point.py --jacoco path/to/jacocoTestReport.xml
#     ci/record-coverage.sh python3 ci/coverage_point.py --coverage-json coverage.json
#
# The Code checks job and the emulator job both write this one file on the same push, and two
# pushes can land at the same moment, so one of them usually loses. Retrying on the same commit
# cannot recover: that commit's parent is the old head, so every later push from it is rejected
# again and the run's point is silently dropped. Each retry here moves this branch onto the
# remote's head first, takes the remote's file, and re-applies this run's point to it. The
# appender is idempotent on the run id, so a retry after a push that did land records nothing a
# second time.
#
# Exits non-zero when no attempt could push: a run whose point never reached the history must not
# look green.
#
#     COVERAGE_ATTEMPTS=5   how many pushes to try (default 5)
#     COVERAGE_REMOTE=origin, COVERAGE_BRANCH=main   where the history lives
set -eu

[ "$#" -gt 0 ] || {
    echo "usage: ci/record-coverage.sh <appender> [args...]" >&2
    exit 2
}

remote=${COVERAGE_REMOTE:-origin}
branch=${COVERAGE_BRANCH:-main}
history=coverage-history.json
attempts=${COVERAGE_ATTEMPTS:-5}

git config user.name irvan-putra
git config user.email irvan.putra@gmail.com

attempt=1
while :; do
    "$@"
    git add "$history"
    if git diff --cached --quiet; then
        echo "this run is already recorded"
        exit 0
    fi
    git commit -q -m "chore: record this run's coverage"
    if git push -q "$remote" "HEAD:$branch"; then
        echo "pushed this run's coverage record (attempt $attempt)"
        exit 0
    fi
    if [ "$attempt" -ge "$attempts" ]; then
        echo "no coverage point was recorded: $attempt push attempts were rejected" >&2
        exit 1
    fi
    git fetch -q "$remote" "$branch"
    git reset -q --soft "$remote/$branch"
    git checkout -q "$remote/$branch" -- "$history"
    attempt=$((attempt + 1))
done
