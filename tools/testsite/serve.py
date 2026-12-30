"""Test site for Salon: python3 serve.py, then `adb reverse tcp:8099 tcp:8099` and open http://salon.localhost:8099 on the TV."""
import http.server
import os
import re
import sys

os.chdir(os.path.dirname(os.path.abspath(__file__)))


class Handler(http.server.SimpleHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def reply(self, body, code=200):
        self.send_response(code)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        print(self.rfile.read(int(self.headers["Content-Length"])).decode(), flush=True)
        self.reply(b"")

    def do_GET(self):
        if self.path == "/headers":
            return self.reply(str(self.headers).encode())
        wanted = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range", ""))
        if not (self.path.endswith(".mp4") and wanted):
            return super().do_GET()
        size = os.path.getsize(self.path[1:])
        start = int(wanted[1])
        end = min(int(wanted[2] or size - 1), size - 1)
        self.send_response(206)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.end_headers()
        with open(self.path[1:], "rb") as f:
            f.seek(start)
            left = end - start + 1
            while left > 0 and (part := f.read(min(65536, left))):
                self.wfile.write(part)
                left -= len(part)

    def log_message(self, *args):
        pass


try:
    http.server.ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 8099), Handler).serve_forever()
except KeyboardInterrupt:
    pass
