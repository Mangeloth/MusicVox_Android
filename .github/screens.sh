#!/bin/bash
# Pantallas a capturar en cada tamaño. «carrusel_rep» se toma en horizontal.
PKG=mx.mikescustoms.musicvox
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell mkdir -p /sdcard/Music/Demo
adb push demo/. /sdcard/Music/Demo/ >/dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary >/dev/null 2>&1
sleep 5
SCREENS="tab0 tab1 album tab2 tab3 now carrusel carrusel_libro audio nube stats datos"
shot() { adb exec-out screencap -p > "shots/$1.png"; }
run() { # nombre tamaño densidad escala_letra
  NAME=$1; adb shell wm size $2; adb shell wm density $3; adb shell settings put system font_scale $4
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0
  adb shell am force-stop $PKG; adb shell run-as $PKG rm -f files/ultimo_error.txt; sleep 1
  adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 6
  for S in $SCREENS; do adb shell am start -n $PKG/.MainActivity --es demo $S >/dev/null; sleep 3; shot "$NAME-$S"; done
  adb shell settings put system user_rotation 1; sleep 3
  adb shell am start -n $PKG/.MainActivity --es demo carrusel_rep >/dev/null; sleep 4; shot "$NAME-carrusel_rep_horizontal"
  adb shell settings put system user_rotation 0; sleep 2
  adb logcat -d -b crash > "shots/$NAME-crash.txt"; adb logcat -c -b crash
}
mkdir -p shots
run tel_chico 720x1280 320 1.0
run tel_normal 1080x2400 420 1.0
run tel_letra_grande 1080x2400 420 1.3
run tablet 1600x2560 320 1.0
adb shell wm size reset; adb shell wm density reset; adb shell settings put system font_scale 1.0
ls shots | wc -l
