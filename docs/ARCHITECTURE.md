# Architecture

Rescreen changes how bright each gray is by writing gamma registers inside the display panels. It sends MIPI-DSI packets through two kernel debug files that only root can write:

```
/sys/kernel/debug/dri/0/DSI-1/tx_cmd   Top     ICNA3520
/sys/kernel/debug/dri/0/DSI-2/tx_cmd   Bottom  CH13726A
```

Each screen also has a **software layer** in the display chip, applied before the picture reaches the panel: a curve (a table) and the picture controls (brightness, contrast, color, hue, sharpness). The helper program `libthor_color.so` (really `native/src/bin/thor_color.rs`) sets it by asking Android's display service through Qualcomm's own library, as root.

## From a drag to the panel

```
CurveView / VSlider      touch and D-pad
      |
CurveEditor, SliderDrawer
      |
Panel                    curve maths, undo          --- NativeLib ---  native/src
      |                                                 curves, packets, DTBO
PanelControl             what to send, and how
      |
      +-- root ----------------  RootShell      one su session
      +-- non-root, bridge on -  ScriptBridge   file queue -> bridge_daemon.sh (root)
      +-- non-root, no bridge -  nothing is sent; the app explains how to start it
```

Every panel write goes through `PanelControl.run`, except the two test tools (Tap Finder and gray calibration), which need `RootShell.exec` directly because they write continuously. In non-root mode `RootShell.exec` forwards to the bridge.

## Where to change what

App code is in `android/src/com/thor/fix120hz/`:

| Package | |
|---|---|
| (top) | What Android starts by name: `MainActivity`, `RescreenService`, `BootReceiver` |
| `curve` | The numbers, with no Android UI: `Panel`, `Calibration`, and `NativeLib` for the Rust library |
| `ui` | The graph, the sliders, the options page and the two test screens |
| `control` | What gets sent and saved: `PanelControl`, `ProfileFiles`, `DtboTools`, `Prefs` |
| `access` | The way to root: `RootShell` (su), `ScriptBridge`, and the scripts (`RootScripts`, `ScriptFiles`) |

`MainActivity` creates the parts and holds them; they reach each other through it. Only what another package uses is `public`.

| To change | Look in |
|---|---|
| Screen layout, buttons, controller keys | `MainActivity` |
| Colors, button style | `Widgets` |
| Graph drawing and touch | `CurveView` |
| What a drag, undo or Stock does | `CurveEditor`; the maths is in `Panel`. None of it may touch the DTBO: only Flash DTBO in Settings does |
| Sliders | `SliderDrawer` (layout), `VSlider` (one slider), `Panel.slider` / `Panel.moveSlider` (where one stands, what it moves), `slider_weights` in `native/src/sliders.rs` (its reach) |
| Options page | `SettingsPage` |
| Saved settings | `Prefs`; curves in `Panel.save` / `Panel.load` |
| Applying, Peek, wake re-apply, starting the bridge | `PanelControl` |
| Background service | `RescreenService` |
| Start at boot (root mode) | `BootReceiver`, `RescreenService.applyAfterBoot` |
| Scripts that run as root | `android/assets/scripts/*.sh`, filled in by `RootScripts` |
| Software curve and picture controls | `Panel.software`, `PanelControl.curveCommand`, `native/src/software.rs` (their numbers), `native/src/bin/thor_color.rs` (sets them) |
| Profiles | `ProfileFiles`; the script text is `RootScripts.profile` |
| Bake / flash DTBO | `DtboTools`, `native/src/dtbo.rs`, `dtbo_backup.sh`, `dtbo_flash.sh` |
| Factory curves, registers, packets | `native/src/bottom_panel.rs`, `top_panel.rs`, `dsi.rs` |
| Which gray each point controls | `BOTTOM_GRAYS` / `TOP_GRAYS` in `native/src/sliders.rs`, from `docs/tapmaps/` |
| The 120 Hz fix | `FIX_SLIDERS` in `native/src/sliders.rs` |
| Gray calibration | `Calibration` (the steps), `GrayCal` (its screen) |
| Tap Finder | `TapFinder`; it and `GrayCal` share `PatchScreen` |

