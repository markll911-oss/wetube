import json, urllib.request, urllib.parse, re, html
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
def get(url, headers=None, data=None):
    h={"User-Agent":UA}; h.update(headers or {})
    r=urllib.request.urlopen(urllib.request.Request(url, data=data, headers=h), timeout=30)
    return r.status, r.read().decode("utf-8","replace")
def step(name, fn):
    print("\n=====", name)
    try: fn()
    except Exception as e: print("FAIL", repr(e)[:300])
vm={}
def vm1():
    s,b=get("https://vimeo.com/_next/jwt",{"X-Requested-With":"XMLHttpRequest"}); vm["jwt"]=json.loads(b)["token"]
    s,b=get("https://api.vimeo.com/search?"+urllib.parse.urlencode({"query":"مسلسل","filter_type":"clip","per_page":5,"fields":"clip.uri,clip.name,clip.privacy.embed,clip.privacy.view"}),
        {"Authorization":"jwt "+vm["jwt"],"Accept":"application/vnd.vimeo.*+json;version=3.4.2"})
    d=json.loads(b)["data"]; print([ (x["clip"]["uri"],x["clip"]["name"][:30],x["clip"].get("privacy")) for x in d]); vm["ids"]=[x["clip"]["uri"].split("/")[-1] for x in d]
def vm2():
    for i in vm["ids"][:3]:
        try:
            s,b=get("https://api.vimeo.com/videos/%s?fields=play,name"%i,{"Authorization":"jwt "+vm["jwt"],"Accept":"application/vnd.vimeo.*+json;version=3.4.2"})
            print(i,"api play",s,b[:300])
        except urllib.error.HTTPError as e: print(i,"api play",e.code,e.read()[:200])
        for ref in ["https://vimeo.com/","https://player.vimeo.com/video/%s"%i]:
            try:
                s,b=get("https://player.vimeo.com/video/%s/config"%i,{"Referer":ref}); print(i,"config",ref,s,list(json.loads(b)["request"]["files"].keys()))
            except urllib.error.HTTPError as e: print(i,"config",ref,e.code)
        try:
            s,b=get("https://player.vimeo.com/video/%s"%i,{"Referer":"https://vimeo.com/"})
            m=re.search(r'"hls":\{.*?"url":"([^"]+)"',b); print(i,"embed page",s, m.group(1)[:120] if m else "no hls", "config_url" in b)
            if m:
                s2,b2=get(m.group(1).replace("\\u0026","&")); print("  m3u8",s2,b2[:80])
        except urllib.error.HTTPError as e: print(i,"embed page",e.code)
step("vimeo search ar",vm1); step("vimeo play",vm2)
ok={}
def ok1():
    s,b=get("https://ok.ru/video/search?"+urllib.parse.urlencode({"st.query":"مسلسل باب الحارة"}))
    i=b.find('17451559357178'); print("ctx", re.sub(r'\s+',' ',b[max(0,i-600):i+300]))
    cards=re.findall(r'href="/video/(\d+)"[^>]*?(?:title|aria-label)="([^"]+)"',b); print("cards",cards[:8])
    print("query echoed", "باب" in b, b.count("video-card"))
def ok2():
    s,b=get("https://m.ok.ru/dk?"+urllib.parse.urlencode({"st.cmd":"anonymVideoSearch","st.vsq":"باب الحارة"}),{"User-Agent":"Mozilla/5.0 (Linux; Android 13) Mobile"})
    print(s,len(b), re.findall(r'/video/(\d{6,})',b)[:8], "باب" in b)
    t=re.findall(r'class="[^"]*title[^"]*"[^>]*>([^<]{4,80})<',b); print(t[:10])
def ok3():
    s,b=get("https://ok.ru/videoembed/7475662490142")
    m=re.search(r'data-options="([^"]+)"',b); o=json.loads(html.unescape(m.group(1))); md=o["flashvars"]["metadata"]
    md=json.loads(md) if isinstance(md,str) else md
    print(md.get("movie",{}).get("title"), md.get("movie",{}).get("duration"), md.get("hlsManifestUrl","")[:120], [v["name"] for v in md.get("videos",[])])
    s,b=get(md["hlsManifestUrl"]); print("m3u8",s,b[:150])
step("ok search ctx",ok1); step("ok mobile search",ok2); step("ok play",ok3)
