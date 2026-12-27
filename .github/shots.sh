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
$A install -r test.apk
$A shell pm grant com.wetube.app android.permission.POST_NOTIFICATIONS
$A logcat -c
$A shell monkey -p com.wetube.app -c android.intent.category.LAUNCHER 1
s 1-home 28
tap "لاحقًا"; s 1-home 3
$A shell input swipe 250 700 850 700 200; s 1b-swiped 3
$A shell input swipe 540 1300 540 500 400; s 2-feed 5
tap "قوائمي"; s 5-lists 4
tap "التحميلات"; s 6-downloads 4
tap "الرئيسية"; sleep 3; tap "مسلسلات"; s 7-search 22
$A shell input tap 540 1000; s 3-watch 22
$A shell input keyevent 4; s 4-mini 5
$A shell settings put system accelerometer_rotation 0; $A shell settings put system user_rotation 1; s 8-wide 6
$A logcat -d > logcat.txt; grep -E "FATAL EXCEPTION|ANR in com.wetube" -A25 logcat.txt > shots/crash.txt || true
