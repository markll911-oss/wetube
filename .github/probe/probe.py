import json, subprocess, sys
def search(q, n=12):
    out = subprocess.run(["yt-dlp", "--flat-playlist", "-j", "--no-warnings", f"ytsearch{n}:{q}"], capture_output=True, text=True, timeout=180).stdout
    return [json.loads(l) for l in out.splitlines() if l.strip()]
tv = ["Channel i", "NTV Bangladesh", "ATN Bangla", "RTV Bangladesh", "Maasranga Television", "Deepto TV", "Somoy TV",
      "Jamuna TV", "Ekattor TV", "Independent Television Bangladesh", "GTV Bangladesh", "BTV Bangladesh"]
print("===== LIVE")
for name in tv:
    rs = search(name + " live", 15)
    live = [(r.get("channel"), r.get("channel_id"), r.get("uploader_id") or r.get("uploader_url"), (r.get("title") or "")[:50]) for r in rs if r.get("live_status") == "is_live"]
    chans = {}
    for r in rs: chans.setdefault((r.get("channel"), r.get("channel_id"), r.get("uploader_url")), 0); chans[(r.get("channel"), r.get("channel_id"), r.get("uploader_url"))] += 1
    print("##", name, "| live:", live[:4], "| top channels:", sorted(chans.items(), key=lambda x: -x[1])[:3])
brands = {"hindi": ["Rajshri full movie", "Ultra Movie Parlour full movie", "Shemaroo full movie hindi", "Zee5 full movie hindi free", "MX Player full movie hindi", "Indian Movie Hour full movie", "Goldmines full movie hindi", "Ultra Bollywood full movie"],
          "urdu": ["HUM TV drama full", "Har Pal Geo drama full episode", "ARY Digital drama full episode", "PTV Home drama", "Pakistani full movie urdu", "Tapmad full movie"],
          "bengali": ["Bongo full movie bangla", "Chorki full movie", "hoichoi full movie bengali", "Bioscope full movie bangla", "Zee Bangla Cinema full movie", "bangla full movie"]}
for lang, qs in brands.items():
    print("===== MOVIES", lang)
    for q in qs:
        rs = search(q, 15)
        chans = {}
        for r in rs:
            k = (r.get("channel"), r.get("channel_id"), r.get("uploader_url"))
            d = r.get("duration") or 0
            c = chans.setdefault(k, [0, 0]); c[0] += 1; c[1] += 1 if d >= 3600 else 0
        print("##", q, "|", sorted(chans.items(), key=lambda x: -x[1][1])[:4])
