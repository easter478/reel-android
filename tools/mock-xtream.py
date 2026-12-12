#!/usr/bin/env python3
"""Mock Xtream-style IPTV service for testing Reel on the emulator (http://10.0.2.2:8767).

  get.php?username=demo&password=demo&type=m3u_plus  -> playlist (live with tvg-id, movies, series)
  xmltv.php?...                                       -> TV guide around the current time
  player_api.php?...&action=get_vod_info|get_series|get_series_info
  /live|movie|series/demo/demo/<id>.<ext>             -> 302 to public test streams
  /file/<name>                                        -> a local file from $MOCK_FILES with Range support (movie 11 uses
                                                         pookie.mp4 there when it exists: a plain MP4 like most IPTV films)

Usage: python3 tools/mock-xtream.py [port]
"""
import json, os, sys, time
from datetime import datetime, timezone, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8767
HOST = "http://10.0.2.2:%d" % PORT
TV = "https://test-videos.co.uk/vids"
STREAMS = [
    "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
    "https://devstreaming-cdn.apple.com/videos/streaming/examples/bipbop_4x3/bipbop_4x3_variant.m3u8",
    "https://test-streams.mux.dev/test_001/stream.m3u8",
]
MP4 = [TV + "/bigbuckbunny/mp4/h264/360/Big_Buck_Bunny_360_10s_1MB.mp4",
       TV + "/jellyfish/mp4/h264/360/Jellyfish_360_10s_1MB.mp4",
       TV + "/sintel/mp4/h264/360/Sintel_360_10s_1MB.mp4"]
CHANNELS = [(1, "US: News 24 HD", "news24.us"), (2, "US: Kids Toons HD", "toons.us"), (3, "US: Sports One FHD", "sports1.us"),
            (4, "US: Movie Classics", "classics.us")]
MOVIES = [(11, "EN - Big Buck Bunny (2008)", "Animation, Comedy", "6.4", "A giant rabbit takes on three bullies who torment the forest animals."),
          (12, "EN - Jellyfish Dreams (2019)", "Documentary", "7.8", "A calm drift through a sea of jellyfish, filmed in 4K."),
          (13, "EN - Sintel (2010)", "Fantasy, Adventure", "7.1", "A lonely young woman searches for the baby dragon she once rescued.")]
SHOW = "EN - Toon Town"
EPISODES = [(101, 1, 1, "Pilot"), (102, 1, 2, "The Big Race"), (103, 1, 3, "Lost in the Woods")]

def m3u():
    out = ['#EXTM3U url-tvg="%s/xmltv.php?username=demo&password=demo"' % HOST]
    for cid, name, tvg in CHANNELS:
        out += ['#EXTINF:-1 tvg-id="%s" tvg-name="%s" tvg-logo="https://picsum.photos/seed/ch%d/200" group-title="US | Entertainment",%s' % (tvg, name, cid, name),
                "%s/live/demo/demo/%d.ts" % (HOST, cid)]
    for mid, name, *_ in MOVIES:
        out += ['#EXTINF:-1 tvg-logo="https://picsum.photos/seed/mv%d/300/450" group-title="VOD | English",%s' % (mid, name), "%s/movie/demo/demo/%d.mp4" % (HOST, mid)]
    for eid, s, e, _ in EPISODES:
        out += ['#EXTINF:-1 tvg-logo="https://picsum.photos/seed/tt/300/450" group-title="SERIES | Kids",%s S%02d E%02d' % (SHOW, s, e), "%s/series/demo/demo/%d.mp4" % (HOST, eid)]
    return "\n".join(out) + "\n"

def xmltv():
    now = datetime.now(timezone.utc).replace(minute=0, second=0, microsecond=0)
    f = lambda d: d.strftime("%Y%m%d%H%M%S +0000")
    out = ['<?xml version="1.0" encoding="UTF-8"?>', "<tv>"]
    for cid, name, tvg in CHANNELS:
        out.append('<channel id="%s"><display-name>%s</display-name></channel>' % (tvg, name))
    shows = ["Morning Report", "World Today", "Evening Headlines", "Late Night Desk", "Weather Hour", "Business Live"]
    for k, (cid, name, tvg) in enumerate(CHANNELS):
        start = now - timedelta(hours=2)
        for i in range(16):
            stop = start + timedelta(minutes=60 if (i + k) % 2 else 30)
            t = "%s: %s" % (name.split(": ")[1].split(" HD")[0].split(" FHD")[0], shows[(i + k) % len(shows)])
            out.append('<programme start="%s" stop="%s" channel="%s"><title lang="en">%s</title><desc lang="en">Episode %d of %s, live from the studio with the latest stories.</desc></programme>'
                       % (f(start), f(stop), tvg, t, i + 1, t))
            start = stop
    out.append("</tv>")
    return "\n".join(out)

