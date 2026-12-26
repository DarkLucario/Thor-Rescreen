## The root helper behind non-root mode. start_bridge.sh copies it to /data/local/tmp and runs it.
## It only accepts data from the app (see ScriptBridge.java), never shell commands.
## The /data/local/tmp file names are shared with start_bridge.sh.
#!/system/bin/sh
# Thor Rescreen root bridge. Accepts data only: DSI packets, curves to keep, a few fixed words.
# It also re-applies the saved curves when the screens wake and when the bottom screen
# changes between 120 Hz and 60 Hz, with or without the app.
D="$1"
[ -d "$D" ] || exit 1
## Raise this, and ScriptBridge.VERSION, when the app needs something an older bridge can't do.
VERSION=6
B_TX=/sys/kernel/debug/dri/0/DSI-2/tx_cmd
T_TX=/sys/kernel/debug/dri/0/DSI-1/tx_cmd
PROF=/data/local/tmp/thor_rescreen_profile.txt
CURVE60=/data/local/tmp/thor_rescreen_60hz.txt
COLOR=/data/local/tmp/thor_rescreen_color
WATCH=/data/local/tmp/thor_rescreen_watch
BRAM=/sys/class/bypass_ram_class/bypass_ram_device/bypass_ram
STATE=/sys/kernel/debug/dri/0/state
DPMS=/sys/class/drm/card0-DSI-2/dpms
T_DPMS=/sys/class/drm/card0-DSI-1/dpms
# send_file FILE B|T|all: writes validated packet lines from FILE to the panels.
send_file() {
  [ -f "$1" ] || return 0
  while read -r op rest; do
    [ "$2" = all ] || [ "$2" = "$op" ] || continue
    case "$rest" in ''|*[!0-9a-fA-Fx\ ]*) continue ;; esac
    if [ "$op" = B ]; then echo "$rest" > "$B_TX" 2>/dev/null
    elif [ "$op" = T ]; then echo "$rest" > "$T_TX" 2>/dev/null; fi
  done < "$1"
}
# A software curve, "T 0 40 ..." or "B off": the helper gives it to Android's display service.
soft() { LD_LIBRARY_PATH=/apex/com.android.vndk.v33/lib64:/vendor/lib64 timeout 5 "$COLOR" $1 </dev/null; }
soft_ok() {
  case "$1" in
    'B off'|'T off') return 0 ;;
    'B '*|'T '*) case "${1#??}" in ''|*[!0-9\ ]*) return 1 ;; esac ;;
    *) return 1 ;;
  esac
}
# send_soft B|T [off]: the saved software curve of a screen. "off" is only sent when asked for.
send_soft() {
  [ -f "$PROF" ] || return 0
  while read -r op rest; do
    [ "$op" = SOFT ] || continue
    case "$rest" in
      "$1 off") [ "$2" = off ] || continue ;;
      "$1 "*) ;;
      *) continue ;;
    esac
    soft "$rest" >/dev/null 2>&1
  done < "$PROF"
}
# The 120 Hz curve is darkened to offset RAM bypass at 120 Hz. When the bottom display
# runs at 60 Hz it shows at about half brightness, so the 60 Hz curve is loaded there.
apply_bottom() {
  read_hz
  if [ $HZ = 60 ] && [ -f "$CURVE60" ]; then send_file "$CURVE60" B
  else send_file "$PROF" B; fi
}
# The bottom screen's mode, from the kernel. Off or unreadable: HZ stays as it was.
HZ=120
read_hz() {
  while read -r LINE; do
    case "$LINE" in
      *1080x1240x60*) HZ=60; return ;;
      *1080x1240x120*) HZ=120; return ;;
    esac
  done < "$STATE"
} 2>/dev/null
# The only two partition jobs, as the app's DTBO words below pick them.
dtbo_backup() (
@DTBO_BACKUP@
)
dtbo_stock() (
@DTBO_STOCK@
)
dtbo_patched() (
@DTBO_PATCHED@
)
# AYN's own OLED pixel refresh, for the app's REFRESH word.
pixel_refresh() {
@PIXEL_REFRESH@
}
# Whether games may lower the refresh rate: Android's own setting, as the app's KEEP120 words below pick it.
rate_1() {
@KEEP_120_ON@
}
rate_0() {
@KEEP_120_OFF@
}
# keep OK FILE: FILE.tmp replaces FILE if every line was good.
keep() { if [ "$1" = 0 ]; then mv -f "$2.tmp" "$2"; else rm -f "$2.tmp"; fi; }
echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null
echo $$ > /acct/cgroup.procs 2>/dev/null
OWN=$(stat -c %u:%g "$D")
echo $$ > "$D/pid"; chown $OWN "$D/pid" 2>/dev/null
echo $VERSION > "$D/version"; chown $OWN "$D/version" 2>/dev/null
## The loop runs 5 times a second, and 25 for a second after a message so a drag looks smooth. It only uses shell builtins: starting cat and sleep each time
## cost several times more CPU. "read -t" on a pipe nobody writes to is the sleep.
panel_state() { DS=; TS=; BM=; read -r DS < "$DPMS"; read -r TS < "$T_DPMS"; read -r BM < "$BRAM"; } 2>/dev/null
IDLE=/data/local/tmp/thor_rescreen_idle
rm -f "$IDLE"
if mkfifo -m 600 "$IDLE" 2>/dev/null && exec 3<>"$IDLE"; then
  pause() { read -r -t $1 -u3 IGNORED; }
