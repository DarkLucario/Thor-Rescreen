# Thor Rescreen release 0.6

This release contains the Android app and helper tools for the AYN Thor display panels.

## What's new in 0.6

- Simplified layout: pinned gamma curve and header (Panel toggle, 120 Hz / 60 Hz toggle or Apply Top, Settings page), vertical sliders (Master Bright/Contrast, White, Red, Green, Blue), and Dim Mode removed.
- Non-root bridge handles sleep/wake re-apply and 60 Hz refresh switches directly, and starts without handing back through Thor settings.
- Non-root scripts automatically close Thor settings afterwards to prevent AYN's usage-stats bootloop, and `ThorRescreen_Fix_Bootloop.sh` is included for recovery if needed.

## Files

- `ThorRescreen.apk` — app for editing the top and bottom panel color curves.
- `ThorRescreen_Fix_Bootloop.sh` — recovery script for the AYN Thor settings usage-stats restart loop.
- `New120hzCurve.sh` — new 120 Hz color curve for the bottom panel. Open it with Load Saved, or run it from Run script as Root.
- `apply_120hz_fix.sh` — applies the calibrated 120 Hz profile to the bottom panel.
- `restore_60hz.sh` — restores the bottom panel's stock 60 Hz profile.
- `live_tuner.py` — desktop live tuner with `.sh` profile save/load.
- `dtbo_baker.py` — DTBO image patching support.
- `GAMMA_MAPPING.md` — bottom panel register and gamma curve reference.
- `LICENSE` — MIT license.

## Install

Copy `ThorRescreen.apk` to the device, open it in an Android file explorer, and install it. Android may ask you to allow installs from that file explorer.

## Requirements

On a non-rooted Thor, the app uses **Settings > Thor settings > Run script as Root**: tap Make Start Script in the app, then run `Download/ThorRescreen/ThorRescreen_Start.sh` from that menu once after each boot. On a rooted Thor, the app uses `su`. `apply_120hz_fix.sh`, `restore_60hz.sh` and the desktop tuner need root with ADB. Save and Load `.sh` profiles use Android's system file picker, so profiles can be stored in shared folders such as Downloads and opened with regular file explorers. The desktop tuner requires Python 3 and Tkinter.

## Apply the bottom panel profile with ADB

```powershell
adb push apply_120hz_fix.sh /data/local/tmp/apply_120hz_fix.sh
adb shell "su -c 'sh /data/local/tmp/apply_120hz_fix.sh'"
```

To restore stock 60 Hz:

```powershell
adb push restore_60hz.sh /data/local/tmp/restore_60hz.sh
adb shell "su -c 'sh /data/local/tmp/restore_60hz.sh'"
```

Script changes are in memory and may reset after reboot or screen sleep/wake.
