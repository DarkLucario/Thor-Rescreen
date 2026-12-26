# Thor Rescreen release 0.8

This release contains the Android app and helper tools for the AYN Thor display panels.

![Thor Rescreen](../docs/screenshot.png)

## What's new in 0.8

### New

- **Software editor.** Each screen has a second curve, edited the same way and live, that reaches every gray, including the Top's brightest ones. The app opens with it; the **Software** button in the top-right corner switches to the panel's own curve. It has its own five profiles per screen.
- **Picture sliders**: brightness, contrast, color, hue and sharpness for each screen, on the display chip itself. 50 is AYN's setting. Sharpness is experimental: the display service takes it, but its effect hasn't been judged by eye.
- **Refresh** runs AYN's own OLED pixel refresh whenever you want.
- **Controller:** LB/RB go along the curve's points, LT and RT both swap the screens, X changes the color, holding Y moves 5 at a time, and B jumps from the curve or a slider to the toolbar.

### Improved

- **Every slider goes from 0 to 100.** 0 is the darkest that gray can go and 100 the brightest, so nothing jumps back, sticks or needs a limit mark. Factory is 75 on the panel's curve and 100 on the software curve. Your saved curves stay exactly as they were; only the slider numbers can differ.
- **Calibrate** changes only the grays of the level you're on, no longer gets stuck at the panel's limit or between two steps, and works on software curves.
- **Smoother dragging without root.** The bridge follows edits up to 25 times a second instead of 5.
- **Top screen:** Low now changes something at every few steps. The White sliders are gone from its panel curve: they changed nothing visible. All and Contrast use Low, Mid and High there.
- **Stock only resets what you're editing.** Only **Settings > Flash DTBO** flashes anything, and it says what each choice does: **Flash my curve** or **Flash stock curve**.
- **More room:** Android's status bar and swipe-up bar are hidden while the app is open. Swipe in from the top or bottom edge to show them.
- **Nearest** is on the left, and the curve no longer lights up when it has focus.
- The [project README](https://github.com/DarkLucario/Thor-Rescreen#bake-back-up-and-flash) explains baking, the backup and flashing step by step.

### For developers

- The app's code is in four packages (`curve`, `ui`, `control`, `access`) and its tests in four classes, by subject. Code that existed twice was merged.
- `release/` holds only the APK and these notes. `tools/make_release.ps1` collects the rest in `out/release/`.

## What's new in 0.7

### New

- **60 Hz curve.** The bottom panel's 60 Hz mode can be tuned too. It has its own curve and undo, and is baked into the DTBO.
- **Profiles**: five for the Top, five for the Bottom at 120 Hz and five for the Bottom at 60 Hz. Each is also a script you can run without the app.
- **60 Hz without the app.** When the display drops to 60 Hz, the bridge loads your 60 Hz curve, and your 120 Hz curve again afterwards, even with the app closed or stopped.
- **Keep 120 Hz in games**, in Settings, stops games from dropping the screens to 60 Hz.
- **Peek** shows the factory curve while you edit. Tap again for yours.
- **Stock** puts the curve back to factory. It replaces Reset, All to 75 and Fold.

### Improved

- **The sliders are part of the curve.** Drag a line and its slider follows, and the other way round. Your curves stay as they were; only the slider numbers change.
- **Even slider steps on both panels.** 75 is factory on both.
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

All 72 automated tests pass. `TEST_RESULTS.md` lists them, the checks on a Thor, and **what hasn't been tested**, such as root mode.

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
