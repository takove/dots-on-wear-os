#!/bin/sh
# Run only on an offline, disposable Wear OS emulator with an empty test inbox.
set -eu
cd "$(dirname "$0")/.."
serial=${1:?Pass an offline Wear OS emulator serial, for example emulator-5554}
lang=${2:-en}
case "$serial" in emulator-*) ;; *) echo "Emulator only." >&2; exit 2;; esac
case "$lang" in en|es) ;; *) echo "Language must be en or es." >&2; exit 2;; esac
watch_adb() {
  adb -s "$serial" "$@"
}
[ "$(watch_adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ] || exit 2
watch_adb shell pm list features | grep -q 'feature:android.hardware.type.watch' || exit 2
if ! watch_adb shell dumpsys connectivity | grep -q 'Active default network: none'; then
  echo "Take the test emulator offline before running this suite." >&2
  exit 2
fi
./gradlew --console=plain :app:assembleDebug :app:assembleDebugAndroidTest
pkg=dev.takove.wristdots
watch_adb install --no-incremental -r -t app/build/outputs/apk/debug/app-debug.apk
watch_adb install --no-incremental -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# The locale command is available from API 33. Change only the debug package.
sdk=$(watch_adb shell getprop ro.build.version.sdk | tr -d '\r')
if [ "$sdk" -ge 33 ]; then
  watch_adb shell cmd locale set-app-locales "$pkg.dev" --locales "$lang"
fi
watch_adb shell input keyevent KEYCODE_WAKEUP
result=$(watch_adb shell am instrument -w -e language "$lang" "$pkg.dev.test/$pkg.WatchChecks")
printf '%s\n' "$result"
printf '%s\n' "$result" | grep -q 'INSTRUMENTATION_CODE: -1' || exit 1
# Run Node directly. Its test runner normally isolates stdin from the test process.
cd relay
watch_adb exec-out run-as "$pkg.dev" cat files/fixture.ndjson | WEARDOTS_ANDROID_FIXTURE=1 node tests/channel.test.mjs
