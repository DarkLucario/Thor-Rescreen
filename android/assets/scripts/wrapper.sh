## Goes around the bridge script, which the user runs from Thor settings > Run script as Root.
##
## The body runs in a subshell so an early "exit" still reaches the hand-back below. AYN's runner
## reads one line of output, then closes the pipe and waits. Without the trap, the next echo kills
## the script (SIGPIPE) before it gets there.
#!/system/bin/sh
# Thor Rescreen - bridge
# Run from: @RUN_HINT@
trap '' PIPE
(
@BODY@
)
RC=$?
# Close Thor settings (left open, it can flood usage stats and crash Android).
echo "Thor Rescreen: closing Thor settings and returning to the app"
cat > /data/local/tmp/thor_handback.sh <<'THOR_HANDBACK_EOF'
@RETURN_TO_APP@
THOR_HANDBACK_EOF
chmod 700 /data/local/tmp/thor_handback.sh
if command -v setsid >/dev/null 2>&1; then
  setsid sh /data/local/tmp/thor_handback.sh </dev/null >/dev/null 2>&1 &
else
  nohup sh /data/local/tmp/thor_handback.sh </dev/null >/dev/null 2>&1 &
fi
## Gives the detached script time to leave the runner's cgroup.
sleep 1
exit $RC
