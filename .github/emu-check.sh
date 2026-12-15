#!/usr/bin/env bash
# 에뮬레이터에서: 설치 → 샤오신패드 11 화면(1200x1920, 240dpi)으로 실행 → 펜으로 쓰기 → 화면·로그 저장
set -x
mkdir -p shots
APK=$(ls dist/*.apk | head -1)
adb install -r "$APK"
adb shell wm size 1200x1920
adb shell wm density 240
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 0
adb logcat -c
adb shell am start -W -n kr.penmemo.app/kr.penmemo.MainActivity
sleep 6
adb exec-out screencap -p > shots/1-portrait-empty.png

# 펜으로 쓰기(가로 줄 하나, 사선 하나), 손가락으로 스크롤
adb shell input stylus swipe 250 700 950 720 600
adb shell input stylus swipe 250 850 700 1100 500
sleep 1
# 멈추면 도형 보정: 길게 끌고 끝에서 머무름(motionevent 로 직접)
adb shell input stylus motionevent DOWN 300 1300
for x in 350 400 450 500 550 600 650 700 750 800; do adb shell input stylus motionevent MOVE $x 1305; done
sleep 1
adb shell input stylus motionevent UP 800 1305
sleep 2
adb exec-out screencap -p > shots/2-portrait-written.png

# 도구 팝오버(활성 펜을 다시 누름) 대신 날짜 서랍 열기: 왼쪽 위 달력 버튼
adb shell input tap 40 95
sleep 2
adb exec-out screencap -p > shots/3-drawer.png
adb shell input keyevent KEYCODE_BACK
sleep 1

# 가로 화면
adb shell settings put system user_rotation 1
sleep 4
adb exec-out screencap -p > shots/4-landscape.png

# 앱을 다시 열어 저장 확인
adb shell am force-stop kr.penmemo.app
adb shell am start -W -n kr.penmemo.app/kr.penmemo.MainActivity
sleep 5
adb exec-out screencap -p > shots/5-landscape-reopened.png
adb shell run-as kr.penmemo.app ls -la files/days files/thumbs > shots/files.txt 2>&1 || true

adb logcat -d > shots/logcat-all.txt
grep -E "AndroidRuntime|FATAL|PenMemo|LowLatency|kr.penmemo" shots/logcat-all.txt > shots/logcat-app.txt || true
adb shell dumpsys gfxinfo kr.penmemo.app > shots/gfxinfo.txt || true
exit 0
