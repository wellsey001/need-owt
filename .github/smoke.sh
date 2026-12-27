#!/bin/bash
# Uses the app on an emulator the way a person would, against a real server, and saves what it looks like.
PKG=com.wellsey.needowt
OUT=smoke; mkdir -p $OUT
adb() { timeout 40 "$(type -P adb)" "$@"; }   # nothing is allowed to hang
end() { pkill -f src/index.js; adb logcat -d -b crash > "$OUT/crash.txt"; if [ -s $OUT/crash.txt ]; then echo "=== CRASH ==="; grep -m12 -A14 "FATAL" $OUT/crash.txt; else echo "No crashes"; fi; exit 0; }
alive() { adb shell true || { echo "The emulator has died"; end; }; }
S=http://127.0.0.1:42070
(cd server && SETUP_CODE=SETUPCODE1 DATA_DIR=/tmp/needowt node src/index.js > /tmp/server.log 2>&1 &)
for _ in $(seq 30); do curl -sf $S/api/health >/dev/null && break; sleep 1; done
post() { curl -s -X POST -H "Authorization: Bearer $BOB" -d "$2" "$S$1"; }
BOB=$(curl -s -X POST -d '{"code":"SETUPCODE1","name":"Bob"}' $S/api/join | python3 -c 'import json,sys;print(json.load(sys.stdin)["token"])')
LIST=$(post /api/lists '{"name":"Big shop"}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["list"])')
CODE=$(post /api/lists/$LIST/invite '{}' | python3 -c 'import json,sys;print(json.load(sys.stdin)["code"])')
bob_adds() { post /api/ops "{\"ops\":[{\"t\":\"add\",\"id\":\"b$RANDOM$RANDOM\",\"list\":\"$LIST\",\"name\":\"$1\",\"aisle\":\"$2\"}]}" >/dev/null; }

adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb root; sleep 3; adb wait-for-device
adb shell settings put global hide_error_dialogs 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS; adb shell pm grant $PKG android.permission.CAMERA
sleep 20   # let the emulator settle after starting

