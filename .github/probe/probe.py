import json, urllib.request, urllib.parse, re, traceback
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
def get(url, headers=None, data=None):
    h={"User-Agent":UA}; h.update(headers or {})
    r=urllib.request.urlopen(urllib.request.Request(url, data=data, headers=h), timeout=30)
    return r.status, r.read().decode("utf-8","replace")
def step(name, fn):
    print("\n=====", name)
    try: fn()
    except Exception as e: print("FAIL", repr(e)[:300])
q="مسلسل"
# ---- Odysee
od={}
def od_search():
    s,b=get("https://lighthouse.odysee.tv/search?"+urllib.parse.urlencode({"s":q,"size":5,"from":0,"claimType":"file","mediaType":"video","nsfw":"false"}))
    j=json.loads(b); print(s, j[:3]); od["urls"]=["lbry://%s#%s"%(x["name"],x["claimId"]) for x in j]
def od_resolve():
    body=json.dumps({"jsonrpc":"2.0","method":"resolve","params":{"urls":od["urls"][:3]}}).encode()
    s,b=get("https://api.na-backend.odysee.com/api/v1/proxy?m=resolve",{"Content-Type":"application/json"},body)
    r=json.loads(b)["result"]
    for u,c in r.items():
        v=c.get("value",{}); print(u, v.get("title"), v.get("video",{}).get("duration"), v.get("thumbnail",{}).get("url"), c.get("signing_channel",{}).get("name"), v.get("source",{}).get("media_type"))
        od.setdefault("first",u)
def od_get():
    body=json.dumps({"jsonrpc":"2.0","method":"get","params":{"uri":od["first"]}}).encode()
    s,b=get("https://api.na-backend.odysee.com/api/v1/proxy?m=get",{"Content-Type":"application/json"},body)
    su=json.loads(b)["result"]["streaming_url"]; print("streaming_url",su)
    req=urllib.request.Request(su,headers={"User-Agent":UA,"Range":"bytes=0-100","Referer":"https://odysee.com/"})
    try:
        r=urllib.request.urlopen(req,timeout=30); print("stream", r.status, r.headers.get("Content-Type"), r.geturl()[:150])
    except urllib.error.HTTPError as e: print("stream HTTPError", e.code, e.headers.get("Location"))
step("odysee search",od_search); step("odysee resolve",od_resolve); step("odysee get",od_get)
# ---- Vimeo
vm={}
def vm_jwt():
    s,b=get("https://vimeo.com/_next/jwt",{"X-Requested-With":"XMLHttpRequest"}); vm["jwt"]=json.loads(b)["token"]; print(s,"jwt ok")
def vm_search():
    s,b=get("https://api.vimeo.com/search?"+urllib.parse.urlencode({"query":"documentary","filter_type":"clip","per_page":5,"page":1,"fields":"clip.uri,clip.name,clip.duration,clip.pictures.base_link,clip.user.name,clip.user.link,clip.created_time,clip.stats.plays,clip.user.pictures.base_link"}),
        {"Authorization":"jwt "+vm["jwt"],"Accept":"application/vnd.vimeo.*+json;version=3.4.2"})
    j=json.loads(b); print(s, j.get("total"), json.dumps(j["data"][:2])[:600]); vm["id"]=j["data"][0]["clip"]["uri"].split("/")[-1]
def vm_play():
    s,b=get("https://player.vimeo.com/video/%s/config"%vm["id"],{"Referer":"https://vimeo.com/"})
    j=json.loads(b); f=j["request"]["files"]; print(s, list(f.keys()))
    hls=f.get("hls",{}); cdn=hls.get("default_cdn"); u=hls["cdns"][cdn]["url"]; print("hls",u[:120])
    s,b=get(u); print("m3u8",s,b[:200])
step("vimeo jwt",vm_jwt); step("vimeo search",vm_search); step("vimeo play",vm_play)
# ---- OK.ru
def ok_search():
    s,b=get("https://ok.ru/video/search?"+urllib.parse.urlencode({"st.query":q}))
    ids=re.findall(r'/video/(\d{6,})',b); print(s,len(b),"ids",ids[:8]); print(re.findall(r'"title"[^>]{0,80}',b)[:3])
    okd["id"]=ids[0] if ids else "2081958963878"
okd={}
def ok_mobile():
    s,b=get("https://m.ok.ru/video/search?"+urllib.parse.urlencode({"q":q}), {"User-Agent":"Mozilla/5.0 (Linux; Android 13) Mobile"})
    print(s,len(b), re.findall(r'/video/(\d{6,})',b)[:8])
def ok_play():
    s,b=get("https://ok.ru/videoembed/"+okd["id"])
    m=re.search(r'data-options="([^"]+)"',b); import html
    o=json.loads(html.unescape(m.group(1))); md=json.loads(o["flashvars"]["metadata"])
    print(s, md.get("movie",{}).get("title"), md.get("hlsManifestUrl","")[:120], [v["name"] for v in md.get("videos",[])])
    s,b=get(md["hlsManifestUrl"]); print("m3u8",s,b[:150])
step("ok search",ok_search); step("ok mobile search",ok_mobile); step("ok play",ok_play)
