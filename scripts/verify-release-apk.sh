#!/usr/bin/env bash
# Checks that R8 kept what the release app creates by reflection, so a minified
# build cannot ship the kind of crash v0.1.0 had (ML Kit's component registrars
# lost their no-arg constructors and the check-in camera crashed on open).
#
# Usage: scripts/verify-release-apk.sh app/build/outputs/apk/release/app-release.apk
# Needs apkanalyzer (Android SDK command-line tools) on PATH or under $ANDROID_HOME.
set -euo pipefail

apk="${1:?usage: $0 <release.apk>}"
[ -f "$apk" ] || { echo "No such APK: $apk" >&2; exit 2; }

analyzer="$(command -v apkanalyzer || true)"
if [ -z "$analyzer" ] && [ -n "${ANDROID_HOME:-}" ]; then
  analyzer="$(ls "$ANDROID_HOME"/cmdline-tools/*/bin/apkanalyzer 2> /dev/null | head -n 1 || true)"
fi
[ -n "$analyzer" ] || { echo "apkanalyzer not found (install the Android command-line tools)" >&2; exit 2; }

manifest="$("$analyzer" manifest print "$apk")"
dex="$("$analyzer" dex packages --defined-only "$apk")"
failures=0

has_constructor() {
  # Method rows look like: "M d 1 1 52 com.example.Foo <init>()". Kept constructors stay public no-arg.
  grep -qE "^M[[:space:]].*[[:space:]]$(printf '%s' "$1" | sed 's/[.$]/\\&/g')[[:space:]]+<init>\(\)$" <<< "$dex"
}

has_class() {
  grep -qE "^C[[:space:]].*[[:space:]]$(printf '%s' "$1" | sed 's/[.$]/\\&/g')$" <<< "$dex"
}

# 1. Firebase component registrars (ML Kit, Firebase Cloud Messaging) are named in the manifest and built by reflection.
registrars="$(grep -oE 'com\.google\.firebase\.components:[A-Za-z0-9_.$]+' <<< "$manifest" | sed 's/^com\.google\.firebase\.components://' | sort -u)"
if [ -z "$registrars" ]; then
  echo "FAIL: no ComponentRegistrar entries in the manifest (is ML Kit still a dependency?)"
  failures=$((failures + 1))
fi
for cls in $registrars; do
  if has_constructor "$cls"; then
    echo "ok   registrar $cls <init>()"
  else
    echo "FAIL registrar $cls has no no-arg constructor in the dex (R8 removed it)"
    failures=$((failures + 1))
  fi
done

# 2. Components the system instantiates by name from the manifest.
for cls in com.twilighty.yuyu.YuyuApplication com.twilighty.yuyu.MainActivity com.twilighty.yuyu.push.YuyuMessagingService; do
  if has_class "$cls" && has_constructor "$cls"; then
    echo "ok   $cls"
  else
    echo "FAIL $cls is missing or lost its constructor"
    failures=$((failures + 1))
  fi
done

# 3. WorkManager workers are created by class name (through HiltWorkerFactory).
for cls in com.twilighty.yuyu.core.data.sync.CheckInSyncWorker com.twilighty.yuyu.feature.attendee.reminders.ReminderWorker; do
  if has_class "$cls"; then
    echo "ok   worker $cls"
  else
    echo "FAIL worker $cls was renamed or removed: queued work could not be started after an update"
    failures=$((failures + 1))
  fi
done

if [ "$failures" -gt 0 ]; then
  echo "$failures problem(s) in $apk" >&2
  exit 1
fi
echo "Release APK keeps everything created by reflection."
