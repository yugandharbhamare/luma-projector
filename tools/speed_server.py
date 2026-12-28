#!/usr/bin/env python3
"""Serves the probe's speed test from this computer, to compare it with the projector. No packages.

    python3 tools/speed_server.py <this computer's Wi-Fi address> <saved speed page> [minutes]

If a phone is slow against this computer too, the router delays traffic between devices.
If it is fast here, the delay is on the projector's side.
"""
import http.server
import pathlib
import sys
import threading

PORT = 8010
page = pathlib.Path(sys.argv[2]).read_text().replace("Luma Probe is here", "This is the Mac, for comparison").encode()


class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    disable_nagle_algorithm = True
    wbufsize = -1  # Headers and body leave together, as they do on the projector.

    def do_GET(self):
        if self.path == "/":
            kind, body = "text/html", page
        elif self.path in ("/ping-keep", "/ping-close"):
            kind, body = "application/json", b'{"fast_wifi":false}'
        else:
            self.send_error(404)
            return
        self.send_response(200)
        self.send_header("Content-Type", kind + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Connection", "close" if self.path == "/ping-close" else "keep-alive")
        self.end_headers()
        self.wfile.write(body)


server = http.server.ThreadingHTTPServer((sys.argv[1], PORT), Handler)
server.daemon_threads = True
threading.Timer(float(sys.argv[3] if len(sys.argv) > 3 else 30) * 60, server.shutdown).start()
print(f"http://{sys.argv[1]}:{PORT}", flush=True)
server.serve_forever()
