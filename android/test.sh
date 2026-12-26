#!/bin/bash
# 가상 휴대폰에서 설치부터 저장까지 해 본다
O=out; mkdir -p $O; A=io.github.tiktokdown7.app
adb install -r android/build/app-debug.apk 2>&1 | tee $O/log.txt
adb logcat -c
adb shell "am start -W -a android.intent.action.SEND -t text/plain -n $A/.MainActivity --es android.intent.extra.TEXT '$LINKS'" >> $O/log.txt 2>&1
sleep 25; adb exec-out screencap -p > $O/1.png
for t in 1 2 3; do
  adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml $O/u.xml >/dev/null 2>&1
  B=$(python3 - <<'P'
import re
s=open('out/u.xml',encoding='utf8').read()
m=re.search(r'text="일괄 다운"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',s)
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print('')
P
)
  [ -n "$B" ] && break; sleep 5
done
echo "button: $B" >> $O/log.txt; [ -n "$B" ] && adb shell input tap $B
for i in 1 2 3 4; do sleep 20; adb exec-out screencap -p > $O/2.png; done
adb shell input swipe 500 1500 500 500; sleep 2; adb exec-out screencap -p > $O/3.png
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml $O/u.xml >/dev/null 2>&1
adb pull /sdcard/Movies $O/movies >/dev/null 2>&1; (command -v ffprobe || sudo apt-get install -y -qq ffmpeg) >/dev/null 2>&1
while read -r f <&3; do echo "$(basename "$f") $(stat -c %s "$f") $(ffprobe -v error -show_entries stream=codec_name,width,height -show_entries format=duration -of csv=p=0 "$f" 2>&1 | tr "\n" " ") decode:$(ffmpeg -nostdin -v error -i "$f" -f null - 2>&1 | wc -l)"; done 3< <(find $O/movies -name "*.mp4") > $O/videos.txt; rm -rf $O/movies
{ echo "== files"; adb shell "ls -la /sdcard/Movies/*/"; echo "== mediastore"; adb shell content query --uri content://media/external/video/media --projection _display_name:_size:duration:width:height:is_pending; echo "== crashes"; adb logcat -d | grep -E "AndroidRuntime|chromium.*(Error|error)|$A" | tail -40; } >> $O/log.txt 2>&1
exit 0
