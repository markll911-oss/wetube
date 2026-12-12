"""Weekly test of every WeTube source: search for Arabic videos and open one for playback.
Writes status.json ({"checked": date, "broken": [...]}) that the app reads when it opens."""
import json, re, html, time, datetime, urllib.request, urllib.parse
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
cfg = json.load(open("sources.json"))
H = cfg.get("hosts", {})
def host(k, d): return (H.get(k) or d).rstrip("/")
def get(url, headers=None, data=None):
    h = {"User-Agent": UA}; h.update(headers or {})
    with urllib.request.urlopen(urllib.request.Request(url, data=data, headers=h), timeout=30) as r:
        return r.read().decode(r.headers.get_content_charset() or "utf-8", "replace")
def head(url, headers=None):
    h = {"User-Agent": UA, "Range": "bytes=0-100"}; h.update(headers or {})
    with urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=30) as r:
        assert r.status in (200, 206); return r.read(100)
Q = "مسلسل"

def dailymotion():
    j = json.loads(get("https://api.dailymotion.com/videos?" + urllib.parse.urlencode({"search": Q, "limit": 3, "fields": "id"})))
    vid = j["list"][0]["id"]
    m = json.loads(get("https://www.dailymotion.com/player/metadata/video/" + vid))
    assert "#EXTM3U" in get(m["qualities"]["auto"][0]["url"])

def odysee():
    api = host("odysee.api", "https://api.na-backend.odysee.com/api/v1/proxy")
    arr = json.loads(get(host("odysee.search", "https://lighthouse.odysee.tv") + "/search?" + urllib.parse.urlencode({"s": Q, "size": 5, "from": 0, "claimType": "file", "mediaType": "video", "nsfw": "false"})))
    for x in arr:
        uri = "lbry://%s#%s" % (x["name"], x["claimId"])
        try:
            r = json.loads(get(api + "?m=get", {"Content-Type": "application/json"}, json.dumps({"jsonrpc": "2.0", "method": "get", "params": {"uri": uri}}).encode()))
            head(r["result"]["streaming_url"], {"Referer": "https://odysee.com/"}); return
        except Exception: continue
    raise Exception("no playable result")

def okru():
    site = host("okru.site", "https://ok.ru")
    # A very short query sometimes gets a sign-in page instead of results, so try a few searches.
    props = None
    for q in [Q, "باب الحارة", "film"]:
        m = re.search(r'<video-search-result[^>]*data-props="([^"]+)"', get(site + "/video/search/" + urllib.parse.quote(q)))
        if m: props = m.group(1); break
    if props is None: raise Exception("no search results")
    vid = json.loads(html.unescape(props))["videos"]["list"][0]["movie"]["id"]
    emb = get(site + "/videoembed/" + vid)
    o = json.loads(html.unescape(re.search(r'data-options="([^"]+)"', emb).group(1)))
    md = o["flashvars"]["metadata"]; md = json.loads(md) if isinstance(md, str) else md
    assert "#EXTM3U" in get(md["hlsManifestUrl"])

def vk():
    site = host("vk.site", "https://vkvideo.ru")
    X = {"X-Requested-With": "XMLHttpRequest", "Content-Type": "application/x-www-form-urlencoded", "Origin": site, "Referer": site + "/"}
    b = json.loads(get(site + "/al_video.php?act=search_video", X, urllib.parse.urlencode({"al": 1, "q": Q, "offset": 0}).encode()))
    data = next(x for x in b["payload"][1] if isinstance(x, dict) and "list" in x)
    e = data["list"][0]
    s = get(site + "/al_video.php?act=show", X, urllib.parse.urlencode({"al": 1, "video": "%s_%s" % (e[0], e[1])}).encode())
    u = re.search(r'"hls(?:_ondemand)?":"([^"]+)"', s).group(1).replace("\\/", "/")
    assert "#EXTM3U" in get(u)

def archive():
    site = host("archive.site", "https://archive.org")
    j = json.loads(get(site + "/advancedsearch.php?" + urllib.parse.urlencode([("q", "(%s) AND mediatype:(movies)" % Q), ("fl[]", "identifier"), ("rows", "5"), ("output", "json")])))
    for d in j["response"]["docs"]:
        m = json.loads(get(site + "/metadata/" + d["identifier"]))
        mp4 = [f["name"] for f in m.get("files", []) if f["name"].lower().endswith(".mp4")]
        if mp4:
            head(site + "/download/%s/%s" % (d["identifier"], urllib.parse.quote(mp4[0]))); return
    raise Exception("no playable result")

broken = []
for name, fn in [("dailymotion", dailymotion), ("odysee", odysee), ("okru", okru), ("vk", vk), ("archive", archive)]:
    err = None
    for attempt in range(2):  # one retry, so a passing hiccup does not switch a source off
        try: fn(); err = None; break
        except Exception as e: err = e; time.sleep(20)
    print(name, "OK" if err is None else "BROKEN: %r" % err)
    if err is not None: broken.append(name)
json.dump({"checked": datetime.datetime.utcnow().strftime("%Y-%m-%dT%H:%MZ"), "broken": broken}, open("status.json", "w"))
