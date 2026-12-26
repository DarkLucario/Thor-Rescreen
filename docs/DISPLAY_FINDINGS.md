# AYN Thor display findings (December 2026)

Notes from investigating why the same slider acted differently on the two screens, and whether
the Thor can be tuned more finely than the panels' own gamma taps. Register details for the bottom
panel are in [`GAMMA_MAPPING.md`](GAMMA_MAPPING.md).

| Screen | Panel | DSI | Gamma taps per color |
| --- | --- | --- | --- |
| Top | ICNA3520 AMOLED, 1080x1920 command mode | DSI-1 | 20, up to 12-bit |
| Bottom | CH13726A AMOLED, 1080x1240 video mode | DSI-2 | 34, 10-bit |

## 1. Factory curves

- **Bottom:** the stock 60 Hz curve (`R60` / `G60` / `B60` in `native/src/bottom_panel.rs`) matches every factory
  readback we have: the first live reads of page `F0 52`, `restore_60hz.sh`, and a `thor-stock.sh` dump.
- **Top:** the first read of page `9F 0A` (registers `B9`..`BE`, 2026-12-06), taken before anything
  had been written, decodes to `ICNA_STOCK`:
  `0, 2, 5, 9, 15, 22, 42, 69, 103, 123, 1021, 1304, 1380, 1459, 1541, 1625, 1800, 1891, 1985, 2032`.
  Red, green and blue are identical.
- **The DTBO has no gamma.** Neither panel's on-commands in the live devicetree or in either DTBO slot
  (`dtbo_a` / `dtbo_b`) contain gamma bytes. The bottom's RAM/bypass commands are only
  `28 / F0 50 / B9 xx / 29`. The top's on-command sets brightness (`51 0D 75`) but no `9F 0A` gamma.
  Both panels keep their gamma in the panel chip itself.

## 2. Tap maps: which shade each tap controls

The app's **Tap Finder** (Settings) flashes one tap at a time over a row of 32 gray patches
(0..255, denser near black). The user marks the patches that change. Raw results:
[`tapmaps/tapmap_bottom.txt`](tapmaps/tapmap_bottom.txt) and
[`tapmaps/tapmap_top.txt`](tapmaps/tapmap_top.txt). Only red was tinted: the taps sit at the same
gray levels for all three colors.

**Bottom (CH13726A)**, odd taps tested, normal-strength tint:

| Tap | Grays affected (0..255) |
| --- | --- |
| 1 | 1 to 32 |
| 3 | 4 to 56 |
| 5 | 10 to 40 (plus 80 to 192) |
| 7 | 20 to 80 |
| 9 | 32 to 112 |
| 11 | 56 to 160 |
| 13 | 80 to 176 |
| 15 | 128 to 176 (plus 248 to 255) |
| 17 | 144 to 160 |
| 19 | 176 to 208 |
| 21, 23, 25, 27 | 208, 224, 240, 255 |
| 29, 31, 33 | nothing visible (a few code values apart near white) |

**Top (ICNA3520)**, all 20 taps, strong tint, register order:

| Tap | Grays affected (0..255) |
| --- | --- |
| 0 | nothing visible (black) |
| 1 to 5 | 8 to 56, starting higher with each tap |
| 6 to 9 | 28 to 64 |
| 10 | 128 |
| 11 to 14 | 160 |
| 15 | nothing visible |
| 16, 17 | 176 |
| 18, 19 | nothing visible |

The top has **no tap between gray 64 and 128**: tap 9 sits near 56 and tap 10 near 128.

### The top's curve was handled backwards

Register order on the top runs from **black (tap 0) to white (tap 19)**, and a lower value is
brighter. On 2026-12-06, lowering tap 9 alone (123 to 80) gave a red tint. The app had treated the
order as reversed, so on the top **Low adjusted the highlights and White the shadows**, and High did
nothing. That explains "the same slider feels different on each screen."

Fixed in `scale_icna_curve_3pt` (`native/src/top_panel.rs`):

- The sliders sit on the same grays on both panels. Default points: top 6 / 9 / 17, bottom
  1 / 9 / 19 / 33 (until 0.7 the top used 1 / 9 / 17 / 19). They can be moved by dragging the lines on the graph.
- Each tap is scaled in proportion to its own value (`stock / factor`), so a slider step is the same
  share of the curve on both panels.