## Curves

A curve is one array: red, green, blue back to back, each from black to white, in register values.

| | Bottom | Top |
|---|---|---|
| Points per color | 34 | 20 |
| Range | 0-1023 | 0-2047 |
| Brighter means | higher | **lower** |

The app holds five `Panel`s: the Top, the Bottom at 120 Hz, the Bottom at 60 Hz, and a software curve for each screen. The software ones have the Bottom's points and range on both screens, so ask `Panel.inverted`, not `top`, whether lower is brighter. `MainActivity.panel()` is the one being edited.

Values rise from black to white on both. The code hides the reversed Top, and the panels' limits, with **levels**: 0 is the darkest and 100 the brightest a point can be set to, up is brighter, and `Panel.factory` is 75, or 100 for software. Do UI work in levels (`Panel.level`, `Panel.value`) and leave register values to `Panel` and the Rust code.

The curve is the only setting. A slider stores nothing: `Panel.sliders()` reads all of them from the curve, and `moveSlider` changes the curve so that the slider reads the new value. Call `pushUndo` before any change, and `grabSlider` when a slider move begins. `hasSlider` says which sliders a curve has: the Top's panel has no White, and software has the picture controls instead of All and Contrast. `Panel` also keeps the curve before rounding (`fine`), so a slider keeps its exact number where one register step is more than one level.

The Rust `TuneParams` maths, used by the command-line tool and the desktop tuner, builds a curve from slider values instead. From the factory curve, both give the Bottom the same result.

Points that would cross are pulled together by a best fit (`make_rising` in Rust, `makeRising` in Java; keep the two the same).

## Root scripts

The files in `android/assets/scripts/` are templates with three rules: `##` lines are notes and are left out, `##if NAME` ... `##end` keeps lines only if NAME has a value, and `@NAME@` is filled in. An unknown name throws.

| File | |
|---|---|
| `wrapper.sh` | Around the bridge script; afterwards it starts `return_to_app.sh` |
| `start_bridge.sh` | Starts the bridge. Holds no curves: those are in `bridge/saved.txt`, which `ScriptBridge.save` writes and the bridge reads like any other message |
| `bridge_daemon.sh` | The bridge itself. Protocol: see `ScriptBridge`. Its loop runs 5 times a second, 25 just after a message, so keep it to shell builtins |
| `RootScripts.keep120` | Not a file: the one line behind *Keep 120 Hz in games*. Built into the bridge as the words `KEEP120 0` and `1`; root mode runs the same line through su. Android stores the setting, so the app keeps no copy and always shows Android's value |
| `RootScripts.pixelRefresh` | Not a file: the one line behind **Refresh**, which asks AYN's `SettingsController` service for its own pixel refresh (call 2048). In the bridge as the word `REFRESH` (since version 5). An app may not reach that service itself |
| `dtbo_backup.sh`, `dtbo_flash.sh` | Copy and write the DTBO partition. Built into the bridge as the words `DTBO backup`, `stock` and `patched`; root mode runs the same text through su |
| `find_app_dir.sh`, `stop_old_bridge.sh` | Shared pieces |

**Hard rule for every script run from Thor settings > Run script as Root.** AYN publishes no rules for these scripts, so this is what the firmware does, read from its code and measured on a Thor:

1. **One row**, with no `#!` line, in a file whose name ends in `.sh`. AYN's runner runs only one.
2. **Under 1024 characters** in all.
3. **The command within the first 255 characters.** AYN's service copies the row without checking its length into a 256-byte space, then writes the next value over the rest. The end is lost, and a row of about 2000 characters or more crashes the service. Anything longer has to be read from a file, or from a comment at the end of the same row.

