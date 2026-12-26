# AYN Thor panel reference: gamma curves and registers

| | Top | Bottom |
| --- | --- | --- |
| Panel | ICNA3520 AMOLED | CH13726A AMOLED |
| Resolution, mode | 1080x1920, command mode | 1080x1240, video mode |
| Debugfs folder (`/sys/kernel/debug/dri/0/`) | `DSI-1` | `DSI-2` |
| Points per color | 20 | 34 |
| Value range | 0..2047 | 0..1023 |
| Brighter means | **lower** | higher |
| Gamma page | `9F 0A` | `F0 52` |
| Gamma registers | `B9`..`BE` | `B2`..`BA` |

**The two panels share register numbers** (`B9` and `BA` mean different things on each), so a packet only makes sense together with its panel. Which gray each point controls, and how that was measured, is in [`DISPLAY_FINDINGS.md`](DISPLAY_FINDINGS.md).

# Bottom panel: CH13726A

Verified against live hardware readback (`/sys/kernel/debug/dri/0/DSI-2/rx_cmd`) and `msm_drm.ko` on the AYN Thor secondary panel (`qcom,mdss_dsi_ch13726a_amoled_video`, `1080x1240` video mode).

## 1. RAM-Mode Control (`F0 50`)

Send `0xF0 0x50` (DCS Long Write `0x39`) to select the RAM-mode control page, then write `0xB9`:

| Register | Value | Behavior |
| --- | --- | --- |
| `0xB9` | `0x11` | Internal GRAM enabled (stock ~63 Hz physical scanout, neutral grays) |
| `0xB9` | `0x00` | Internal GRAM bypassed (true 120 Hz physical scanout; requires `F0 52` gamma tuning) |

## 2. 34-Tap 10-Bit RGB Gamma Bank (`F0 52`)

Send `0xF0 0x52` (DCS Long Write `0x39`) to select the gamma curve bank. Each color channel has **34 10-bit taps (`0..1023`)**, split across 3 registers and required to stay monotonically increasing from `tap 0` → `tap 33`:

| Channel | Low Gray / Shadows (Taps 0–11, 15B) | Mid Gray / Midtones (Taps 12–23, 15B) | High / White (Taps 24–33, 13B) |
| --- | --- | --- | --- |
| **Red** | `0xB2` | `0xB3` | `0xB4` |
| **Green** | `0xB5` | `0xB6` | `0xB7` |
| **Blue** | `0xB8` | `0xB9` | `0xBA` |

### 10-Bit Tap Packing Format (5 bytes per 4 taps)

Each group of up to 4 taps (`t0, t1, t2, t3`, each 10-bit `0..1023`) is packed as:
- **Byte 0 (MSBs):** `((t0 >> 8) & 0x3) | (((t1 >> 8) & 0x3) << 2) | (((t2 >> 8) & 0x3) << 4) | (((t3 >> 8) & 0x3) << 6)`
- **Bytes 1..4 (LSBs):** `t0 & 0xFF`, `t1 & 0xFF`, `t2 & 0xFF`, `t3 & 0xFF`

*(For the final 2 taps in `0xB4`/`0xB7`/`0xBA`, the group is 3 bytes: 1 MSB byte + 2 LSB bytes, totaling 13 payload bytes.)*

## 3. Stock 60 Hz 34-Tap Reference Values

Dumped directly from `F0 52` in stock 60 Hz (`B9 11`) mode:

- **Red (`B2–B4`):**
  `[0, 134, 166, 207, 229, 266, 296, 320, 356, 383, 408, 431, 469, 503, 531, 559, 572, 585, 612, 637, 661, 674, 686, 698, 712, 727, 739, 751, 765, 770, 773, 777, 780, 783]`
- **Green (`B5–B7`):**
  `[0, 208, 230, 231, 254, 274, 295, 315, 346, 372, 395, 416, 453, 486, 512, 537, 550, 562, 586, 609, 632, 643, 654, 665, 676, 687, 698, 709, 720, 726, 729, 732, 735, 736]`
- **Blue (`B8–BA`):**
  `[0, 226, 240, 255, 279, 309, 336, 359, 394, 423, 446, 469, 505, 538, 566, 592, 605, 617, 643, 665, 689, 700, 711, 723, 735, 746, 758, 770, 781, 787, 790, 793, 796, 798]`

## 4. Qualcomm DebugFS Packet Format (`DSI-2`)

All tokens written to `/sys/kernel/debug/dri/0/DSI-2/tx_cmd` and `rx_cmd` must be `0x`-prefixed hex:

- **`tx_cmd`:** `0x<dtype> 0x<last> 0x<vc> 0x<ack> 0x<wait> 0x<len_hi> 0x<len_lo> <payload...>`
  - Example (`F0 52`): `0x39 0x01 0x00 0x00 0x00 0x00 0x02 0xf0 0x52`
- **`rx_cmd`:** `0x<rx_len> 0x<dtype> 0x<last> 0x<vc> 0x<ack> 0x<wait> 0x<len_hi> 0x<len_lo> <reg>`
  - Example (read 16 bytes of `0xB2`): `0x10 0x06 0x01 0x00 0x00 0x00 0x00 0x01 0xb2`

## 5. Device Tree (`dtbo`) Properties

Under `/soc/qcom,mdss_mdp@ae00000/qcom,mdss_dsi_ch13726a_amoled_video/qcom,mdss-dsi-display-timings/timing@0`:
- `qcom,mdss-dsi-bypass-ram-command` — `28 00` → `F0 50` → `B9 00` → `F0 52` → custom 120 Hz `B2–BA` → `29 00`
- `qcom,mdss-dsi-ram-command` — `28 00` → `F0 50` → `B9 11` → `F0 52` → 60 Hz `B2–BA` (stock unless changed) → `29 00`

## 6. Reading the mode the panel is in

`/sys/kernel/debug/dri/0/state` names the bottom display's current mode: `1080x1240x120` or `1080x1240x60`. Reading it takes about 1.6 ms and needs root but no running app, which is how Rescreen's bridge knows when a game has dropped the display to 60 Hz.

A 120 Hz curve made for `B9 00` looks about half as bright when the panel runs at 60 Hz, so each mode needs its own curve.

# Top panel: ICNA3520

## 7. 20-point gamma bank (page `9F 0A`)

Points run from **black (0) to white (19)** and a **lower value is brighter**. Values must rise from point 0 to point 19.

| Channel | Points 0-9 | Points 10-19 |
| --- | --- | --- |
| **Red** | `0xB9` | `0xBA` |
| **Green** | `0xBB` | `0xBC` |
| **Blue** | `0xBD` | `0xBE` |

Order of the writes: `9C A5 A5`, `FD 5A 5A`, `9F 0A`, the six registers, then `9F 00`.

Each register holds 10 points in 15 bytes plus a last byte: `0x00` for points 0-9, `0x88` for points 10-19. Two points (`a`, then `b`) take 3 bytes:

- **Byte 0:** `(((b >> 8) & 0xF) << 4) | ((a >> 8) & 0xF)`
- **Byte 1:** `a & 0xFF`
- **Byte 2:** `b & 0xFF`

## 8. Factory curve

The same for red, green and blue:

`[0, 2, 5, 9, 15, 22, 42, 69, 103, 123, 1021, 1304, 1380, 1459, 1541, 1625, 1800, 1891, 1985, 2032]`

- There is no point between about gray 64 and 128: point 9 sits near 56 and point 10 near 128.
- White is close to the panel's limit. It can brighten a lot, but darken only about 1%.
