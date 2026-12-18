#!/usr/bin/env bash
# Smoke test: install, grant usage access, enable the accessibility service, open screens, block an app.
set -x
mkdir -p smoke
PKG=com.avi.mikud.debug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set $PKG GET_USAGE_STATS allow
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb logcat -c
shot() { sleep "${2:-3}"; adb exec-out screencap -p > "smoke/$1.png"; }
tap_text() {
  for try in 1 2 3 4 5; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  B=$(adb shell cat /sdcard/ui.xml | grep -oE "text=\"$1\"[^>]*bounds=\"\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]\"" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | sed -E 's/\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]/\1 \2 \3 \4/')
  if [ -n "$B" ]; then set -- $B; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); return 0; fi
  sleep 2
  done
  echo "tap_text: '$1' not found; on screen:"; adb shell cat /sdcard/ui.xml | grep -oE '(text|content-desc)="[^"]+"[^>]*bounds="[^"]+"' | head -30; return 1
}

# 1. First launch -> onboarding
adb shell am start -n $PKG/com.avi.mikud.MainActivity
shot 01-onboarding 6

# 2. Enable the accessibility service (allowed for adb on test devices)
adb shell settings put secure enabled_accessibility_services $PKG/com.avi.mikud.enforcement.BlockAccessibilityService
adb shell settings put secure accessibility_enabled 1
sleep 3
adb shell dumpsys accessibility | grep -i mikud | head -5 > smoke/a11y.txt

# 3. Walk the onboarding with the Next button (taps the bottom-right area)
W=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f1)
H=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1 | cut -dx -f2)
# New setup asks "whose phone is this?" first: pick self-control, then the remaining steps are skipped with "Later".
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; echo "== SETUP ROLE SCREEN =="; adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | head -12
tap_text "My phone – self-control" || tap_text "הטלפון שלי – לשליטה עצמית"
sleep 2; shot 01b-setup-step 1
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; echo "== SETUP STEP =="; adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | head -12
for i in 1 2 3 4 5 6; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -qE 'text="(Later|Next|Finish|אחר כך|הבא|סיום)"' || break
  adb shell input tap $((W*88/100)) $((H*94/100)); sleep 2
done
echo "SETUP STEPS WALKED: $((i-1))"
shot 02-after-onboarding 4
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | head -30

# 4. Quick block via the app's own intent action -> opens the quick block screen
adb shell am start -a com.avi.mikud.QUICK_BLOCK -n $PKG/com.avi.mikud.MainActivity
shot 03-quick-block 4
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | head -30

# 5. Screens via deep actions are limited; use the focus shortcut too
adb shell am start -a com.avi.mikud.FOCUS -n $PKG/com.avi.mikud.MainActivity
shot 04-focus 4

# 7. Deep links used by the in-app permission switches: each must open a system page (log which one).
for a in "android.settings.ACCESSIBILITY_DETAILS_SETTINGS --es android.intent.extra.COMPONENT_NAME $PKG/com.avi.mikud.enforcement.BlockAccessibilityService" \
         "android.settings.USAGE_ACCESS_SETTINGS -d package:$PKG" \
         "android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS --es android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME $PKG/com.avi.mikud.enforcement.NotificationBlockerService"; do
  adb shell am start -W -a $a 2>&1 | grep -E "Status|Activity|Error" ; sleep 3
  echo "DEEPLINK ${a%% *} -> $(adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity' | grep -oE '[a-z.]+/[A-Za-z0-9.$]+' | head -1)"
  adb shell input keyevent KEYCODE_HOME; sleep 1
done


# 6. Real blocking test: quick-block an installed app, launch it, expect our block screen on top.
ui() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | sed 's/text=//' | head -40 > "smoke/$1.txt"; echo "== UI $1 =="; cat "smoke/$1.txt"; }
ui 04-focus-ui

# 6b. Trusted-person screen: More → Trusted person → both choices.
adb shell am start -n $PKG/com.avi.mikud.MainActivity -a com.avi.mikud.TRUST >/dev/null 2>&1; sleep 5
TRUST=failed
shot 04b-trust 1; ui 04b-trust-ui
if grep -q "Parent mode" smoke/04b-trust-ui.txt; then
  tap_text "I'm the parent"; shot 04c-trust-mine 2; ui 04c-trust-mine-ui
  tap_text "This is my child's phone"; shot 04d-trust-theirs 2; ui 04d-trust-theirs-ui
  grep -q "Type the 6 digits here" smoke/04d-trust-theirs-ui.txt && grep -q "Write your name and your email" smoke/04c-trust-mine-ui.txt && TRUST=passed