`RootScripts.checkForAyn` refuses to write a script that breaks it, `tools/test.ps1` checks the ready-made ones, and `tools/make_release.ps1` won't copy one.

So `ThorRescreen_Start.sh` in `Download/ThorRescreen/` is a one-row launcher for the full script in the app folder, and a curve script (`build_sh_script` in `dsi.rs`) is a short command followed by its packets as a comment, which the command reads back from the file. It looks for the file by name, in Download and the folders in it, so **a curve script stops working when it is renamed**.

**The picture controls** are five numbers from 0 to 100 (`Panel.picture`), sent after the 102 of the software curve. 50 means the firmware's own setting, which isn't zero: AYN gives the Top extra color. So the helper reads what is set, keeps it in `/data/local/tmp/thor_rescreen_picture_*` for as long as a slider is off 50, and works from there. If what is set isn't what it set last, the firmware changed it, and that becomes the new starting point.

A software curve is 102 numbers and more, too long for that, so its profiles are text files that only the app reads.

The app makes no other user scripts than the bridge script and the profiles. Keep it that way: a new root job becomes a fixed word in the bridge.

## What must not change

- **Package `com.thor.fix120hz`, class `MainActivity`, and `android/debug.keystore`.** Changing any of them breaks updates or shortcuts.
- **The settings file name ("MainActivity") and keys in `Prefs` and `Panel`.** Users would lose their curves.
- **Saved curves are register values**, never levels, so the scale of the sliders can change without changing anyone's curve.
- **Script names** (`ThorRescreen_Start.sh` and so on). Users run them by name after each boot.
- **The hard rule for AYN scripts** (above): one row, under 1024 characters, the command within 255.
- **The form of `shell_command` in `dsi.rs`** (`echo '0x..' > path; ...`). `ScriptBridge.toBridgeLines` parses it.
- **The bridge script never contains curves**, so it only changes with an app update.
- **The bridge accepts data only**: packets, software curves and picture controls as plain numbers, and fixed words. Never let the app send it shell code or a path.
- **The software table is set only through the display service.** Writing it to the display driver directly, next to the running service, crashed the Thor.
- **The bridge runs the copy of the helper that `start_bridge.sh` takes from the installed app**, where the app itself can't write.
- **Every check in `dtbo_flash.sh` stays above the `dd` line.**

These are defined in more than one place. Change them together:

| | Places |
|---|---|
| `tx_cmd` paths (and the bridge's `dpms` and `state` paths) | `dsi.rs`, `ScriptBridge`, `bridge_daemon.sh` |
| Bridge version | `ScriptBridge.VERSION`, `VERSION` in `bridge_daemon.sh` |
| `/data/local/tmp/thor_rescreen_*` | `start_bridge.sh`, `bridge_daemon.sh`, `thor_color.rs` |
| `/data/local/tmp/thor_handback.sh` | `wrapper.sh`, `build_sh_script` in `dsi.rs`, `one_row_script` in `desktop/live_tuner.py` |
| The software curve's command | `PanelControl.curveCommand`, `ScriptBridge.SOFTWARE_CURVE`, `parse_args` in `software.rs`, `soft` in `bridge_daemon.sh` |
| Native method names, and the package of `NativeLib` | `NativeLib.java`, `jni.rs` |
| Order of the picture controls | `Panel`, `SliderDrawer`, `software.rs` |
| Factory curves, point grays, slider maths | `bottom_panel.rs`, `top_panel.rs`, `sliders.rs`, `desktop/live_tuner.py`. `native/testdata/slider_curves.txt` tests that they agree |

## More

- [GAMMA_MAPPING.md](GAMMA_MAPPING.md): both panels: registers, packet format, factory curves, device-tree properties
- [DISPLAY_FINDINGS.md](DISPLAY_FINDINGS.md): factory curves, tap maps, Qualcomm display gamma (QDCM)
