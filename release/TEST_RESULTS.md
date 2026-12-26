# Test results for 0.7

26 December 2026.

## Automated tests

`tools/test.ps1` runs these on a PC. All 59 passed.

| Tests | Passed | What they check |
|---|---|---|
| Rust library | 27 | Curves, packets, reading saved scripts, DTBO patching, which gray each point controls |
| App | 25 | Sliders and curve staying in step, Undo, Stock, saving and loading, the 15 profiles, the scripts, what the bridge accepts |
| Desktop tuner | 7 | The same slider curves as the app, script and DTBO handling |

New in this version: every script is checked against AYN's limits (one row, under 1024 characters, the command within 255), and each kind of profile is run the way AYN's runner does, cut off after 255 characters, and must still send exactly the packets the app sends.

## On an AYN Thor without root

| Test | Result |
|---|---|
| Bridge started from Run script as Root, then back to the app with Thor settings closed | Pass |
| App fully stopped, bottom display switched to 60 Hz and back to 120 Hz | Pass: each curve sent once. Done with the refresh-rate setting |
| App fully stopped, a game (Vampire Survivors) drops the bottom display to 60 Hz by itself | Pass: the 60 Hz curve was sent within about a second, and the 120 Hz curve again after the game closed |
| Screens off and on again with the power button | Pass |
| Lists for the Top, Bottom 120 Hz and Bottom 60 Hz: save, change, load | Pass: the same curve came back, the other two were untouched |
| 120 Hz profile run by hand from Run script as Root | Pass: returned to the app; a copy that writes to a file instead of the panel produced all 14 packets exactly |
| 60 Hz profile run by hand from Run script as Root | Pass: returned to the app; what it sent was not captured |
| Top profile run by hand from Run script as Root | Pass: returned to the app; what it sent was not captured |
| Bridge against stand-in panels and a stand-in DTBO file: start, rate switches, sleep and wake at both rates, backup, flash, wrong slot, damaged image, junk input | Pass |
| **Keep 120 Hz in games**, with Vampire Survivors | Pass: on, both displays stayed at 120 Hz; off while the game ran, both dropped to 60 Hz; on again, back to 120 Hz. Read from the kernel. Choosing 60 Hz in the Thor's own settings works the same with it on or off. After a restart it was still on, before the app or the bridge ran. With a bridge from an older version, the app asks to run the bridge script again and the switch stays off |
| Thor restarted, then the bridge script run again | Pass |
| Bake DTBO, Flash DTBO, restart | Pass: the Thor started normally, and before the bridge ran its live device tree held exactly the baked commands for both rates (246 bytes each, 36 before) |
| Reflash Stock, restart | Pass: the partition matched the original byte for byte, and the live commands were the same as before the test |

## Not tested

- Root mode on a rooted Thor
- Recovering with fastboot. The DTBO test used the app's own backup
- Writing a DTBO on slot a. The test Thor runs from slot b
- **Other file** on the Thor (reading older scripts is covered by the automated tests)
