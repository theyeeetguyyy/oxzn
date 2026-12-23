#!/usr/bin/env bash
# Frame-time and CPU check: plays a song on the player screen and the desk, and reads Android's own
# frame stats. Run once for this build and once for the previous release (old/oxzn-x86_64.apk) on the
# same emulator, so the two can be compared. Needs shot/dump/has/tap_text from e2e.sh.
PKG=com.oxzn.app

frames() { # $1 label
  adb shell dumpsys gfxinfo $PKG framestats > "shots/perf-$1.txt" 2>&1
  pid=$(adb shell pidof $PKG | tr -d '\r')
  adb shell top -b -n 3 -d 2 -p "$pid" 2>/dev/null | grep -E "^\s*$pid" > "shots/perf-$1-cpu.txt" || true
}

tap_re() { # tap the first element whose text matches a regex
  dump; c=$(python3 - "$1" <<'Q'
import re, sys
x = open('shots/ui.xml', encoding='utf-8', errors='ignore').read()
m = re.search(r'text="(%s)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % sys.argv[1], x)
print(f"{(int(m[2])+int(m[4]))//2} {(int(m[3])+int(m[5]))//2}" if m else "")
Q
); [ -n "$c" ] && adb shell input tap $c; echo "tap /$1/ -> $c"; }

run_one() { # $1 build label
  local B=$1
  adb shell am force-stop $PKG; sleep 1
  adb shell am start -a com.oxzn.app.PLAYER -n $PKG/.MainActivity; sleep 5
  tap_text "LATER"; sleep 1
  tap_text "CRATE ↗"; sleep 3
  tap_text "Flickermood"; sleep 8
  # the same visual for both builds: open the visuals page and pick the second engine
  tap_re '#[0-9]{3}'; sleep 3; tap_text "#002"; sleep 3
  adb shell dumpsys gfxinfo $PKG reset >/dev/null; sleep 20; frames "$1-wall"; shot "40-perf-$1-wall"
  dump; grep -o 'text="#[0-9]*[^"]*"' shots/ui.xml | head -2 > "shots/perf-$1-engine.txt"
  # the desk sits at the end of the sticker row
  reveal "DESK"
  tap_text "DESK"; sleep 3
  if has "THE DESK"; then
    adb shell dumpsys gfxinfo $PKG reset >/dev/null; sleep 15; frames "$B-desk"; shot "41-perf-$B-desk"
    adb shell input keyevent KEYCODE_BACK; sleep 2
  fi
  tap_re 'CRATE ↑[^"]*'; sleep 3
  if has "SHUFFLE ALL"; then
    adb shell dumpsys gfxinfo $PKG reset >/dev/null; sleep 15; frames "$B-crate"; shot "42-perf-$B-crate"
    adb shell input keyevent KEYCODE_BACK; sleep 2
  fi
}

run_one new

# every engine, one after another, on this build: what each costs to draw
bench() {
  adb shell am force-stop $PKG; sleep 1
  adb shell am start -a com.oxzn.app.PLAYER -n $PKG/.MainActivity; sleep 5
  tap_text "LATER"; sleep 1
  tap_text "CRATE ↗"; sleep 3
  tap_text "Flickermood"; sleep 6
  tap_re '#[0-9]{3}'; sleep 3; tap_text "#001"; sleep 3
  mkdir -p shots/engines; rep=0
  for k in $(seq 1 125); do
    adb shell dumpsys gfxinfo $PKG reset >/dev/null; sleep 2.5
    dump; e=$(grep -o 'text="#[0-9]\{3\}"' shots/ui.xml | head -1 | grep -o '[0-9]\{3\}')
    [ -z "$e" ] && e="x$k"
    if [ -f "shots/engines/$e.txt" ]; then
      rep=$((rep+1)); [ $rep -ge 4 ] && break
      adb shell input swipe $((SW/2)) $((SH*40/100)) $((SW/2)) $((SH*12/100)) 220; sleep 1.5; continue
    fi
    rep=0
    adb shell dumpsys gfxinfo $PKG framestats > "shots/engines/$e.txt" 2>&1
    adb shell input swipe $((SW/2)) $((SH*35/100)) $((SW/2)) $((SH*15/100)) 180; sleep 1.2
  done
  python3 - <<'Q' > shots/engines.txt
import glob, re, statistics as st
rows = []
for f in glob.glob('shots/engines/*.txt'):
    hdr = None; rec = []; ren = []; ui = []
    for l in open(f, errors='ignore'):
        if l.startswith('Flags,'): hdr = l.strip().strip(',').split(','); continue
        if hdr and re.match(r'^\d', l):
            d = dict(zip(hdr, l.strip().strip(',').split(',')))
            try:
                if int(d['Flags']) != 0: continue
                rec.append((int(d['SyncQueued']) - int(d['DrawStart'])) / 1e6)
                ui.append((int(d['PerformTraversalsStart']) - int(d['AnimationStart'])) / 1e6)
                ren.append((int(d['FrameCompleted']) - int(d['SyncStart'])) / 1e6)
            except Exception: pass
    if rec: rows.append((st.median(ren), st.median(rec), st.median(ui), len(rec), f.split('/')[-1][:-4]))
rows.sort(reverse=True)
print("engine  render-ms  record-ms  update-ms  frames   (render = drawing the pixels, record = drawing calls on the main thread)")
for r in rows: print(f"#{r[4]:>4}  {r[0]:9.1f}  {r[1]:9.2f}  {r[2]:9.2f}  {r[3]:6d}")
Q
  rm -rf shots/engines
}
# timing every engine takes ~30 minutes, so it only runs when asked for
[ -f ci/BENCH ] && bench
if [ -f old/oxzn-x86_64.apk ]; then
  adb install -r -d old/oxzn-x86_64.apk && run_one old
  adb install -r -d out/oxzn-x86_64.apk || true
fi

python3 - <<'P' > shots/perf-summary.txt
import glob, re, statistics as st
def pct(a, p):
    a = sorted(a); return a[min(len(a)-1, int(len(a)*p))] if a else 0
for f in sorted(glob.glob('shots/perf-*.txt')):
    if f.endswith('-cpu.txt') or f.endswith('-engine.txt') or 'summary' in f: continue
    lab = f[len('shots/perf-'):-4]
    txt = open(f, errors='ignore').read()
    tot = re.search(r'Total frames rendered: (\d+)', txt); jank = re.search(r'Janky frames: (\d+) \(([\d.]+)%\)', txt)
    p = {k: re.search(k + r'th percentile: (\d+)ms', txt) for k in ('50', '90', '99')}
    ui, rt = [], []
    lines = txt.splitlines(); hdr = None
    for l in lines:
        if l.startswith('Flags,'):
            hdr = l.strip(',').split(','); continue
        if hdr and re.match(r'^\d', l):
            v = l.strip(',').split(',')
            if len(v) < len(hdr): continue
            d = dict(zip(hdr, v))
            try:
                if int(d['Flags']) != 0: continue
                a, ds, sq = int(d['AnimationStart']), int(d['DrawStart']), int(d['SyncQueued'])
                p0 = int(d['PerformTraversalsStart'])
                if a and sq: ui.append((sq - a) / 1e6); rt.append((p0 - a) / 1e6)
            except Exception: pass
        elif hdr and l.strip() == '---PROFILEDATA---': pass
    cpu = []
    try:
        for l in open(f[:-4] + '-cpu.txt'):
            parts = l.split()
            for i, x in enumerate(parts):
                if re.match(r'^[\d.]+$', x) and i >= 8: cpu.append(float(x)); break
    except Exception: pass
    if not tot:
        print(f"{lab:12s} no data (that build could not run on this emulator)"); continue
    print(f"{lab:12s} frames={tot.group(1) if tot else '?':>5} janky={jank.group(2) if jank else '?':>5}% "
          f"p50={p['50'].group(1) if p['50'] else '?'}ms p90={p['90'].group(1) if p['90'] else '?'}ms p99={p['99'].group(1) if p['99'] else '?'}ms "
          f"ui-work med={st.median(ui) if ui else 0:.2f}ms p90={pct(ui, .9):.2f}ms (of which rebuild/animate {st.median(rt) if rt else 0:.2f}ms) "
          f"cpu={','.join(str(c) for c in cpu)}")
P
cat shots/perf-summary.txt
