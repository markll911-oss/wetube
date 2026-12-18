#!/bin/bash
# Downloads every segment of a Dailymotion video (lowest quality) the way the app does and joins them.
UA="Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36"
ID=${1:-x98pu1g}
curl -sL -A "$UA" "https://www.dailymotion.com/player/metadata/video/$ID" > meta.json
MASTER=$(python3 -c "import json;q=json.load(open('meta.json'))['qualities'];print(q['auto'][0]['url'])")
curl -sL -A "$UA" "$MASTER" > master.m3u8
grep STREAM-INF master.m3u8
python3 - <<'P'
import re, urllib.parse
L=open('master.m3u8').read().splitlines()
v=[]
for i,l in enumerate(L):
    if l.startswith('#EXT-X-STREAM-INF'):
        h=int(re.search(r'RESOLUTION=\d+x(\d+)',l)[1]); u=[x for x in L[i+1:] if x and not x.startswith('#')][0].split('#cell')[0]
        v.append((h,u))
v.sort(); open('media.url','w').write(v[0][1])
P
curl -sL -A "$UA" "$(cat media.url)" > media.m3u8
python3 - <<'P'
import urllib.parse
base=open('media.url').read().strip()
segs=[urllib.parse.urljoin(base,l.strip()) for l in open('media.m3u8').read().splitlines() if l and not l.startswith('#')]
segs=segs[:900]
open('urls.txt','w').write('\n'.join(segs)); print('segments',len(segs))
P
mkdir -p parts
i=0; : > cfg
while read u; do printf -v n "%06d" $i; printf 'url = "%s"\noutput = "parts/%s"\n' "$u" "$n" >> cfg; i=$((i+1)); done < urls.txt
timeout 900 curl -sL -A "$UA" --parallel --parallel-max 8 --retry 3 --retry-all-errors --fail --max-time 30 -K cfg || echo "some failed"
# second pass for any missing / empty parts, one by one
i=0; while read u; do printf -v n "%06d" $i; if [ ! -s parts/$n ]; then echo "retry $n"; timeout 60 curl -sL -A "$UA" --retry 2 --fail --max-time 30 -o parts/$n "$u" || echo "FAILED $n"; fi; i=$((i+1)); done < urls.txt
echo "parts: $(ls parts | wc -l), empty: $(find parts -size 0 | wc -l)"
ls -l parts | awk 'NR>1{print $5}' | sort -n | awk '{a[NR]=$1} END{print "sizes min",a[1],"p5",a[int(NR*0.05)],"median",a[int(NR/2)],"max",a[NR]}'
for f in parts/*; do s=$(stat -c%s $f); if [ $((s % 188)) -ne 0 ] || [ "$(head -c1 $f | xxd -p)" != "47" ]; then echo "odd segment $f size $s first $(head -c16 $f | xxd -p)"; fi; done | head -20
# simulate bad pieces: one cut in half, one empty
S=$(stat -c%s parts/000500); truncate -s $(( (S/2)/188*188 )) parts/000500; : > parts/000700
cat parts/* > joined.ts; ls -la joined.ts
ffprobe -v error -select_streams v:0 -show_entries packet=pts_time -of csv=p=0 joined.ts | python3 -c "
import sys
prev=None
gaps=[]
for n,l in enumerate(sys.stdin):
    try: t=float(l.strip().split(',')[0])
    except: continue
    if prev is not None and t-prev>1: print('video gap',prev,'->',t); gaps.append(int(prev)-5)
    prev=max(prev or 0,t)
print('video last',prev)
open('/tmp/w/points','w').write(','.join(map(str,[905,1505,2105]+gaps[:6])))"
