#!/usr/bin/env bash
# Stage 0A baseline, run on the Mac over adb. Installs nothing and changes no settings.
#   tools/baseline.sh info          model, memory, storage, display, Home, YouTube, listening ports
#   tools/baseline.sh launch        5 cold starts of the current Home, then 10 returns to Home
#   tools/baseline.sh idle          4 minutes of CPU and memory on Home (leave the remote alone)
#   tools/baseline.sh navigation    dropped frames while moving around Home
# Add a label for repeats, for example: tools/baseline.sh idle after-30-min-video
# launch force-stops the current Home app five times. Android restarts it straight away.
set -euo pipefail
cd "$(dirname "$0")/.."
step="${1:-}"
label="${2:-first}"
case "$step" in info|launch|idle|navigation) ;; *) sed -n '2,9p' "$0"; exit 2 ;; esac
case "$label" in *[!A-Za-z0-9-]*) echo "Use letters, digits and - in the label" >&2; exit 2 ;; esac
command -v adb >/dev/null || { echo "adb is missing. On a Mac: brew install android-platform-tools" >&2; exit 1; }
[ "$(adb get-state 2>/dev/null || true)" = device ] || { echo "Connect exactly one projector with adb first" >&2; exit 1; }

sh_() { adb shell "$@" </dev/null | tr -d '\r'; }
home="$(sh_ cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)"
case "$home" in */*) ;; *) echo "Could not find the Home app: $home" >&2; exit 1 ;; esac
app="${home%%/*}"
mkdir -p evidence
out="evidence/baseline-$step-$label-$(date +%Y%m%d-%H%M%S).txt"

start_time() { sh_ am start "$@" | sed -n 's/^TotalTime: //p'; }
go_home() { sh_ am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null; }

info() {
    for p in ro.product.manufacturer ro.product.model ro.board.platform ro.build.display.id ro.build.type ro.build.tags \
        ro.build.version.release ro.build.version.sdk ro.build.version.security_patch ro.product.cpu.abilist \
        ro.config.low_ram ro.secure ro.debuggable; do
        echo "$p=$(sh_ getprop "$p")"
    done
    sh_ wm size
    sh_ wm density
    sh_ head -3 /proc/meminfo
    sh_ df -h /data
    echo "Home choices:"
    sh_ cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME
    for p in com.google.android.youtube com.google.android.youtube.tv com.google.android.gms com.android.vending \
        com.google.android.tv.remote.service; do
        echo "$p $(sh_ dumpsys package "$p" | sed -n 's/^ *\(versionName=.*\)/\1/p' | head -1)"
    done
    echo "Android TV feature: $(sh_ pm list features | grep -c leanback || true)"
    echo "Debugging: adb_enabled=$(sh_ settings get global adb_enabled) wifi=$(sh_ settings get global adb_wifi_enabled)" \
        "adb_tcp_port=$(sh_ getprop service.adb.tcp.port)"
    echo "Listening TCP ports, all interfaces (port only):"
    sh_ cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | awk '$4 == "0A" { n = split($2, a, ":"); if (a[1] ~ /^0+$/) print a[n] }' \
        | sort -u | while read -r port; do echo "  $((16#$port))"; done
}

launch() {
    echo "Uptime before the test: $(sh_ cut -d. -f1 /proc/uptime) s"
    for i in 1 2 3 4 5; do echo "cold $i: $(start_time -S -W -n "$home") ms"; sleep 5; done
    for i in 1 2 3 4 5 6 7 8 9 10; do
        sh_ am start -W -a android.settings.SETTINGS >/dev/null
        sleep 2
        echo "return $i: $(start_time -W -a android.intent.action.MAIN -c android.intent.category.HOME) ms"
        sleep 2
    done
}

front() { sh_ dumpsys activity activities | grep -m1 -oE 'ResumedActivity.*' | grep -oE '[A-Za-z0-9_.]+/[A-Za-z0-9_.]+' || true; }
wake() { sh_ input keyevent KEYCODE_WAKEUP; }

# Kept under 5 minutes, because the screensaver then takes over from Home.
idle() {
    wake
    go_home
    sleep 10
    sh_ head -3 /proc/meminfo
    sh_ dumpsys meminfo "$app" | grep -E 'TOTAL( PSS)?:?' | head -2 || true
    sh_ top -b -d 30 -n 9 -m 12
    sh_ head -3 /proc/meminfo
    sh_ dumpsys meminfo "$app" | grep -E 'TOTAL( PSS)?:?' | head -2 || true
    echo "In front at the end: $(front)"
}

navigation() {
    wake
    go_home
    sleep 3
    sh_ dumpsys gfxinfo "$app" reset >/dev/null
    for _ in 1 2 3 4 5; do
        for key in RIGHT RIGHT DOWN LEFT LEFT UP; do sh_ input keyevent "KEYCODE_DPAD_$key"; done
    done
    sh_ dumpsys gfxinfo "$app" | grep -E 'Total frames rendered|Janky frames|percentile' | head -8
}

{
    echo "step=$step label=$label home=$home time=$(date '+%Y-%m-%d %H:%M %z')"
    "$step"
} | tee "$out"
echo "Saved to $out"