- All sliders at 75 reproduce the factory curve exactly on both panels; tests in `native/src/tests.rs` check this.
- Limit: the top's brightest taps are close to 0 (brightest), so White on the top can brighten a lot
  but darken only about 1%. Since taps 18 and 19 change nothing visible, 0.8 removed the top's White
  sliders. Tap 17 (High) can darken to level 69. Taps 1 to 5 hold only 2 to 22, too coarse for one-step
  changes, so Low moved from tap 1 to tap 6.

### Near-black flicker

On the bottom, the patches at grays 1 and 2 shimmered whenever the screen was touched or the AYN
button pressed, with or without a tint applied. The likely cause is the panel or driver changing
something on input. It probably explains a faint flicker seen earlier in dark scenes. Not investigated
further.

## 3. Qualcomm display processor gamma (QDCM): finer than the panel taps

The Snapdragon (`kalama`) display processor has four color-processing blocks (DSPP, at
`0x55000` / `0x57000` / `0x59000` / `0x5b000`), from
`/sys/firmware/devicetree/base/soc/qcom,mdss_mdp@ae00000/qcom,sde-dspp-blocks`:

| Block | Version | What it does |
| --- | --- | --- |
| `gc` | 1.8 | Gamma correction: **1024 steps per color, 10-bit** |
| `igc` | 4 | Inverse gamma: 257 points, 12-bit |
| `pcc` | 4 | 3x3 color matrix |
| `gamut` | 4 | 3D color table (17x17x17) |
| `dither`, `hsic`, `sixzone`, `memcolor`, `hist`, `vlut` | | Extras |

The GC table acts on the image before it reaches the panel, so it gives control at every input level.
That is about 30 times finer than the bottom's 34 taps, and it would stack with the panel curve.

### How it is configured

The compositor (`vendor.qti.hardware.display.composer`, through `libsnapdragoncolor-qdcm.so` as listed
in `/vendor/etc/snapdragon_color_libs_config.xml`) loads one calibration file per panel:

- `/vendor/etc/display/qdcm_calib_data_icna3520_amoled_panel_with_DSC.json` (top: `HDR`, `NATIVE`, `P3`, `sRGB`)
- `/vendor/etc/display/qdcm_calib_data_ch13726a_video_mode_dsi_boe_panel_with_DSC.json` (bottom: `HDR`, `NATIVE`)

Both displays run `ColorMode::DISPLAY_P3` (`dumpsys SurfaceFlinger`). The bottom's file has no `P3`
entry, so which entry the compositor uses there is not yet known.

Each mode has `PostBlendGC`, `PostBlendIGC`, `PostBlendPCC`, `PostBlendGamut`, `PostBlendDither`,
`PostBlendPa`, `PostBlendDE` and others. Each value is a hex string of a scrambled JSON document:
**every byte pair is swapped, counting pairs from the end of the blob** (so an odd-length blob keeps its first byte as is). The swap undoes itself, so
the same function encodes and decodes:

```python
def scramble(b: bytes) -> bytes:          # same function encodes and decodes
    o = len(b) % 2                        # byte pairs are aligned to the END
    return b[:o] + b''.join(b[i:i+2][::-1] for i in range(o, len(b), 2))

gc = json.loads(scramble(bytes.fromhex(blob)).decode('latin1'))
# {"bitsRounding":10,"displayID":0,"enable":false,"lutB":[0,1,...,1023],"lutG":[...],"lutR":[...]}
```

