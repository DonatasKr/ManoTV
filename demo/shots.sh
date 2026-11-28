#!/bin/bash
# Paleidžia ManoTV Android TV emuliatoriuje ir padaro ekrano nuotraukas.
set -x
OUT="$PWD/shots"
mkdir -p "$OUT"

shot() { sleep "${2:-1.5}"; adb exec-out screencap -p > "$OUT/$1.png"; }
key() { adb shell input keyevent "$@"; sleep 1.3; }
longok() { adb shell input keyevent --longpress KEYCODE_DPAD_CENTER; sleep 2; }
reset() { adb shell am force-stop lt.manotv; sleep 1; adb shell am start -n lt.manotv/.MainActivity; sleep 7; }

adb wait-for-device
adb shell cmd alarm set-timezone Europe/Vilnius || true
adb shell service call alarm 3 s16 Europe/Vilnius || true
adb install -r app/build/outputs/apk/release/app-x86-release.apk

# 1. Grojaraščio pridėjimas
adb shell am start -n lt.manotv/.MainActivity
shot 01_prideti_grojarasti 10
adb forward tcp:8080 tcp:8080
curl -s --max-time 30 --data-urlencode "name=Demo IPTV" --data-urlencode "url=http://10.0.2.2:8000/playlist.m3u" \
  --data-urlencode "epg=" --data-urlencode "ua=" --data-urlencode "content=" http://127.0.0.1:8080/ > /dev/null
sleep 35
shot 02_kanalai 1

# 2. Hero + kanalo meniu
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_RIGHT
shot 03_kanalai_filmas 3
longok
shot 04_kanalo_meniu
key KEYCODE_BACK

# 3. TV programa
reset
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_DOWN
shot 05_soninis_meniu
key KEYCODE_DPAD_CENTER
sleep 3
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
sleep 1
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
shot 06_tv_programa_archyvas 2

# 4. Nustatymai
reset
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_CENTER
key KEYCODE_DPAD_RIGHT
shot 07_nustatymai 2
for i in 1 2 3 4 5 6 7 8; do adb shell input keyevent KEYCODE_DPAD_DOWN; sleep 0.5; done
shot 08_nustatymai_tevu_kontrole 2

# 4b. Torrentai (Sintel – CC BY, Blender Foundation)
reset
key KEYCODE_DPAD_LEFT
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_UP
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_CENTER
shot 17_torrentai 3
curl -s --max-time 60 --data-urlencode "torrent_b64@demo/sintel.b64" --data-urlencode "magnet=" http://127.0.0.1:8080/ > "$OUT/torrent_atsakymas.html"
shot 18_torrento_failai 5
key KEYCODE_DPAD_CENTER
sleep 50
key KEYCODE_DPAD_DOWN
shot 19_torrento_grotuvas 1
key KEYCODE_DPAD_UP
shot 20_garsas_subtitrai 2
key KEYCODE_BACK
sleep 2
adb shell input keyevent KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT
adb exec-out screencap -p > "$OUT/21_torrento_prasukimas.png"
sleep 15
key KEYCODE_DPAD_DOWN
shot 22_torrentas_po_prasukimo 1
key KEYCODE_BACK
shot 23_torrentu_sarasas 3

# 5. Užrakinam pirmą kanalą (PIN sukūrimas)
reset
longok
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_DOWN
key KEYCODE_DPAD_CENTER
shot 09_pin_sukurimas 2
adb shell input keyevent KEYCODE_1 KEYCODE_2 KEYCODE_3 KEYCODE_4; sleep 2
adb shell input keyevent KEYCODE_1 KEYCODE_2 KEYCODE_3 KEYCODE_4; sleep 2
shot 10_uzrakintas_kanalas 2
key KEYCODE_DPAD_CENTER
shot 11_pin_uzrakintas_kanalas 2
key KEYCODE_BACK

# 6. Grotuvas (Pirmas HD – su archyvu)
key KEYCODE_DPAD_RIGHT
key KEYCODE_DPAD_CENTER
sleep 14
key KEYCODE_INFO
shot 12_grotuvas 1
key KEYCODE_DPAD_CENTER
shot 13_kanalu_sarasas 2
key KEYCODE_BACK
sleep 1
longok
shot 14_programa_grotuve 2
key KEYCODE_BACK
sleep 2
adb shell input keyevent KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT KEYCODE_DPAD_LEFT
adb exec-out screencap -p > "$OUT/15_atsukimas.png"
sleep 14
key KEYCODE_INFO
shot 16_archyvas 1

adb logcat -d -t 4000 '*:W' > "$OUT/logcat.txt" || true
ls -la "$OUT"
exit 0
