set -x
A="timeout 45 adb"
s(){ sleep "${2:-2}"; $A exec-out screencap -p > shots/$1.png; }
tap(){ $A shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; $A pull /sdcard/u.xml u.xml >/dev/null; P=$(python3 - "$1" <<'P'
import re,sys
x=open('u.xml').read()
for m in re.finditer(r'<node [^>]*>',x):
    n=m.group(0)
    if f'content-desc="{sys.argv[1]}"' in n or f' text="{sys.argv[1]}"' in n:
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
P
); [ -n "$P" ] && $A shell input tap $P || echo "NOT FOUND $1"; }
mkdir -p shots
$A shell wm size 1080x2340; $A shell wm density 420
$A install -r test.apk
$A shell pm grant com.wetube.app android.permission.POST_NOTIFICATIONS
$A logcat -c
$A shell monkey -p com.wetube.app -c android.intent.category.LAUNCHER 1
s 0-start 6
s 1-home 20
tap "لاحقًا"; s 1-home 3
$A shell input swipe 800 700 250 700 150; s 1b-swiped 2
$A shell input swipe 540 1700 540 700 300; s 2-feed 3
$A shell input swipe 540 700 540 1900 300
$A shell input tap 540 600; s 3-watch 15
$A shell input keyevent 4; s 4-mini 4
tap "قوائمي"; s 5-lists 3
tap "التحميلات"; s 6-downloads 3
tap "الرئيسية"; sleep 2; tap "مسلسلات"; s 7-search 15
$A shell wm size 1600x1000; $A shell wm density 200; s 8-wide 5
tap "الرئيسية"; s 9-wide-home 5
$A logcat -d > logcat.txt; grep -E "FATAL EXCEPTION|ANR in com.wetube" -A25 logcat.txt > shots/crash.txt || true

