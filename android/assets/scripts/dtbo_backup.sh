## Copies the active DTBO partition to dtbo_dump.img. It never touches dtbo_stock.img: the partition may
## already be patched, so the app checks the dump before keeping it as the stock backup.
@FIND_APP_DIR@
SLOT=$(getprop ro.boot.slot_suffix)
PART=/dev/block/bootdevice/by-name/dtbo$SLOT
OUT="$APPDIR/dtbo_dump.img"
[ -e "$PART" ] || { echo "Partition not found: $PART"; exit 1; }
rm -f "$OUT"
dd if="$PART" of="$OUT.tmp" 2>/dev/null || { echo "dd failed"; rm -f "$OUT.tmp"; exit 1; }
cmp -s "$PART" "$OUT.tmp" || { echo "Copy does not match the partition"; rm -f "$OUT.tmp"; exit 1; }
echo "$SLOT" > "$APPDIR/dtbo_dump_slot.txt"
chown $OWNER "$OUT.tmp" "$APPDIR/dtbo_dump_slot.txt"
chmod 660 "$OUT.tmp" "$APPDIR/dtbo_dump_slot.txt"
mv -f "$OUT.tmp" "$OUT" || exit 1
echo "Thor Rescreen: copied dtbo$SLOT ($(stat -c %s "$OUT") bytes)"
