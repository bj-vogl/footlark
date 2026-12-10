#!/usr/bin/env python3
"""Checks the project's dependencies against the OSV.dev vulnerability database.

Usage: osv-check.py VERIFICATION_METADATA RUNTIME_TREE

VERIFICATION_METADATA is gradle/verification-metadata.xml: every component Gradle downloads,
build tools included. RUNTIME_TREE is the output of
    ./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath
which lists what ships inside the app. A known vulnerability in a runtime dependency fails the
check (exit 1); one only in a build-time component is reported as a warning. Standard library
only, so it runs on any CI image with Python 3.
"""
import json
import re
import sys
import urllib.request
import xml.etree.ElementTree as ET

OSV_BATCH = "https://api.osv.dev/v1/querybatch"
OSV_VULN = "https://api.osv.dev/v1/vulns/"
BATCH_SIZE = 500  # the API takes up to 1,000 queries per request

# "+--- group:name:1.0 -> 1.1 (*)", "\--- group:name -> 1.1", "|    +--- group:name:1.0 (c)"
TREE_LINE = re.compile(r"[+\\]--- ([\w.\-]+):([\w.\-]+)(?::([\w.\-]+))?(?: -> ([\w.\-]+))?")


def all_components(path):
    """(group, name, version) of every component in the verification metadata."""
    ns = {"m": "https://schema.gradle.org/dependency-verification"}
    root = ET.parse(path).getroot()
    return {(c.get("group"), c.get("name"), c.get("version")) for c in root.iterfind(".//m:components/m:component", ns)}


def runtime_components(path):
    """(group, name, resolved version) of every module in a Gradle dependency tree."""
    found = set()
    with open(path, encoding="utf-8") as f:
        for line in f:
            m = TREE_LINE.search(line)
            if not m or m.group(1) == "project":
                continue
            group, name, requested, resolved = m.groups()
            version = resolved or requested
            if version:
                found.add((group, name, version))
    return found


def post(url, body):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.load(r)


def get(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return json.load(r)


def vulnerabilities(components):
    """{component: [vulnerability id, ...]} for the components with known vulnerabilities."""
    comps = sorted(components)
    hits = {}
    for i in range(0, len(comps), BATCH_SIZE):
        chunk = comps[i:i + BATCH_SIZE]
        queries = [{"package": {"ecosystem": "Maven", "name": f"{g}:{n}"}, "version": v} for g, n, v in chunk]
        results = post(OSV_BATCH, {"queries": queries})["results"]
        for comp, result in zip(chunk, results):
            ids = [v["id"] for v in result.get("vulns", [])]
            if ids:
                hits[comp] = ids
    return hits


def summary(vuln_id):
    try:
        v = get(OSV_VULN + vuln_id)
    except Exception:  # the list of ids is what matters; a missing summary is no reason to fail
        return ""
    return v.get("summary") or (v.get("details") or "").split("\n")[0][:120]


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    runtime = runtime_components(sys.argv[2])
    if not runtime:
        sys.exit("No runtime dependencies found in " + sys.argv[2] + ": is it the dependency tree?")
    everything = all_components(sys.argv[1]) | runtime
    hits = vulnerabilities(everything)
    print(f"Checked {len(everything)} components ({len(runtime)} in the app) against OSV.dev.")

    failed = False
    for comp, ids in sorted(hits.items()):
        in_app = comp in runtime
        failed |= in_app
        where = "in the app" if in_app else "build time only"
        for vuln_id in ids:
            line = f"{':'.join(comp)} ({where}): {vuln_id} {summary(vuln_id)}".rstrip()
            # GitHub turns these prefixes into annotations on the run's page.
            print(("::error::" if in_app else "::warning::") + line)
    if not hits:
        print("No known vulnerabilities.")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
