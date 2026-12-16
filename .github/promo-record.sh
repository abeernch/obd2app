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

# 1. Cold start: splash, the drive welcome, the cluster sweeping awake. Then the demo drive, long enough to
#    hold a full cycle: cruising, coasting with fuel cut, stopping, pulling away again.
rec 01_start 60 &
R=$!
sleep 0.6
adb shell am start -n $PKG/.MainActivity --ez demo true --ez seed_diary true $SEED >/dev/null
wait $R
rec 02_drive 175; alive "the drive"
shot s02_drive

# 2. HUD and the live map.
tap_text "HUD"; sleep 2
recf 03_hud 4
adb shell input keyevent KEYCODE_BACK; sleep 2
tap_text "Map"; sleep 6
recf 04_live_map 5
shot s04_live_map
tap_text "Gauges"; sleep 3
alive "the drive screens"

TAB_DRIVE=$(pos_text "Drive"); TAB_TRIPS=$(pos_text "Trips"); TAB_STATS=$(pos_text "Stats"); TAB_CAR=$(pos_text "Car"); TAB_SETTINGS=$(pos_text "Settings")
echo "tabs: $TAB_DRIVE / $TAB_TRIPS / $TAB_STATS / $TAB_CAR / $TAB_SETTINGS"

# 3. The Car tab, scrolled slowly; then fault codes.
recf 06_car 6 &
R=$!
sleep 0.5; adb shell input tap $TAB_CAR; wf 1.5
adb shell input swipe 540 1800 540 1150 $((1200 * SLOW)); wf 0.6
adb shell input swipe 540 1800 540 1150 $((1200 * SLOW))
wait $R
shot s06_car
scroll_tap "Read codes now"; sleep 3
recf 07_codes 3
shot s07_codes
for n in 1 2 3 4; do adb shell input swipe 540 600 540 2000 300; done; sleep 2
shot s06_car_top

# 4. The maintenance diary: the list, an entry with its parts and receipt photos, a photo full screen.
XY_DIARY=$(pos_text "Maintenance diary")
recf 08_diary 9 &
R=$!
sleep 0.5; [ -n "$XY_DIARY" ] && adb shell input tap $XY_DIARY; wf 1.5
XY_ENTRY=$(pos_text "Generator belt"); [ -z "$XY_ENTRY" ] && XY_ENTRY=$(pos_text "Timing belt and water pump")
[ -n "$XY_ENTRY" ] && adb shell input tap $XY_ENTRY; wf 1.5
adb shell input swipe 540 1700 540 1000 $((900 * SLOW)); wf 0.8
XY_PHOTO=$(pos_text "Photo"); [ -n "$XY_PHOTO" ] && adb shell input tap $XY_PHOTO
wait $R
shot s08_diary_photo
adb shell input keyevent KEYCODE_BACK; sleep 3; shot s08_diary_entry
adb shell input keyevent KEYCODE_BACK; sleep 3; shot s08_diary_list
tap_text "Share PDF"; sleep 8; adb shell input keyevent KEYCODE_BACK; sleep 3
PDF=$(adb shell run-as $PKG ls cache/exports | tr -d '\r' | grep -m1 "maintenance-record")
[ -n "$PDF" ] && adb exec-out run-as $PKG cat "cache/exports/$PDF" > "$OUT/maintenance-record.pdf"
adb shell input keyevent KEYCODE_BACK; sleep 3

# 5. Stats: this week, then this month, scrolled down to the bars.
recf 11_stats 9 &
R=$!
sleep 0.5; adb shell input tap $TAB_STATS; wf 1.5
XY=$(pos_text "This week"); [ -n "$XY" ] && adb shell input tap $XY; wf 0.8
XY=$(pos_text "This month"); [ -n "$XY" ] && adb shell input tap $XY; wf 1.5
adb shell input swipe 540 1700 540 1100 $((1000 * SLOW))
wait $R
shot s11_stats

# 6. The looks on the Drive tab: Daylight, Grand prix, Papaya night, then back to Night.
adb shell input tap $TAB_SETTINGS; sleep 3
tap_text "Daylight"; sleep 3; adb shell input tap $TAB_DRIVE; sleep 4
recf 12_light 2; shot s12_light
adb shell input tap $TAB_SETTINGS; sleep 3; tap_text "Grand prix"; sleep 3; adb shell input tap $TAB_DRIVE; sleep 4
recf 12_grandprix 2; shot s12_grandprix
adb shell input tap $TAB_SETTINGS; sleep 3; tap_text "Papaya night"; sleep 3; adb shell input tap $TAB_DRIVE; sleep 4
recf 12_papaya 2; shot s12_papaya
adb shell input tap $TAB_SETTINGS; sleep 3; tap_text "Night"; sleep 3; adb shell input tap $TAB_DRIVE; sleep 3

# 7. The drive ends: the ignition goes off, PARKED counts down (100 s in this build), then the goodbye and the
#    drive's summary. Filmed from just before the countdown runs out.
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

# 8. The drive on the map: the trip page, the full-screen map, the marker dragged along the route.
[ -n "$(pos_text "Cancel")" ] && tap_text "Cancel"; sleep 2
adb shell input tap $TAB_TRIPS; sleep 3
tap_text "km/L"; sleep 5
shot s15_trip_page
scroll_tap "Open the full-screen map"; sleep 10
recf 16_route_map 7 &
R=$!
sleep 1; adb shell input swipe 400 800 402 802 $((700 * SLOW))
adb shell input swipe 330 760 760 1250 $((1800 * SLOW))
wait $R
shot s16_route_map
adb logcat -d -s AndroidRuntime:E > "$OUT/crash_log.txt" 2>&1 || true
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k 1; done
echo "done"
