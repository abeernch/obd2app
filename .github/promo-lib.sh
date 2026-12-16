# Helpers shared by promo-record.sh, as in ui-test.sh, plus screen recording.
shot() { adb exec-out screencap > "$OUT/.raw_$1" && python3 .github/raw2png.py "$OUT/.raw_$1" "$OUT/$1.png"; rm -f "$OUT/.raw_$1"; echo "shot $1"; }
# Records the screen for $2 seconds into $OUT/$1.mp4 (720 x 1600, enough for the phone in a 1080 x 1920 video).
rec() {
  adb shell screenrecord --size 720x1600 --bit-rate 12000000 --time-limit "$2" "/sdcard/$1.mp4"
  adb pull "/sdcard/$1.mp4" "$OUT/$1.mp4" >/dev/null 2>&1 && echo "rec $1 ($2 s)" || echo "REC FAILED: $1"
  adb shell rm -f "/sdcard/$1.mp4"
}
alive() {
  if [ "$(adb get-state 2>/dev/null | tr -d '\r')" != "device" ]; then
    echo "EMULATOR GONE at: $1"
    adb logcat -d -s AndroidRuntime:E > "$OUT/crash_log.txt" 2>&1 || true
    exit 1
  fi
}

tap_text() {
  for attempt in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
    xy=$(python3 .github/find_text.py "$OUT/ui.xml" "$1" "${2:-0}")
    if [ -n "$xy" ]; then
      adb shell input tap $xy
      echo "tap '$1' at $xy"
      return 0
    fi
    sleep 1
  done
  # Fallback for the five tabs: the bar sits at the bottom, slots of equal width.
  case "$1" in
    Drive) i=0;; Trips) i=1;; Stats) i=2;; Car) i=3;; Settings) i=4;; *) i=-1;;
  esac
  if [ "$i" -ge 0 ]; then
    read W H < <(adb shell wm size | sed -E 's/.*: ([0-9]+)x([0-9]+).*/\1 \2/' | tr -d '\r')
    D=$(adb shell wm density | sed -E 's/.*: ([0-9]+).*/\1/' | tr -d '\r')
    x=$(( (8*D/160) + (W - 16*D/160) * (2*i + 1) / 10 ))
    y=$(( H - (60*D/160) ))
    adb shell input tap $x $y
    echo "tap '$1' by position $x $y"
    return 0
  fi
  echo "NOT FOUND: '$1'"
  cp "$OUT/ui.xml" "$OUT/missing_$(echo "$1" | tr -c 'a-zA-Z0-9' '_').xml" 2>/dev/null
  return 1
}

scroll_tap() {
  for n in $(seq 1 16); do
    xy=$(pos_text "$1")
    if [ -n "$xy" ]; then adb shell input tap $xy; echo "tap '$1' at $xy after $n looks"; return 0; fi
    adb shell input swipe 540 1600 540 900 300; sleep 0.8
  done
  echo "NOT FOUND after scrolling: '$1'"; return 1
}

scroll_to() {
  for n in $(seq 1 16); do
    if [ -n "$(pos_text "$1")" ]; then echo "found '$1' after $n looks"; return 0; fi
    adb shell input swipe 540 1600 540 900 300; sleep 0.8
  done
  echo "NOT FOUND after scrolling: '$1'"; return 1
}

type_field() {  # type_field LABEL TEXT [clear]
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  xy=$(python3 .github/find_field.py "$OUT/ui.xml" "$1")
  if [ -z "$xy" ]; then echo "NOT FOUND: field '$1'"; return 1; fi
  adb shell input tap $xy; sleep 0.8
  if [ -n "${3:-}" ]; then adb shell input keyevent KEYCODE_MOVE_END; for n in 1 2 3 4 5 6 7 8; do adb shell input keyevent KEYCODE_DEL; done; fi
  adb shell input text "$2"; echo "typed '$2' into '$1' at $xy"
}

hide_keyboard() {
  if adb shell dumpsys input_method | grep -q "mInputShown=true"; then adb shell input keyevent KEYCODE_BACK; sleep 1; fi
}

pos_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1
  python3 .github/find_text.py "$OUT/ui.xml" "$1" 0
}
