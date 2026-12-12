import json, urllib.request, urllib.parse, re, html
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
def get(url, headers=None):
    h={"User-Agent":UA}; h.update(headers or {})
    r=urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=30)
    return r.status, r.read().decode("utf-8","replace")
def step(name, fn):
    print("\n=====", name)
    try: fn()
    except urllib.error.HTTPError as e: print("FAIL", e.code, e.read()[:300])
    except Exception as e: print("FAIL", repr(e)[:300])
A={"Accept":"application/vnd.vimeo.*+json;version=3.4.2"}
def vm():
    s,b=get("https://vimeo.com/_next/jwt",{"X-Requested-With":"XMLHttpRequest"}); A["Authorization"]="jwt "+json.loads(b)["token"]
    s,b=get("https://api.vimeo.com/videos/139786948?fields=config_url,embed.html,files,download",A); print(s,b[:500])
    cu=json.loads(b).get("config_url")
    if cu:
        s,b=get(cu); f=json.loads(b)["request"]["files"]; h=f["hls"]; u=h["cdns"][h["default_cdn"]]["url"]; print("hls",u[:100]); s,b=get(u); print("m3u8",s,b[:100])
step("vimeo config_url",vm)
def okq():
    q="باب الحارة"
    for p in ["st.query","q","st.v.srchq","query"]:
        try:
            s,b=get("https://ok.ru/video/search?"+urllib.parse.urlencode({p:q}))
            ids=re.findall(r'data-id="(\d+)"',b)
            tt=re.findall(r'video-card_n[^>]*>([^<]+)<',b)
            print(p,s,len(ids),"echo" if "الحارة" in b else "-", [html.unescape(t)[:40] for t in tt[:4]])
        except urllib.error.HTTPError as e: print(p,e.code)
    s,b=get("https://ok.ru/video/search?"+urllib.parse.urlencode({"st.query":q}))
    for m in re.findall(r'(?:/search[^"\']{0,200})',b)[:15]: print("  ",html.unescape(m)[:200])
step("ok search params",okq)
def okq2():
    q="باب الحارة"
    for u in ["https://ok.ru/video/search?st.cmd=anonymVideo&st.m=SEARCH&st.ft=search&st.query="+urllib.parse.quote(q),
              "https://ok.ru/video/search/"+urllib.parse.quote(q),
              "https://ok.ru/dk?cmd=VideoSearchBlock&st.cmd=anonymVideo&st.m=SEARCH&st.ft=search&st.query="+urllib.parse.quote(q)]:
        try:
            s,b=get(u); tt=re.findall(r'video-card_n[^>]*>([^<]+)<',b); print(s,len(b),"echo" if "الحارة" in b else "-",[html.unescape(t)[:40] for t in tt[:5]])
        except urllib.error.HTTPError as e: print(u[:60],e.code)
step("ok search urls",okq2)
