# Thor Rescreen - OLED Panel Controller

Color and gamma tuner for both AMOLED screens of the AYN Thor: Top (ICNA3520) and Bottom (CH13726A).

![Version](https://img.shields.io/badge/version-0.8-blue)
![License](https://img.shields.io/badge/license-MIT-green)
<a href="https://buymeacoffee.com/darklucario"><img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-FFDD00?logo=buymeacoffee&logoColor=black" alt="Buy Me a Coffee"></a>

![Thor Rescreen](docs/screenshot.png)

> This project was developed with AI assistance. Review results before relying on them, and report problems on the Issue Tracker.

Rescreen does four things:

- **Fixes the bottom screen at 120 Hz.** On stock firmware the bottom panel only shows about 63 frames a second. Switching it to true 120 Hz gives dark grays a green tint and makes the picture jump in brightness. Rescreen makes the switch and loads a curve that corrects both.
- **Tunes both screens.** Drag the red, green and blue curves, use the sliders, or match grays by eye. Touch and controller both work.
- **Adds a software editor to each screen**: a second curve that reaches every gray, plus brightness, contrast, color, hue and sharpness. Live, without a restart.
- **Works with or without root.** Without root it uses the Thor's own **Run script as Root** option.

## What's new in 0.8

| | 0.7 | 0.8 |
|---|---|---|
| What the app edits | The panels' own curves | Those, and a software curve per screen that reaches every gray, including the Top's brightest |
| Picture | Contrast, made with the curve | Brightness, contrast, color, hue and sharpness sliders for each screen, on the display chip itself |
| Sliders | 1 to 100, and some jumped back at the panel's limit | 0 to 100 everywhere: 0 is the darkest that gray can go, 100 the brightest |
| Calibrate | A later level could undo an earlier one | Each level changes only its own grays, and it ends by itself |
| Dragging without root | 5 updates a second | Up to 25 |
| Controller | D-pad and A | Also LB/RB for points, LT or RT to swap screens, X for the color, Y for bigger steps, B for the toolbar |
| Pixel refresh | In the Thor's own settings | **Refresh** button |
| **Stock** | Could offer to flash the original DTBO | Only resets what you're editing |

The full list is in the [release notes](release/README.md).

## Install

Copy [`release/ThorRescreen.apk`](release/ThorRescreen.apk) to the Thor and open it in a file explorer. Android may ask you to allow installs from there.

On a rooted Thor that is all. Without root:

1. Open the app once. **Bridge** shows these steps too.
2. Go to **Settings > Thor settings > Run script as Root** and run `Download/ThorRescreen/ThorRescreen_Start.sh`.
3. Do step 2 again after each restart, and once after updating from an older version.

If Thor settings is still open afterwards, swipe it away from recent apps: left open while the Thor sleeps, it can cause a [restart loop](docs/USER_GUIDE.md#restart-loop-cause-and-fix). That page also has the fix.

## Using it

Every slider goes from 0 to 100, and a small tick marks the factory setting: 75 on the panel's curve, 100 on the software curve, 50 on the picture sliders.

| Button | What it does |
|---|---|
| **Top / Bottom** | Picks the screen to edit |
| **120 Hz / 60 Hz** | Switches the bottom panel's mode, each with its own curve. Hold to send it again. On the Top this is **Apply** |
| **Nearest** | Picks which color a drag moves: the nearest line, one color, or all three |
| **Undo / Redo** | Steps through your changes |
| **Stock** | Back to the factory curve. It never flashes anything; **Undo** brings your curve back |
| **Peek** | Shows the factory curve until you tap again |
| **Software / Panel** | Picks what to edit: the software curve and picture sliders, which the app opens with, or the panel's own curve |
| **Profiles** | Saves and loads curves |
| **Calibrate** | Matches grays by eye, step by step |
| **Refresh** | Runs AYN's own OLED pixel refresh now: 9 seconds on both screens, tap to end it |
| **Bridge** | Shows whether the bridge is running and how to start it (without root) |
| **Settings** | Live apply, re-apply on wake, Keep 120 Hz in games, Bake and Flash DTBO, and more |

The [user guide](docs/USER_GUIDE.md) covers every control, including the controller buttons.

## The bridge

The panels lose their curves whenever the screens sleep. Without root, the script you run starts a small helper, the bridge, that:

- puts your curves back when the screens wake
- loads the right bottom curve when the display changes between 120 Hz and 60 Hz
- applies your edits live while you drag

It keeps working with the app closed. It accepts only curves and a few fixed words from the app, never shell commands. With root, the app starts the same helper itself.

| Your curves after | Sleep | Restart |
|---|---|---|
| A profile script alone | lost | lost |
| With the bridge | kept | run the script again; automatic with root |
| Flashed DTBO (Bottom only) | kept | kept |

## Bake, back up and flash

**You don't need this to use Rescreen.** With the bridge or root, your curves already work. Flashing builds the bottom screen's two curves into the Thor itself, so they are there from startup and after sleep, with no app or bridge. The Top's curve and the software curves can't be flashed.

The curves go into the **DTBO**, a small partition that tells the Thor how to start its screens. Three things in the app deal with it:

| | What it does | Changes the Thor? |
|---|---|---|
| **Bake DTBO** | Backs up your original DTBO, then builds a patched copy holding your current 120 Hz and 60 Hz curves | No, it only makes files |
| **Flash DTBO > Flash my curve** | Writes the patched copy from your last bake | **Yes**, after a restart |
| **Flash DTBO > Flash stock curve** | Writes your original DTBO back, with the factory curve | **Yes**, after a restart |

The **Stock** button is not part of this. It only resets the curve you are editing.

> **Flashing carries risk.** A bad or incompatible image can cause a bootloop or a blank screen. Only flash if your bootloader is unlocked and you know how to recover with fastboot.

### Flash your curves

1. Without root, make sure the bridge is running. Switch the app to the **Bottom** screen, because the two DTBO buttons are hidden for the Top.
2. Tap **Software** so it reads **Panel**, and set up your 120 Hz and 60 Hz curves.
3. Tap **Settings > Bake DTBO** and wait for "OK".
4. Copy the backup to a PC (see below).
5. Tap **Settings > Flash DTBO > Flash my curve**, wait for the message that it is flashed, then restart.

If you change your curves later, bake and flash again. A flashed curve doesn't follow your edits.

### Your backup

**Bake DTBO makes it for you**, and the app won't flash without it. Editing curves doesn't touch the DTBO, so that makes no backup. The file is on the Thor:

`Android/data/com.thor.fix120hz/files/dtbo_stock.img`

**Copy it to a PC before you flash.** You need it there if the Thor doesn't start, and uninstalling Rescreen deletes the one on the Thor. With USB debugging on:

```
adb pull /sdcard/Android/data/com.thor.fix120hz/files/dtbo_stock.img
adb shell getprop ro.boot.slot_suffix
```

The second command shows which slot the Thor uses, `_a` or `_b`. Write it down.

Baking again is safe: a DTBO that is already patched never replaces your original backup.

### Go back to stock

Tap **Settings > Flash DTBO > Flash stock curve**, then restart. Your own curve stays in the app, and the bridge or root mode still loads it. Tap **Stock** as well if you want the factory curve there too.

### If the Thor doesn't start

Start it in fastboot mode, connect it to the PC and write your backup back, using the slot you wrote down:

```
fastboot flash dtbo_b dtbo_stock.img
fastboot reboot
```

Use `dtbo_a` instead if your slot was `_a`. This recovery step hasn't been tested; flashing and going back to stock from the app have.

Before writing, the app checks that the file is a real DTBO image that fits, that the backup came from the slot in use and, for your own curve, that the bootloader is unlocked. Afterwards it reads the partition back and compares it. If it ever says **"Do not reboot"**, don't restart: flash again first.

## How the 120 Hz fix works

The bottom panel normally keeps each frame in its own memory (`B9 11`), which gives neutral grays but limits it to about 63 Hz. Bypassing that memory (`B9 00`) lets all 120 frames through, but the factory gamma is calibrated for 60 Hz, hence the tint and the brightness jump. Rescreen bypasses it and writes a corrected curve into the panel's own gamma registers, so nothing has to be processed on the Thor's side.

| Screen | Panel | Interface | Points per color |
|---|---|---|---|
| Top | ICNA3520 | DSI-1 | 20 |
| Bottom, 3.92" 1080×1240 | ChipWealth CH13726A | DSI-2 | 34 |

Registers and factory curves for both panels are in [GAMMA_MAPPING.md](docs/GAMMA_MAPPING.md), and the measurements behind them in [DISPLAY_FINDINGS.md](docs/DISPLAY_FINDINGS.md).

## Tested

All 72 automated tests pass, and the main functions were checked on a non-rooted Thor, including a real DTBO flash and its undo. **Root mode hasn't been tested on a rooted Thor in this version.** Details: [TEST_RESULTS.md](docs/TEST_RESULTS.md).

## Where things are

| Folder | What it holds |
|---|---|
| [`android/`](android) | The app: Java sources in four packages (`curve`, `ui`, `control`, `access`), icons, the root script templates (`assets/scripts/`) and the tests |
| [`native/`](native) | Rust library behind the app (curves, panel packets, DTBO patching) and a small command-line tool |
| [`desktop/`](desktop) | Python live tuner over ADB, and DTBO baker |
| [`device-scripts/`](device-scripts) | Ready-made `.sh` files to run on the Thor |
| [`tools/`](tools) | Build and release scripts |
| [`docs/`](docs) | User guide, architecture, panel research, measured tap maps |
| [`release/`](release) | The current APK and its release notes |

`out/` holds built files and is not in git; `tools/make_release.ps1` collects a full release there.

## Working on it

Start with [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): how the parts fit together, where to change what, and what must not change. To build and test:

```powershell
powershell -ExecutionPolicy Bypass -File tools/test.ps1
```

```powershell
powershell -ExecutionPolicy Bypass -File tools/build_apk.ps1
```

[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) covers setup, signing and releases.

## License

MIT, see [LICENSE](LICENSE).
