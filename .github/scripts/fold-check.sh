#!/usr/bin/env bash
# Called by the Fold screen check workflow once the emulator is up.
set -u
PKG=io.github.cstone1983.pantry
OUT=fold-screens
mkdir -p "$OUT"
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.CAMERA
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true

fail=0

# The emulator's launcher sometimes shows an "isn't responding" box over everything.
adb shell settings put global hide_error_dialogs 1 || true
dump() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true
  adb pull /sdcard/ui.xml "$1" > /dev/null 2>&1 || true
}
# Presses Wait on any "isn't responding" box, then checks again.
clear_anr() {
  for _ in 1 2 3; do
    dump /tmp/anr.xml
    grep -q "isn't responding" /tmp/anr.xml 2>/dev/null || return 0
    local b
    b=$(grep -oE 'text="Wait"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' /tmp/anr.xml | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1)
    if [ -n "$b" ]; then
      read -r x1 y1 x2 y2 <<< "$(echo "$b" | tr -c '0-9' ' ')"
      adb shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 ))
    else
      adb shell input keyevent KEYCODE_BACK
    fi
    sleep 3
  done
}

# $1 name, $2 size, $3 density
check() {
  local name=$1
  adb shell wm size "$2"
  adb shell wm density "$3"
  sleep 3
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es tab scan
  sleep 12
  clear_anr
  adb exec-out screencap -p > "$OUT/$name.png"
  dump "$OUT/$name.xml"
  echo "=== $name ($2 at density $3): text on screen"
  if [ -s "$OUT/$name.xml" ]; then
    grep -oE '(text|content-desc)="[^"]+"[^>]*bounds="[^"]+"' "$OUT/$name.xml" | sed -E 's/ (resource-id|class|package|checkable|checked|clickable|enabled|focusable|focused|scrollable|long-clickable|password|selected|index|text|content-desc)="[^"]*"//g; s/^/  /' | head -60
    for label in MODE "Use up" "Put away"; do
      grep -q "text=\"$label\"" "$OUT/$name.xml" || { echo "  MISSING: $label"; fail=1; }
    done
  else
    echo "  (no screen dump)"
  fi
  convert "$OUT/$name.png" -resize 420x -quality 60 "$OUT/$name.jpg"
  echo "=== $name screenshot base64 begin"
  base64 -w0 "$OUT/$name.jpg"
  echo
  echo "=== $name screenshot base64 end"
}

# Galaxy Z Fold 7: open, 1968 x 2184; closed (cover), 1080 x 2520.
check open-fold 1968x2184 420
check open-fold-sideways 2184x1968 420
check cover 1080x2520 420
adb shell wm size reset
adb shell wm density reset
exit $fail
