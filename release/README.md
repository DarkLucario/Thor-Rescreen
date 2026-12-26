# Thor Rescreen release 0.7

This release contains the Android app and helper tools for the AYN Thor display panels.

![Thor Rescreen](screenshot.png)

## What's new in 0.7

### New

- **60 Hz curve.** The bottom panel's 60 Hz mode can be tuned too. It has its own curve and undo, and is baked into the DTBO.
- **Profiles**, in the top-right corner: five for the Top, five for the Bottom at 120 Hz and five for the Bottom at 60 Hz. Each is also a script you can run without the app.
- **60 Hz without the app.** When the display drops to 60 Hz, the bridge loads your 60 Hz curve, and your 120 Hz curve again afterwards, even with the app closed or stopped.
- **Keep 120 Hz in games**, in Settings, stops games from dropping the screens to 60 Hz.
- **Peek** shows the factory curve while you edit. Tap again for yours.
- **Stock** puts everything back to factory and offers to write the original DTBO back. It replaces Reset, All to 75 and Fold.

### Improved

- **The sliders are part of the curve.** Drag a line and its slider follows, and the other way round. Your curves stay as they were; only the slider numbers change.
- **Even slider steps on both panels.** 75 is factory everywhere, and a step means the same on the Top and the Bottom.
- **One bridge script, and it never changes with your curves.** The app no longer writes a script for every button; Bake and Flash DTBO go through the bridge.
- **Every script follows the limits of AYN's runner**: one row, under 1024 characters, with its command in the first 255. The app won't write one that doesn't.

### Changed

- The color selector is on the right, the sliders are always shown, and Copy ratio is gone.
- Settings has Bake DTBO and Flash DTBO, and its button is Android's gear.
- `apply_120hz_fix.sh` now has the curve a new install starts with. The one in 0.6 was an older, darker one near black.

### Fixed

- **Curve scripts now work from Run script as Root.** AYN's runner takes one row and cuts it off after 255 characters, so saved curve scripts and the three ready-made ones in 0.6 didn't work there.
- Both screens get their curves back after sleep, also when one wakes late or alone.
- Calibrated and dragged curves are now the ones that come back after sleep and reboot.
- The 60 Hz mode is kept when the display changes rate.
- Saving survives Android closing the app during the file picker.
- The desktop tuner no longer replaces its stock DTBO backup with a patched one.
- A script holding curves for both screens loads correctly. They share register numbers.

### Panel information

- `GAMMA_MAPPING.md` now covers **both panels**: registers, packing and factory curves, and how to read the current refresh rate.
- `DISPLAY_FINDINGS.md` and `tapmaps/` are new here: which gray each point controls, the measurements behind it, and the display processor's finer gamma table.

### Tests

All 59 automated tests pass. `TEST_RESULTS.md` lists them, the checks on a Thor, and **what hasn't been tested**, such as root mode.

## Updating

Without root, run `ThorRescreen_Start.sh` once after updating, so the new bridge takes over.

Earlier versions made more scripts in `Download/ThorRescreen/` (`Init_120Hz`, `Restore_60Hz`, `Apply_...`, `Dim_On`, `Dim_Off`, `Stop`, `DTBO_...`). They are no longer used, and you can delete them. Curve scripts you saved yourself still open with **Profiles > Other file**; save them as a profile to get one that runs by hand.

## Files

- `ThorRescreen.apk` — app for editing the top and bottom panel color curves.
- `ThorRescreen_Fix_Bootloop.sh` — recovery script for the AYN Thor settings usage-stats restart loop.
- `New120hzCurve.sh` — new 120 Hz color curve for the bottom panel. Open it with Profiles > Other file, or run it from Run script as Root.
- `apply_120hz_fix.sh` — applies the calibrated 120 Hz profile to the bottom panel.
- `restore_60hz.sh` — restores the bottom panel's stock 60 Hz profile.
- `live_tuner.py` — desktop live tuner with `.sh` profile save/load.
- `dtbo_baker.py` — DTBO image patching support.
- `GAMMA_MAPPING.md` — register and gamma curve reference for both panels.
- `DISPLAY_FINDINGS.md`, `tapmaps/` — how the panels were measured, and which gray each point controls.
- `TEST_RESULTS.md` — what was tested, and what wasn't.
- `LICENSE` — MIT license.

## Install

Copy `ThorRescreen.apk` to the device, open it in an Android file explorer, and install it. Android may ask you to allow installs from that file explorer.

## Requirements

On a non-rooted Thor, the app uses **Settings > Thor settings > Run script as Root**: open the app once, then run `Download/ThorRescreen/ThorRescreen_Start.sh` from that menu once after each boot. On a rooted Thor, the app uses `su`. The curve scripts run from Run script as Root too: put them in `Download`, or in a folder in it, and **keep their names**, because each reads its curve from its own file. The desktop tuner needs root with ADB. The desktop tuner requires Python 3 and Tkinter.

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
