#!/bin/sh
# Record this run's coverage point in coverage-history.json and push it, without losing to a
# second writer of the same file.
#
#     ci/record-coverage.sh python3 "$RUNNER_TEMP/coverage_point.py" --jacoco path/to/jacocoTestReport.xml
#
# Two runs can write this one file at the same moment, so one of them usually loses. Retrying on
# the same commit cannot recover: that commit's parent is the old head, so every later push from
# it is rejected again and the run's point is silently dropped. Each retry here moves the branch
# onto the remote's head properly - a hard reset, so the tree is the remote's and not this
# checkout's - and then re-applies this run's point to that tree. The appender is idempotent on
# the run id, so a retry after a push that did land records nothing a second time.
#
# Exits non-zero when no attempt could push: a run whose point never reached the history must not
# look green.
#
#     COVERAGE_ATTEMPTS=5   how many pushes to try (default 5)
#     COVERAGE_REMOTE=origin, COVERAGE_BRANCH=main   where the history lives
#
# The retry moves HEAD: it resets the branch to the remote's head and re-runs the recorder. The
# recorder names the commit it was told, defaulting to the checkout, so a caller running through
# this script must pass the commit it measured explicitly - `--commit "$GITHUB_SHA"` - or a retry
# will name the remote's head instead of the run's commit. Any workflow that grows a retry of its
# own takes the same rule: move HEAD between the measurement and the write, and you pass the
# commit by hand.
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

# A record commit may touch the history file and nothing else. The retry below once committed a
# tree built from an older checkout, which deleted every file the branch had gained since that
# checkout - sapa and bidik lost test files to it on 27 December 2026. This refuses that commit
# instead of pushing it.
only_history() {
    other=$(git show --name-only --format='' HEAD | awk -v h="$history" 'NF && $0 != h { print; exit }')
    if [ -n "$other" ]; then
        echo "refusing to record: this commit would change $other as well as $history" >&2
        exit 1
    fi
}

attempt=1
while :; do
    "$@"
    git add "$history"
    if git diff --cached --quiet; then
        echo "this run is already recorded"
        exit 0
    fi
    git commit -q -m "chore: record this run's coverage"
    only_history
    if git push -q "$remote" "HEAD:$branch"; then
        echo "pushed this run's coverage record (attempt $attempt)"
        exit 0
    fi
    if [ "$attempt" -ge "$attempts" ]; then
        echo "no coverage point was recorded: $attempt push attempts were rejected" >&2
        exit 1
    fi
    git fetch -q "$remote" "$branch"
    git reset -q --hard "$remote/$branch"
    attempt=$((attempt + 1))
done
