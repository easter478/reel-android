import os, sys, re
from http.server import ThreadingHTTPServer, SimpleHTTPRequestHandler
class H(SimpleHTTPRequestHandler):
    def log_message(self, f, *a): sys.stderr.write("%s UA=%s REF=%s\n" % (f % a, self.headers.get("User-Agent"), self.headers.get("Referer")))
    def send_head(self):
        path = self.translate_path(self.path); rng = self.headers.get("Range")
        if not os.path.isfile(path) or not rng: return super().send_head()
        size = os.path.getsize(path); m = re.match(r"bytes=(\d*)-(\d*)", rng)
        start = int(m.group(1) or 0); end = int(m.group(2)) if m.group(2) else size - 1
        f = open(path, "rb"); f.seek(start)
        self.send_response(206); self.send_header("Content-Type", self.guess_type(path))
        self.send_header("Content-Range", f"bytes {start}-{end}/{size}"); self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes"); self.end_headers()
        self._left = end - start + 1; return f
    def copyfile(self, src, dst):
        left = getattr(self, "_left", None)
        if left is None: return super().copyfile(src, dst)
        try:
            while left > 0:
                b = src.read(min(65536, left))
                if not b: break
                dst.write(b); left -= len(b)
        except (BrokenPipeError, ConnectionResetError): pass
os.chdir(sys.argv[1]); ThreadingHTTPServer(("127.0.0.1", int(sys.argv[2])), H).serve_forever()
