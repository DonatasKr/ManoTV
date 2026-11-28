#!/bin/bash
# Paleidžia ManoTV Android TV emuliatoriuje ir padaro ekrano nuotraukas.
set -x
OUT="$PWD/shots"
mkdir -p "$OUT"

shot() { sleep "${2:-1.5}"; adb exec-out screencap -p > "$OUT/$1.png"; }
key() { adb shell input keyevent "$@"; sleep 1.2; }
longok() { adb shell input keyevent --longpress KEYCODE_DPAD_CENTER; sleep 2; }

adb wait-for-device
adb shell cmd alarm set-timezone Europe/Vilnius || true
adb shell service call alarm 3 s16 Europe/Vilnius || true
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

adb install -r app/build/outputs/apk/release/app-release.apk

(cd demo/www && nohup python3 -m http.server 8000 > /tmp/http.log 2>&1 &)
sleep 2

adb shell am start -n lt.manotv/.MainActivity
shot 01_prideti_grojarasti 10

# Grojaraštis per „telefono“ formą (TV serveris 8080)
adb forward tcp:8080 tcp:8080
curl -s --max-time 30 --data-urlencode "name=Demo IPTV" --data-urlencode "url=http://10.0.2.2:8000/playlist.m3u" \
  --data-urlencode "epg=" --data-urlencode "ua=" --data-urlencode "content=" http://127.0.0.1:8080/ > "$OUT/telefono_atsakymas.html"
sleep 30
shot 02_kanalai 2

key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_RIGHT
shot 03_kanalai_filmas 3

longok
shot 04_kanalo_meniu
key KEYCODE_BACK

# Šoninis meniu -> TV programa
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_DOWN
shot 05_soninis_meniu
key KEYCODE_DPAD_CENTER
shot 06_tv_programa 3
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_DOWN
shot 07_tv_programa_archyvas 2

# Nustatymai
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_CENTER
shot 08_nustatymai 2
for i in 1 2 3 4 5 6 7 8 9; do adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.4; done
key KEYCODE_DPAD_RIGHT
shot 09_nustatymai_tevu_kontrole 2

# Atgal į TV kanalus ir užrakinam kanalą (PIN sukūrimas)
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_CENTER
sleep 2
key KEYCODE_DPAD_RIGHT
longok
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_CENTER
shot 10_pin_kodas 2
adb shell input keyevent KEYCODE_1 KEYCODE_2 KEYCODE_3 KEYCODE_4; sleep 1.5
adb shell input keyevent KEYCODE_1 KEYCODE_2 KEYCODE_3 KEYCODE_4; sleep 2
shot 11_uzrakintas_kanalas 2

# Grotuvas
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_CENTER
sleep 12
key KEYCODE_INFO
shot 12_grotuvas 1

key KEYCODE_DPAD_CENTER
shot 13_kanalu_sarasas 2
key KEYCODE_BACK
sleep 1

longok
shot 14_programa_grotuve 2
key KEYCODE_BACK
sleep 1

adb shell input keyevent KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT
adb exec-out screencap -p > "$OUT/15_atsukimas.png"
sleep 12
key KEYCODE_INFO
shot 16_archyvas 1

adb logcat -d -t 4000 '*:W' > "$OUT/logcat.txt" || true
ls -la "$OUT"
