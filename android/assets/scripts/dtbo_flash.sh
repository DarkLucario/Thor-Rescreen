## WRITES A BOOT PARTITION. Flashes dtbo_stock.img or dtbo_patched.img from the app folder.
## Both root and non-root mode use this file. Every check must stay above the "dd" line.
@FIND_APP_DIR@
IMG="$APPDIR/@IMAGE@"
SLOT=$(getprop ro.boot.slot_suffix)
PART=/dev/block/bootdevice/by-name/dtbo$SLOT
## Restoring the original image is safe on a locked bootloader; a modified one will not verify.
##if PATCHED
if [ "$(getprop ro.boot.flash.locked)" = 1 ] || [ "$(getprop ro.boot.vbmeta.device_state)" = locked ]; then
  echo "The bootloader is locked: a patched DTBO could stop the Thor from booting. Aborted."; exit 1
fi
##end
[ -f "$IMG" ] || { echo "Missing $IMG"; exit 1; }
[ -e "$PART" ] || { echo "Partition not found: $PART"; exit 1; }
MAGIC=$(head -c 4 "$IMG" | od -An -tx1 | tr -d ' \n')
[ "$MAGIC" = "d7b7ab1e" ] || { echo "Not a DTBO image (magic $MAGIC). Aborted."; exit 1; }
if [ -f "$APPDIR/dtbo_slot.txt" ]; then
  BSLOT=$(cat "$APPDIR/dtbo_slot.txt")
  [ "$BSLOT" = "$SLOT" ] || { echo "Backup was taken from slot '$BSLOT' but the active slot is '$SLOT'. Aborted."; exit 1; }
## Older root-mode versions saved no slot. They can still go back to stock.
##if PATCHED
else
  echo "The backup's slot is unknown. Run Bake DTBO again. Aborted."; exit 1
##end
fi
ISZ=$(stat -c %s "$IMG")
PSZ=$(blockdev --getsize64 "$PART" 2>/dev/null)
case "$PSZ" in ''|*[!0-9]*) echo "Could not read partition size. Aborted."; exit 1 ;; esac
[ "$ISZ" -le "$PSZ" ] || { echo "Image ($ISZ) larger than partition ($PSZ). Aborted."; exit 1; }
dd if="$IMG" of="$PART" 2>/dev/null && sync || { echo "dd failed. Do not reboot; flash again."; exit 1; }
head -c "$ISZ" "$PART" | cmp -s - "$IMG" || { echo "The partition does not match the image. Do not reboot; flash again."; exit 1; }
echo "Thor Rescreen: flashed @IMAGE@ to dtbo$SLOT. Reboot to apply."
