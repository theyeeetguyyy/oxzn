#!/usr/bin/env bash
# End-to-end smoke test on an emulator: boots oxzn, shares a SoundCloud link,
# taps the 320 slot, waits for the MP3 to land in Download/oxzn, and screenshots each step.
set -x
mkdir -p shots
PKG=com.oxzn.app
adb logcat -c
# stream the log from the start, so the last lines survive if the emulator dies
( adb logcat -v time > shots/live-logcat.txt 2>&1 & )
( while sleep 5; do echo "$(date +%T) $(free -m | awk '/Mem:/{print "host used="$3"MB free="$7"MB"}') $(ps -eo rss,comm | awk '/qemu/{print "qemu rss="int($1/1024)"MB"}')"; done > shots/host-mem.txt 2>&1 & )
adb install -r out/oxzn-x86_64.apk || exit 1
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true

shot() { timeout 30 adb exec-out screencap -p > "shots/$1.png"; [ -s "shots/$1.png" ] || echo "no picture for $1"; }
dump() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml shots/ui.xml >/dev/null 2>&1; }
has() { dump; grep -q "$1" shots/ui.xml; }
center() {
  python3 - "$1" <<'P'
import re, sys
x = open('shots/ui.xml', encoding='utf-8', errors='ignore').read()
m = re.search(r'text="%s[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(sys.argv[1]), x)
print(f"{(int(m[1])+int(m[3]))//2} {(int(m[2])+int(m[4]))//2}" if m else "")
P
}
tap_text() { dump; c=$(center "$1"); [ -n "$c" ] && adb shell input tap $c; echo "tap $1 -> $c"; }
# the player's sticker row scrolls sideways: slide it until the sticker is on screen (and not under the edge)
reveal() {
  for k in 1 2 3 4 5 6; do
    dump; c=$(center "$1"); if [ -n "$c" ] && [ "${c% *}" -lt $((SW-30)) ] && [ "${c% *}" -gt 30 ]; then return 0; fi
    q=$(center "QUEUE"); [ -z "$q" ] && q=$(center "TUNER"); [ -z "$q" ] && return 1; qy=${q#* }
    adb shell input swipe $((SW*8/10)) $qy $((SW*3/10)) $qy 350; sleep 1
  done
}

adb shell am start -n $PKG/.MainActivity
sleep 6; shot 01-idle-boot
for i in $(seq 1 40); do has "made by theyeetguy" && break; sleep 3; done; sleep 15
sleep 2; shot 02-idle-ready
cp shots/ui.xml shots/02-idle.xml

# --- SoundCloud: share -> deck -> tap 320 -> wait for file
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "'listen to this https://soundcloud.com/forss/flickermood'" -n $PKG/.MainActivity
sleep 4; shot 03-probing
for i in $(seq 1 40); do has 'text="KBPS"' && break; has "NOPE" && break; sleep 3; done
sleep 2; shot 04-deck-soundcloud
cp shots/ui.xml shots/04-deck.xml
tap_text "320"
sleep 3; shot 05-queued
for i in $(seq 1 60); do
  n=$(adb shell ls /sdcard/Download/oxzn 2>/dev/null | grep -c -i '\.mp3')
  [ "$n" -gt 0 ] && break
  [ $((i % 8)) -eq 0 ] && shot "06-progress-$i"
  sleep 3
done
sleep 3; shot 07-done
adb shell ls -la /sdcard/Download/oxzn > shots/files.txt 2>&1

# --- same track again, this time by dragging the card onto RAW
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "https://soundcloud.com/forss/flickermood" -n $PKG/.MainActivity
for i in $(seq 1 40); do has "RAW" && break; has "NOPE" && break; sleep 3; done
sleep 2; dump
from=$(center "SOUNDCLOUD"); to=$(center "RAW")
echo "drag $from -> $to"
if [ -n "$from" ] && [ -n "$to" ]; then
  set -- $from; fx=$(( $1 + 60 )); fy=$(( $2 + 60 ))
  set -- $to
  adb shell input swipe $fx $fy $1 $2 1500
  sleep 3; shot 07b-dragged
  for i in $(seq 1 50); do
    n=$(adb shell ls /sdcard/Download/oxzn 2>/dev/null | grep -c -v -i '\.mp3')
    [ "$n" -gt 0 ] && break
    sleep 3
  done
  sleep 3; shot 07c-raw-done
fi

# --- the player: open the crate, play the track, look at the visual engines
W=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); SW=${W%x*}; SH=${W#*x}; echo "screen $SW x $SH"
adb shell am start -a com.oxzn.app.PLAYER -n $PKG/.MainActivity
sleep 3; shot 20-wall-empty
tap_text "LATER"; sleep 1
tap_text "CRATE ↗"
sleep 3; shot 21-crate
tap_text "Flickermood"
sleep 6; shot 22-playing
# minimal mode: on from its sticker, a look, then back to the full player from its own chip
tap_text "made by theyeetguy"; sleep 3
tap_text "MINIMAL"; sleep 1
tap_text "✕"; sleep 3; shot 22b-minimal
tap_text "FULL OXZN"; sleep 3; shot 22d-full-again
# if it's still minimal, turn it off from settings so the rest of the test sees the full player
if has "FULL OXZN"; then tap_text "made by theyeetguy"; sleep 2; tap_text "MINIMAL"; sleep 1; tap_text "✕"; sleep 2; fi
q=$(center "TUNER"); qy=${q#* }; [ -n "$q" ] && adb shell input swipe $((SW*2/10)) $qy $((SW*9/10)) $qy 300; sleep 1
for k in $(seq 1 12); do
  adb shell input swipe $((SW/2)) $((SH*5/10)) $((SW/2)) $((SH*2/10)) 220
  sleep 2.2
  shot "23-engine-$k"
done
# jump into GPU cover engines via the picker
tap_text "#013" || true
adb shell input swipe $((SW/2)) $((SH*3/10)) $((SW/2)) $((SH*6/10)) 180; sleep 2; shot 24-engine-back
dump; c=$(python3 - <<'P'
import re
x=open('shots/ui.xml',encoding='utf-8',errors='ignore').read()
m=re.search(r'text="(#\d{3})"',x)
print(m.group(1) if m else "")
P
)
echo "current engine $c"
tap_text "$c"; sleep 3; shot 25-picker
adb shell input swipe $((SW/2)) $((SH*8/10)) $((SW/2)) $((SH*2/10)) 300; sleep 2; shot 26-picker-scrolled
# close the picker only if it's still up (a pick closes it, and BACK would then leave the app)
has "SURPRISE" && adb shell input keyevent KEYCODE_BACK; sleep 1
# notification shade with the live strip
reveal "DESK"; tap_text "DESK"; sleep 3; shot 29-desk
tap_text "NIGHTCORE"; sleep 1
adb shell input swipe $((SW/2)) $((SH*8/10)) $((SW/2)) $((SH*2/10)) 300; sleep 1; shot 29b-desk-lower
adb shell input keyevent KEYCODE_BACK; sleep 1
reveal "STATS"; tap_text "STATS"; sleep 3; shot 30-stats
# the listening diary: switch to all time, scroll through the chart and history, open a song
tap_text "ALL TIME"; sleep 2; shot 30a-stats-all
for k in 1 2 3; do adb shell input swipe $((SW/2)) $((SH*8/10)) $((SW/2)) $((SH*3/10)) 300; sleep 1; shot "30b-stats-scroll-$k"; done
tap_text "Flickermood"; sleep 2; shot 30c-stats-song
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
q=$(center "TUNER"); qy=${q#* }; [ -n "$q" ] && adb shell input swipe $((SW*2/10)) $qy $((SW*9/10)) $qy 300; sleep 1
tap_text "QUEUE"; sleep 3; shot 31-queue
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell dumpsys notification --noredact > shots/notifs-full.txt 2>&1 || true
grep -n "pkg=$PKG\|android.title=\|channel=oxzn" shots/notifs-full.txt | head -40 > shots/notifs.txt || true
adb shell cmd statusbar expand-notifications; sleep 3; shot 27-shade
sleep 1; shot 27b-shade
adb shell cmd statusbar collapse; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell am start -n $PKG/.MainActivity; sleep 3
# gestures: the guide, then a drawn circle (shuffle) in the open middle of the wall
reveal "GESTURES ?"; tap_text "GESTURES ?"; sleep 2
if has "all of these work"; then shot 32-gestures; adb shell input keyevent KEYCODE_BACK; sleep 1; fi
CX=$((SW/2)); CY=$((SH*2/5)); R=$((SW/5))
adb shell "input motionevent DOWN $((CX+R)) $CY; \
  input motionevent MOVE $((CX+R*7/10)) $((CY+R*7/10)); input motionevent MOVE $CX $((CY+R)); \
  input motionevent MOVE $((CX-R*7/10)) $((CY+R*7/10)); input motionevent MOVE $((CX-R)) $CY; \
  input motionevent MOVE $((CX-R*7/10)) $((CY-R*7/10)); input motionevent MOVE $CX $((CY-R)); \
  input motionevent MOVE $((CX+R*7/10)) $((CY-R*7/10)); input motionevent MOVE $((CX+R)) $((CY+R/10)); \
  input motionevent MOVE $((CX+R*7/10)) $((CY+R*7/10)); input motionevent UP $((CX+R*7/10)) $((CY+R*7/10))" || true
sleep 0.4; shot 33-circle
# new rooms: dig the crate, the tuner, the visuals page addons
adb shell am start -n $PKG/.MainActivity; sleep 3
tap_text "CRATE"; sleep 2
tap_text "⧉ DIG"; sleep 4; shot 34-dig
adb shell input swipe $((SW*3/4)) $((SH/2)) $((SW/8)) $((SH/2)) 250; sleep 3; shot 34b-dig-flick
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "CRATE"; sleep 2
tap_text "◉ TUNER"; sleep 3; shot 35-tuner
adb shell input swipe $((SW/5)) $((SH*3/4)) $((SW*4/5)) $((SH*3/4)) 900; sleep 3; shot 35b-tuner-turned
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "CRATE"; sleep 2
tap_text "✶ SKY MAP"; sleep 3; shot 36-sky
adb shell input tap $((SW/2)) $((SH/2)); sleep 3; shot 36b-sky-touched
adb shell input keyevent KEYCODE_BACK; sleep 1
# grab overlay + archive still reachable
tap_text "+ GRAB"; sleep 2; shot 28-grab
tap_text "ARCHIVE ↗"; sleep 2; shot 08-archive
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "+ GRAB"; sleep 2
tap_text "oxzn"; sleep 2; shot 09-settings
adb shell input swipe $((SW/2)) $((SH*8/10)) $((SW/2)) $((SH*2/10)) 300; sleep 1; shot 09b-settings-lower
adb shell input keyevent KEYCODE_BACK; sleep 1

# --- YouTube probe (runner IPs are often bot-checked by YouTube; this is best effort)
adb shell am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT "https://www.youtube.com/watch?v=jNQXAC9IVRw" -n $PKG/.MainActivity
for i in $(seq 1 70); do has "VIDEO · MP4" && break; has "NOPE" && break; sleep 3; done
sleep 2; shot 10-youtube
adb logcat -d | grep -E "yt ladder|updated to|update failed" > shots/yt-ladder.txt; adb shell run-as com.oxzn.app ls files 2>/dev/null | head -0
cp shots/ui.xml shots/10-youtube.xml

# drag test: drag the card (grab it by its site tag) onto the smallest video slot
dump
from=$(center "YOUTUBE")
to=$(center "360")
[ -z "$to" ] && to=$(center "240")
[ -z "$to" ] && to=$(center "480")
echo "drag $from -> $to"
if [ -n "$from" ] && [ -n "$to" ]; then
  set -- $from; fx=$(( $1 + 40 )); fy=$(( $2 + 40 ))
  set -- $to
  adb shell input swipe $fx $fy $1 $2 1400
  sleep 3; shot 11-yt-queued
  for i in $(seq 1 60); do
    n=$(adb shell ls /sdcard/Download/oxzn 2>/dev/null | grep -c -i '\.mp4')
    [ "$n" -gt 0 ] && break
    [ $((i % 10)) -eq 0 ] && shot "12-yt-progress-$i"
    sleep 3
  done
  sleep 2; shot 13-yt-done
  adb logcat -d | grep -E "yt ladder|job .* failed|engine update" > shots/yt-download.txt
fi
adb shell ls -la /sdcard/Download/oxzn > shots/files.txt 2>&1

# open archive from the launcher shortcut intent
adb shell am start -a com.oxzn.app.ARCHIVE -n $PKG/.MainActivity
sleep 2; shot 14-archive-shortcut

# the eight deck designs, one after another, from the picker in settings
adb shell am force-stop $PKG; sleep 1
adb shell am start -a com.oxzn.app.PLAYER -n $PKG/.MainActivity; sleep 5
tap_text "LATER"; sleep 1
tap_text "CRATE ↗"; sleep 3
tap_text "Flickermood"; sleep 6
tap_text "made by theyeetguy"; sleep 3
for i in $(seq 1 8); do has "DECK DESIGN" && break; adb shell input swipe $((SW/2)) $((SH*3/4)) $((SW/2)) $((SH/3)) 300; sleep 1; done
for e in SWISS TICKET NEON FRAKTUR 8-BIT RISO TERMINAL MAGAZINE; do
  dump; c=$(center "$e")
  if [ -z "$c" ] || [ "${c% *}" -gt $((SW-40)) ]; then
    rc=$(center "SHUFFLE"); [ -z "$rc" ] && rc=$(center "PLAIN"); ry=${rc#* }
    [ -n "$rc" ] && adb shell input swipe $((SW*4/5)) $ry $((SW/5)) $ry 300; sleep 1
    dump; c=$(center "$e")
  fi
  [ -n "$c" ] && adb shell input tap $c
  sleep 5
  adb shell cmd statusbar expand-notifications; sleep 3; shot "50-deck-$e"
  adb shell cmd statusbar collapse; sleep 1
done
dump; rc=$(center "PLAIN"); ry=${rc#* }; [ -n "$rc" ] && adb shell input swipe $((SW/5)) $ry $((SW*4/5)) $ry 300; sleep 1
tap_text "SHUFFLE"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 1

ALIVE=1; timeout 20 adb shell true || { echo "emulator is gone"; adb devices; ALIVE=0; }
# speed: this build against the last one, same emulator
. ci/perf.sh || true

timeout 90 adb logcat -d > shots/logcat-full.txt
grep -E "FATAL EXCEPTION|E AndroidRuntime" -A 25 shots/logcat-full.txt > shots/crashes.txt || true
grep -E "yt ladder|engine|ytdlp|yt-dlp" shots/logcat-full.txt | tail -60 > shots/yt-engine.txt || true
grep -i -E "oxzn|youtubedl|AndroidRuntime|FATAL" shots/logcat-full.txt | tail -400 > shots/logcat.txt
rm -f shots/ui.xml
ls -la shots
# a test where the emulator vanished proved nothing, so it must not read as a pass
[ "$ALIVE" = 1 ] || { echo "::error::the emulator died during the test; rerun it"; exit 1; }
exit 0
