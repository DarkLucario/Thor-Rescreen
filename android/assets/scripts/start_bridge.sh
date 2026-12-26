## Starts the bridge, or replaces a running one. Nothing here depends on the user's curves, so this script
## only changes with an app update: the curves are in saved.txt, which the app keeps up to date.
## Root writes the daemon to /data/local/tmp, so the app can never change what runs as root.
@FIND_APP_DIR@
BR="$APPDIR/bridge"
mkdir -p "$BR"; chown $OWNER "$BR" 2>/dev/null
@STOP_OLD_BRIDGE@
# The bridge reads the curves like any other message from the app, and accepts only panel data.
rm -f "$BR"/queue-*
[ ! -f "$BR/saved.txt" ] || cp "$BR/saved.txt" "$BR/queue-0.txt"
##if APPLY_NOW
echo APPLY >> "$BR/queue-0.txt"
##end
## The helper for software curves comes from the installed app, where only Android can write.
COLOR=/data/local/tmp/thor_rescreen_color
APK=$(pm path com.thor.fix120hz </dev/null 2>/dev/null | head -n 1); APK="${APK#package:}"
rm -f "$COLOR"
cp "${APK%/*}/lib/arm64/libthor_color.so" "$COLOR" 2>/dev/null && chmod 700 "$COLOR"
DAEMON=/data/local/tmp/thor_rescreen_bridge.sh
cat > "$DAEMON" <<'THOR_BRIDGE_EOF'
@BRIDGE_DAEMON@
THOR_BRIDGE_EOF
chmod 700 "$DAEMON"
if command -v setsid >/dev/null 2>&1; then
  setsid sh "$DAEMON" "$BR" </dev/null >/dev/null 2>&1 &
else
  nohup sh "$DAEMON" "$BR" </dev/null >/dev/null 2>&1 &
fi
for i in 1 2 3 4 5; do sleep 1; [ ! -f "$BR/alive" ] || break; done
if [ -f "$BR/alive" ]; then echo "Thor Rescreen: bridge running. Return to the app.";
else echo "Thor Rescreen: bridge did not start"; exit 1; fi
