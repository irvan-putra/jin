#!/usr/bin/env bash
# Upgrade-survival proof: install the OLD signed release, launch it so it writes its first-run data, install the NEW signed
# release over it, check the data survived. Manual, emulator only. Never substitutes a rebuilt APK.
set -euo pipefail
: "${OLD_TAG:?}" "${NEW_TAG:?}" "${GH_TOKEN:?}" "${GITHUB_REPOSITORY:?}"
REHEARSAL="${REHEARSAL:-false}"
mkdir -p ci/shots /tmp/old /tmp/new
SUMMARY="${GITHUB_STEP_SUMMARY:-/dev/null}"
dl() { # tag dir: download the release APK and check it against GitHub's own digest
  gh release download "$1" --repo "$GITHUB_REPOSITORY" --dir "$2" --pattern '*.apk' --clobber
  apk=$(ls "$2"/*.apk | head -1)
  want=$(gh api "repos/$GITHUB_REPOSITORY/releases/tags/$1" --jq '.assets[]|select(.name|endswith(".apk"))|.digest' | head -1 | sed 's/^sha256://')
  got=$(sha256sum "$apk" | cut -d' ' -f1)
  [ -n "$want" ] && [ "$want" = "$got" ] || { echo "digest mismatch for $1 ($want vs $got)"; exit 1; }
  echo "$apk"
}
OLD_APK=$(dl "$OLD_TAG" /tmp/old); NEW_APK=$(dl "$NEW_TAG" /tmp/new)
BT=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 | sort -V | tail -1)
info() { "$BT/aapt" dump badging "$1" | sed -n "s/^package: name='\([^']*\)' versionCode='\([^']*\)' versionName='\([^']*\)'.*/\1 \2 \3/p"; }
read -r PKG OLD_VC OLD_VN < <(info "$OLD_APK"); read -r PKG2 NEW_VC NEW_VN < <(info "$NEW_APK")
[ "$PKG" = "$PKG2" ] || { echo "package differs: $PKG vs $PKG2"; exit 1; }
cert() { "$BT/apksigner" verify --print-certs "$1" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p'; }
[ "$(cert "$OLD_APK")" = "$(cert "$NEW_APK")" ] || { echo "signer differs between old and new APK"; exit 1; }
MODE=UPGRADE
if [ "$OLD_VC" = "$NEW_VC" ] || [ "$OLD_VN" = "$NEW_VN" ]; then
  if [ "$REHEARSAL" = true ]; then MODE=REHEARSAL; else
    echo "Refusing: old and new are the same version ($OLD_VN / $NEW_VN). A same-version install is not an upgrade test."; exit 1; fi
elif [ "$NEW_VC" -lt "$OLD_VC" ]; then echo "new versionCode is lower than old"; exit 1; fi
echo "$MODE $PKG $OLD_VN($OLD_VC) -> $NEW_VN($NEW_VC)" | tee ci/shots/00-versions.txt
# SEEDING LIMIT: this proof seeds only what the OLD release writes by itself on first launch,
# plus one optional tap (SEED_TAP_TEXT) where the app has a plain on-screen control that writes a setting. It does not create user content. A pass means "the data the app made
# survived the update", not "every kind of user data survived".
snap() { # label: sha256 of every app-private file except caches (emulator is rooted)
  adb shell "cd /data/data/$PKG 2>/dev/null && find . -type f ! -path './cache/*' ! -path './code_cache/*' | sort | while read f; do printf '%s  %s\n' \$(sha256sum \"\$f\" | cut -d' ' -f1) \"\$f\"; done" > "ci/shots/$1.txt" || true
  echo "$1: $(wc -l < ci/shots/$1.txt) files"
}
dismiss_dialogs() { # system dialogs on top of the app: emulator "isn't responding" box, permission prompts
  for _ in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || return 0
    adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1 || return 0
    xy=$(python3 - <<'PY'
import re,xml.etree.ElementTree as ET
t=ET.parse('/tmp/ui.xml')
nodes=[n for n in t.iter('node')]
anr=any("isn't responding" in (n.get('text') or '') or "isn\u2019t responding" in (n.get('text') or '') for n in nodes)
want=("Close app",) if anr else ("Allow","While using the app")
for w in want:
    for n in nodes:
        if (n.get('text') or '')==w and n.get('clickable')=='true':
            m=re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',n.get('bounds'))
            a,b,c,d=map(int,m.groups()); print((a+c)//2,(b+d)//2); raise SystemExit
PY
)
    [ -n "$xy" ] || return 0
    adb shell input tap $xy; sleep 3
  done
}
seed_tap() { # optional app-specific seed: tap the first clickable control whose text starts with $SEED_TAP_TEXT
  [ -n "${SEED_TAP_TEXT:-}" ] || return 0
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || return 0
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1 || return 0
  xy=$(SEED_TAP_TEXT="$SEED_TAP_TEXT" python3 - <<'PY'
import os,re,xml.etree.ElementTree as ET
w=os.environ['SEED_TAP_TEXT']
for n in ET.parse('/tmp/ui.xml').iter('node'):
    if (n.get('text') or '').startswith(w) and n.get('clickable')=='true':
        a,b,c,d=map(int,re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]',n.get('bounds')).groups()); print((a+c)//2,(b+d)//2); break
PY
)
  if [ -n "$xy" ]; then adb shell input tap $xy; sleep 3; echo "seed tap: $SEED_TAP_TEXT"; else echo "seed tap not found: $SEED_TAP_TEXT"; fi
}
adb root >/dev/null; sleep 3
adb install "$OLD_APK"
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 25; dismiss_dialogs; seed_tap; sleep 5
adb shell uiautomator dump /sdcard/ui_old.xml >/dev/null 2>&1 || true; adb pull /sdcard/ui_old.xml ci/shots/ui_old.xml >/dev/null 2>&1 || true
adb shell screencap -p /sdcard/old.png; adb pull /sdcard/old.png ci/shots/old.png >/dev/null
adb shell input keyevent KEYCODE_HOME; sleep 5
adb shell am force-stop "$PKG"; sleep 3
snap before
[ -s ci/shots/before.txt ] || { echo "FAIL: the old release wrote no app data on first launch, so there is nothing to prove survived"; exit 1; }
adb install -r "$NEW_APK"
snap after-install
# Every file the old release wrote must still be there, byte for byte, right after the update.
if ! diff <(sort ci/shots/before.txt) <(sort ci/shots/after-install.txt) > ci/shots/diff-install.txt; then
  echo "FAIL: app data changed during the update itself:"; cat ci/shots/diff-install.txt; exit 1; fi
adb logcat -c
adb shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
sleep 25; dismiss_dialogs; sleep 5
adb shell screencap -p /sdcard/new.png; adb pull /sdcard/new.png ci/shots/new.png >/dev/null
adb shell "pidof $PKG" > ci/shots/pid.txt || echo "note: no running process for $PKG at the check (a permission prompt or the launcher may be on top)"
adb logcat -d | grep -E "FATAL EXCEPTION.*$PKG|Process: $PKG" && { echo "FAIL: new release crashed"; exit 1; }
adb shell am force-stop "$PKG"; sleep 3
snap after-launch
# After the new release has run once, every file that existed before must still exist.
cut -d' ' -f3- ci/shots/before.txt | sort > ci/shots/names-before.txt
cut -d' ' -f3- ci/shots/after-launch.txt | sort > ci/shots/names-after.txt
if [ -n "$(comm -23 ci/shots/names-before.txt ci/shots/names-after.txt)" ]; then
  echo "FAIL: files that existed before the update are gone after the new release ran:"; comm -23 ci/shots/names-before.txt ci/shots/names-after.txt; exit 1; fi
echo "PASS: $PKG $OLD_VN to $NEW_VN: $(wc -l < ci/shots/before.txt) app files unchanged by the update, all still present after the new release ran, no crash"
{ echo "### $MODE passed: $PKG $OLD_VN to $NEW_VN (emulator, first-launch data only, not a real device)"; if [ "$MODE" = REHEARSAL ]; then echo "Same version reinstalled: this only rehearses the script. It is NOT an upgrade proof."; fi; } >> "$SUMMARY"