All 56 blocks in both files decode with this, and re-encoding an unmodified block reproduces the original string exactly. (The first version of this decoder always kept byte 0. That happened to work on odd-length blobs, but it garbled even-length ones, and it made the third test's edited GC blob unreadable.)

**As shipped by AYN, every block is turned off or set to identity** on both panels: GC is
`enable: false` with a straight 0..1023 table, IGC is off with a straight 0..4095 table, and Gamut is
off. The hardware is doing no color processing now.

The calibration files are Qualcomm's ("Proprietary and Confidential"), so they are not in this
repository. Only their structure is described here.

### Writing it: what is known and what failed

- Only the compositor (the DRM master) can program the DSPP, so it can't be written directly from an
  app or from debugfs.
- `/vendor` is read-only (`dm-32`, ext4 `ro`). The files are labeled `u:object_r:vendor_configs_file:s0`.
- The plan: as root, bind-mount an edited copy over the vendor file (non-persistent, undone by a
  reboot), then make the compositor reload it.

**First test (2026-12-17): inconclusive, and it hung the UI.** The script bind-mounted copies with
GC enabled (top: red at 60%, bottom: blue at 60%). It then ran
`stop vendor.qti.hardware.display.composer; start ...; stop surfaceflinger; start surfaceflinger`.
Lessons:

1. **AYN's "Run script as root" (`PServiceBridgeV2`) runs a script one line at a time, each line as its
   own command, even the lines inside a heredoc.** A second test (2026-12-17) wrote its job with a
   heredoc. The runner executed the job's `stop` line immediately, which stopped Android and the
   runner before `start`, and a reboot was needed. Functions, `if` blocks, heredocs and `exit` are all
   unsafe. A runner script should copy a prepared job file from Downloads and launch it with `setsid`,
   all in one row.
   **Correction (2026-12-26):** the runner can only run **one row** of a file, so don't count on later
   lines. Everything Rescreen makes for it is a single row. Its service (`/system/bin/pservice`) also
   keeps only the first **255 characters** of the row and checks no lengths: a 749-character row was cut
   off partway, and after a 5012-character one the service had restarted. See the hard rule in the project's `docs/ARCHITECTURE.md`.
2. A detached job has to **leave the runner's cgroup**, or it is killed along with the runner. The
   test's detached copy never wrote its log, so it almost certainly died this way.
3. **Restarting SurfaceFlinger alone leaves Android stuck on the THOR boot logo.** SurfaceFlinger comes
   back, but the framework (system_server) doesn't reconnect, and the boot animation keeps running
   while `sys.boot_completed` stays `1`. A reboot recovers it. A reload has to restart the whole
   framework (`stop` then `start` with no arguments, which also stops the runner app), or reboot.
4. `logcat -c` in the test erased the part of the log that would have shown whether the compositor
   loaded the edited files.

The unmount ran, and the reboot left everything stock. Nothing was ever written to `/vendor`.

**Third test (2026-12-17): the reload works.** A 3-line launcher started a detached job. The job
bind-mounted the edited files and did a full framework `stop` / compositor restart / `start`, and the
UI came back in about 6 s each time. The compositor log shows it **reads the swapped files** (SDM
`StcQdcmImpl` / `QdcmJsonModeParser`). It then rejected the edited GC block with `Unable to populate
decoded PostBlendGC asset into json value object` and `no modes were loaded`, so no tint appeared.
The cause was the encoder bug above, now fixed.

The compositor also looks for calibration overrides in `/data/vendor/display/` and
`/mnt/vendor/persist/display/` (it logs those paths for the `.xml` variants). Those locations may allow
edits without a bind mount.

**Fourth test (2026-12-17): it works.** Same launcher and job, with the corrected encoder. The
compositor loaded every mode (`StcQdcmImpl::Init(): Get 4 modes in mode list` for the top, `Get 2`
for the bottom). The edited GC tables showed on both screens: the top lost red, the bottom lost blue.
Unmounting and restarting again restored the stock look. Each restart took about 6 s.

**Fifth test (2026-12-26): it can change only chosen grays.** On a chart of 12 numbered grays, with the
panels' own curves left as they were:

| Screen | Table | Grays seen to change | Grays seen unchanged |
| --- | --- | --- | --- |
| Top | Red lowered by up to 45% above gray 192 | 208, 224, 240, 255 | 32 to 192 |
| Bottom | Green lowered by up to 40% between grays 92 and 164 | 112, 128, 144 | 32 to 80, 176 to 255 |

So this reaches the top's bright grays, where the panel's own taps 18 and 19 change nothing visible.
Judged by eye. The undo put the original files back, compared byte for byte.

**Proven recipe** (root):

1. Edit the `PostBlendGC` blob(s): decode, change `enable` and `lutR` / `lutG` / `lutB` (1024 values,
   0..1023), re-encode, and check the round trip. Replace only the hex strings in the raw file.
2. Copy to `/data/local/tmp/...`, `chmod 644`, and `chcon u:object_r:vendor_configs_file:s0`.
3. `mount -o bind <copy> /vendor/etc/display/<file>`.
4. Full reload from a detached job: `stop`; restart `vendor.qti.hardware.display.composer`; `start`.
5. Undo: `umount` and the same reload, or reboot.

Both panels use their files while running `DISPLAY_P3`, so the bottom falls back to an entry it does
have. Which entry it picks still needs checking, so edit all of them for now.

### Live, without a restart (2026-12-26)

The tables can be changed while the picture runs, by asking the display service itself. The app's software
curve does this (`native/src/bin/thor_color.rs`).

- `/vendor/lib64/libsdm-disp-vndapis.so` has `disp_api_init`, `disp_api_get_display_info`,
  `disp_api_set_global_gclut_config` and `disp_api_deinit`. The service takes them only from root and
  system programs. Run as root with `LD_LIBRARY_PATH=/apex/com.android.vndk.v33/lib64:/vendor/lib64`.
- The table is 1024 values (0..1023) each for red, green and blue. Switching it off is the same call with
  "enable" 0 and no table.
- **The screens have two sets of numbers.** For the information call the top is 0 and the bottom 1; for the
  color calls the top is 0 and the bottom **3**.
- The service has only four places for programs, so always end with `disp_api_deinit`. The table stays.
- The service took each change in 0.3 to 1.5 ms. The display driver's `SDE_DSPP_GC_V1` went from 0 to a
  table and back to 0 on both screens, with the same service still running.
- The table is still there after a refresh-rate change and after leaving the app. After sleep the top's was
  gone for a moment, so the bridge sends both again; a restart clears them.
- The table can't make white brighter: that is already the highest value.

### The library's other controls (2026-12-26)

The same library has more. "Tried" means a call was made on a Thor and the driver's value followed.

| Control | On the Thor |
|---|---|
| Hue, color, brightness, contrast (`global_pa_config`) | **Tried, works on both screens**, about 0.6 ms a call. Ranges: hue -180 to 180, color and contrast -1 to 1, brightness -255 to 255. AYN's own setting for the top is hue -2 and color 0.18; the bottom has none |
| Sharpness (`global_de_config`) | **The service takes it** and reads it back. The effect on the picture has not been confirmed |
| Color temperature (`global_color_balance`) | In the library, not tried |
| Skin, sky and foliage colors; six separate color zones | In the library, and the driver lists the hardware for both screens. Not tried |
| 3D color table, color matrix, separate table for incoming gamma | The driver lists them. Not tried |
| Dithering, local tone mapping, sunlight visibility, content-adaptive backlight | In the library, not tried. AYN's settings switch some of it off |
| Backlight level, saved display modes, eye comfort, subpixel rendering, test pattern, screen capture | In the library, not tried. Android or AYN's settings already cover the first three |

- The hue-and-color call has a struct of 24 bytes: flags, hue (int), color, brightness, contrast, color threshold (floats).
- **Switching it off (`enable` 0) leaves the last values in the driver.** To undo, set the old values again.
- After sleep the driver starts from AYN's values, so the bridge sends the sliders again.

**Do not write the table to the display driver directly.** A program that shared the service's connection and
made its own driver commits was accepted in check-only mode, but the real commits turned the top pink and the
bottom off, and the Thor restarted. The likely cause, not proven, is a clash with the running service.

## 4. Findings of 26 December 2026

- **Refresh rate without an app.** `/sys/kernel/debug/dri/0/state` shows the bottom display's real mode. With Rescreen fully stopped, the bridge sent the 60 Hz curve once when the display went to 60 Hz and the 120 Hz curve once on the way back.
- **The panels lose their curves when they sleep**, and they can wake at different times. Each needs its curve sent again after its own wake.
- **Stock DTBO.** On the firmware before 11 December 2026, slots a and b held the same DTBO. Next to the DTBO of the 11 December 2026 firmware, only one device-tree setting differs, `qcom,quec-refresh-60hz` of the ICNA3520 (top) panel: 2006 before, 2004 since. The signature differs too.
- **AYN's script runner keeps 255 characters** of a row; see the correction in section 3.
- **Why a game drops the display to 60 Hz, and how to stop it.** Android's "match content frame rate" setting lets a game's own request change the refresh rate. With `cmd display set-match-content-frame-rate-pref 0` (never), Vampire Survivors still asked for 60 Hz but both displays stayed at 120. `1` is the default and allows the drop again. That command doesn't store the value; the secure setting `match_content_frame_rate` does, so Rescreen's *Keep 120 Hz in games* sets both. Check the result in `/sys/kernel/debug/dri/0/state` (readable over ADB): Android's own `dumpsys display` keeps saying 120 for the bottom display.
- **A flashed DTBO holds the curve without Rescreen.** After Flash DTBO and a restart, the bottom panel's `qcom,mdss-dsi-ram-command` and `qcom,mdss-dsi-bypass-ram-command` in the live device tree were exactly the baked ones. Flash stock curve and a restart brought the originals back.
