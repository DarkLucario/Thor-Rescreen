## Runs detached after the bridge script, and after a profile script (which looks for the copy in
## /data/local/tmp): brings Thor Rescreen back, then closes Thor settings.
##
## Left open in the background, the Thor settings screen can get stuck switching between resumed and
## paused (100+ times a second) while the Thor sleeps. Android logs every switch, and within hours the
## log is big enough that system_server runs out of memory and restarts in a loop. Thor settings is a
## persistent app, so force-stop leaves its screen open; removing its task closes it.
#!/system/bin/sh
# Thor Rescreen: return to the app, then close Thor settings.
L=/data/local/tmp/thor_handback.log
echo "$(date) pid=$$ $(id)" > "$L"; chmod 644 "$L"
note() { echo "$(date +%T) $*" >> "$L"; }
# Output is captured, not redirected to the log: system_server may refuse a file it cannot open.
run() { out=$("$@" 2>&1 </dev/null); rc=$?; note "rc=$rc $* : $out"; }
tasks() { dumpsys activity activities 2>/dev/null | grep "Hist .*com.odin.settings/" | sed -n 's/.* t\([0-9][0-9]*\).*/\1/p' | sort -u; }
note "context $(cat /proc/self/attr/current 2>/dev/null | tr -d '\000')"
echo $$ 2>/dev/null > /sys/fs/cgroup/cgroup.procs; note "cgroup rc=$?"
echo $$ 2>/dev/null > /acct/cgroup.procs; note "acct rc=$?"
sleep 2
note "open tasks before: $(tasks | tr '\n' ' ')"
run am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n com.thor.fix120hz/.MainActivity
sleep 1
for try in 1 2 3; do
  for t in $(tasks); do run am stack remove "$t"; done
  sleep 1
  left=$(tasks | tr '\n' ' '); note "open tasks after: $left"
  [ -z "$left" ] && break
done
note done
