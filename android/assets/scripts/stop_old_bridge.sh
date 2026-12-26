## Shared: stops a running bridge, if there is one. Needs BR (the bridge folder).
if [ -f "$BR/pid" ]; then
  OLD=$(cat "$BR/pid")
  if [ -n "$OLD" ] && tr '\0' ' ' < /proc/$OLD/cmdline 2>/dev/null | grep -q thor_rescreen_bridge; then
    kill $OLD 2>/dev/null
  fi
  rm -f "$BR/pid" "$BR/alive"
fi
