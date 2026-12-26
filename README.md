# Thor Rescreen - OLED Panel Controller

Color and gamma tuner for both AMOLED screens of the AYN Thor: Top (ICNA3520) and Bottom (CH13726A).

![Version](https://img.shields.io/badge/version-0.7-blue)
![License](https://img.shields.io/badge/license-MIT-green)
<a href="https://buymeacoffee.com/darklucario"><img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-FFDD00?logo=buymeacoffee&logoColor=black" alt="Buy Me a Coffee"></a>

![Thor Rescreen](docs/screenshot.png)

> This project was developed with AI assistance. Review results before relying on them, and report problems on the Issue Tracker.

Rescreen does three things:

- **Fixes the bottom screen at 120 Hz.** On stock firmware the bottom panel only shows about 63 frames a second. Switching it to true 120 Hz gives dark grays a green tint and makes the picture jump in brightness. Rescreen makes the switch and loads a curve that corrects both.
- **Tunes both screens.** Drag the red, green and blue curves, use the sliders, or match grays by eye. Touch and controller both work.
- **Works with or without root.** Without root it uses the Thor's own **Run script as Root** option.

## What's new in 0.7

| | 0.6 | 0.7 |
|---|---|---|
| Bottom at 60 Hz | Factory curve only, sliders greyed out | Its own curve, tuned like the others |
| A game drops the screens to 60 Hz | Factory curve, and the app had to stay alive | Your 60 Hz curve, even with the app closed |
| Stopping that drop | Not possible | **Keep 120 Hz in games**, in Settings |
| Editing | Sliders, with a preview of the curve | Drag the curve itself. The sliders are part of it and follow |
| Top screen | No High sliders | The same Low, Mid, High and White sliders as the Bottom |
| Saved curves | Save and load `.sh` files | Five profiles each for the Top, Bottom 120 Hz and Bottom 60 Hz |
| Comparing with factory | Reset, then start over | **Peek** shows the factory curve and brings yours back. **Undo** and **Redo** |
| Without root | A different script for nearly every button | One script, run once after each restart. Its text never changes with your curves |
| Curve scripts from Run script as Root | Didn't work: AYN's runner takes one row and keeps only its first 255 characters | Work: every script now fits its limits |
| Bake and Flash DTBO without root | Scripts you ran yourself | Straight from the app |
| Flashed DTBO | Your 120 Hz curve, factory 60 Hz | Both of your curves |

The full list is in the [release notes](release/README.md).

## Install

Copy [`release/ThorRescreen.apk`](release/ThorRescreen.apk) to the Thor and open it in a file explorer. Android may ask you to allow installs from there.

On a rooted Thor that is all. Without root:

1. Open the app once. **Bridge** shows these steps too.
2. Go to **Settings > Thor settings > Run script as Root** and run `Download/ThorRescreen/ThorRescreen_Start.sh`.
3. Do step 2 again after each restart, and once after updating from an older version.

If Thor settings is still open afterwards, swipe it away from recent apps: left open while the Thor sleeps, it can cause a [restart loop](docs/USER_GUIDE.md#restart-loop-cause-and-fix). That page also has the fix.

## Using it

**75 is the factory setting everywhere**, on both screens. Lower is darker, higher is brighter, from 1 to 100.

| Button | What it does |
|---|---|
| **Top / Bottom** | Picks the screen to edit |
| **120 Hz / 60 Hz** | Switches the bottom panel's mode, each with its own curve. Hold to send it again. On the Top this is **Apply** |
| **Undo / Redo** | Steps through your changes |
| **Stock** | Back to the factory curve. If you have baked a DTBO, it also offers to write the original back |
| **Peek** | Shows the factory curve until you tap again |
| **Profiles** | Saves and loads curves |
| **Nearest** | Picks which color a drag moves: the nearest line, one color, or all three |
| **Calibrate** | Matches grays by eye, step by step |
| **Bridge** | Shows whether the bridge is running and how to start it (without root) |
| **Settings** | Live apply, re-apply on wake, Keep 120 Hz in games, Bake and Flash DTBO, and more |

The [user guide](docs/USER_GUIDE.md) covers every control, including the controller buttons.

## The bridge

The panels lose their curves whenever the screens sleep. Without root, the script you run starts a small helper, the bridge, that:

- puts your curves back when the screens wake
- loads the right bottom curve when the display changes between 120 Hz and 60 Hz
- applies your edits live while you drag

It keeps working with the app closed. It accepts only panel data and a few fixed words from the app, never shell commands. With root, the app starts the same helper itself.

| Your curves after | Sleep | Restart |
|---|---|---|
| A profile script alone | lost | lost |
| With the bridge | kept | run the script again; automatic with root |
| Flashed DTBO (Bottom only) | kept | kept |

## Flashing the DTBO

This stores the bottom screen's two curves in the Thor's device tree, so they are there from startup without the bridge. **Settings > Bake DTBO** backs up the original and builds a patched image; **Flash DTBO** writes it. Restart to use it. To undo, use **Flash DTBO > Reflash Stock** and restart.

> **Flashing carries risk.** A bad or incompatible image can cause a bootloop or a blank screen. Only flash if your bootloader is unlocked and you know how to recover with fastboot. Copy `dtbo_stock.img` off the Thor first.

## How the 120 Hz fix works

The bottom panel normally keeps each frame in its own memory (`B9 11`), which gives neutral grays but limits it to about 63 Hz. Bypassing that memory (`B9 00`) lets all 120 frames through, but the factory gamma is calibrated for 60 Hz, hence the tint and the brightness jump. Rescreen bypasses it and writes a corrected curve into the panel's own gamma registers, so nothing has to be processed on the Thor's side.

| Screen | Panel | Interface | Points per color |
|---|---|---|---|
| Top | ICNA3520 | DSI-1 | 20 |
| Bottom, 3.92" 1080×1240 | ChipWealth CH13726A | DSI-2 | 34 |

Registers and factory curves for both panels are in [GAMMA_MAPPING.md](docs/GAMMA_MAPPING.md), and the measurements behind them in [DISPLAY_FINDINGS.md](docs/DISPLAY_FINDINGS.md).

## Tested

All 59 automated tests pass, and the main functions were checked on a non-rooted Thor, including a real DTBO flash and its undo. **Root mode hasn't been tested on a rooted Thor in this version.** Details: [TEST_RESULTS.md](docs/TEST_RESULTS.md).

## Where things are

| Folder | What it holds |
|---|---|
| [`android/`](android) | The app: Java sources, icons, and the root shell scripts it generates (`assets/scripts/`) |
| [`native/`](native) | Rust library behind the app (curves, panel packets, DTBO patching) and a small command-line tool |
| [`desktop/`](desktop) | Python live tuner over ADB, and DTBO baker |
| [`device-scripts/`](device-scripts) | Ready-made `.sh` files to run on the Thor |
| [`tools/`](tools) | Build and release scripts |
| [`docs/`](docs) | User guide, architecture, panel research, measured tap maps |
| [`release/`](release) | What the last release shipped |

`out/` (built files) is not in git.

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
