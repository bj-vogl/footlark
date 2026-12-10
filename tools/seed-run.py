#!/usr/bin/env python3
"""Writes a GPX track straight into the debug app's database as a FINISHED run (seconds, not
real time). For testing the summary, history and statistics screens in the emulator.

Usage:  ANDROID_SERIAL=emulator-5554 python3 -I tools/seed-run.py <file.gpx> ["Title"]
Each <trkseg> becomes a segment (a pause in between). Needs a debug build (run-as) and adb on
PATH. Derived values (elevation, best km) are filled in when the
summary is opened; distance and times are computed here the same way the app does.
"""
import math
import subprocess
import os
import sys
import xml.etree.ElementTree as ET
from datetime import datetime

# Emulator only, never a physical device: use tools/emu, which sets ANDROID_SERIAL.
SERIAL = os.environ.get("ANDROID_SERIAL", "")
if not SERIAL.startswith("emulator-"):
    sys.exit("Refusing to run without ANDROID_SERIAL=emulator-...; use tools/emu")

NS = {"g": "http://www.topografix.com/GPX/1/1"}
R = 6_371_008.8  # mean Earth radius, as in core Geo.kt


def haversine(a, b):
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dp, dl = p2 - p1, math.radians(b[1] - a[1])
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * R * math.asin(math.sqrt(min(1.0, h)))


def millis(text):
    return int(datetime.fromisoformat(text.replace("Z", "+00:00")).timestamp() * 1000)


def main():
    gpx = sys.argv[1]
    title = sys.argv[2] if len(sys.argv) > 2 else None
    segments = []
    for seg in ET.parse(gpx).getroot().iterfind(".//g:trkseg", NS):
        pts = []
        for p in seg.iterfind("g:trkpt", NS):
            ele = p.find("g:ele", NS)
            pts.append((float(p.get("lat")), float(p.get("lon")), float(ele.text) if ele is not None else None, millis(p.find("g:time", NS).text)))
        if pts:
            segments.append(pts)
    distance = sum(haversine(s[i - 1], s[i]) for s in segments for i in range(1, len(s)))
    moving = sum(s[-1][3] - s[0][3] for s in segments)
    start, end = segments[0][0][3], segments[-1][-1][3]
    pace = (moving / 1000) / (distance / 1000) if distance > 0 else None

    def q(v):
        return "NULL" if v is None else (("'" + v.replace("'", "''") + "'") if isinstance(v, str) else repr(v))

    sql = ["BEGIN;",
           f"INSERT INTO run (startedAt, endedAt, status, title, distanceM, movingTimeMs, elapsedTimeMs, avgPaceSecPerKm, schemaVersion, updatedAt) "
           f"VALUES ({start}, {end}, 'FINISHED', {q(title)}, {distance}, {moving}, {end - start}, {q(pace)}, 0, {end});"]
    seq = 0
    for segment, pts in enumerate(segments):
        for lat, lon, ele, t in pts:
            sql.append(f"INSERT INTO track_point (runId, seq, segment, time, lat, lon, altitudeM, accuracyM) "
                       f"VALUES ((SELECT max(id) FROM run), {seq}, {segment}, {t}, {lat}, {lon}, {q(ele)}, 4.0);")
            seq += 1
    sql.append("COMMIT;")
    script = "\n".join(sql) + "\n"
    subprocess.run(["adb", "-s", SERIAL, "shell", "run-as io.github.bj_vogl.runtracker sqlite3 databases/running.db"], input=script.encode(), check=True)
    print(f"Seeded '{title or gpx}': {distance:.0f} m, {seq} points, {len(segments)} segment(s), moving {moving / 1000:.0f} s")


if __name__ == "__main__":
    main()
