#!/usr/bin/env bash
# Read-only inspection of a real connected Android device. No HTTPS URL, account ID,
# or full JobScheduler dump is printed.
set -euo pipefail

adb_bin=${ADB:-adb}
if ! command -v "$adb_bin" >/dev/null; then
    printf '%s\n' 'ADB is unavailable. No Android device test was run.' >&2
    exit 2
fi

serial_args=()
if [[ -n ${ANDROID_SERIAL:-} ]]; then serial_args=(-s "$ANDROID_SERIAL"); fi
device() { "$adb_bin" "${serial_args[@]}" "$@"; }

if [[ $(device get-state 2>/dev/null || true) != device ]]; then
    printf '%s\n' 'No authorized Android device is connected.' >&2
    exit 3
fi

package=${1:-com.google.android.apps.youtube.music}
[[ $package =~ ^[a-zA-Z0-9_.]+$ ]] || exit 4
device shell getprop ro.build.version.release | sed 's/^/Android: /'
device shell pidof "$package" | sed 's/^/Current app PID: /' || true
state="$(device shell dumpsys jobscheduler | awk -v name="$package/" '
    index($0,name) && /[.]PrivateTrackJob([[:space:]}]|$)/ { found=1 }
    END { print found ? "JobScheduler: service appears in scheduler dump" : "JobScheduler: service not seen in scheduler dump" }
')"
printf '%s\n' "$state"
device logcat -d -v raw -s MorpheSD2Job:I | awk '
    /^published pid=[0-9]+$/ { published=1 }
    /^[a-z_]+ pid=[0-9]+$/ { print }
    END { if (!published) print "No successful publication observed in device logs." }
'
