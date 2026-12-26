#!/usr/bin/env bash
# Crash-free smoke test on a running emulator or device (adb on PATH): installs
# an APK, starts the app, opens it through each kind of deep link, rotates it,
# switches dark mode (recreates the activity), sends it to the background and
# kills the process (state restore), and fails if the app process died or
# Android logged a crash for it at any point. Meant for the minified release APK,
# where R8 problems show up. No server is configured, so the deep links only
# reach the onboarding and no-server paths: this catches start-up, R8 and
# lifecycle crashes, not crashes in signed-in screens.
#
# Usage: scripts/smoke-test.sh path/to/app-release.apk
set -euo pipefail

apk="${1:?usage: $0 <apk>}"
pkg="${YUYU_PACKAGE:-com.twilighty.yuyu}"
activity="$pkg/com.twilighty.yuyu.MainActivity"

step() { printf '\n== %s\n' "$*"; }

alive() {
  local pid
  pid="$(adb shell pidof "$pkg" 2> /dev/null | tr -d '\r' || true)"
  [ -n "$pid" ]
}

crashed() {
  # The crash buffer holds FATAL EXCEPTION reports; ANRs go to the main log.
  adb logcat -d -b crash 2> /dev/null | grep -q "Process: $pkg" && return 0
  adb logcat -d 2> /dev/null | grep -q "ANR in $pkg" && return 0
  return 1
}

check() {
  sleep "${1:-4}"
  if crashed; then
    echo "FAIL: the app crashed ($2)"
    adb logcat -d -b crash | tail -n 80 || true
    exit 1
  fi
  if [ "${3:-alive}" = alive ] && ! alive; then
    echo "FAIL: the app process is gone after: $2"
    adb logcat -d | grep -E "AndroidRuntime|$pkg" | tail -n 80 || true
    exit 1
  fi
  echo "ok   $2"
}

open_link() {
  adb shell am start -W -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d "$1" "$pkg" > /dev/null
  check 4 "deep link $1"
}

step "Install"
adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'
adb shell input keyevent KEYCODE_WAKEUP || true
adb shell wm dismiss-keyguard 2> /dev/null || true
adb install -r -g "$apk" > /dev/null
adb logcat -c || true
adb logcat -b crash -c 2> /dev/null || true

step "Cold start"
adb shell am start -W -n "$activity" > /dev/null
check 8 "cold start"

step "Deep links"
open_link "yuyu://discover"
open_link "yuyu://ticket/smoke-not-a-real-ticket"
open_link "yuyu://smoke-org/smoke-event"
open_link "yuyu://smoke-org/smoke-event/feedback"
open_link "yuyu://smoke-org/smoke-event/check-in"
open_link "yuyu://Ab3dEf9"
adb shell input keyevent KEYCODE_BACK
check 2 "back"

step "Notification taps"
# A tapped notification the app posted (its own action, with the server it was
# fetched from), and a launch carrying notification-like extras with a foreign
# link, which any app could send. No server: both open nothing.
adb shell am start -W -n "$activity" -a com.twilighty.yuyu.action.OPEN_NOTIFICATION --es url /smoke-org/smoke-event --es kind event-message --es com.twilighty.yuyu.extra.PUSH_ORIGIN https://yuyu.example:443 > /dev/null
check 4 "notification tap"
adb shell am start -W -n "$activity" --es url //evil.example/x --es kind event-message > /dev/null
check 4 "notification tap with a foreign link"

step "Configuration changes"
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
check 3 "rotate to landscape"
adb shell settings put system user_rotation 0
check 3 "rotate back"
adb shell cmd uimode night yes > /dev/null
check 4 "dark mode (activity recreated)"
adb shell cmd uimode night no > /dev/null
check 4 "light mode (activity recreated)"
adb shell cmd locale set-app-locales "$pkg" --locales fr-FR > /dev/null 2>&1 || true
check 4 "app locale change"
adb shell cmd locale set-app-locales "$pkg" --locales "" > /dev/null 2>&1 || true

step "Process death and restore"
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell am kill "$pkg"
check 2 "killed in the background" dead
if alive; then
  echo "FAIL: the app process survived am kill, so the next step would not test a restore"
  exit 1
fi
adb shell am start -W -n "$activity" > /dev/null
check 8 "restored after process death"

step "Done"
echo "No crash: $apk"