else
  pause() { sleep $1; }
fi
fast=0; step=5; n=100; t=0 # t and n count 25ths of a second
read_hz
panel_state
LAST_DS=$DS; LAST_TS=$TS; LAST_BM=$BM
while :; do
  [ -d "$D" ] || exit 0
  panel_state
  if [ "$DS $TS $BM" != "$LAST_DS $LAST_TS $LAST_BM" ]; then
    # Each screen is watched by itself: they don't wake at the same moment, and one can sleep alone.
    B_WOKE=0; T_WOKE=0
    [ "$DS" = On ] && [ "$LAST_DS" != On ] && B_WOKE=1
    [ "$TS" = On ] && [ "$LAST_TS" != On ] && T_WOKE=1
    if [ $B_WOKE$T_WOKE != 00 ]; then
      # The kernel re-ran the stock panel init, which drops our curves.
      if [ "$(cat "$WATCH" 2>/dev/null)" != 0 ]; then
        sleep 0.5
        [ $B_WOKE = 0 ] || apply_bottom
        [ $T_WOKE = 0 ] || send_file "$PROF" T
        [ $B_WOKE = 0 ] || send_soft B
        [ $T_WOKE = 0 ] || send_soft T
      fi
    fi
    if [ $B_WOKE = 0 ] && [ "$DS" != Off ] && [ "$BM" != "$LAST_BM" ]; then
      # The refresh setting changed: the driver just re-sent its own B9 mode.
      sleep 0.2
      apply_bottom
    fi
    LAST_DS=$DS; LAST_TS=$TS; LAST_BM=$BM
  fi
  # A game can ask for 60 Hz without the setting above changing. Looked up once a second.
  t=$((t + step))
  if [ $t -ge 25 ]; then
    t=0; LAST_HZ=$HZ
    read_hz
    [ $HZ = $LAST_HZ ] || [ "$DS" = Off ] || apply_bottom
  fi
  for f in "$D"/queue-*.txt; do
    [ -f "$f" ] || continue
    stop=0; err=0; store=0; store60=0; apply=0; job=; rate=; msg=fail
    while read -r op rest; do
      case "$op" in
        PROFILE)
          # Following B/T lines replace the saved profile instead of being sent now.
          store=1; : > "$PROF.tmp" ;;
        B|T)
          case "$rest" in ''|*[!0-9a-fA-Fx\ ]*) err=1; continue ;; esac
          if [ $store = 1 ]; then echo "$op $rest" >> "$PROF.tmp"
          elif [ "$op" = B ]; then echo "$rest" > "$B_TX" 2>/dev/null || err=1
          else echo "$rest" > "$T_TX" 2>/dev/null || err=1; fi ;;
        SOFT)
          if ! soft_ok "$rest"; then err=1
          elif [ $store = 1 ]; then echo "SOFT $rest" >> "$PROF.tmp"
          else msg=$(soft "$rest" 2>&1) || err=1; fi ;;
        60)
          # The Bottom's 60 Hz curve, to keep. All of its lines come in one file.
          case "$rest" in ''|*[!0-9a-fA-Fx\ ]*) err=1; continue ;; esac
          [ $store60 = 1 ] || { store60=1; : > "$CURVE60.tmp"; }
          echo "B $rest" >> "$CURVE60.tmp" ;;
        WATCH)
          case "$rest" in 0|1) echo "$rest" > "$WATCH" ;; *) err=1 ;; esac ;;
        APPLY) apply=1 ;;
        DTBO)
          case "$rest" in backup|stock|patched) job=dtbo_$rest ;; *) err=1 ;; esac ;;
        KEEP120)
          case "$rest" in 0|1) rate=rate_$rest ;; *) err=1 ;; esac ;;
        REFRESH) job=pixel_refresh ;;
        STOP) stop=1 ;;
        *) err=1 ;;
      esac
    done < "$f"
    [ $store = 0 ] || keep $err "$PROF"
    [ $store60 = 0 ] || keep $err "$CURVE60"
    # After the new curves are in place.
    if [ $apply = 1 ]; then apply_bottom; send_file "$PROF" T; send_soft B off; send_soft T off; fi
    if [ $err = 0 ] && [ -n "$job" ]; then msg=$($job 2>&1) || err=1; fi
    if [ $err = 0 ] && [ -n "$rate" ]; then $rate </dev/null >/dev/null 2>&1 || { err=1; msg="Android refused the refresh rate setting"; }; fi
    if [ $err = 1 ]; then e="${f%.txt}.err"; echo "$msg" > "$e"; chown $OWN "$e" 2>/dev/null; chmod 666 "$e"; fi
    rm -f "$f"
    fast=25
    if [ $stop = 1 ]; then rm -f "$D/alive" "$D/pid"; exit 0; fi
  done
  n=$((n + step))
  if [ $n -ge 50 ]; then
    n=0
    # Rename into place: the app must never read a half-written heartbeat.
    NOW=${EPOCHREALTIME%.*}
    echo "${NOW:-$(date +%s)}" > "$D/alive.tmp"; chown $OWN "$D/alive.tmp" 2>/dev/null; chmod 664 "$D/alive.tmp"
    mv -f "$D/alive.tmp" "$D/alive"
  fi
  if [ $fast -gt 0 ]; then fast=$((fast - 1)); step=1; pause 0.04; else step=5; pause 0.2; fi
done
