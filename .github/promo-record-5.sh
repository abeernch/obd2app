#!/usr/bin/env bash
# Films the app for the promotional video: screen recordings of each feature, plus full-size stills.
# Runs inside reactivecircus/android-emulator-runner, after the uitest APK is built. Output goes to ./promo/.
# With promo-backup.zip present (the owner's own backup), the app runs on that data; otherwise on a seeded month.
#
# The emulator draws in software, about 7 frames a second. So every animation runs SLOW times slower while
# filming, and the clips are sped up by the same factor afterwards: smooth motion at normal speed. Waits inside
# a recording are in film seconds (wf), multiplied by SLOW.
set -u
PKG=com.abeernch.civicobd
OUT=promo
SLOW=4
mkdir -p "$OUT"
APK=app/build/outputs/apk/uitest/app-uitest.apk
source .github/promo-lib.sh
wf() { sleep $(python3 -c "print($1 * $SLOW)"); }
# recf NAME FILM_SECONDS: records FILM_SECONDS of the finished clip (SLOW times as long on the emulator).
recf() { rec "$1" $(python3 -c "print(min(180, int($2 * $SLOW)))"); }

adb install -r "$APK"
adb logcat -c; adb logcat -v time '*:W' > "$OUT/logcat.txt" 2>&1 &
for p in BLUETOOTH_CONNECT POST_NOTIFICATIONS ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION; do
  adb shell pm grant $PKG android.permission.$p || true
done
# A clean status bar: System UI demo mode, a fixed time, full battery and signal, no notification icons.
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 0841 >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command network -e mobile show -e level 4 -e datatype lte >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 >/dev/null
adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false >/dev/null

SEED="--ez seed_month true"
if [ -f promo-backup.zip ]; then
  adb push promo-backup.zip /data/local/tmp/backup.zip
  adb shell "cat /data/local/tmp/backup.zip | run-as $PKG sh -c 'mkdir -p files && cat > files/promo-backup.zip'"
  adb shell rm -f /data/local/tmp/backup.zip
  adb shell am start -n $PKG/.MainActivity --es restore_path /data/data/$PKG/files/promo-backup.zip
  sleep 45; adb shell am force-stop $PKG; sleep 2
  adb shell run-as $PKG ls -la files/diary databases > "$OUT/restore_check.txt" 2>&1
  adb shell run-as $PKG rm -f files/promo-backup.zip
  SEED=""
  echo "running on the owner's data"
fi

# Fifth pass: the maintenance record PDF on the owner's data.
adb shell am start -n $PKG/.MainActivity >/dev/null
sleep 25
adb shell input tap $(pos_text "Car"); sleep 4
XY=$(pos_text "Maintenance diary"); echo "diary card: $XY"; [ -n "$XY" ] && adb shell input tap $XY; sleep 5
shot s30_diary_list
tap_text "Share PDF"; sleep 12; shot s30_share_sheet
PDF=$(adb shell run-as $PKG ls cache/exports | tr -d '\r' | grep -m1 "maintenance-record")
echo "pdf: $PDF"
[ -n "$PDF" ] && adb exec-out run-as $PKG cat "cache/exports/$PDF" > "$OUT/maintenance-record.pdf"
echo "done"
