# Thor Rescreen release 0.5

This release contains the Android app and helper tools for the AYN Thor display panels.

## What's new in 0.5

- Works without root, using AYN's own **Run script as Root** option. Run one start script after each boot for live control.
- Remembers both panels' sliders, loaded curves and the live apply setting after a restart.
- Load Saved applies the profile right away, and no longer crashes.
- Saved `.sh` profiles also work when run through AYN's option.
- Auto re-apply on screen wake keeps working if Android restarts the background service.

## Files

- `ThorRescreen.apk` — app for editing the top and bottom panel color curves.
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
