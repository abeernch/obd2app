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

scales() { for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k $1; done; }

# Fourth pass: a time-lapse of the demo drive on the live map, then fuel fill-ups, service jobs and the diary
# on the owner's data, and the diary's PDF record.
scales 1
adb shell am start -n $PKG/.MainActivity --ez demo true $SEED >/dev/null
sleep 30
TAB_DRIVE=$(pos_text "Drive"); TAB_TRIPS=$(pos_text "Trips"); TAB_STATS=$(pos_text "Stats"); TAB_CAR=$(pos_text "Car"); TAB_SETTINGS=$(pos_text "Settings")
echo "tabs: $TAB_DRIVE / $TAB_TRIPS / $TAB_STATS / $TAB_CAR / $TAB_SETTINGS"
alive "the drive"

# 1. Time-lapse: six minutes of the drive on the live map, filmed in real time (sped up later).
tap_text "Map"; sleep 8
rec 25_timelapse_a 175
rec 25_timelapse_b 175
shot s25_timelapse_end
tap_text "Gauges"; sleep 2
alive "the time-lapse"

scales $SLOW
# 2. Service: the jobs coming up on the Car tab, then all of them, scrolled.
adb shell input tap $TAB_CAR; sleep 4
shot s23_car_top
recf 23_service 8 &
R=$!
sleep 0.5; adb shell input swipe 540 1500 540 1150 $((700 * SLOW)); wf 0.8
XY=$(pos_text "All 16 service jobs"); [ -z "$XY" ] && XY=$(pos_text "All ")
[ -n "$XY" ] && adb shell input tap $XY; wf 1.8
adb shell input swipe 540 1800 540 1000 $((1300 * SLOW)); wf 0.6
adb shell input swipe 540 1800 540 1000 $((1300 * SLOW))
wait $R
shot s23_service_page
tap_text "Back"; sleep 3
for n in 1 2 3; do adb shell input swipe 540 600 540 2000 300; done; sleep 2

# 3. The diary: the list, an entry with its receipt photos (no full-screen photo).
recf 24_diary 9 &
R=$!
sleep 0.5; XY=$(pos_text "Maintenance diary"); [ -n "$XY" ] && adb shell input tap $XY; wf 1.6
adb shell input swipe 540 1600 540 1250 $((700 * SLOW)); wf 0.6
XY=$(pos_text "Rear shock bushings"); [ -n "$XY" ] && adb shell input tap $XY; wf 1.6
adb shell input swipe 540 1700 540 1150 $((900 * SLOW))
wait $R
shot s24_diary_entry
tap_text "Back"; sleep 3; shot s24_diary_list
tap_text "Share PDF"; sleep 10; shot s24_share_sheet
PDF=$(adb shell run-as $PKG ls cache/exports | tr -d '\r' | grep -m1 "maintenance-record")
echo "pdf: $PDF"
[ -n "$PDF" ] && adb exec-out run-as $PKG cat "cache/exports/$PDF" > "$OUT/maintenance-record.pdf"
adb shell input keyevent KEYCODE_BACK; sleep 3
tap_text "Back"; sleep 3
for n in 1 2 3; do adb shell input swipe 540 600 540 2000 300; done; sleep 2

# 4. Fuel: the tank card, the Fuel page, logging a fill-up at a stop of the drive, the saved result.
shot s21_car_fuel
recf 21_fuel 8 &
R=$!
sleep 0.5; scroll_tap "Fill-ups"; wf 1.6
XY=$(pos_text "Log a fill-up"); [ -n "$XY" ] && adb shell input tap $XY; wf 1.6
adb shell input swipe 540 1700 540 1100 $((800 * SLOW))
wait $R
shot s21_form
type_field "Litres" "35"; hide_keyboard; sleep 2
recf 22_fuel_save 7 &
R=$!
sleep 0.5; XY=$(pos_text "Stop at"); [ -n "$XY" ] && adb shell input tap $XY; wf 1.4
scroll_tap "Save  " ; wf 2.0
adb shell input swipe 540 900 540 1600 $((800 * SLOW))
wait $R
shot s22_saved
adb logcat -d -s AndroidRuntime:E > "$OUT/crash_log.txt" 2>&1 || true
scales 1
echo "done"
