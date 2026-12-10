#!/usr/bin/env bash
# Replays a GPX track into the running Android emulator, one point per interval,
# via the emulator console ("adb -s "$serial" emu geo fix <lon> <lat> <alt> <satellites>").
# Keeps a steady clock (each point is sent at start + i * interval, not "sleep after send"),
# because every adb call takes a little time and would otherwise slow the replay down.
#
# Usage: tools/replay-gpx.sh <file.gpx> [interval-seconds=1] [max-points=all] [loops=1]
# Example: tools/replay-gpx.sh tools/gpx/synthetic-loop-2km.gpx 1 0 5   # 5 loops, about 60 min
#
# Needs adb on PATH and a running emulator.
# Emulator only (geo fix needs one anyway): use tools/emu, which sets ANDROID_SERIAL=emulator-5554.
set -euo pipefail

serial=${ANDROID_SERIAL:-}
if [[ $serial != emulator-* ]]; then
    echo "Refusing to run without ANDROID_SERIAL=emulator-...; use tools/emu" >&2
    exit 1
fi

gpx=${1:?usage: replay-gpx.sh <file.gpx> [interval-seconds] [max-points] [loops]}
interval=${2:-1}
max=${3:-0}
loops=${4:-1}
satellites=9

# One "lat lon ele" line per <trkpt>; ele defaults to 0 when missing.
points=$(python3 -I - "$gpx" <<'EOF'
import sys, xml.etree.ElementTree as ET
ns = {"g": "http://www.topografix.com/GPX/1/1"}
for p in ET.parse(sys.argv[1]).getroot().iterfind(".//g:trkpt", ns):
    ele = p.find("g:ele", ns)
    print(p.get("lat"), p.get("lon"), ele.text if ele is not None else "0")
EOF
)

total=$(wc -l <<<"$points")
echo "Replaying $total points x $loops loop(s) from $gpx every ${interval}s (Ctrl+C to stop)"
start=$(date +%s.%N)
i=0
for ((loop = 1; loop <= loops; loop++)); do
    while read -r lat lon ele; do
        # The emulator console expects longitude first.
        adb -s "$serial" emu geo fix "$lon" "$lat" "$ele" "$satellites" >/dev/null
        i=$((i + 1))
        if [ "$max" -gt 0 ] && [ "$i" -ge "$max" ]; then break 2; fi
        wait=$(python3 -I -c "import time; print(max(0.0, $start + $i * $interval - time.time()))")
        sleep "$wait"
    done <<<"$points"
done
echo "Done after $i points."
