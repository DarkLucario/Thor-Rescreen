# User guide

- [The screen](#the-screen)
- [How the controls work](#how-the-controls-work)
- [The software editor](#the-software-editor)
- [120 Hz and 60 Hz](#120-hz-and-60-hz)
- [Profiles](#profiles)
- [Non-root mode](#non-root-mode)
- [What survives sleep and reboot](#what-survives-sleep-and-reboot)
- [Flashing the DTBO](#flashing-the-dtbo)
- [Restart loop: cause and fix](#restart-loop-cause-and-fix)

## The screen

A toolbar runs down each side, with the curve between them and the sliders beneath it. The status line is above the curve.

| Left toolbar | |
|---|---|
| **Top / Bottom** | Shows the panel you're editing. Tap to switch. |
| **120 Hz / 60 Hz** | The Bottom panel's mode. Tap to flip it, hold to re-send the current mode. On the Top panel this button is **Apply**. |
| **Nearest** | The color selector: which color a drag moves. The nearest line, one color, or all three. |
| **Undo / Redo** | Steps through changes to the curve. One drag, on the line or a slider, is one step. |
| **Stock** | Puts the curve you are editing back to factory, and the picture sliders with a software one. Undo brings yours back. It only changes the curve: a flashed DTBO stays as it is until you use **Settings > Flash DTBO > Flash stock curve**. |
| **Peek** | Shows the factory curve on the panel and the graph. Tap again for yours; touching any control also ends it. Nothing is changed or saved. Needs root or the bridge. |

| Right toolbar | |
|---|---|
| **Software / Panel** | What you're editing: the [software curve and picture sliders](#the-software-editor), which the app opens with, or the panel's own curve. |
| **Profiles** | Saves and loads curves: five profiles for each of the five curves. |
| **Calibrate** | [Matches grays by eye](#calibrate), step by step. |
| **Refresh** | Runs AYN's own OLED pixel refresh (the *Pixel refresher* in the Thor's OLED protection settings) right away: a bar sweeps both screens for 9 seconds. Tap to end it. Needs root or the bridge. |
| **Bridge** | Shows whether the bridge is running and how to start it (non-root mode only). |
| **Settings** | Swaps the curve for the options page: live apply, keep alive, wake re-apply, [Keep 120 Hz in games](#keep-120-hz-in-games), apply at boot (root), Bake DTBO, Flash DTBO, Tap Finder, non-root mode, Stop Bridge. |

If RetroShark's floating button covers the Software button in the top-right corner, drag it elsewhere.

**Controller:**

| Button | What it does |
|---|---|
| **D-pad** on the curve | Left/Right picks a point, Up/Down moves it |
| **D-pad** on a slider | Up/Down adjusts it, Left/Right picks another |
| **LB / RB** | The previous or next point on the curve |
| **LT** or **RT** | Swaps between the Top and the Bottom |
| **X** | The next color curve: red, green, blue, all three |
| **Y** (hold) | Up/Down moves points and sliders 5 at a time |
| **A** on a slider | Jumps to the curve |
| **B** on the curve or a slider | Jumps to the toolbar. Elsewhere it is Back |

## How the controls work

**Every slider goes from 0 to 100, and the small tick on it marks the factory setting.** On the panel's curve that is 75: 0 is the darkest the panel can show that gray, and 100 is a third brighter than factory, or the panel's own maximum where that comes first. So the whole range works on every slider, but one step doesn't look the same everywhere: the two panels are different hardware.

**The graph is the same for both panels.** Dark grays are on the left, bright grays on the right, up is brighter, and height uses the sliders' scale. The factory curve is a dashed line, so a line at 60 means the same as a slider at 60.

**The sliders are part of the curve.** Each color slider sits on one point of its line, under the Low, Mid, High and (Bottom only) White marks on the graph, and shows the line's height there. Drag the line and the slider follows; move the slider and that part of the line follows, fading out towards the next mark. Dragging the line gives finer control: details you draw between the marks stay when you move a slider.

| | Low | Mid | High | White |
|---|---|---|---|---|
| Bottom, gray | 10 | 60 | 190 | 255 |
| Top, gray | 38 | 56 | 176 | none |

If a move runs into neighboring points, it pushes them along. On the Top, High darkens only a little even at 0: the factory curve is already close to the darkest value the panel takes there. When All or Contrast would push a color past 100, All stops that color there, and Contrast lowers the whole curve to keep the balance.

**The Top has no White sliders.** The points they moved changed nothing visible in the [tap test](DISPLAY_FINDINGS.md#2-tap-maps-which-shade-each-tap-controls), so bright grays above about 176 can't be tuned there. The [software curve](#the-software-editor) can.

**All** is the average of the color sliders and scales the whole curve. **Contrast**, on the panel's curve, compares White with Mid: 75 is the factory balance, 100 makes White about 1.4 times brighter next to Mid, and at 0 Mid is nearly as bright as White. Moving it leaves Mid alone, brightens High and White and darkens Low, or the reverse. Black stays black. The Top uses High in place of White. It is a contrast setting made with the gamma curve: it changes how far apart dark and bright grays are, not the panel's black or its peak brightness.

**Curve points:** the Bottom has 34, the Top 20 (none between about gray 64 and 128).

The Bottom's 120 Hz fix, as slider values (a new install starts with it; to get it back later, open `apply_120hz_fix.sh` with **Profiles > Other file**):

| | Low | Mid | High | White |
|---|---|---|---|---|
| Red | 44 | 48 | 51 | 51 |
| Green | 29 | 40 | 50 | 51 |
| Blue | 36 | 44 | 51 | 52 |

## The software editor

Each screen has a second layer of settings in the Thor's display chip, which changes the picture before the panel gets it: a curve of its own, and five picture sliders. The app opens with it. Tap **Software** in the top-right corner to switch to the panel's own curve; the button then reads **Panel**. Everything works the same on both: Undo, Stock, Peek, Calibrate, Profiles and the controller. Changes show at once, with no restart.

| | Panel curve | Software curve |
|---|---|---|
| Grays it reaches | Only those the panel has settings for; on the Top none above about 176 | All, on both screens |
| Factory | 75, with room above it | 100: it can darken or tint a gray, not brighten it |
| 120 Hz and 60 Hz | A curve each on the Bottom | One curve for both |
| Bake and flash | Bottom only | No |

### Picture sliders

| Slider | 0 | 50 | 100 |
|---|---|---|---|
| **Bright** | Darkest | As AYN set it | Brightest |
| **Contrast** | Flattest | As AYN set it | Strongest |
| **Color** | Black and white | As AYN set it | Strongest colors |
| **Hue** | Colors turned 60° one way | As AYN set it | 60° the other way |
| **Sharp** | Less sharpening | Off, as AYN set it | Most sharpening |

These use the display chip's own controls, over the full range it accepts. The ends are extreme, so start with small steps. **Bright** changes the picture, not the screen's backlight: far up it washes out, far down dark detail is lost. For everyday brightness, use Android's own slider. AYN gives the Top slightly stronger colors than the chip's default, and 50 keeps that.

**Sharp is experimental.** The display service accepts it, but how much of it shows hasn't been judged by eye yet.

The software and panel layers add up. Start with the panel's curve, and use the software one for what it can't reach. **Stock** switches the software curve off and puts the picture sliders at 50.

Without root this needs the bridge. After updating from an older version, run `ThorRescreen_Start.sh` once more first.

### Calibrate

Nine gray patches appear, each tinted a little differently. Tap the one that looks most neutral, and the curve is corrected towards it. If the middle one looks best, tap it: the differences get smaller, and after three rounds it goes on to the next gray. There are four: near black, dark, mid and light. Each one changes only its own part of the curve.

For the Bottom, the patches are on the bottom screen. **Show before** compares with your old curve, **Done** keeps the new one and **Cancel** drops it. Undo works afterwards too. Do it in a dim room and with the brightness you normally use.

## 120 Hz and 60 Hz

Android already runs the bottom display at 120 Hz and reports 8.33 ms frames to apps on stock firmware. What stock lacks is the panel side: with its internal frame memory on (`B9 11`), the panel only shows about 63 of those frames.

- **120 Hz** bypasses that memory (`B9 00`) so all 120 frames reach the screen, and loads your curve.
- **60 Hz** is the panel's own mode (`B9 11`) with your 60 Hz curve, which starts as the factory curve.

Each mode has its own curve and undo history, and the Hz button picks which one you edit. Each mode also has its own five profiles.

When a game or emulator asks for 60 Hz, the bottom display drops to 60 Hz. Your 120 Hz curve is darkened on purpose and would show at about half brightness there, so within about a second the bridge loads your 60 Hz curve, and your 120 Hz curve again afterwards. The app doesn't have to be running.

**Android's own 120 Hz / 60 Hz toggle can't put the bottom panel back** once 120 Hz mode or a patched DTBO is active. Tap **60 Hz** in the app (until reboot or sleep), or use **Settings > Flash DTBO > Flash stock curve** and reboot.

### Keep 120 Hz in games

Some games ask Android for 60 Hz, and both screens then drop to 60. The bridge loads the Bottom's 60 Hz curve when that happens. To prevent the drop, tick **Settings > Keep 120 Hz in games**. Both screens then stay at 120 Hz, also in a game that is already running. A game that only draws 60 frames a second still does, but the screen uses more power.

This is Android's own setting, so it stays as it is if you close or even uninstall Rescreen: untick it first if you want the drop back. It doesn't override AYN's refresh-rate setting: if you choose 60 Hz there, the screens run at 60. Without root it needs the bridge, but only at the moment you change it.

## Profiles

**Profiles**, on the right, lists five profiles for the curve you are editing. Each curve has its own five:

| Curve | Its scripts in `Download/ThorRescreen/` |
|---|---|
| Top | `ThorRescreen_Top_Profile1.sh` to `...5.sh` |
| Bottom at 120 Hz | `ThorRescreen_120Hz_Profile1.sh` to `...5.sh` |
| Bottom at 60 Hz | `ThorRescreen_60Hz_Profile1.sh` to `...5.sh` |

The two software curves have five each as well. Those are plain `.txt` files in `Android/data/com.thor.fix120hz/files/profiles/`, because a software curve is too long for a script that AYN's runner takes. They hold the picture sliders too, and only the app can load them.

Pick a profile, then tap **Save** to put the current curve there, or **Load** to get it back. Loading applies it at once and leaves the other curves alone; Undo brings back what you had. To reach the other lists, switch with the Top/Bottom, Software/Panel and Hz buttons first.

The scripts also work without the app, and you can share them. A Bottom script also switches to its mode. Apart from the bridge script, these are the only scripts the app makes. To run one, use Run script as Root. It has to be in Download, or in a folder in it, and **keep its name**, because the script reads its curve from its own file; to share one, send the file as it is. You don't need to run them while the bridge is on, and a curve set by a script alone is lost when the screens sleep.

**Other file** opens any other curve script: one someone shared, one from the release, or one saved by an earlier version.

## Non-root mode

AYN firmware includes **Settings > Thor settings > Run script as Root**, which runs a `.sh` file as root on a non-rooted Thor. On first launch the app checks for `su` and turns on **Non-root mode** if there is none. If root is removed later, it switches by itself the next time it opens.

### The bridge: live control

Run `Download/ThorRescreen/ThorRescreen_Start.sh` once after each boot (tap **Bridge** for the way there). It applies your curves and starts a small root helper. The script itself never changes with your curves, only with an app update; after an update the app tells you if it needs running again. While it runs, everything works directly from the app: live apply while dragging, the 120 Hz / 60 Hz button, Apply, Bake and Flash DTBO, and re-applying on wake. Without it, the app keeps your changes but can't show them. Stop it with **Settings > Stop Bridge** or a reboot.

The helper is safe by design: root writes it to `/data/local/tmp`, it accepts only panel packets made of hex bytes, software curves made of plain numbers and a few fixed words through the app's own folder, and it never runs shell commands sent by the app. Three of those words are the DTBO jobs behind Bake and Flash: copy the partition, write the stock image, write the patched image. Their safety checks are part of the helper.

The file in `Download/ThorRescreen/` is one row that starts the full script in `Android/data/com.thor.fix120hz/files/scripts/`. Reinstalling the app deletes that folder, so open the app once afterwards.

**Close Thor settings after running a script.** The scripts return to the app and close it for you a few seconds after they finish. If it is still open, swipe it away from recent apps ([why](#restart-loop-cause-and-fix)).

## What survives sleep and reboot

| | Sleep | Reboot |
|---|---|---|
| A profile script alone | no | no |
| With the bridge, or root and *Keep alive in background* | yes | non-root: run the bridge script again; root: yes, with *Apply at boot* ticked |
| Flashed DTBO (Bottom only) | yes | yes |

When the screens sleep, AYN's driver powers the panels off and re-sends its factory setup on wake, so the curves are lost. The bridge watches both screens, and re-applies each one's curve about half a second after it wakes, and the Bottom's after a refresh-rate change. It does all of that with the app closed or stopped. Untick *Auto re-apply on screen wake* to turn that off. On a rooted Thor, *Apply at boot* sends your last curves after a restart without opening the app. If a bad curve ever makes the screens unreadable, start the Thor in Android's safe mode: apps like this one don't run there. Then uninstall Rescreen.

To re-send by hand, hold the 120 Hz button, or tap Apply on the Top.

## Flashing the DTBO

This stores the Bottom's 120 Hz and 60 Hz curves in the Thor's device tree, so they survive reboots. The [README](../README.md#bake-back-up-and-flash) has the full steps, including copying the backup to a PC and recovering with fastboot.

> **Flashing carries risk.** A bad or incompatible DTBO image can cause a bootloop or blank screen. Only flash if your bootloader is unlocked and you know how to recover with fastboot. Copy `dtbo_stock.img` off the device first, so you can run `fastboot flash dtbo_<slot> dtbo_stock.img` if needed.

1. **Settings > Bake DTBO** (with the Bottom shown) copies the active slot, checks it, keeps it as `dtbo_stock.img` and builds `dtbo_patched.img`. Nothing is flashed.
2. **Settings > Flash DTBO > Flash my curve** writes the patched image. Reboot to use it.
3. To undo: **Settings > Flash DTBO > Flash stock curve** writes the original back, then reboot. Your own curve stays in the app, so the bridge still loads it; tap **Stock** if you want the factory curve there too.

Before writing, the app checks the image, the backup's slot, the partition size and, for a patched image, that the bootloader is unlocked. A bake never replaces the stock backup with an already patched DTBO, and it fails if the bottom panel's commands aren't found.

## Restart loop: cause and fix

If Thor settings is left open in the background, its screen can get stuck switching between active and paused while the Thor sleeps. Android logs every switch, and within hours the usage history can grow so big that Android runs out of memory and restarts every 30 seconds or so. The bug is in AYN's stock app and can happen without Rescreen, but Rescreen's non-root mode sends you to that screen, so its scripts close it afterwards. Their log is `/data/local/tmp/thor_handback.log`.

**If your Thor is already looping:** copy [`ThorRescreen_Fix_Bootloop.sh`](../device-scripts/ThorRescreen_Fix_Bootloop.sh) to its Download folder and run it from Run script as Root right after it boots. If a restart beats you to it, try again. It renames `/data/system_ce/0/usagestats/daily` to a dated backup and reboots, and Android rebuilds the folder. You lose only the detailed screen-time history.
