#!/usr/bin/env python3
"""Finds where slow replies come from. Read-only, about one minute, run while a video is playing.

    LUMA_CODE=<code on screen> python3 tools/latency.py <projector address>

ping      Wi-Fi and the projector's kernel only
connect   the same, plus opening a connection
refused   adds the probe's server thread (a wrong code, so nothing is run)
status    adds the probe's main thread and Android's media service
"""
import json
import os
import re
import socket
import subprocess
import sys
import time

from receiver_watch import PORT, Probe, save


def timed(action):
    started = time.monotonic()
    action()
    return (time.monotonic() - started) * 1000


def ping(address):
    out = subprocess.run(["ping", "-c", "1", address], capture_output=True, text=True, timeout=15).stdout
    found = re.search(r"time[=<]([0-9.]+)", out)
    return float(found.group(1)) if found else None


def refused(address):
    with socket.create_connection((address, PORT), timeout=15) as link:
        link.sendall(b"GET /report HTTP/1.1\r\nAuthorization: Bearer wrong\r\n\r\n")
        if b" 403 " not in link.recv(200):
            sys.exit("The wrong code was not refused. Stop and report this.")


def main():
    address = sys.argv[1]
    probe = Probe(address, os.environ.get("LUMA_CODE") or sys.exit("Set LUMA_CODE to the code on the projector"))
    tests = {
        "ping": lambda: ping(address),
        "connect": lambda: timed(lambda: socket.create_connection((address, PORT), timeout=15).close()),
        "refused": lambda: timed(lambda: refused(address)),
        "status": lambda: timed(lambda: probe.command("get_status", {})),
    }
    samples = {name: [] for name in tests}
    for _ in range(20):
        # Taking turns means a slow moment affects every layer, not just one.
        for name, test in tests.items():
            samples[name].append(test())
            time.sleep(0.3)
    result = {}
    for name, values in samples.items():
        good = sorted(v for v in values if v is not None)
        result[name] = {"lost": len(values) - len(good)}
        if good:
            result[name].update(median_ms=round(good[len(good) // 2]), p90_ms=round(good[int(len(good) * 0.9)]), worst_ms=round(good[-1]))
    playback = probe.command("get_status", {})["playback"]
    result["session_state"] = playback.get("session_state", playback["state"])
    print(json.dumps(result, indent=2))
    save("latency", json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
