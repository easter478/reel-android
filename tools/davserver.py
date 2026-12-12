# Minimal test WebDAV server: PROPFIND (Depth 1) + GET with Range + Basic auth (test/test). Serves one folder read-only.
import base64, os, sys, html, urllib.parse
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
ROOT = os.path.abspath(sys.argv[1]); PORT = int(sys.argv[2])
AUTH = "Basic " + base64.b64encode(b"test:test").decode()
class H(BaseHTTPRequestHandler):
    def auth(self):
        if self.headers.get("Authorization") != AUTH:
            self.send_response(401); self.send_header("WWW-Authenticate", 'Basic realm="dav"'); self.send_header("Content-Length", "0"); self.end_headers(); return False
        return True
    def fs(self):
        p = urllib.parse.unquote(urllib.parse.urlparse(self.path).path)
        full = os.path.abspath(os.path.join(ROOT, p.lstrip("/")))
        return p, (full if full.startswith(ROOT) else None)
    def do_PROPFIND(self):
        if not self.auth(): return
        p, full = self.fs()
        if not full or not os.path.exists(full): self.send_error(404); return
        def entry(href, path):
            d = os.path.isdir(path)
            return f"<d:response><d:href>{html.escape(urllib.parse.quote(href))}</d:href><d:propstat><d:prop><d:displayname>{html.escape(os.path.basename(path.rstrip('/')))}</d:displayname><d:resourcetype>{'<d:collection/>' if d else ''}</d:resourcetype>{'' if d else f'<d:getcontentlength>{os.path.getsize(path)}</d:getcontentlength>'}</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
        out = [entry(p, full)]
        if os.path.isdir(full):
            for n in sorted(os.listdir(full)):
                out.append(entry(p.rstrip("/") + "/" + n + ("/" if os.path.isdir(os.path.join(full, n)) else ""), os.path.join(full, n)))
        body = ('<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">' + "".join(out) + "</d:multistatus>").encode()
        self.send_response(207); self.send_header("Content-Type", "application/xml; charset=utf-8"); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        if not self.auth(): return
        p, full = self.fs()
        if not full or not os.path.isfile(full): self.send_error(404); return
        size = os.path.getsize(full); start, end = 0, size - 1
        rng = self.headers.get("Range")
        if rng and rng.startswith("bytes="):
            a, b = rng[6:].split(",")[0].split("-"); start = int(a) if a else size - int(b); end = int(b) if (a and b) else size - 1
            self.send_response(206); self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        else: self.send_response(200)
        self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Length", str(end - start + 1)); self.send_header("Content-Type", "application/octet-stream"); self.end_headers()
        with open(full, "rb") as f:
            f.seek(start); left = end - start + 1
            try:
                while left > 0:
                    c = f.read(min(1 << 16, left));
                    if not c: break
                    self.wfile.write(c); left -= len(c)
            except (BrokenPipeError, ConnectionResetError): pass
    def do_OPTIONS(self):
        self.send_response(200); self.send_header("DAV", "1"); self.send_header("Allow", "OPTIONS, GET, PROPFIND"); self.send_header("Content-Length", "0"); self.end_headers()
ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
