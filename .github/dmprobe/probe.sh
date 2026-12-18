#!/bin/bash
set -x
UA="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36"
Q='رحلة إلى القمر إسماعيل يس'
curl -sL -G "https://api.dailymotion.com/videos" --data-urlencode "search=$Q" --data-urlencode "fields=id,title,duration,owner.screenname" --data-urlencode "limit=10" | tee search.json
ID=$(python3 -c "import json;d=json.load(open('search.json'))['list'];c=[v for v in d if 3000<v['duration']<7000];print((c or d)[0]['id'])")
echo "ID=$ID"
curl -sL -A "$UA" "https://www.dailymotion.com/player/metadata/video/$ID" > meta.json
MASTER=$(python3 -c "import json;q=json.load(open('meta.json'))['qualities'];print(q['auto'][0]['url'])")
curl -sL -A "$UA" "$MASTER" > master.m3u8; cat master.m3u8 | sed 's/?.*//' | head -60
# lowest and highest variant
python3 - <<'P'
import re
L=open('master.m3u8').read().splitlines()
v=[]
for i,l in enumerate(L):
    if l.startswith('#EXT-X-STREAM-INF'):
        h=int((re.search(r'RESOLUTION=\d+x(\d+)',l) or [0,0])[1] or 0)
        u=[x for x in L[i+1:] if x and not x.startswith('#')][0].split('#cell')[0]
        v.append((h,u))
v.sort()
open('low.url','w').write(v[0][1]); open('high.url','w').write(v[-1][1])
print([h for h,_ in v])
P
for k in low high; do curl -sL -A "$UA" "$(cat $k.url)" > $k.m3u8; echo "== $k playlist"; grep -c EXTINF $k.m3u8; grep -v '^http\|^/' $k.m3u8 | grep -v EXTINF | sort | uniq -c | head -30; grep -n DISCONT $k.m3u8 | head; head -15 $k.m3u8 | sed 's/?.*//'; done
# download every segment of the best quality like the app does
python3 - <<'P'
import urllib.parse
base=open('low.url').read().strip()
L=open('low.m3u8').read().splitlines()
init=None; segs=[]
import re
for l in L:
    if l.startswith('#EXT-X-MAP'):
        init=urllib.parse.urljoin(base, re.search(r'URI="([^"]+)"',l)[1])
    elif l and not l.startswith('#'): segs.append(urllib.parse.urljoin(base,l.strip()))
open('urls.txt','w').write('\n'.join(([init] if init else [])+segs))
print('init',bool(init),'segs',len(segs))
P
mkdir -p parts; i=0
while read u; do printf -v n "%06d" $i; echo "url = \"$u\"" >> cfg; echo "output = \"parts/$n\"" >> cfg; i=$((i+1)); done < urls.txt
timeout 900 curl -sL -A "$UA" --parallel --parallel-max 16 --retry 3 --max-time 60 -K cfg
cat parts/* > joined.ts; ls -la joined.ts
ffprobe -v error -show_format -show_streams joined.ts | grep -E "codec_name|profile|width|height|duration=|start_time|sample_rate|channels|nb_"
echo "== timestamp jumps (video)"
ffprobe -v error -select_streams v:0 -show_entries packet=pts_time,dts_time,flags -of csv=p=0 joined.ts > v.csv
python3 - <<'P'
for name in ['v']:
    prev=None; n=0
    for line in open(name+'.csv'):
        p=line.strip().split(',')
        try: t=float(p[1] or p[0])
        except: continue
        if prev is not None and (t<prev or t-prev>1.0):
            print(name,'jump at packet',n,'from',prev,'to',t); 
        prev=t; n+=1
    print(name,'packets',n,'last',prev)
P
ffprobe -v error -select_streams a:0 -show_entries packet=pts_time -of csv=p=0 joined.ts > a.csv
python3 - <<'P'
prev=None;n=0
for line in open('a.csv'):
    try: t=float(line.strip().split(',')[0])
    except: continue
    if prev is not None and (t<prev or t-prev>1.0): print('a jump at',n,'from',prev,'to',t)
    prev=t;n+=1
print('a packets',n,'last',prev)
P
echo "== per-segment stream info changes"
for f in parts/000000 parts/000001 parts/000002 $(ls parts | awk 'NR%200==0{print "parts/"$0}'); do echo $f; ffprobe -v error -show_entries stream=codec_name,width,height,sample_rate,profile,start_time -of csv=p=0 $f; done
ffmpeg -v error -i joined.ts -c copy -f null - 2>&1 | tail -20

echo "== keyframes"
python3 - <<'Q'
ks=[]
for line in open('v.csv'):
    p=line.strip().split(',')
    if len(p)>2 and 'K' in p[2]:
        try: ks.append(float(p[1] or p[0]))
        except: pass
print('key packets',len(ks),'first',ks[:15],'last',ks[-5:])
Q
echo "== pict types around 600s"
ffprobe -v error -read_intervals 600%+30 -select_streams v:0 -show_entries frame=pts_time,pict_type,key_frame -of csv=p=0 joined.ts | awk -F, '$3=="I"||$1==1' | head -20
echo "== NAL types sample"
ffmpeg -v error -ss 600 -i joined.ts -t 20 -c:v copy -bsf:v trace_headers -f null - 2>&1 | grep -E "nal_unit_type|recovery" | sort | uniq -c | head
