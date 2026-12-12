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
X={"X-Requested-With":"XMLHttpRequest","Content-Type":"application/x-www-form-urlencoded","Origin":"https://vkvideo.ru","Referer":"https://vkvideo.ru/"}
vk={}
def s1():
    for off in (0,):
        s,b,_=get("https://vkvideo.ru/al_video.php?act=search_video",X,urllib.parse.urlencode({"al":1,"q":"باب الحارة","offset":off}).encode())
        j=json.loads(b); pl=j["payload"][1]; print("payload kinds",[type(x).__name__ for x in pl])
        d=pl[0] if isinstance(pl[0],dict) else pl[2] if len(pl)>2 else None
        print("keys", list(d.keys()) if isinstance(d,dict) else d)
        lst=d["list"]; print("n",len(lst)); print(json.dumps(lst[0])[:1500]); print(json.dumps(lst[1])[:400])
        print("other", {k:(str(v)[:100]) for k,v in d.items() if k!="list"})
        vk["v"]=[(x[0],x[1]) for x in lst[:3]]
def s2():
    for oid,vid in vk["v"][:2]:
        s,b,_=get("https://vkvideo.ru/al_video.php?act=show",X,urllib.parse.urlencode({"al":1,"video":"%s_%s"%(oid,vid)}).encode())
        hl=re.findall(r'"(hls(?:_ondemand)?|url\d{3,4}|dash_sep|dash_webm|hls_fmp4)":"([^"]+)"',b)
        print(oid,vid,s,len(b),[k for k,_ in hl][:10], re.findall(r'"md_title":"([^"]{0,60})',b)[:1], re.findall(r'"md_author":"([^"]{0,40})',b)[:1], re.findall(r'"duration":(\d+)',b)[:1])
        if hl:
            u=dict(hl).get("hls") or hl[0][1]; u=u.replace("\\/","/")
            try:
                s2_,b2,_=get(u); print("  hls",s2_,b2[:100])
            except urllib.error.HTTPError as e: print("  hls",e.code)
            mp4=[v for k,v in hl if k.startswith("url")]
            if mp4:
                r=urllib.request.urlopen(urllib.request.Request(mp4[0].replace("\\/","/"),headers={"User-Agent":UA,"Range":"bytes=0-100"}),timeout=30); print("  mp4",r.status,r.headers.get("Content-Type"))
        else: print(b[:500])
def s3():
    oid,vid=vk["v"][0]
    s,b,_=get("https://vk.com/video_ext.php?oid=%s&id=%s"%(oid,vid))
    print(s,len(b),re.findall(r'"(hls|url\d{3,4})":"',b)[:6], b[:200] if len(b)<3000 else "")
step("vk search structure",s1); step("vk show",s2); step("vk embed",s3)
