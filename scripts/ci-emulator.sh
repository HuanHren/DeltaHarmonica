#!/usr/bin/env bash
# Only run in the disposable GitHub Actions emulator job.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_OS:-} == Linux ]]
mapfile -t targets < <(adb devices | awk 'NR>1 && NF>=2 {print $1}')
[[ ${#targets[@]} == 1 && ${targets[0]} =~ ^emulator-[0-9]+$ ]]
export ANDROID_SERIAL="${targets[0]}"
[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(adb shell am get-current-user | tr -d '\r')" == 0 ]]
tools="$ANDROID_HOME/build-tools/37.0.0"
host=app/build/outputs/apk/instrumented/app-instrumented.apk
tests=app/build/outputs/apk/androidTest/instrumented/app-instrumented-androidTest.apk
base=com.huanhren.deltaharmonica
package_id() {
    "$tools/aapt" dump badging "$1" | sed -n "s/^package: name='\\([^']*\\)'.*/\\1/p"
}
[[ "$(package_id "$host")" == "$base.instrumented" ]]
[[ "$(package_id "$tests")" == "$base.instrumented.test" ]]
"$tools/apksigner" verify "$host"
"$tools/apksigner" verify "$tests"
adb install -t "$host"
adb install -t "$tests"
runner="$base.instrumented.test/$base.AccessibilityTestRunner"
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$runner (target=$base.instrumented)"
mkdir -p build
adb shell am instrument --user 0 -w -r -e class "$base.IsolatedStorageDeviceTest,$base.OnlineLibraryUiDeviceTest,$base.GameMusicCenterRankingsDeviceTest,$base.AzureLibraryDeviceTest,$base.OfflineOnlineScoreDeviceTest,$base.DrHydraInstallationDeviceTest#unreadableRecordCanBeReplacedAndReopened" "$runner" \
    | tr -d '\r' | tee build/emulator-tests.txt
if grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed|INSTRUMENTATION_STATUS_CODE: -[1-4]' build/emulator-tests.txt; then
    exit 1
fi
grep -Eq '^OK \(23 tests\)[[:space:]]*$' build/emulator-tests.txt