read_screen() { rm -f "$OUT/ui.xml"; adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1; }
dump() { # a slow emulator's own apps can freeze and put a pop-up over everything
  read_screen
  for _ in 1 2 3; do
    grep -q "isn.t responding" "$OUT/ui.xml" 2>/dev/null || return
    w=$(find_it "Wait"); [ -n "$w" ] && adb shell input tap $(echo $w | awk '{print int(($1+$3)/2), int(($2+$4)/2)}'); sleep 5; read_screen
  done
}
find_it() { grep -oE "(text|content-desc)=\"$1\"[^>]*bounds=\"[^\"]*\"" "$OUT/ui.xml" | tail -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/'; }
tap() { alive; for _ in 1 2 3; do dump; b=$(find_it "$1"); if [ -n "$b" ]; then set -- $b; adb shell input tap $((($1+$3)/2)) $((($2+$4)/2)); sleep 2; return; fi; sleep 2; done; echo "MISSING on screen: $1"; }
see() { for _ in 1 2 3 4; do dump; [ -n "$(find_it "$1")" ] && { echo "ok: $1"; return; }; sleep 2; done; echo "MISSING on screen: $1"; }
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
icon() { adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $PKG/.MainActivity; }
adb logcat -c; adb logcat -b crash -c

dump   # clears any pop-up first
icon; sleep 1; for n in 1 2 3; do adb exec-out screencap -p > $OUT/00-opening-$n.png; done
shot 01-join 5
[ -n "$(adb shell pidof $PKG)" ] || { echo "It didn't open"; end; }
adb shell "am start -a android.intent.action.VIEW -d 'needowt://join?server=http%3A%2F%2F10.0.2.2%3A42070&code=$CODE'"; shot 02-invite 3
tap "So people know who added what"; adb shell input text Ann; sleep 2; adb shell input keyevent KEYCODE_ENTER; shot 03-empty 4
tap "Need owt."; adb shell input text "2%spints%sof%smilk,"; sleep 4; adb shell input text "eggs,6%sbananas"; shot 04-typing 4; adb shell input keyevent KEYCODE_ENTER; shot 05-added 2
adb shell input text "tinned%stomatoes"; sleep 4; adb shell input keyevent KEYCODE_ENTER; sleep 2; adb shell input keyevent KEYCODE_BACK; sleep 1
bob_adds "Dog food" pets; see "Dog food, added by Bob"
tap "Eggs"; shot 06-ticked 2
adb shell input swipe 540 1700 540 700; sleep 1; tap "Clear"; sleep 1; tap "Undo"; shot 06b-undone 1; see "Eggs"
tap "Edit Milk"; shot 07-edit 1; adb shell input keyevent KEYCODE_BACK; adb shell input keyevent KEYCODE_BACK; sleep 1; icon; sleep 3
tap "Shared with 2 people"; tap "Invite someone"; shot 08-share 2; adb shell input keyevent KEYCODE_BACK
tap "Big shop. Switch list"; shot 09-lists 1; adb shell input keyevent KEYCODE_BACK
# Notes
tap "Add notes"; tap 'Any brown bread is fine[^"]*'; adb shell input text "Not%sthe%sown-brand%sbeans"; sleep 2; shot 09aa-notes 1; adb shell input keyevent KEYCODE_BACK; sleep 1; tap "Save"; shot 09ab-notes 2; tap "Go to the notes"; shot 09ac-notes 2; see "Not the own-brand bean.*"; adb shell input swipe 540 700 540 1700; sleep 1
# A message shared from another app
adb shell "am start -a android.intent.action.SEND -t text/plain -n $PKG/.MainActivity --es android.intent.extra.TEXT 'Can you get jam, crisps and 2 tins of beans please x'"
shot 09a-shared 3; tap "Add 3"; see "Beans, 2 tins"
tap "More ways to add"; shot 09b-more 1; tap "Scan a barcode"; shot 09c-scan 5; tap "Type it instead"; adb shell input text "Firelighters"; sleep 2; shot 09d-name 1; adb shell input keyevent KEYCODE_ENTER; sleep 1; see "Firelighters"
tap "More ways to add"; tap "Saved meals"; tap "New meal"; tap "Spag bol"; adb shell input text "Chilli"; tap '500g mince[^"]*'; adb shell input text "Kidney%sbeans"; adb shell input keyevent KEYCODE_BACK; sleep 1; shot 09e-meal 1; tap "Save"; shot 09f-meals 3; tap "Chilli"; shot 09g-pick 1; tap "Add 1"; see "Kidney beans"
tap "I.m at the shop"; tap "Add a shop"; tap "Aldi"; adb shell input text "Tesco"; adb shell input keyevent KEYCODE_BACK; sleep 1; tap "Frozen"; tap "Bakery"; shot 09h-shop 1; adb shell input swipe 540 1700 540 400; sleep 1; tap "Save"; sleep 2; shot 09i-shops 1; tap "Tesco"; shot 09j-at-shop 3; see "You.re at Tesco"
tap "Edit Jam"; tap "Can.t get it"; shot 09k-missing 2; adb shell input swipe 540 1500 540 400; shot 09l-missing 1
tap "Finished"; adb shell input swipe 540 500 540 1700; tap "Finished"; see "I.m at the shop (Tesco)"
# No signal: changes wait, then go
adb shell svc wifi disable; adb shell svc data disable; sleep 3
tap "Bananas, 6"; shot 10-offline 2
adb shell svc wifi enable; adb shell svc data enable; sleep 6; shot 10b-back-online 1
curl -s -H "Authorization: Bearer $BOB" $S/api/state | python3 -c 'import json,sys;print("server has:",[(i["name"],i["done"]) for i in json.load(sys.stdin)["lists"][0]["items"]])'
tap Settings; shot 11-settings 1; tap "Instant alerts"; adb shell input swipe 540 1600 540 500; shot 12-settings 1
tap "Add the widget"; sleep 2; tap "Add to home screen"; adb shell input keyevent KEYCODE_HOME; sleep 2
bob_adds "Ham" meat; bob_adds "Crumpets" bakery; post /api/lists/$LIST/shopping '{"on":true,"shop":"Aldi"}' >/dev/null; sleep 5
shot 13-widget 1; tap "Ham"; shot 14-widget-ticked 3
adb shell cmd statusbar expand-notifications; shot 15-alert 2
adb shell dumpsys notification --noredact | grep -E "android.title=|android.text="
adb shell cmd statusbar collapse
adb shell cmd uimode night no
# Updating itself to the version people have now
adb shell dumpsys package $PKG | grep -m1 versionName
echo "GitHub says to this machine: $(curl -s -o /dev/null -w '%{http_code}' https://api.github.com/repos/wellsey001/need-owt/releases/latest)"
adb shell appops set $PKG REQUEST_INSTALL_PACKAGES allow
adb shell am force-stop $PKG; icon; sleep 6; shot 15a-update-bar 1; tap "Update"; shot 15b-update 1; tap "Update"; shot 15c-updating 1; sleep 12; shot 15d-confirm 1; tap "Update"; sleep 15
adb shell dumpsys package $PKG | grep -m1 versionName
adb shell cmd uimode night yes; adb shell am force-stop $PKG; icon; shot 16-dark 6

end