fi
echo "PARENT MODE SCREEN: $TRUST"
# Parent mode server reachable from the app (real HTTPS call to the Apps Script web app).
adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez ping true >/dev/null 2>&1
for i in $(seq 1 30); do adb logcat -d -s MikudSmoke | grep -q "family join:" && break; sleep 2; done
if adb logcat -d -s MikudSmoke | grep -q "family ping: ok=true"; then PING=passed; else PING=failed; fi
if adb logcat -d -s MikudSmoke | grep -q "family join: ok=true"; then PAIR=passed; else PAIR=failed; fi
adb logcat -d -s MikudSmoke MikudFamily | tail -12
echo "FAMILY SERVER PING: $PING"
echo "FAMILY PAIRING: $PAIR"
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_HOME; sleep 1
TARGET=""
for p in com.google.android.youtube com.android.chrome com.android.camera2 com.android.gallery3d; do
  if adb shell pm path $p | grep -q package; then TARGET=$p; break; fi
done
echo "target app: $TARGET"
RESULT=skipped
if [ -n "$TARGET" ]; then
  # Avoid the target's own first-run notification prompt covering the screen (API 33+).
  adb shell pm grant $TARGET android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --es pkg $TARGET --ei minutes 5
  sleep 4
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
  sleep 6
  adb shell dumpsys activity activities | grep -E "mResumedActivity|topResumedActivity|ResumedActivity" | head -3 | tee smoke/resumed.txt
  shot 05-blocked 1
  ui 05-blocked-ui
  if ! grep -q "BlockActivity" smoke/resumed.txt; then
    # A system dialog may still be on top; dismiss it and the blocked app must not come back.
    adb shell input keyevent KEYCODE_BACK; sleep 5
    adb shell dumpsys activity activities | grep -E "ResumedActivity" | head -3 | tee smoke/resumed.txt
  fi
  if grep -q "BlockActivity" smoke/resumed.txt; then RESULT=passed; else RESULT=failed; fi
fi
echo "BLOCK TEST: $RESULT" | tee smoke/block-test.txt

# 8. Block protection: with the quick block still running, Mikud's App info must be closed by the guard.
GUARD=skipped
if [ "$RESULT" = passed ]; then
  adb shell am start -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$PKG >/dev/null 2>&1
  sleep 6
  TOP=$(adb shell dumpsys activity activities | grep -m1 -E 'mResumedActivity|topResumedActivity')
  echo "after opening app info: $TOP"
  adb logcat -d -s MikudGuard | tail -5
  adb shell uiautomator dump /sdcard/ui2.xml >/dev/null 2>&1; adb shell cat /sdcard/ui2.xml | grep -oE '(text|content-desc)="[^"]+"' | head -20
  if echo "$TOP" | grep -q "com.android.settings"; then GUARD=failed; else GUARD=passed; fi
fi
echo "GUARD TEST: $GUARD"

# 9. Parent mode tab opens (not set up here: shows how to start).
adb shell input keyevent KEYCODE_HOME; sleep 1
adb shell am start -n $PKG/com.avi.mikud.MainActivity -a com.avi.mikud.PARENT >/dev/null 2>&1; sleep 5
shot 09-parent-tab 1; ui 09-parent-tab-ui
PTAB=failed; grep -q "Control your child" smoke/09-parent-tab-ui.txt && PTAB=passed
echo "PARENT TAB: $PTAB"

# 9b. The "Me" tab is the first screen.
adb shell am start -n $PKG/com.avi.mikud.MainActivity -a com.avi.mikud.ME >/dev/null 2>&1; sleep 5
shot 09b-me-tab 1; ui 09b-me-tab-ui
METAB=failed; grep -q "Lock myself" smoke/09b-me-tab-ui.txt && METAB=passed
echo "ME TAB: $METAB"

