[ -d /data/system_ce/0/usagestats/daily ] && mv /data/system_ce/0/usagestats/daily /data/system_ce/0/usagestats_daily.bak-$(date +%Y%m%d-%H%M%S); am force-stop com.odin.settings; sync; reboot
