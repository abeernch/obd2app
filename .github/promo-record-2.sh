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
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k $SLOW; done

# Second pass: only the shots that need the owner's data on screen after a drive (Stats, the looks, the goodbye).
adb shell am start -n $PKG/.MainActivity --ez demo true $SEED >/dev/null
sleep 30
TAB_DRIVE=$(pos_text "Drive"); TAB_TRIPS=$(pos_text "Trips"); TAB_STATS=$(pos_text "Stats"); TAB_CAR=$(pos_text "Car"); TAB_SETTINGS=$(pos_text "Settings")
echo "tabs: $TAB_DRIVE / $TAB_TRIPS / $TAB_STATS / $TAB_CAR / $TAB_SETTINGS"
# Let the demo drive run a few minutes, so its summary has a real distance.
sleep 200; alive "the drive"

# Stats: this week, then this month, scrolled down to the bars.
recf 11_stats 9 &
R=$!
sleep 0.5; adb shell input tap $TAB_STATS; wf 1.5
XY=$(pos_text "This week"); [ -n "$XY" ] && adb shell input tap $XY; wf 0.8
XY=$(pos_text "This month"); [ -n "$XY" ] && adb shell input tap $XY; wf 1.5
adb shell input swipe 540 1700 540 1100 $((1000 * SLOW))
wait $R
shot s11_stats
adb shell input swipe 540 600 540 1900 300; sleep 3; shot s11_stats_top

# The looks on the Drive tab: Daylight, Grand prix, Papaya night, then back to Night.
for look in Daylight "Grand prix" "Papaya night"; do
  adb shell input tap $TAB_SETTINGS; sleep 3
  scroll_tap "$look"; sleep 3
  adb shell input tap $TAB_DRIVE; sleep 4
  n=$(echo "$look" | tr -d ' ' | tr 'A-Z' 'a-z')
  recf 12_$n 2; shot s12_$n
done
adb shell input tap $TAB_SETTINGS; sleep 3
for n in 1 2 3 4 5 6; do adb shell input swipe 540 600 540 2000 200; done; sleep 1
scroll_tap "Night"; sleep 3; adb shell input tap $TAB_DRIVE; sleep 3
shot s12_back_to_night

# The drive ends: the ignition goes off, PARKED counts down (100 s in this build), then the goodbye.
T0=$(date +%s)
adb shell am start -n $PKG/.MainActivity --ez ignition_off true >/dev/null
while [ $(( $(date +%s) - T0 )) -lt 96 ]; do sleep 1; done
rec 13_goodbye 110; alive "the goodbye"
shot s13_drive_complete
recf 14_share 6 &
R=$!
sleep 0.5; tap_text "Add carpooling share"; wf 1.8
tap_text "Save  Rs" || tap_text "Save"
wait $R
shot s14_shared
adb logcat -d -s AndroidRuntime:E > "$OUT/crash_log.txt" 2>&1 || true
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k 1; done
echo "done"
