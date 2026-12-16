# Thor Rescreen - Oled Panel Controller
Top Panel (ICNA3520) Bottom Panel (CH13726A)

![Version](https://img.shields.io/badge/version-0.6-blue)
![License](https://img.shields.io/badge/license-MIT-green)
<a href="https://buymeacoffee.com/darklucario"><img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support-FFDD00?logo=buymeacoffee&logoColor=black" alt="Buy Me a Coffee"></a>


![Thor Rescreen 0.6](docs/screenshot.png)

> This project was developed with AI assistance. Review results before relying on them, and report problems on the Issue Tracker.

Thor Rescreen — Summary

Thor Rescreen (com.thor.fix120hz) is a pure-Rust (std + JNI) Android display gamma tuner for the AYN Thor's Top (ICNA3520 / DSI-1) and Bottom (CH13726A / DSI-2) AMOLED panels, with full touch and controller/D-pad support. Rooted devices use `su`. Non-rooted devices use the firmware's **Run Script as Root** option for every function (see below).

## Non-root mode (Run Script as Root)

AYN firmware includes **Settings → Thor settings → Run script as Root**, which runs a chosen `.sh` file as root on a non-rooted Thor. On first launch the app checks for `su`; if none is found it turns on **Non-root mode (use Run Script as Root)**. If root is removed later, the app switches to this mode by itself the next time it opens. You can toggle it at any time.

In non-root mode every function writes a script to `Download/ThorRescreen/` that you run from that menu. AYN's option runs each line of a file as a separate command, so these files are one-line launchers; the full script is in `Android/data/com.thor.fix120hz/files/scripts/`. Reinstalling the app deletes that folder, so make the scripts again afterwards.

| Function | Script |
|---|---|
| 120 Hz (Bottom) | `ThorRescreen_Init_120Hz.sh` |
| Apply Top | `ThorRescreen_Apply_Top.sh` |
| 60 Hz (Stock) | `ThorRescreen_Restore_60Hz.sh` |
| Bake DTBO (step 1: back up the active dtbo) | `ThorRescreen_DTBO_Backup.sh`, then tap Bake DTBO again |
| DTBO... > Flash DTBO / Reflash Stock | `ThorRescreen_DTBO_Flash_Patched.sh` / `ThorRescreen_DTBO_Flash_Stock.sh` |
| Save .sh (Bottom or Top, by tab) | saved to the chosen folder (default `Download/ThorRescreen/`) |
| Start / stop bridge | `ThorRescreen_Start.sh` / `ThorRescreen_Stop.sh` |

**Bridge (live control without root):** tap **Make Start Script**, then run `ThorRescreen_Start.sh` once after each boot. It applies your last applied Bottom (with 120 Hz init) and Top profiles and starts a small root helper. While it is running, live apply while dragging, the 120 Hz / 60 Hz toggle, Apply Top and *Auto re-apply on screen wake* work directly from the app. The helper is written to `/data/local/tmp` by the script itself and only accepts data from the app (DSI packets made of hex bytes, refresh and wake flags, stop) through the app's private `Android/data` folder. It never runs shell commands sent by the app, and DTBO flashing always goes through a separate script you run yourself. Stop it with **Stop Bridge** or a reboot.

**Sleep/wake and 60 Hz switches:** scripts run from Run Script as Root apply once. When the screens sleep, the kernel re-runs the stock panel init and the curves are lost, so a plain script cannot bring them back. The bridge keeps a copy of your profile in `/data/local/tmp` and watches the panels itself:
- When the screens wake (`/sys/class/drm/card0-DSI-2/dpms` goes back to On), it re-applies the Bottom and Top profiles. Untick *Auto re-apply on screen wake* to turn this off.
- When the refresh-rate setting changes, AYN's driver re-sends its own RAM mode (`/sys/class/bypass_ram_class/bypass_ram_device/bypass_ram`: 1 = `B9 00`, 0 = `B9 11`). The bridge notices and puts the profile back.
- When the bottom display runs at 60 Hz, the app tells the bridge, which loads the stock curve (still `B9 00`) instead of your 120 Hz curve. That curve is darkened to offset 120 Hz, so at 60 Hz it shows at about half brightness. Back at 120 Hz your curve is loaded again. This needs *Keep alive in background* on.
- The saved profile is updated each time you tap 120 Hz, 60 Hz or Apply Top and when you leave the app. In 60 Hz (Stock) mode the bridge keeps the stock 60 Hz setup instead of your curve. On rooted devices the app starts the same helper through `su` while *Keep alive in background* is on.

**Close Thor settings after running a script.** If Thor settings is left open in the background, its screen can get stuck switching between active and paused while the Thor sleeps. Android logs every switch, and within hours the usage history can grow big enough that Android runs out of memory and restarts every 30 seconds or so. A few seconds after it finishes, every script this app writes returns to the app and closes Thor settings (result in `/data/local/tmp/thor_handback.log`). If Thor settings is still open, or you ran scripts from an older version, swipe it away from recent apps.

If your Thor is already stuck restarting: copy `release/ThorRescreen_Fix_Bootloop.sh` to the Thor's Download folder, and right after it boots, run it from Run script as Root (if a restart beats you to it, try again). It renames `/data/system_ce/0/usagestats/daily` to a dated backup and reboots, and Android rebuilds the folder. You lose only the detailed screen-time history; apps, games and saves are not touched.

## Changes since 0.5

**App interaction.** Rescreen doesn't change what apps see. Android already runs the bottom display at 120 Hz and reports 8.33 ms frames to apps and emulators on stock firmware. What stock lacks is the panel side: in RAM mode (`B9 11`) the CH13726A only shows about 63 of those frames. Rescreen switches the panel to RAM bypass (`B9 00`) so all 120 reach the screen, and loads a gamma curve tuned for 120 Hz. When a game or emulator (for example Azahar) asks for 60 Hz, the bottom display drops to 60 Hz. The bridge then loads the stock curve, because the 120 Hz curve is darkened on purpose and would show at about half brightness at 60 Hz. When the app returns to 120 Hz, your curve comes back.

**Wake interaction.** When the screens sleep, AYN's driver powers the panels off and on again and re-sends its stock init, so the curves are lost. With the bridge running (non-root), or with *Keep alive in background* on (root), Rescreen watches for the wake and re-applies the Bottom and Top profiles. It also re-applies them when the driver re-sends its own RAM mode after a refresh-rate change. Without the bridge, run your saved script or hold the Hz button (Bottom: 120 Hz) to re-send it after each wake.

**Bootloop fix.** Thor settings, if left open in the background, can get stuck switching between active and paused while the Thor sleeps. That flooded Android's usage history until `system_server` ran out of memory and restarted every 30 seconds or so. Rescreen 0.5's non-root mode sent users into that screen, although Rescreen itself didn't cause the flood. The bug is in AYN's stock Thor settings app, so leaving that screen open while the Thor sleeps could trigger it on any Thor, with or without Rescreen (we've only seen it on one so far). It turned up in our testing because Thor settings was left open in the background while the Thor slept for a couple of hours. Every script Rescreen writes now closes Thor settings a few seconds after it finishes (if it's still open, swipe it away from recent apps), and `release/ThorRescreen_Fix_Bootloop.sh` recovers a Thor that's already looping (see above).

Load Saved in non-root mode can read `.sh` files this app saved; files written by other apps (or a previous install) may be unreadable because of Android scoped storage.

Panel Controls & Curve Structure

All controls use a 1–100 scale where 75 = Stock (1.000) — values below 75 darken and values above 75 brighten. Both panels have Master Brightness and separate Red, Green, and Blue White controls. The Bottom panel also exposes Low, Mid, and High controls for each color; the Top panel exposes Low and Mid controls because its calibrated curve uses three anchors.

Master Brightness: Scales the entire curve uniformly.
Whites (separated): Red White, Green White, Blue White (peak white: tap 33 on Bottom / brightness index 19 on Top).
Reds: Red Low, Red Mid, Red High
Greens: Green Low, Green Mid, Green High
Blues: Blue Low, Blue Mid, Blue High
Bottom (CH13726A, 34 taps 0..33): Smooth raised-cosine blend across Low (tap 1) → Mid (tap 9) → High (tap 19) → White (tap 33) (tap 0 fixed at 0).
Top (ICNA3520, 20 taps 0..19): Hardware registers (`9f=0x0a`, `0xb9..0xbe`) are converted into non-inverted brightness space (`2047 - reg[19 - j]`). Its curve blends across Low (tap 0) → Mid (tap 9) → White (tap 19). The Top panel does not show a High control because its curve uses no separate High anchor.
Layout
There's no title bar. The header stays pinned at the top: the curve on the right, and on the left four buttons plus the status line. **Panel: Bottom/Top** shows the panel you're editing, and tapping it switches. **Bottom: 120 Hz / 60 Hz (Stock)** shows the mode, and tapping it flips the mode; hold it to re-send the current mode. On the Top panel this button is **Apply Top**. **Settings** swaps the sliders for the options page (live apply, keep alive, wake re-apply, Load / Save / Reset / DTBO, non-root mode, Stop Bridge), and Back returns. **Make Start Script** is shown in non-root mode. The sliders stand vertically, one column per control, grouped Master (Bright, Contrast), White, Red, Green and Blue. Drag a knob to move it; a swipe elsewhere scrolls. Controller: Up/Down adjusts, Left/Right picks a slider, A or Y jumps to the header buttons, L1/R1 switch panels.
Contrast: 75 = neutral. It pivots on the Mid anchor: Low is divided by k, High multiplied by sqrt(k) and White by k, where k = 2^((Contrast - 75) / 50). Master and Mid don't change and tap 0 stays at 0, so black stays black. Loading a saved profile resets Contrast to 75, because the profile already holds the final curve.
120 Hz / 60 Hz toggle (Bottom)
120 Hz (Apply): sends the RAM-bypass init (B9 00) with the tuned curve, and the sliders adjust it live. Hold the button to re-send it (this replaces Init 120Hz and Apply).
60 Hz (Stock): sends B9 11 with the stock factory curve (R60/G60/B60). The sliders are greyed out because they don't apply in this mode (this replaces Restore 60Hz and Stock). Loading a Bottom profile switches back to 120 Hz.
Reset Sliders puts the Bottom sliders back to the 120 Hz defaults below and the Top sliders back to 75. DTBO... holds Bake DTBO and Flash DTBO.
Bottom 120 Hz Fix Defaults:
Master = 75 | Whites = 51 / 51 / 52 | Reds = 44 / 48 / 51 | Greens = 29 / 40 / 50 | Blues = 36 / 44 / 51
Corrects the green tint and brightness jump caused by switching CH13726A into 120 Hz (B9 00) mode.


Non-Flash vs. Flash DTBO (and Reboots)
Non-Flash (Live DSI Commands & .sh Scripts):
120 Hz, 60 Hz (Stock), Apply Top and Save .sh send MIPI-DSI packets directly to /sys/kernel/debug/dri/0/DSI-2/tx_cmd (Bottom) or DSI-1/tx_cmd (Top) with root (su).
Takes effect immediately with no reboot and no partition changes.
Does not persist across reboots or screen sleep/wake on its own: when the panel powers off/on, the kernel's device-tree commands re-run. With the bridge running (or Keep alive on with root), the app re-applies your profile on wake; otherwise hold the Hz button (Bottom: 120 Hz) to re-send it (or re-run the saved script).
Flash DTBO (Persistent Bottom Panel Fix):
Bake DTBO pulls the active dtbo slot (dtbo_stock.img) and patches qcom,mdss-dsi-bypass-ram-command (120 Hz init + your tuned curve) and qcom,mdss-dsi-ram-command (60 Hz stock) into dtbo_patched.img.
Flash DTBO writes dtbo_patched.img to /dev/block/bootdevice/by-name/dtbo<slot>. A reboot is required for the flashed DTBO to take effect, after which it persists across reboots and sleep/wake cycles.
Reflash Stock (DTBO... > Flash DTBO) flashes dtbo_stock.img back to the active dtbo slot to undo the DTBO patch (reboot required).
Warning: Flashing DTBO

Flashing a dtbo partition carries risk. A bad, corrupted, or incompatible DTBO image can cause a bootloop or blank screen (soft-brick).

Only flash if your bootloader is unlocked and you know how to recover via fastboot.
Back up dtbo_stock.img off-device before flashing so you can restore it from bootloader mode if needed: fastboot flash dtbo_<slot> dtbo_stock.img
System 120 Hz / 60 Hz Toggle Limitation
The stock Android 120 Hz / 60 Hz display toggle cannot properly regulate switching the bottom panel back to 60 Hz once the 120 Hz mode (B9 00) or patched DTBO is active.
To return the bottom screen to 60 Hz:
Temporarily (until reboot/sleep): Tap 60 Hz (Stock) in the app.
Permanently: Open DTBO... → Flash DTBO → Reflash Stock, then reboot.

Fix for the **green tint** and **brightness jump** on the AYN Thor's secondary (bottom) 3.92" 1080×1240 AMOLED panel (`ChipWealth CH13726A`) when running in **120 Hz RAM-bypass mode (`B9 00`)**.

## How It Works

- On `F0 50`, register `0xB9` controls internal frame RAM (`B9 11` = internal GRAM enabled, neutral grays but capped at ~63 Hz physical refresh; `B9 00` = RAM bypass, true 120 Hz physical refresh but uncalibrated 60 Hz gamma causes a green cast and higher brightness).
- On `F0 52`, registers `B2–B4` (Red), `B5–B7` (Green), and `B8–BA` (Blue) hold the DDIC's **34-tap 10-bit per-channel gamma curves** (packed as 1 byte of 2-bit MSBs + 4 low bytes per 4 taps).
- By writing `B9 00` along with a re-scaled 120 Hz `F0 52` gamma table directly over `/sys/kernel/debug/dri/0/DSI-2/tx_cmd`, the panel runs at **true 120 Hz** with calibrated gray/white balance and matched brightness—no host-side LUTs required.

On the AYN Thor's secondary (bottom) 3.92" 1080×1240 AMOLED panel (ChipWealth CH13726A, DSI-2), stock firmware exposes two RAM-mode commands under F0 50:

B9 11 enables internal frame RAM—keeping neutral colors, but capping the panel's physical refresh rate at ~63 Hz.
B9 00 bypasses internal frame RAM—unlocking true 120 Hz physical scanout, but running the 60 Hz OTP gamma calibration at half the frame period (8.33 ms vs 16.67 ms), which causes a green tint in dark grays and a noticeable brightness jump.
How This Fix Solves It (Natively in the DDIC)

Unlocks the CH13726A Gamma Bank (F0 52): Using live MIPI-DSI readback (/sys/kernel/debug/dri/0/DSI-2/rx_cmd with the full 7-byte Qualcomm packet header) and tx_cmd, we mapped the panel's 34-tap 10-bit per-channel RGB gamma registers on F0 52:

Red: 0xB2–0xB4
Green: 0xB5–0xB7
Blue: 0xB8–0xBA (Each 4 taps are packed as 1 byte of 2-bit MSBs + 4 low bytes.)

Balances 120 Hz Color & Brightness Without Host LUTs: apply_120hz_fix.sh switches the panel to B9 00 (true 120 Hz) and writes a proportionally re-scaled 34-tap F0 52 gamma table directly into the DDIC, neutralizing the dark-gray green cast and matching 60 Hz brightness/white balance at true 120 Hz. restore_60hz.sh restores B9 11 and the stock 60 Hz F0 52 values.

Live Tuning & Permanent DTBO Baking (live_tuner.py + dtbo_baker.py):

Live Tuner: Provides Master Brightness and Low / Mid / High / White R/G/B sliders with a live curve preview. Bottom and Top slider values, selected panel, and live-apply preference are saved locally and restored when the app reopens. Before sending panel commands, the app checks that root was granted and that the selected panel command interface exists and is writable.
Save / Load .sh: Save opens Android's system file picker so the script can be placed in Downloads or another shared folder visible to regular file explorers. Load previews the filename, target panel, and slider values, then lets you apply the profile or load it into the sliders without immediately sending display commands.
Bake / Flash DTBO: Bake identifies the active A/B slot, checks the partition size, validates a full stock backup, and rejects a patch unless both panel command properties were updated. Flash rechecks the active slot, partition size, backup, and image before writing. Export the stock backup off-device before flashing so it is available for fastboot recovery.
