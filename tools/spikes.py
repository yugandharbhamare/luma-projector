#!/usr/bin/env python3
"""Catches long delays and shows where they happen. Read-only.

    LUMA_CODE=<code on screen> python3 tools/spikes.py <projector address> <router address> [minutes]

Pings the router and the projector and asks the probe for its status, all at the same time.
Slow everywhere: the Mac, the router or the wireless channel. Slow for the projector and the
probe: the projector's network. Slow for the probe alone: the probe or a busy projector.
The default is 5 minutes, because long delays come and go.
"""
import json
import os
import re
import subprocess
import sys
import threading
import time

from receiver_watch import Probe, save

SLOW_MS = 150


def ping(address):
    out = subprocess.run(["ping", "-c", "1", address], capture_output=True, text=True, timeout=15).stdout
    found = re.search(r"time[=<]([0-9.]+)", out)
    if not found:
        raise OSError("no reply")
    return float(found.group(1))


def status(probe):
    started = time.monotonic()
    playback = probe.command("get_status", {})["playback"]
    return (time.monotonic() - started) * 1000, playback.get("session_state", playback["state"])


def main():
    projector, router = sys.argv[1:3]
    minutes = float(sys.argv[3]) if len(sys.argv) > 3 else 5
    probe = Probe(projector, os.environ.get("LUMA_CODE") or sys.exit("Set LUMA_CODE to the code on the projector"))
    states = set()

    def ask():
        took, state = status(probe)
        states.add(state)
        return took

    began = time.monotonic()
    samples = {"router": [], "projector": [], "probe": []}

    def watch(name, action):
        while time.monotonic() - began < minutes * 60:
            started = time.monotonic()
            try:
                took = action()
            except Exception:
                took = None
            samples[name].append((started - began, time.monotonic() - began, took))
            time.sleep(max(0, 1 - (time.monotonic() - started)))

    threads = [threading.Thread(target=watch, args=pair) for pair in (
        ("router", lambda: ping(router)), ("projector", lambda: ping(projector)), ("probe", ask))]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()

    result = {"minutes": minutes, "session_states": sorted(states)}
    for name, rows in samples.items():
        good = sorted(took for _, _, took in rows if took is not None)
        result[name] = {"tries": len(rows), "failed": len(rows) - len(good)}
        if good:
            result[name].update(median_ms=round(good[len(good) // 2]), p90_ms=round(good[int(len(good) * 0.9)]),
                                worst_ms=round(good[-1]))

    def slow(rows):
        return [(a, b) for a, b, took in rows if took is None or took > SLOW_MS]

    blame = {"everything": 0, "projector_and_probe": 0, "probe_only": 0}
    for start, end in slow(samples["probe"]):
        def overlaps(name):
            return any(a <= end and b >= start for a, b in slow(samples[name]))
        blame["everything" if overlaps("router") else "projector_and_probe" if overlaps("projector") else "probe_only"] += 1
    result["slow_probe_replies"] = blame
    print(json.dumps(result, indent=2))
    save("spikes", json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
