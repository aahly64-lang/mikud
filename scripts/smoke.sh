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
for i in 1 2 3 4 5; do adb shell input tap $((W*88/100)) $((H*94/100)); sleep 2; done
shot 02-after-onboarding 4

# 4. Quick block via the app's own intent action -> opens the quick block screen
adb shell am start -a com.avi.mikud.QUICK_BLOCK -n $PKG/com.avi.mikud.MainActivity
shot 03-quick-block 4

# 5. Screens via deep actions are limited; use the focus shortcut too
adb shell am start -a com.avi.mikud.FOCUS -n $PKG/com.avi.mikud.MainActivity
shot 04-focus 4

adb shell dumpsys activity services $PKG | head -40 > smoke/services.txt
adb logcat -d > smoke/logcat.txt
grep -E "FATAL EXCEPTION|AndroidRuntime" -A 30 smoke/logcat.txt > smoke/crashes.txt || true
if [ -s smoke/crashes.txt ]; then echo "CRASH FOUND"; cat smoke/crashes.txt | head -60; exit 1; fi
echo "no crashes"
