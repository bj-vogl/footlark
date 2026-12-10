#!/usr/bin/env python3
"""Fills the debug app's database with N generated runs (default 500) for testing the history,
statistics and records screens. Runs are spread over the last two years, 3-21 km, with a wobbly
loop shape and a little elevation; one point every 10 s keeps the database small.
Derived values are left for the app to compute (schemaVersion 0 -> refreshed on app start).

Usage:  ANDROID_SERIAL=emulator-5554 python3 -I tools/seed-many.py [N] [seed]
Needs a debug build (run-as) and adb on PATH.
"""
import math
import random
import subprocess
import os
import sys
import time

# Emulator only, never a physical device: use tools/emu, which sets ANDROID_SERIAL.
SERIAL = os.environ.get("ANDROID_SERIAL", "")
if not SERIAL.startswith("emulator-"):
    sys.exit("Refusing to run without ANDROID_SERIAL=emulator-...; use tools/emu")

R = 6_371_008.8
N = int(sys.argv[1]) if len(sys.argv) > 1 else 500
rnd = random.Random(int(sys.argv[2]) if len(sys.argv) > 2 else 7)
now = int(time.time() * 1000)
lat0, lon0 = 52.4870, 13.4250


def hav(a, b):
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dp, dl = p2 - p1, math.radians(b[1] - a[1])
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * R * math.asin(math.sqrt(min(1.0, h)))


sql = ["BEGIN;"]
for k in range(N):
    start = now - int(rnd.uniform(0, 730) * 86_400_000)
    km = rnd.choice([3, 5, 5, 6, 8, 10, 12, 15, 21.1]) * rnd.uniform(0.9, 1.1)
    pace = rnd.uniform(270, 420)  # s/km
    speed = 1000 / pace
    dt = 10
    n = int(km * 1000 / speed / dt)
    radius = km * 1000 / (2 * math.pi)
    phase = rnd.uniform(0, 2 * math.pi)
    cx, cy = rnd.uniform(-3000, 3000), rnd.uniform(-3000, 3000)
    pts = []
    for i in range(n + 1):
        a = phase + 2 * math.pi * i / n
        r = radius * (1 + 0.25 * math.sin(3 * a + phase))
        x, y = cx + r * math.cos(a), cy + r * math.sin(a)
        pts.append((lat0 + y / 111_195, lon0 + x / (111_195 * math.cos(math.radians(lat0))), 40 + 15 * math.sin(2 * a), start + i * dt * 1000))
    dist = sum(hav(pts[i - 1], pts[i]) for i in range(1, len(pts)))
    moving = pts[-1][3] - pts[0][3]
    sql.append(
        "INSERT INTO run (startedAt, endedAt, status, distanceM, movingTimeMs, elapsedTimeMs, avgPaceSecPerKm, schemaVersion, updatedAt) "
        f"VALUES ({start}, {pts[-1][3]}, 'FINISHED', {dist}, {moving}, {moving}, {moving / dist}, 0, {pts[-1][3]});"
    )
    values = ",".join(f"((SELECT max(id) FROM run),{i},0,{t},{la},{lo},{el:.1f},5.0)" for i, (la, lo, el, t) in enumerate(pts))
    sql.append(f"INSERT INTO track_point (runId, seq, segment, time, lat, lon, altitudeM, accuracyM) VALUES {values};")
sql.append("COMMIT;")
subprocess.run(["adb", "-s", SERIAL, "shell", "run-as io.github.bj_vogl.runtracker sqlite3 databases/running.db"], input="\n".join(sql).encode(), check=True)
print(f"Seeded {N} runs")