def api(q):
    a = q.get("action", [""])[0]
    if a == "get_vod_info":
        m = next((x for x in MOVIES if str(x[0]) == q.get("vod_id", [""])[0]), None)
        if not m: return {"info": [], "movie_data": {}}
        return {"info": {"name": m[1], "plot": m[4], "genre": m[2], "rating": m[3], "releasedate": m[1][-5:-1] + "-05-10",
                         "cast": "Sam Rivers, Ana Bell, Joe Kim", "director": "Pat Lane", "duration_secs": 5940,
                         "movie_image": "https://picsum.photos/seed/mv%d/300/450" % m[0]},
                "movie_data": {"stream_id": m[0], "name": m[1]}}
    if a == "get_series":
        return [{"name": "EN - Other Show", "series_id": 7}, {"name": SHOW + " (2021)", "series_id": 9}]
    if a == "get_series_info":
        return {"info": {"name": SHOW, "plot": "Three friends run the busiest little town in cartoon land, one disaster at a time.",
                         "cast": "Mia Cho, Leo Grant", "genre": "Kids, Animation", "rating": "8.2", "releaseDate": "2021-03-01",
                         "cover": "https://picsum.photos/seed/tt/300/450", "episode_run_time": "22"},
                "episodes": {"1": [{"id": str(eid), "episode_num": e, "title": "%s - S01E%02d - %s" % (SHOW, e, t) if e == 3 else t,
                                    "info": {"plot": "Episode %d: %s. Chaos follows when the gang tries something new." % (e, t), "duration_secs": 1320}}
                                   for eid, s, e, t in EPISODES]}}
    return {"user_info": {"auth": 1}}

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send(self, body, ctype):
        b = body.encode() if isinstance(body, str) else body
        self.send_response(200); self.send_header("Content-Type", ctype); self.send_header("Content-Length", str(len(b))); self.end_headers(); self.wfile.write(b)
    def do_GET(self):
        u = urlparse(self.path); q = parse_qs(u.query); p = u.path
        if p == "/get.php": return self.send(m3u(), "audio/x-mpegurl")
        if p == "/xmltv.php": return self.send(xmltv(), "application/xml")
        if p == "/player_api.php": return self.send(json.dumps(api(q)), "application/json")
        files = os.environ.get("MOCK_FILES", "")
        if p.startswith("/file/") and files:
            return self.file(os.path.join(files, os.path.basename(p)))
        parts = p.strip("/").split("/")
        if len(parts) == 4 and parts[0] in ("live", "movie", "series"):
            n = int(parts[3].split(".")[0])
            # movies 12 and 13 are 10-minute streams, long enough to test resume / Continue watching
            if parts[0] == "movie" and n == 11 and files and os.path.exists(os.path.join(files, "pookie.mp4")):
                self.send_response(302); self.send_header("Location", HOST + "/file/pookie.mp4"); self.end_headers(); return
            target = STREAMS[(n - 1) % len(STREAMS)] if parts[0] == "live" else STREAMS[0] if n in (12, 13) else MP4[n % len(MP4)]
            self.send_response(302); self.send_header("Location", target); self.end_headers(); return
        self.send_response(404); self.end_headers()

    def file(self, path):
        if not os.path.isfile(path): self.send_response(404); self.end_headers(); return
        size = os.path.getsize(path); start, end = 0, size - 1
        rng = self.headers.get("Range")
        if rng and rng.startswith("bytes="):
            a, _, b = rng[6:].partition("-"); start = int(a or 0); end = int(b) if b else size - 1
            self.send_response(206); self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        else: self.send_response(200)
        self.send_header("Accept-Ranges", "bytes"); self.send_header("Content-Type", "video/mp4"); self.send_header("Content-Length", str(end - start + 1)); self.end_headers()
        with open(path, "rb") as f:
            f.seek(start); left = end - start + 1
            try:
                while left > 0:
                    chunk = f.read(min(1 << 16, left))
                    if not chunk: break
                    self.wfile.write(chunk); left -= len(chunk)
            except (BrokenPipeError, ConnectionResetError): pass

ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
