#!/usr/bin/env python3
"""Checks the probe's test receiver every few seconds and records every gap. Python 3.9+, no packages.

    LUMA_CODE=<code on screen> python3 tools/receiver_watch.py <projector address> --minutes 60
    LUMA_CODE=... python3 tools/receiver_watch.py <address> --play      send one "play Part 6" request
    LUMA_CODE=... python3 tools/receiver_watch.py <address> --fetch     save the device report and journal
"""
import argparse
import json
import os
import pathlib
import sys
import time
import urllib.error
import urllib.request
import uuid

EVIDENCE = pathlib.Path(__file__).resolve().parent.parent / "evidence"
PORT = 8765


class Probe:
    def __init__(self, address, code):
        self.base = f"http://{address}:{PORT}"
        self.code = code
        # The projector is on the home network, so a system proxy must not see these requests.
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def _open(self, path, body=None):
        request = urllib.request.Request(
            self.base + path, data=body, headers={"Authorization": f"Bearer {self.code}"})
        with self.opener.open(request, timeout=8) as reply:
            return reply.read().decode()

    def get(self, path):
        return self._open(path)

    def command(self, name, args, expires_at=None):
        body = {"request_id": uuid.uuid4().hex, "command": name, "args": args}
        if expires_at is not None:
            body["expires_at"] = expires_at
        return json.loads(self._open("/command", json.dumps(body).encode()))


def save(name, text):
    EVIDENCE.mkdir(exist_ok=True)
    path = EVIDENCE / f"{name}-{time.strftime('%Y%m%d-%H%M%S')}"
    path = path.with_suffix(".jsonl" if name == "journal" else ".json")
    path.write_text(text)
    print("Saved", path)


def watch(probe, minutes, every):
    started = time.monotonic()
    end = started + minutes * 60
    checks, failures, gaps, latencies, down_since = 0, 0, [], [], None
    while time.monotonic() < end:
        tick = time.monotonic()
        checks += 1
        try:
            probe.command("get_status", {})
            latencies.append((time.monotonic() - tick) * 1000)
            if down_since is not None:
                gaps.append({"from_s": round(down_since - started), "lasted_s": round(tick - down_since)})
                print(f"{time.strftime('%H:%M:%S')} back after {gaps[-1]['lasted_s']} s")
                down_since = None
        except urllib.error.HTTPError as error:
            sys.exit(f"The projector answered {error.code}. Check the code on its screen.")
        except OSError as error:
            failures += 1
            if down_since is None:
                down_since = tick
                print(f"{time.strftime('%H:%M:%S')} no answer: {error}")
        time.sleep(max(0, every - (time.monotonic() - tick)))
    latencies.sort()
    result = {
        "minutes": minutes, "every_s": every, "checks": checks, "failed_checks": failures, "gaps": gaps,
        "still_down": down_since is not None,
        "median_ms": round(latencies[len(latencies) // 2]) if latencies else None,
        "worst_ms": round(latencies[-1]) if latencies else None,
    }
    print(json.dumps(result, indent=2))
    save("receiver", json.dumps(result, indent=2))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("address")
    parser.add_argument("--minutes", type=float, default=60)
    parser.add_argument("--every", type=float, default=10)
    parser.add_argument("--play", action="store_true")
    parser.add_argument("--fetch", action="store_true")
    options = parser.parse_args()
    code = os.environ.get("LUMA_CODE") or sys.exit("Set LUMA_CODE to the code on the projector screen")
    probe = Probe(options.address, code)
    if options.play:
        now = probe.command("get_status", {})["device_time_ms"]
        print(probe.command("play_video", {"saved_id": "sample-part-6"}, now + 10_000))
    elif options.fetch:
        save("report", probe.get("/report"))
        save("journal", probe.get("/journal"))
    else:
        watch(probe, options.minutes, options.every)


if __name__ == "__main__":
    main()
