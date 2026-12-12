import json, urllib.request, urllib.parse, re, html
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
def get(url, headers=None, data=None):
    h={"User-Agent":UA}; h.update(headers or {})
    r=urllib.request.urlopen(urllib.request.Request(url, data=data, headers=h), timeout=30)
    return r.status, r.read().decode("utf-8","replace"), r.geturl()
def step(name, fn):
    print("\n=====", name)
    try: fn()
    except urllib.error.HTTPError as e: print("FAIL", e.code, e.read()[:200])
    except Exception as e: print("FAIL", repr(e)[:300])
q="باب الحارة"
ia={}
def ia1():
    s,b,_=get("https://archive.org/advancedsearch.php?"+urllib.parse.urlencode([("q",'(%s) AND mediatype:(movies)'%q),("fl[]","identifier"),("fl[]","title"),("fl[]","creator"),("fl[]","downloads"),("fl[]","date"),("rows","8"),("page","1"),("output","json")]))
    j=json.loads(b)["response"]; print(s,j["numFound"],[(d["identifier"],str(d.get("title"))[:40]) for d in j["docs"]]); ia["ids"]=[d["identifier"] for d in j["docs"]]
def ia1b():
    s,b,_=get("https://archive.org/advancedsearch.php?"+urllib.parse.urlencode([("q",'(مسلسل) AND mediatype:(movies)'),("fl[]","identifier"),("fl[]","title"),("rows","5"),("output","json")]))
    j=json.loads(b)["response"]; print(j["numFound"],[str(d.get("title"))[:40] for d in j["docs"]])
def ia2():
    for i in ia["ids"][:3]:
        s,b,_=get("https://archive.org/metadata/"+i); m=json.loads(b)
        vids=[(f["name"],f.get("format"),f.get("length"),f.get("height")) for f in m.get("files",[]) if f["name"].lower().endswith((".mp4",".mkv",".avi",".ogv",".webm",".mpeg4",".m4v"))]
        print(i, m.get("metadata",{}).get("title"), len(vids), vids[:4], "server", m.get("d1"))
        mp4=[v for v in vids if v[0].lower().endswith(".mp4")]
        if mp4:
            u="https://archive.org/download/%s/%s"%(i,urllib.parse.quote(mp4[0][0]))
            r=urllib.request.urlopen(urllib.request.Request(u,headers={"User-Agent":UA,"Range":"bytes=0-100"}),timeout=30); print("  play",r.status,r.headers.get("Content-Type"))
step("archive search",ia1); step("archive search 2",ia1b); step("archive files+play",ia2)
vk={}
def vk1():
    for u in ["https://vkvideo.ru/?q="+urllib.parse.quote(q), "https://vk.com/video?q="+urllib.parse.quote(q), "https://m.vk.com/video?q="+urllib.parse.quote(q)+"&section=search", "https://vkvideo.ru/search?q="+urllib.parse.quote(q)]:
        try:
            s,b,fu=get(u,{"Accept-Language":"en"})
            ids=[]; [ids.append(x) for x in re.findall(r'video(-?\d+_\d+)',b) if x not in ids]
            print(u[:45],s,fu[:60],len(b),"echo" if "الحارة" in b else "-",ids[:6]); vk.setdefault("ids",ids) if ids else None
        except urllib.error.HTTPError as e: print(u[:45],e.code)
def vk2():
    s,b,_=get("https://vkvideo.ru/al_video.php?act=search_video",{"X-Requested-With":"XMLHttpRequest","Content-Type":"application/x-www-form-urlencoded","Origin":"https://vkvideo.ru","Referer":"https://vkvideo.ru/"},urllib.parse.urlencode({"al":1,"q":q,"offset":0}).encode())
    print(s,len(b),b[:300])
def vk3():
    s,b,_=get("https://login.vk.com/?act=web_token",{"Content-Type":"application/x-www-form-urlencoded","Origin":"https://vkvideo.ru","Referer":"https://vkvideo.ru/"},urllib.parse.urlencode({"version":1,"app_id":52461373}).encode())
    print(s,b[:300]); j=json.loads(b); tok=j.get("data",{}).get("access_token")
    if tok:
        s,b,_=get("https://api.vkvideo.ru/method/catalog.getVideoSearchWeb2?v=5.264&client_id=52461373",{"Content-Type":"application/x-www-form-urlencoded"},urllib.parse.urlencode({"query":q,"access_token":tok}).encode())
        print("search",s,b[:600]); vk["tok"]=tok
        ids=re.findall(r'"owner_id":(-?\d+),"id":(\d+)',b) or re.findall(r'"id":(\d+),"owner_id":(-?\d+)',b); print(ids[:5])
        s,b,_=get("https://api.vkvideo.ru/method/video.search?v=5.264&client_id=52461373",{"Content-Type":"application/x-www-form-urlencoded"},urllib.parse.urlencode({"q":q,"count":5,"access_token":tok}).encode())
        print("video.search",s,b[:800])
def vk4():
    ids=vk.get("ids") or []
    for vid in ids[:2]:
        for u in ["https://vkvideo.ru/video"+vid, "https://vk.com/video"+vid]:
            try:
                s,b,fu=get(u)
                m=re.search(r'"hls(?:_ondemand)?":"([^"]+)"',b); m2=re.findall(r'"url(\d{3,4})":"([^"]+)"',b)
                print(u,s,len(b),"hls" if m else "-",[x[0] for x in m2][:6])
                if m:
                    s2,b2,_=get(m.group(1).replace("\\/","/")); print("  m3u8",s2,b2[:80])
            except urllib.error.HTTPError as e: print(u,e.code)
step("vk search pages",vk1); step("vk al_video",vk2); step("vk api token",vk3); step("vk play",vk4)