# 9c. Lock myself until I charge: apps are blocked; plugging in the charger ends it.
SELF=skipped
if [ -n "$TARGET" ]; then
  adb shell dumpsys battery unplug; sleep 1
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez selfLock true >/dev/null 2>&1; sleep 3
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 6
  ui 09c-self-lock-ui
  SELF=failed
  if grep -q "You locked yourself" smoke/09c-self-lock-ui.txt; then
    adb shell input keyevent KEYCODE_HOME; sleep 1
    adb shell dumpsys battery set ac 1; sleep 4
    adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 7
    ui 09c-self-charged-ui
    grep -q "You locked yourself" smoke/09c-self-charged-ui.txt || SELF=passed
  fi
  adb shell dumpsys battery reset
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez selfLock false >/dev/null 2>&1; sleep 2
fi
echo "SELF LOCK TEST: $SELF"

# 9d. Places: far away, then inside, then out again -> "arrived" and "left".
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1
adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION >/dev/null 2>&1
adb shell pm grant $PKG android.permission.ACCESS_BACKGROUND_LOCATION >/dev/null 2>&1
R="adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver"
$R --es zone on >/dev/null 2>&1; sleep 2
$R --es zone fix --es lat 32.05 --es lon 34.8 >/dev/null 2>&1; sleep 2
$R --es zone fix --es lat 32.0003 --es lon 34.8002 >/dev/null 2>&1; sleep 2
$R --es zone fix --es lat 32.01 --es lon 34.8 >/dev/null 2>&1; sleep 2
adb logcat -d -s MikudZones | tail -5
ZONES=failed
if adb logcat -d -s MikudZones | grep -q "inside=true" && adb logcat -d -s MikudZones | grep -q "inside=false" && adb logcat -d -s MikudZones | grep -q "near (GPS)"; then ZONES=passed; fi
$R --es zone off >/dev/null 2>&1
echo "PLACES TEST: $ZONES"

