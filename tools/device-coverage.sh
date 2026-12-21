#!/bin/sh
# Instrumented coverage: the half of the app no JVM test can reach.
#
# The content provider, the boot receiver and the transport package answer to the system - a
# ContentResolver call, a boot broadcast, a cross-app binder - so they are measured here, on a
# device, and merged with the unit tests' coverage by :app:mergedCoverageReport.
#
# One class per instrument session on purpose: a class that cannot pass in a headless job must not
# throw away the coverage the others earned.
#
# Invoked as one line by android-emulator-runner (it splits `script` on newlines):
#   script: sh tools/device-coverage.sh
set -u

cd "$(dirname "$0")/.." || exit 1

gradle --no-daemon -PdeviceCoverage assembleDebug assembleDebugAndroidTest || exit 1
adb install -r app/build/outputs/apk/debug/app-debug.apk || exit 1
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1

# Warm the app up before instrumenting it. This APK is arm64-only and the emulator reaches it through
# ARM->x86 translation, where a cold start takes far longer than a test's own foreground wait; the
# first instrumented attempt failed exactly there ("app did not come to the foreground", run
# 50738156640). Starting it here, and waiting for it to actually be the resumed activity, means the
# classes below run against a live process instead of a cold translated one.
adb shell pm grant com.vanipy.jin android.permission.POST_NOTIFICATIONS || true
adb shell am start -W -n com.vanipy.jin/.MainActivity >/dev/null 2>&1 || true
warm=0
while [ $warm -lt 60 ]; do
  if adb shell dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity | grep -q com.vanipy.jin; then
    echo "app is foreground after ${warm}0s"
    break
  fi
  sleep 10
  warm=$((warm+1))
done
adb shell dumpsys activity activities 2>/dev/null | grep -m1 mResumedActivity || true

mkdir -p app/build/device-coverage
failed=""
# The instrumented classes that exist to measure the device-only surface - the content provider, the
# boot receiver, the transport package. MenuEntryTest is deliberately not in this list: it is the UI
# smoke in ui-smoke.yml, it proves a gesture rather than a class, and on the ARM-translating image its
# left-edge leg fails ("left-edge drag did not open the menu", run 50738982325) for a reason that
# belongs to the smoke, not to coverage. Its long-press leg passes and the smoke keeps it; a coverage
# job that goes red over a gesture teaches nobody anything about the code's coverage.
CLASSES="${COVERAGE_CLASSES:-}"
for cls in $CLASSES; do
  adb shell am instrument -w \
    -e class "com.vanipy.jin.$cls" \
    -e coverage true \
    -e coverageFile "/data/data/com.vanipy.jin/files/$cls.ec" \
    com.vanipy.jin.test/androidx.test.runner.AndroidJUnitRunner > "/tmp/$cls.log" 2>&1 || true
  echo "== $cls"
  # A failing class is a failing job: the .ec files still get pulled and the merged report still
  # gets built, but the run ends non-zero. A coverage job that stays green over a class reporting
  # failures is the green nobody should trust.
  if grep -qE "FAILURES!!!|Tests run: [0-9]+,  Failures: [1-9]" "/tmp/$cls.log"; then
    failed="$failed $cls"
  fi
  grep -E "Tests run:|^OK \(|INSTRUMENTATION_CODE" "/tmp/$cls.log" | head -40 || true
  tail -40 "/tmp/$cls.log" || true
  # The app writes the file into its own data dir; /sdcard is not writable for it on API 34, and
  # the pulled file comes out through run-as on the debuggable build.
  adb exec-out run-as com.vanipy.jin cat "files/$cls.ec" > "app/build/device-coverage/$cls.ec" 2>/dev/null || true
  ls -l "app/build/device-coverage/$cls.ec" || true
done

gradle --no-daemon :app:mergedCoverageReport || exit 1

if [ -n "$failed" ]; then
  echo "instrumented classes failed:$failed" >&2
  exit 1
fi
