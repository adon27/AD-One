"""Minimal WebDAV-like file server used ONLY for sync testing on a developer machine.

Supports GET and PUT of single files with Basic auth, strong ETags, If-Match and If-None-Match: *
(the subset AD ONE's WebDavTransport uses). Plain HTTP: reachable from the emulator at http://10.0.2.2:<port>/
and only accepted by DEBUG builds of the app. Not for production use.

Usage: python sync_test_server.py <data_dir> [port] [user] [password]
"""
import base64
import hashlib
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DATA_DIR = os.path.abspath(sys.argv[1])
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8765
USER = sys.argv[3] if len(sys.argv) > 3 else "adone"
PASSWORD = sys.argv[4] if len(sys.argv) > 4 else "test-only-password"
LOCK = threading.Lock()
os.makedirs(DATA_DIR, exist_ok=True)


def etag_of(data: bytes) -> str:
    return '"' + hashlib.sha256(data).hexdigest()[:32] + '"'


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _path(self):
        name = os.path.basename(self.path.split("?")[0])
        if not name or name.startswith("."):
            return None
        return os.path.join(DATA_DIR, name)

    def _authorised(self) -> bool:
        expected = "Basic " + base64.b64encode(f"{USER}:{PASSWORD}".encode()).decode()
        return self.headers.get("Authorization") == expected

    def _reply(self, code: int, body: bytes = b"", headers=None):
        self.send_response(code)
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)

    def do_GET(self):
        if not self._authorised():
            return self._reply(401, headers={"WWW-Authenticate": 'Basic realm="adone-test"'})
        p = self._path()
        with LOCK:
            if p is None or not os.path.isfile(p):
                return self._reply(404)
            with open(p, "rb") as f:
                data = f.read()
        self._reply(200, data, {"ETag": etag_of(data), "Content-Type": "application/octet-stream"})

    def do_PUT(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)
        if not self._authorised():
            return self._reply(401, headers={"WWW-Authenticate": 'Basic realm="adone-test"'})
        p = self._path()
        if p is None:
            return self._reply(400)
        with LOCK:
            current = None
            if os.path.isfile(p):
                with open(p, "rb") as f:
                    current = f.read()
            if_match = self.headers.get("If-Match")
            if_none = self.headers.get("If-None-Match")
            if if_none == "*" and current is not None:
                return self._reply(412)
            if if_match is not None and (current is None or etag_of(current) != if_match):
                return self._reply(412)
            tmp = p + ".tmp"
            with open(tmp, "wb") as f:
                f.write(body)
            os.replace(tmp, p)
        self._reply(201 if current is None else 204, headers={"ETag": etag_of(body)})

    def log_message(self, fmt, *args):
        sys.stdout.write("%s %s\n" % (self.command, fmt % args))
        sys.stdout.flush()


if __name__ == "__main__":
    print(f"sync test server on 0.0.0.0:{PORT}, data in {DATA_DIR}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
