#!/usr/bin/env bash
# Opens Part 6 three times over adb, then tests pause and resume through YouTube's own media session.
# Shows what YouTube reports to Android. It can't tell whether sound came out, or test the probe's permissions.
set -euo pipefail
cd "$(dirname "$0")/.."
[ "$(adb get-state 2>/dev/null || true)" = device ] || { echo "Connect exactly one projector with adb first" >&2; exit 1; }
app=com.google.android.youtube.tv
id="$(sed -n 's/.*"youtube_id": "\([^"]*\)".*/\1/p' contract/videos.json | head -1)"
mkdir -p evidence
out="evidence/playback-$(date +%Y%m%d-%H%M%S).txt"

sh_() { adb shell "$@" </dev/null | tr -d '\r'; }
# Only YouTube's block. A title is printed only when it is Part 6, because other viewing is private.
session() {
    sh_ dumpsys media_session | awk -v app="$app" '
        /^ *package=/ { mine = ($0 ~ app "$"); next }
        mine && match($0, /state=PlaybackState *\{state=[^,]*, position=[0-9-]*/) { s = substr($0, RSTART, RLENGTH); sub(/.*\{/, "", s)
            a = "?"; if (match($0, /, actions=[0-9]+/)) a = substr($0, RSTART + 10, RLENGTH - 10); print s " actions=" a }
        mine && /metadata:/ { print ($0 ~ /North Face Darshan/ ? "title=Part 6" : ($0 ~ /null/ ? "title=none" : "title=something else")) }'
}
wait_for() { # state name, seconds
    local want="$1" limit="$2" start=$SECONDS now
    while [ $((SECONDS - start)) -lt "$limit" ]; do
        now="$(session)"
        if echo "$now" | grep -Eq "state=($want)([(,]|$)"; then echo "reached after about $((SECONDS - start)) s"; echo "$now"; return 0; fi
        sleep 1
    done
    echo "not reached in $limit s"; echo "$now"
}

{
    echo "time=$(date '+%Y-%m-%d %H:%M %z') youtube=$(sh_ dumpsys package "$app" | sed -n 's/^ *versionName=//p' | head -1)"
    for i in 1 2 3; do
        sh_ am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
        sleep 4
        echo "open $i:"
        sh_ am start -W -a android.intent.action.VIEW -d "https://www.youtube.com/watch?v=$id" -p "$app" \
            | grep -E '^(Status|LaunchState|TotalTime|Error)' || true
        echo "playing: $(wait_for 'PLAYING|3' 40)"
    done
    sleep 5
    echo "pause:"; sh_ cmd media_session dispatch pause; wait_for 'PAUSED|2' 10
    echo "resume:"; sh_ cmd media_session dispatch play; wait_for 'PLAYING|3' 10
    sh_ cmd media_session dispatch pause
} 2>&1 | tee "$out"
echo "Saved to $out"
