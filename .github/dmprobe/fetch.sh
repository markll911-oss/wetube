#!/bin/bash
# Makes a 20-minute HLS film like Dailymotion's (H.264 + AAC, 3 s .ts pieces), joins the pieces like the
# app does, and breaks a few on purpose the way Dailymotion's servers sometimes do.
ffmpeg -v error -f lavfi -i "testsrc2=size=512x288:rate=25" -f lavfi -i "sine=frequency=440:sample_rate=44100" -t 1200 \
  -c:v libx264 -profile:v main -g 75 -keyint_min 75 -sc_threshold 0 -b:v 300k -c:a aac -b:a 64k -ac 2 \
  -output_ts_offset 10 -f hls -hls_time 3 -hls_list_size 0 -hls_segment_filename 'seg%05d.ts' film.m3u8
ls seg*.ts | wc -l
S=$(stat -c%s seg00100.ts); truncate -s $(( S/2/188*188 )) seg00100.ts   # cut short at 310 s
S=$(stat -c%s seg00200.ts); truncate -s $(( S/2 + 37 )) seg00200.ts     # cut mid-packet at 610 s
: > seg00300.ts                                                          # empty at 910 s
rm seg00350.ts                                                           # missing at 1060 s
cat seg*.ts > joined.ts; ls -la joined.ts
echo "305,605,905,1055,600" > /tmp/w/points
