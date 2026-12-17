#!/usr/bin/env bash
# Runs the app on an emulator shaped like an aftermarket car panel: landscape, low density, little memory.
# Usage: panel-test.sh NAME WIDTH HEIGHT DENSITY. Output goes to ./ui-test/ with NAME as a prefix.
NAME=$1; PW=$2; PH=$3; PD=$4
# The shared helpers, the install, the permissions and the sample CSV (everything before section 1).
source <(sed -n '1,119p' .github/ui-test.sh)
snap() { shot "${NAME}_$1"; }
mem() {  # Records the app's memory use and whether it is still running.
  pid=$(adb shell pidof $PKG | tr -d '\r')
  pss=$(adb shell dumpsys meminfo $PKG | grep -E "TOTAL( PSS)?:? " | head -1 | tr -s ' ')
  echo "$1 | pid=${pid:-NONE} | $pss" | tee -a "$OUT/${NAME}_memory.txt"
}
swipe_up() { adb shell input swipe $((PW/2)) $((PH*3/4)) $((PW/2)) $((PH/4)) 300; sleep 1.2; }

# The panel's screen: landscape as its natural way up, rotation locked.
adb shell wm density $PD
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0
sleep 3
{ echo "device: $(adb shell getprop ro.build.version.release | tr -d '\r') API $(adb shell getprop ro.build.version.sdk | tr -d '\r')";
  echo "screen: $(adb shell wm size | tr -d '\r') / $(adb shell wm density | tr -d '\r')";
  adb shell cat /proc/meminfo | head -3;
  echo "heap limit: $(adb shell getprop dalvik.vm.heapgrowthlimit | tr -d '\r'), max $(adb shell getprop dalvik.vm.heapsize | tr -d '\r')";
  echo "low-RAM device flag: $(adb shell getprop ro.config.low_ram | tr -d '\r')"; } | tee "$OUT/${NAME}_device.txt"

# Cold start with the demo car, seeded fill-ups and diary, and an imported Car Scanner drive.
adb shell am start -W -n $PKG/.MainActivity --ez demo true --ez seed_fuel true --ez seed_diary true --es import_path $CSV_PATH | tee -a "$OUT/${NAME}_device.txt"
sleep 3; snap 01_start
sleep 12; alive "start"; snap 02_drive; mem "driving, gauges"
sleep 15; snap 03_drive_cruise
tap_text "HUD"; sleep 3; snap 04_hud; adb shell input keyevent KEYCODE_BACK; sleep 2
tap_text "Map"; sleep 10; alive "map"; snap 05_map; mem "driving, live map"
tap_text "Gauges"; sleep 2

tap_text "Trips"; sleep 3; snap 06_trips
tap_text "Routes"; sleep 3; snap 06b_routes; tap_text "Drives"; sleep 2
tap_text "km/L" 1; sleep 4; snap 07_trip_page
swipe_up; sleep 3; snap 07b_trip_map_chart; mem "drive page with map and chart"
swipe_up; snap 07c_trip_lower
adb shell input keyevent KEYCODE_BACK; sleep 2

tap_text "Stats"; sleep 3; snap 08_stats
swipe_up; snap 08b_stats_lower
tap_text "This week"; sleep 1.5; snap 08c_periods
tap_text "All time"; sleep 3; snap 08d_all_time; mem "stats, all time"
adb shell input swipe $((PW/2)) $((PH/4)) $((PW/2)) $((PH*3/4)) 300; adb shell input swipe $((PW/2)) $((PH/4)) $((PW/2)) $((PH*3/4)) 300; sleep 1
tap_text "Monthly fuel report"; sleep 3; snap 09_month_report; adb shell input keyevent KEYCODE_BACK; sleep 2

tap_text "Car"; sleep 3; snap 10_car
swipe_up; snap 10b_car; swipe_up; snap 10c_car
tap_text "Settings"; sleep 3; snap 11_settings
swipe_up; snap 11b_settings; swipe_up; snap 11c_settings

# In the background as on a panel: the floating window over the home screen, then a minute away.
tap_text "Drive"; sleep 2; tap_text "Map"; sleep 4
adb shell input keyevent KEYCODE_HOME; sleep 5; snap 12_floating_window
sleep 60; alive "a minute in the background"; mem "a minute in the background"
adb shell dumpsys activity services $PKG | grep -E "ServiceRecord|isForeground" | head -4 | tee -a "$OUT/${NAME}_memory.txt"
adb shell am start -n $PKG/.MainActivity; sleep 4; snap 13_back

# The ignition goes off: the end of the drive on this screen.
adb shell am start -n $PKG/.MainActivity --ez ignition_off true >/dev/null; sleep 25; snap 14_drive_ended
mem "after the drive ended"

# Trouble in the log: crashes, freezes, the system killing the app for memory.
adb logcat -d | grep -iE "FATAL EXCEPTION|ANR in|OutOfMemory|lowmemorykiller.*civicobd|Kill.*civicobd|has died" > "$OUT/${NAME}_trouble.txt" || true
[ -s "$OUT/${NAME}_trouble.txt" ] || echo "none" > "$OUT/${NAME}_trouble.txt"
echo "trouble lines: $(wc -l < "$OUT/${NAME}_trouble.txt")"
echo done
