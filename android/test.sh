#!/bin/bash
# 가상 휴대폰에서 설치부터 저장, 백그라운드 받기까지 해 본다
O=out; mkdir -p $O; A=io.github.tiktokdown7.app
adb install -r -g android/build/app-debug.apk 2>&1 | tee $O/log.txt
adb logcat -c
# 자막 시험만 빨리 볼 때: android/test/voice 파일이 있으면 그것만 한다
if [ -f android/test/voice ]; then
  python3 android/test/yt.py & YT=$!; adb reverse tcp:8000 tcp:8000; adb logcat -G 8M; adb shell "am start -W -a android.intent.action.SEND -t text/plain -n $A/.MainActivity --es android.intent.extra.TEXT 'https://v.douyin.com/fJBeM6nhPjQ/'" >/dev/null 2>&1
  for i in $(seq 72); do sleep 10; [ $(adb logcat -d | grep -c "SELFTEST said") -ge 1 ] && break; done
  { cat /tmp/voice_ref.txt; echo; adb logcat -d | grep -E "SELFTEST (said|eyes|caps|film)|(I|W) (Voice|Screen|Raw) *:|AndroidRuntime: |tiktokdown7.*died" ; } > $O/voice.txt; kill $YT; adb exec-out screencap -p > $O/1.png; adb shell input swipe 500 1800 500 500; sleep 2; adb exec-out screencap -p > $O/2.png; exit 0
fi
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
tapon() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml $O/p.xml >/dev/null 2>&1; T="$1" python3 -c "
import re,os
s=open('out/p.xml',encoding='utf8').read();m=re.search('text=\"'+os.environ['T']+'\"[^>]*?bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"',s)
print((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else print('')"; }
P=$(tapon "전체 일시정지"); echo "pause: $P" >> $O/log.txt; [ -n "$P" ] && adb shell input tap $P; sleep 4; adb exec-out screencap -p > $O/p.png
adb shell "run-as $A ls -la cache" >> $O/log.txt 2>&1
R=$(tapon "다시 시작"); echo "resume: $R" >> $O/log.txt; [ -n "$R" ] && adb shell input tap $R
sleep 1; adb shell input keyevent HOME; sleep 5; adb shell cmd statusbar expand-notifications; sleep 3; adb exec-out screencap -p > $O/n.png
adb shell cmd statusbar collapse; adb shell input keyevent SLEEP; echo "screen off $(adb shell date +%T)" >> $O/log.txt; sleep 170
{ echo "still off $(adb shell date +%T) $(adb shell dumpsys power | grep -m1 mWakefulness=)"; adb shell dumpsys activity services $A | grep -E "ServiceRecord|isForeground" ; adb shell dumpsys activity processes | grep -A40 "ProcessRecord.*$A" | grep -iE "frozen|curProcState|setAdj" | head -6; echo "== saved while off"; adb shell content query --uri content://media/external/video/media --projection _display_name:_size:is_pending; } >> $O/log.txt 2>&1
adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard; sleep 1; adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $A/.MainActivity >/dev/null 2>&1; sleep 4; adb exec-out screencap -p > $O/2.png
adb shell input swipe 500 1500 500 500; sleep 2; adb exec-out screencap -p > $O/3.png
adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull /sdcard/u.xml $O/u.xml >/dev/null 2>&1
adb pull /sdcard/Movies $O/movies >/dev/null 2>&1; (command -v ffprobe || sudo apt-get install -y -qq ffmpeg) >/dev/null 2>&1
while read -r f <&3; do echo "$(basename "$f") $(stat -c %s "$f") $(ffprobe -v error -show_entries stream=codec_name,width,height -show_entries format=duration -of csv=p=0 "$f" 2>&1 | tr "\n" " ") decode:$(ffmpeg -nostdin -v error -i "$f" -f null - 2>&1 | wc -l)"; done 3< <(find $O/movies -name "*.mp4") > $O/videos.txt
# 줄인 영상이 원래 그림과 같은지(색, 방향) 견줘 본다
for n in qhd turn; do f=$(find $O/movies -name "SHRINK_t_$n*.mp4" | head -1); [ -n "$f" ] && { ffprobe -v error -show_entries stream=codec_name,width,height,color_space,color_range,nb_frames,duration:stream_side_data=rotation -of csv=p=0 "$f"; ffmpeg -nostdin -v info -i "$f" -i app/t_$n.mp4 -lavfi "[1:v]scale=1080:1920[b];[0:v][b]psnr" -f null - 2>&1 | grep -o "PSNR.*"; ffmpeg -nostdin -v error -y -ss 4 -i "$f" -frames:v 1 -vf scale=360:-2 $O/s_$n.png; }; done > $O/shrink.txt 2>&1
rm -rf $O/movies
adb shell input swipe 500 500 500 1900; sleep 2; X=$(tapon "종료"); echo "exit: $X" >> $O/log.txt; [ -n "$X" ] && adb shell input tap $X; sleep 3
echo "running after exit: [$(adb shell pidof $A)]" >> $O/log.txt; adb exec-out screencap -p > $O/4.png
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $A/.MainActivity >/dev/null 2>&1; sleep 8; adb exec-out screencap -p > $O/5.png
adb shell pm revoke $A android.permission.POST_NOTIFICATIONS; sleep 1; adb shell "am start -W -a android.intent.action.SEND -t text/plain -n $A/.MainActivity --es android.intent.extra.TEXT '$LINKS'" >/dev/null 2>&1; sleep 8
for k in 1 2 3 4 5 6; do G=$(tapon "일괄 다운"); [ -n "$G" ] && break; sleep 2; done; echo "again: $G" >> $O/log.txt; adb shell input tap $G; sleep 2; adb exec-out screencap -p > $O/6.png
for k in 1 2 3 4; do D=$(tapon "Don.t allow"); [ -n "$D" ] && break; sleep 1; done; echo "deny: $D" >> $O/log.txt; [ -n "$D" ] && adb shell input tap $D; sleep 1; adb shell input keyevent HOME; adb shell input keyevent SLEEP
{ echo "off $(adb shell date +%T)"; adb shell "ls /sdcard/Movies/*/ | wc -l"; sleep 60; echo "after a minute off $(adb shell dumpsys power | grep -m1 mWakefulness=)"; adb shell "ls -la /sdcard/Movies/*/"; } >> $O/log.txt 2>&1
adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard; adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $A/.MainActivity >/dev/null 2>&1; sleep 4; adb exec-out screencap -p > $O/7.png
adb shell dumpsys activity services $A | grep -E "isForeground" >> $O/log.txt
{ cat /tmp/voice_ref.txt; echo; adb logcat -d | grep -E "SELFTEST (said|eyes|caps)|(I|W) (Voice|Screen) " ; } > $O/voice.txt
adb logcat -d | grep -E "SELFTEST shrink|W Shrink|hevc.*(max|support|E )" | tail -30 >> $O/shrink.txt; adb shell "run-as $A ls cache" | grep -E "video|small" >> $O/shrink.txt
{ echo "== files"; adb shell "ls -la /sdcard/Movies/*/"; echo "== mediastore"; adb shell content query --uri content://media/external/video/media --projection _display_name:_size:duration:width:height:is_pending; echo "== crashes"; adb logcat -d | grep -E "AndroidRuntime|SELFTEST|chromium.*(Error|error)|$A" | tail -120; } >> $O/log.txt 2>&1
exit 0
