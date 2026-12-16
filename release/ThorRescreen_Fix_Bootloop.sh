#!/system/bin/sh
# Thor Rescreen - recovery for the usage-stats restart loop (Android restarts every ~30 s).
# Run from: Settings > Thor settings > Run script as Root, right after the Thor boots.
# Renames (does not delete) the oversized daily usage history, then reboots. Android rebuilds it.
# Only detailed screen-time history is lost; apps, games and saves are not touched.
# Each line is a complete command, because Run script as Root runs lines one at a time.
[ -d /data/system/usagestats/0/daily ] && mv /data/system/usagestats/0/daily /data/system/usagestats/0/daily.bak-$(date +%Y%m%d-%H%M%S)
am force-stop com.odin.settings
sync
reboot
