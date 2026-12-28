#!/usr/bin/env python3
"""Drives the probe over home Wi-Fi, with no adb: open Part 6 from behind Home, then pause, resume and seek.

    LUMA_CODE=<code on screen> python3 tools/control_test.py <projector address>
"""
import json
import os
import sys
import time
import uuid

from receiver_watch import Probe, save


def wait(probe, check, limit):
    """Polls the status once a second. Returns the seconds taken, or None, and the last playback block."""
    started = time.monotonic()
    while True:
        playback = probe.command("get_status", {})["playback"]
        taken = round(time.monotonic() - started, 1)
        if check(playback):
            return taken, playback
        if taken > limit:
            return None, playback
        time.sleep(1)


def main():
    probe = Probe(sys.argv[1], os.environ.get("LUMA_CODE") or sys.exit("Set LUMA_CODE to the code on the projector"))
    skew = probe.command("get_status", {})["device_time_ms"] - time.time() * 1000
    results = {"clock_difference_s": round(skew / 1000, 1), "opens": []}

    def send(name, args, lifetime_ms=10_000):
        started = time.monotonic()
        reply = probe.command(name, args, int(time.time() * 1000 + skew + lifetime_ms))
        return {"state": reply["state"], "reason": reply.get("reason"), "ack_ms": round((time.monotonic() - started) * 1000)}

    for _ in range(3):
        run = {"home": send("navigate", {"action": "home"})}
        time.sleep(5)
        run["play"] = send("play_video", {"saved_id": "sample-part-6"})
        time.sleep(1)
        run["session_playing_after_s"], _seen = wait(probe, lambda p: p.get("session_state") == "playing" or p["state"] == "playing", 40)
        run["part_6_confirmed_after_that_s"], seen = wait(probe, lambda p: p["state"] == "playing", 30)
        run["identity_basis"] = seen.get("identity_basis")
        results["opens"].append(run)
        print(json.dumps(run), flush=True)

    steps = [
        ("pause", {"action": "pause"}, lambda p: p.get("session_state") == "paused"),
        ("resume", {"action": "resume"}, lambda p: p.get("session_state") == "playing"),
        ("seek", {"action": "seek", "position_ms": 60_000}, lambda p: 59_000 <= p.get("position_ms", -1) <= 80_000),
    ]
    for name, args, check in steps:
        reply = send("media_control", args)
        taken, seen = wait(probe, check, 15)
        results[name] = {"reply": reply, "took_effect_after_s": taken, "position_ms": seen.get("position_ms")}
        print(name, json.dumps(results[name]), flush=True)
        time.sleep(3)

    results["expired_request"] = send("media_control", {"action": "pause"}, lifetime_ms=-1000)
    body = json.dumps({"request_id": uuid.uuid4().hex, "command": "media_control", "args": {"action": "resume"},
                       "expires_at": int(time.time() * 1000 + skew + 10_000)}).encode()
    first, second = (json.loads(probe._open("/command", body)) for _ in range(2))
    results["same_request_twice"] = [first["state"], second.get("reason")]
    text = json.dumps(results, indent=2)
    print(text)
    save("control", text)


if __name__ == "__main__":
    main()
