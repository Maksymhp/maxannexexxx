import json, os, re, sys
from difflib import SequenceMatcher
import ytengine

here = os.path.dirname(os.path.abspath(__file__))
os.environ["PATH"] = here + os.pathsep + os.environ.get("PATH", "")
out = sys.stdout
sys.stdout = sys.stderr  # щоб сторонній вивід не змішувався з відповідями

def send(kind, value):
    print(kind, json.dumps(value), file=out, flush=True)

class Progress:
    def onProgress(self, p): send("P", p)
    def cancelled(self): return False

def find(q, n):
    return json.loads(ytengine.search("ytsearch%d:%s" % (n, q)))["entries"]

def norm(t):
    return " ".join(re.sub(r"\(.*?\)|\[.*?\]|[^\w\s]", " ", (t or "").lower()).split())

def songs(entries):
    seen, result = set(), []
    for e in entries:
        key = norm(e.get("title"))
        if key not in seen and 60 <= (e.get("duration") or 200) <= 600:
            seen.add(key)
            result.append(e)
    return result

def match(title, channel):
    found = {e["id"]: e for q in (f"{title} {channel}".strip(), title) for e in find(q, 15)}
    def like(x, y):
        return SequenceMatcher(None, (x or "").lower(), (y or "").lower()).ratio()
    def score(e):
        s = like(title, e.get("title"))
        return s + 1.5 * like(channel, e.get("channel") or e.get("uploader")) if channel else s
    return sorted(found.values(), key=score, reverse=True)[:5]

try:
    a = json.loads(sys.stdin.readline())
    cmd = a["cmd"]
    ytengine.init(os.path.join(here, "ffmpeg.exe"), "", os.path.join(a["dir"], ".ytdlp"))
    n = a.get("n", 20)
    if cmd == "search":
        q = a["q"]
        if "list=" in q:
            r = json.loads(ytengine.playlist(q.split("list=")[1].split("&")[0], n))["entries"]
        elif q.startswith("http"):
            r = [dict(json.loads(ytengine.meta(q)), url=q)]
        else:
            r = find(q, n)
    elif cmd == "playlist":
        data = json.loads(ytengine.playlist(a["list"], 500))
        r = {"title": data.get("title") or "", "entries": data["entries"]}
    elif cmd == "charts":
        q = a["q"]
        first = [] if q else json.loads(ytengine.charts("", 0))["entries"]
        r = songs(first + find((q or "top hits") + " music", n))
    elif cmd == "match":
        r = match(a["title"], a.get("channel", ""))
    elif cmd in ("formats", "video"):
        opts = {"quiet": True, "noprogress": True, "no_warnings": True, "noplaylist": True,
                "ffmpeg_location": os.path.join(here, "ffmpeg.exe")}
        if cmd == "video":
            def hook(d):
                total = d.get("total_bytes") or d.get("total_bytes_estimate")
                if total:
                    send("P", int(d.get("downloaded_bytes", 0) * 100 / total))
            h = a["height"]
            opts.update(format=f"bv*[height={h}]+ba/b[height={h}]", merge_output_format="mp4/mkv",
                        format_sort=["vcodec:h264", "acodec:m4a"], windowsfilenames=True, progress_hooks=[hook],
                        outtmpl=os.path.join(a["out"].replace("%", "%%"), "%(title).100s [%(id)s] %(height)sp.%(ext)s"))
        with ytengine._yt.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(a["url"], download=cmd == "video")
        hs = {f.get("height") for f in info.get("formats", []) if f.get("vcodec") != "none"}
        saved = (info.get("requested_downloads") or [{}])[0].get("filepath", "")
        r = {"file": saved, "id": info.get("id", ""), "title": info.get("title", ""), "heights": sorted((x for x in hs if x and x >= 144), reverse=True)}
    elif cmd == "download":
        r = ytengine.download(a["url"], a["id"], True, a.get("out", a["dir"]), Progress())
    else:
        r = ytengine.update()
    send("R", r)
except Exception as e:
    send("E", str(e))
