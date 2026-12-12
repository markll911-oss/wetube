import json, urllib.request, urllib.parse, re
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
X={"User-Agent":UA,"X-Requested-With":"XMLHttpRequest","Content-Type":"application/x-www-form-urlencoded","Origin":"https://vkvideo.ru","Referer":"https://vkvideo.ru/"}
for v in ["-3243685_74181442","-3243685_74165827"]:
    r=urllib.request.urlopen(urllib.request.Request("https://vkvideo.ru/al_video.php?act=show",urllib.parse.urlencode({"al":1,"video":v}).encode(),X),timeout=30)
    print("ctype",r.headers.get("Content-Type")); b=r.read().decode("utf-8","replace")
    print(v, sorted(set(re.findall(r'"((?:url|cache)\d{3,4}|hls\w*|dash\w*|failover_host)":',b))))
    i=b.find('"hls_ondemand"'); print(b[i-200:i+250])
    m=re.search(r'"hls_ondemand":"([^"]+)"',b); u=m.group(1).replace("\\/","/")
    t=urllib.request.urlopen(urllib.request.Request(u,headers={"User-Agent":UA}),timeout=30).read(400); print("ondemand first bytes",t[:300])
    for k in ["md_title","md_author","thumb","duration","views","date","author_href"]:
        print(k, re.findall(r'"%s":("[^"]{0,90}"|\d+)'%k,b)[:1])
