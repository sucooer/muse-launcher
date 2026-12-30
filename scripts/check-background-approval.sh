#!/usr/bin/env bash
set -euo pipefail

usage() {
    printf '%s\n' \
        'Usage: scripts/check-background-approval.sh SERIAL --screen-off-seconds 210' \
        'Specify at least 210 seconds. Unlock the device first; the test turns the screen off.' \
        'Use a dedicated, empty QA profile. This offline test does not contact Muse servers.' \
        'Build first: ./gradlew -PtestBuildType=qa assembleQa assembleQaAndroidTest'
}

if [[ ${1:-} == --help || ${1:-} == -h ]]; then
    usage
    exit 0
fi
if [[ $# != 3 || -z $1 || $1 == -* || $1 == *[[:space:]]* || $2 != --screen-off-seconds ||
      ! $3 =~ ^[1-9][0-9]{2,9}$ ]] || (( $3 < 210 || $3 > 2147483647 )); then
    usage >&2
    exit 2
fi
serial=$1
seconds=$3
root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
apk_dir=$root/app/build/outputs/apk
app=$apk_dir/qa/app-qa.apk
tests=$apk_dir/androidTest/qa/app-qa-androidTest.apk
if [[ ! -f $app || ! -f $tests ]]; then
    echo 'Missing QA APKs.' >&2
    usage >&2
    exit 1
fi

adb=${ADB:-}
if [[ -z $adb && -n ${ANDROID_HOME:-} && -x $ANDROID_HOME/platform-tools/adb ]]; then
    adb=$ANDROID_HOME/platform-tools/adb
fi
device() { "${adb:-adb}" -s "$serial" "$@"; }

sdk=$(device shell getprop ro.build.version.sdk)
sdk=${sdk%$'\r'}
if [[ ! $sdk =~ ^[1-9][0-9]*$ ]]; then
    echo 'Could not read the device API level.' >&2
    exit 1
fi
package=com.seekstars.muselauncher.qa
echo "Offline QA on $serial (API $sdk): the test will turn the screen off for $seconds seconds."
device install -r -t "$app"
device install -r -t "$tests"
if (( sdk >= 33 )); then
    device shell pm grant "$package" android.permission.POST_NOTIFICATIONS
fi

# adb may exit successfully even if AndroidJUnitRunner fails or skips tests.
test_class=com.seekstars.muselauncher.BackgroundApprovalRuntimeTest
if ! device shell am instrument -w -r -e class "$test_class" -e screenOffSeconds "$seconds" \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | awk -v target="$test_class" -v seconds="$seconds" '
    BEGIN {
        duration = seconds * 1000
        screenTest = "twoAccountsReceiveNewRequestsAfterScreenOffEvictionThreshold"
        guideTest = "batteryGuideRequiresConfirmedL3AndOnlyOpensSettingsOnTap"
    }
    { sub(/\r+$/, ""); print; fflush() }
    /^INSTRUMENTATION_STATUS: class=/ {
        correctClass = ($0 == "INSTRUMENTATION_STATUS: class=" target)
        if (!correctClass) failed = 1
    }
    /^INSTRUMENTATION_STATUS: test=/ { name = substr($2, 6) }
    /^INSTRUMENTATION_STATUS: numtests=/ {
        count = substr($2, 10)
        if (count !~ /^[0-9]+$/ || (expected && expected != count)) failed = 1
        expected = count
    }
    /^INSTRUMENTATION_STATUS: museScreenOff=/ {
        if (proof || running != screenTest || $2 != "museScreenOff=PASS" || NF != 7) failed = 1
        for (i = 3; i <= NF; i++) {
            if ($i !~ /^[a-zA-Z]+=[0-9]+$/) failed = 1
            split($i, pair, "=")
            ms[pair[1]] = pair[2] + 0
        }
        due = duration - 20000
        proof = (ms["elapsedMs"] >= duration && ms["uptimeMs"] > 0 && ms["dueMs"] == due &&
                 ms["hiddenMs"] >= due && ms["hiddenMs"] <= duration &&
                 ms["currentMs"] >= due && ms["currentMs"] <= duration)
        if (!proof) failed = 1
    }
    /^INSTRUMENTATION_STATUS_CODE:/ {
        if ($2 == 1) {
            if (!correctClass || !name || running || seen[name]++) failed = 1
            running = name
        } else if ($2 == 0) {
            if (!correctClass || !name || name != running) failed = 1
            running = ""
            passed++
        } else if ($2 != 2) failed = 1
        correctClass = 0
        name = ""
    }
    /^INSTRUMENTATION_(FAILED|ABORTED):|^FAILURES!!!/ { failed = 1 }
    /^OK \([1-9][0-9]* tests?\)$/ { total = substr($2, 2) + 0 }
    /^INSTRUMENTATION_CODE:/ { finished = ($2 == -1) }
    END {
        # Require the guide as well as the screen-off proof, even if an old APK reports OK.
        exit !(finished && !failed && !running && proof && seen[guideTest] && passed >= 10 &&
               passed == total && expected == passed)
    }
'; then
    echo 'QA failed: require the full L3 suite without skips and both decisions in the screen-off window.' >&2
    exit 1
fi
