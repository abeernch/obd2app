#!/usr/bin/env bash
# Films the app for the promotional video: short screen recordings of each feature, plus full-size stills.
# Runs inside reactivecircus/android-emulator-runner, after the uitest APK is built. Output goes to ./promo/.
# With promo-backup.zip present (the owner's own backup, decrypted on the runner), the app runs on that data;
# otherwise on a seeded month of commuting.
set -u
PKG=com.abeernch.civicobd
OUT=promo
mkdir -p "$OUT"
APK=app/build/outputs/apk/uitest/app-uitest.apk
source .github/promo-lib.sh

adb install -r "$APK"
adb logcat -c; adb logcat -v time '*:W' > "$OUT/logcat.txt" 2>&1 &
for p in BLUETOOTH_CONNECT POST_NOTIFICATIONS ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION; do
  adb shell pm grant $PKG android.permission.$p || true
done
for k in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global $k 1; done
# A clean status bar: the demo mode of System UI, with a fixed time, full battery and signal, no notifications.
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
  adb shell am start -n $PKG/.MainActivity --es restore_path /data/data/$PKG/files/promo-backup.zip
  sleep 15; adb shell am force-stop $PKG; sleep 2
  SEED=""
  echo "running on the owner's data"
fi

# 1. Cold start: splash, the drive welcome, the cluster sweeping awake, then pulling away.
rec 01_start 16 &
R=$!
sleep 0.6
adb shell am start -n $PKG/.MainActivity --ez demo true --ez seed_diary true $SEED >/dev/null
wait $R
rec 02_accelerate 32; alive "accelerating"
shot s02_cruise

# 2. HUD, the live map, the floating window over the home screen.
tap_text "HUD"; sleep 1
rec 03_hud 7
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "Map"; sleep 2
rec 04_live_map 10
shot s04_live_map
adb shell input keyevent KEYCODE_HOME; sleep 1
rec 05_floating 6
adb shell am start -n $PKG/.MainActivity >/dev/null; sleep 3
tap_text "Gauges"; sleep 1
alive "the drive screens"

# 3. The Car tab: the diary card, service coming up, the tank, fault codes, a slow scroll.
TAB_DRIVE=$(pos_text "Drive"); TAB_TRIPS=$(pos_text "Trips"); TAB_STATS=$(pos_text "Stats"); TAB_CAR=$(pos_text "Car"); TAB_SETTINGS=$(pos_text "Settings")
rec 06_car 14 &
R=$!
sleep 0.5; adb shell input tap $TAB_CAR; sleep 3
adb shell input swipe 540 1800 540 1100 1600; sleep 1.5
adb shell input swipe 540 1800 540 1100 1600; sleep 1.5
adb shell input swipe 540 1800 540 1100 1600
wait $R
shot s06_car_lower
scroll_tap "Read codes now"; sleep 1
rec 07_codes 6
adb shell input swipe 540 600 540 2000 300; adb shell input swipe 540 600 540 2000 300; adb shell input swipe 540 600 540 2000 300; sleep 1
shot s06_car_top

# 4. The maintenance diary: the list, an entry with its parts and receipt, the receipt full screen.
XY_DIARY=$(pos_text "Maintenance diary")
rec 08_diary 15 &
R=$!
sleep 0.5; [ -n "$XY_DIARY" ] && adb shell input tap $XY_DIARY; sleep 3
tap_text "Timing belt and water pump"; sleep 3
adb shell input swipe 540 1700 540 1100 1200; sleep 1.5
tap_text "Photo"; sleep 3
wait $R
adb shell input tap 540 1200; sleep 1; tap_text "Back"; sleep 1; tap_text "Back"; sleep 1.5

# 5. Fuel: the tank and the fill-up form.
scroll_tap "Fill-ups"; sleep 2; shot s09_fuel
rec 09_fuel_form 8 &
R=$!
sleep 0.5; tap_text "Log a fill-up"; sleep 3
type_field "Litres" "38"; hide_keyboard
wait $R
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1

# 6. The drive ends: the ignition goes off, PARKED counts down (100 s in this build), then the goodbye.
adb shell input tap $TAB_DRIVE; sleep 2
T0=$(date +%s)
adb shell am start -n $PKG/.MainActivity --ez ignition_off true >/dev/null
rec 10_parking 6

# While parked: Stats, through its periods, and the themes.
rec 11_stats 18 &
R=$!
sleep 0.5; adb shell input tap $TAB_STATS; sleep 3
tap_text "This week"; sleep 1.5; tap_text "This month"; sleep 3
adb shell input swipe 540 1700 540 1000 1500; sleep 2
wait $R
shot s11_stats_month
adb shell input swipe 540 600 540 1900 300; sleep 1; shot s11_stats_top
adb shell input tap $TAB_SETTINGS; sleep 2
rec 12_themes 16 &
R=$!
sleep 0.5; tap_text "Daylight"; sleep 1; adb shell input tap $TAB_DRIVE; sleep 3
adb shell input tap $TAB_SETTINGS; sleep 1; tap_text "Grand prix"; sleep 1; adb shell input tap $TAB_DRIVE; sleep 3
wait $R
shot s12_grandprix
adb shell input tap $TAB_SETTINGS; sleep 1; tap_text "Night"; sleep 1
adb shell input tap $TAB_DRIVE; sleep 1
while [ $(( $(date +%s) - T0 )) -lt 90 ]; do sleep 1; done
rec 13_goodbye 18; alive "the goodbye"
shot s13_drive_complete
rec 14_share 9 &
R=$!
sleep 0.5; tap_text "Add carpooling share"; sleep 3
SAVE=$(adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1; python3 -c "
import re,sys
t=open('$OUT/ui.xml').read()
for m in re.finditer(r'(?:text|content-desc)=\"(Save  Rs[^\"]*)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"',t):
    print((int(m.group(2))+int(m.group(4)))//2,(int(m.group(3))+int(m.group(5)))//2); break")
[ -n "$SAVE" ] && adb shell input tap $SAVE
wait $R

# 7. Trips: the list, the drive just made, its route map with the marker dragged along, the chart.
rec 15_trips 14 &
R=$!
sleep 0.5; adb shell input tap $TAB_TRIPS; sleep 3
adb shell input swipe 540 1700 540 1100 1400; sleep 1.5
adb shell input swipe 540 1100 540 1700 900; sleep 1.5
tap_text "km/L"; sleep 4
wait $R
shot s15_trip_page
adb shell input swipe 540 1800 540 900 600; sleep 2; shot s15_trip_page_lower
tap_text "Open the full-screen map"; sleep 8
rec 16_route_map 14 &
R=$!
sleep 1; adb shell input swipe 400 800 402 802 1500; sleep 0.5
adb shell input swipe 300 700 800 1300 5000
wait $R
shot s16_route_map
adb shell input keyevent KEYCODE_BACK; sleep 2
rec 17_chart 12 &
R=$!
sleep 0.5; tap_text "Chart"; sleep 3
xy=$(pos_text "Drag across the chart"); if [ -n "$xy" ]; then set -- $xy; adb shell input swipe 200 $(( $2 + 400 )) 900 $(( $2 + 400 )) 3000; fi
tap_text "RPM"; sleep 2
wait $R
shot s17_chart
adb shell input keyevent KEYCODE_BACK; sleep 1.5

# 8. The fuel map of every drive, last: the heaviest screen.
tap_text "Routes"; sleep 3
tap_text "Fuel map of all drives"; sleep 4
rec 18_fuel_map 8
shot s18_fuel_map
adb logcat -d -s AndroidRuntime:E > "$OUT/crash_log.txt" 2>&1 || true
echo "done"
