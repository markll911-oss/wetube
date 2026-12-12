import urllib.request, urllib.parse, re, html
UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
def get(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent":UA}), timeout=30).read().decode("utf-8","replace")
b=get("https://ok.ru/video/search/"+urllib.parse.quote("باب الحارة"))
ids=[]; [ids.append(x) for x in re.findall(r'/video/(\d{8,})',b) if x not in ids]; print("ids",len(ids),ids[:10])
i=b.find('/video/'+ids[0]) if ids else 0
print(re.sub(r'\s+',' ',b[max(0,i-1500):i+1500]))
print("\nPAGE2", re.findall(r'data-url="([^"]*search[^"]*)"',b)[:5])
