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

# $1 name, $2 size, $3 density
check() {
  local name=$1
  adb shell wm size "$2"
  adb shell wm density "$3"
  sleep 3
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity --es tab scan
  sleep 12
  adb exec-out screencap -p > "$OUT/$name.png"
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || true
  adb pull /sdcard/ui.xml "$OUT/$name.xml" > /dev/null 2>&1 || true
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