# 10. Parent "lock now" on a supervised phone: any app is blocked with the parent's reason.
PLOCK=skipped
if [ -n "$TARGET" ]; then
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez parentLock true >/dev/null 2>&1; sleep 3
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 6
  shot 10-parent-lock 1; ui 10-parent-lock-ui
  PLOCK=failed; grep -q "Your parent locked the phone" smoke/10-parent-lock-ui.txt && PLOCK=passed
  # 11. Back into the blocked app through Recents (the way a child gets around a block): blocked again.
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell input keyevent KEYCODE_APP_SWITCH; sleep 2
  adb shell input keyevent KEYCODE_APP_SWITCH; sleep 7
  shot 11-recents 1; ui 11-recents-ui
  RECENTS=failed; grep -q "Your parent locked the phone" smoke/11-recents-ui.txt && RECENTS=passed
  echo "RECENTS TEST: $RECENTS (top: $(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'))"
  # 12. The parent unlocks while the block screen is showing: it closes by itself.
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez clearQuick true >/dev/null 2>&1; sleep 2
  adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 5
  TOPB=$(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity')
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez parentLock false >/dev/null 2>&1; sleep 6
  TOPU=$(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity')
  UNLOCK=failed; echo "$TOPB" | grep -q BlockActivity && ! echo "$TOPU" | grep -q BlockActivity && UNLOCK=passed
  echo "UNLOCK CLOSES BLOCK TEST: $UNLOCK ($TOPU)"
  # 13. A child's phone: an old local quick block (like an old profile) must not block; only the parent's rules count.
  adb shell input keyevent KEYCODE_HOME; sleep 2
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez parentLock false --ez childFree true >/dev/null 2>&1; sleep 2
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --es pkg $TARGET --ei minutes 5 >/dev/null 2>&1; sleep 3
  adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 7
  TOPC=$(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity')
  CHILDLOCAL=failed; ! echo "$TOPC" | grep -q BlockActivity && echo "$TOPC" | grep -q "$TARGET" && CHILDLOCAL=passed
  echo "CHILD IGNORES LOCAL RULES TEST: $CHILDLOCAL ($TOPC)"
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez clearQuick true >/dev/null 2>&1
  adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver --ez parentLock false >/dev/null 2>&1; sleep 2
  # 14. "Open" means open: every parent rule on (app blocked, all day, Shabbat, browsers, limit...), then
  #     (a) the parent presses "open", (b) the family password on the phone, (c) the password beats my own lock too.
  #     Nothing may block. Three rounds.
  D="adb shell am broadcast -n $PKG/com.avi.mikud.debug.DebugControlReceiver"
  top() { adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity'; }
  launch() { adb shell monkey -p $TARGET -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; sleep 6; }
  isBlocked() { top | grep -q BlockActivity; }
  isOpenApp() { T=$(top); ! echo "$T" | grep -q BlockActivity && echo "$T" | grep -q "$TARGET"; }
  OPENALL=passed
  for round in 1 2 3; do
    adb shell input keyevent KEYCODE_HOME; sleep 1
    $D --ez parentAll false --es target $TARGET >/dev/null 2>&1; sleep 3
    launch; if isBlocked; then echo "round $round: all rules block: ok"; else echo "round $round: all rules did NOT block ($(top))"; OPENALL=failed; fi
    $D --ez parentAll true --es target $TARGET >/dev/null 2>&1; sleep 6
    if isOpenApp; then echo "round $round: parent open closed the block screen: ok"; else echo "round $round: parent open FAILED ($(top))"; OPENALL=failed; fi
    adb shell input keyevent KEYCODE_HOME; sleep 1; launch
    if isOpenApp; then echo "round $round: parent open, app opens: ok"; else echo "round $round: parent open, app FAILED ($(top))"; OPENALL=failed; fi
    adb shell input keyevent KEYCODE_HOME; sleep 1
    $D --ez parentAll false --es target $TARGET >/dev/null 2>&1; sleep 3
    launch; isBlocked || { echo "round $round: closed again did NOT block ($(top))"; OPENALL=failed; }
    $D --ez password true >/dev/null 2>&1; sleep 6
    if isOpenApp; then echo "round $round: password closed the block screen: ok"; else echo "round $round: password FAILED ($(top))"; OPENALL=failed; fi
    adb shell input keyevent KEYCODE_HOME; sleep 1
    $D --ez selfLock true >/dev/null 2>&1; sleep 2; launch
    if isOpenApp; then echo "round $round: password beats parent rules + my own lock: ok"; else echo "round $round: password + self lock FAILED ($(top))"; OPENALL=failed; fi
    adb shell input keyevent KEYCODE_HOME; sleep 1
    $D --ez password false >/dev/null 2>&1; sleep 2
    $D --ez selfLock false >/dev/null 2>&1; sleep 2
  done
  $D --ez parentLock false >/dev/null 2>&1; sleep 2
  echo "OPEN ALL TEST: $OPENALL"
  # 15. The real path, through the live family server (what failed on Avi's son's phone): the parent locks,
  #     the block screen shows, the parent presses "release everything" -> the block screen must close by itself
  #     within 30 s, and the parent's screen must get "✓ the phone is fully open". Two rounds.
  $D --ez password false >/dev/null 2>&1; $D --ez parentLock false >/dev/null 2>&1; sleep 2
  $D --es remote setup >/dev/null 2>&1
  for i in $(seq 1 20); do adb logcat -d -s MikudSmoke | grep -q "remote setup:" && break; sleep 2; done
  adb logcat -d -s MikudSmoke | grep "remote setup:"
  REMOTE=failed
  if adb logcat -d -s MikudSmoke | grep -q "remote setup: ok=true"; then
    REMOTE=passed
    for round in 1 2; do
      adb shell input keyevent KEYCODE_HOME; sleep 1
      $D --es remote lock >/dev/null 2>&1
      LOCKED=no
      for i in $(seq 1 12); do launch; if isBlocked; then LOCKED=yes; break; fi; adb shell input keyevent KEYCODE_HOME; sleep 2; done
      echo "remote round $round: lock arrived: $LOCKED"
      [ "$LOCKED" = yes ] || { REMOTE=failed; continue; }
      T0=$(date +%s)
      $D --es remote release >/dev/null 2>&1
      OPENED=no
      for i in $(seq 1 45); do sleep 1; if isOpenApp; then OPENED=yes; break; fi; done
      SECS=$(( $(date +%s) - T0 ))
      echo "remote round $round: release closed the block screen: $OPENED after ${SECS}s"
      [ "$OPENED" = yes ] && [ $SECS -le 30 ] || REMOTE=failed
      ACK=no
      for i in $(seq 1 10); do
        $D --es remote status --es tag r$round-$i >/dev/null 2>&1; sleep 3
        if adb logcat -d -s MikudSmoke | grep -q "remote ack r$round-$i: true"; then ACK=yes; break; fi
      done
      adb logcat -d -s MikudSmoke | grep "remote ack r$round" | tail -1
      echo "remote round $round: parent saw the phone is fully open: $ACK"
      [ "$ACK" = yes ] || REMOTE=failed
    done
  fi
  $D --es remote cleanup >/dev/null 2>&1; sleep 3
  echo "REMOTE RELEASE TEST: $REMOTE"
fi
echo "PARENT LOCK TEST: $PLOCK"
echo "== a11y ==" ; cat smoke/a11y.txt
adb logcat -d -s MikudSmoke

# CHILD SETUP TEST: fresh start, "my child's phone" → remaining steps (uninstall protection at least) → join form.
adb shell pm clear $PKG >/dev/null; sleep 2
adb shell appops set $PKG GET_USAGE_STATS allow; adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb shell am start -n $PKG/com.avi.mikud.MainActivity; sleep 5
# pm clear is refused while Mikud is an active device admin (some API levels) – then the test is skipped.
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
if adb shell cat /sdcard/ui.xml | grep -q "Whose phone is this?"; then CHILDSETUP=failed; else CHILDSETUP=skipped; fi
if [ "$CHILDSETUP" = failed ] && tap_text "My child's phone"; then
  sleep 2; ui 30-child-setup-step
  grep -q "Uninstall protection" smoke/30-child-setup-step.txt && ADMINSTEP=ok || ADMINSTEP=missing
  for i in 1 2 3 4 5 6; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb shell cat /sdcard/ui.xml | grep -qE 'text="(Later|Next|Finish)"' || break
    adb shell input tap $((W*88/100)) $((H*94/100)); sleep 2
  done
  sleep 2; ui 31-child-join
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml | grep -q "Type the 6 digits here" && CHILDSETUP=ok
fi
echo "CHILD SETUP TEST: $CHILDSETUP (admin step: ${ADMINSTEP:-?})"

adb shell dumpsys activity services $PKG | head -40 > smoke/services.txt
adb logcat -d > smoke/logcat.txt
# Only real app crashes: "FATAL EXCEPTION" lines (AndroidRuntime start/stop noise from adb shell tools is ignored).
grep -E "FATAL EXCEPTION" -A 30 smoke/logcat.txt > smoke/crashes.txt || true
if [ -s smoke/crashes.txt ]; then echo "CRASH FOUND"; head -60 smoke/crashes.txt; exit 1; fi
if [ "${PING:-failed}" = failed ]; then echo "FAMILY SERVER PING FAILED"; exit 1; fi
if [ "${PAIR:-failed}" = failed ]; then echo "FAMILY PAIRING FAILED"; exit 1; fi
if [ "$RESULT" = failed ]; then echo "BLOCK TEST FAILED"; exit 1; fi
if [ "$GUARD" = failed ]; then echo "GUARD TEST FAILED"; exit 1; fi
if [ "$PTAB" = failed ]; then echo "PARENT TAB FAILED"; exit 1; fi
if [ "$PLOCK" = failed ]; then echo "PARENT LOCK TEST FAILED"; exit 1; fi
if [ "${UNLOCK:-skipped}" = failed ]; then echo "UNLOCK CLOSES BLOCK TEST FAILED"; exit 1; fi
if [ "${CHILDLOCAL:-skipped}" = failed ]; then echo "CHILD IGNORES LOCAL RULES TEST FAILED"; exit 1; fi
if [ "${OPENALL:-skipped}" = failed ]; then echo "OPEN ALL TEST FAILED"; exit 1; fi
if [ "${REMOTE:-skipped}" = failed ]; then echo "REMOTE RELEASE TEST FAILED"; exit 1; fi
if [ "$METAB" = failed ]; then echo "ME TAB FAILED"; exit 1; fi
if [ "$ZONES" = failed ]; then echo "PLACES TEST FAILED"; exit 1; fi
if [ "${SELF:-skipped}" = failed ]; then echo "SELF LOCK TEST FAILED"; exit 1; fi
if [ "${RECENTS:-skipped}" = failed ]; then echo "RECENTS TEST FAILED"; exit 1; fi
if [ "$CHILDSETUP" = failed ]; then echo "CHILD SETUP TEST FAILED"; exit 1; fi
echo "no crashes"
