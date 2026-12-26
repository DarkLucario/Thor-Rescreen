# Test results for 0.8

26 December 2026.

## Automated tests

`tools/test.ps1` runs these on a PC. All 72 passed.

| Tests | Passed | What they check |
|---|---|---|
| Rust library | 29 | Curves, the software curve's table, the picture controls and how the firmware's own settings are kept, packets, reading saved scripts, DTBO patching, which gray each point controls |
| App | 36 | Every slider of every curve going from 0 to 100, and the ends being the panel's ends; sliders and curve staying in step, steps there and back; 60 simulated gray calibrations; software curves, the picture sliders, their profiles and bridge messages; Undo, Stock, saving and loading, the 15 profiles, the scripts, what the bridge accepts, the curve buttons never flashing |
| Desktop tuner | 7 | The same slider curves as the app, script and DTBO handling |

Every script is checked against AYN's limits (one row, under 1024 characters, the command within 255), and each kind of profile is run the way AYN's runner does, cut off after 255 characters, and must still send exactly the packets the app sends.

## On an AYN Thor without root

| Test | Result |
|---|---|
| Controller, with the Thor's own buttons: LT/RT, RB, X, B from the curve and from a slider, no highlight around the curve | Pass |
| **Picture sliders** on both screens: all five moved, Peek, Undo, Stock | Pass: the driver's value changed with every step except Sharp, which the service took and read back, and Stock put AYN's own settings back |
| Picture sliders after sleep, on the Top | Pass: sent again within about 2 seconds of waking |
| **Full calibration** of the software curve on both screens: 4 levels, 16 picks each, Show before and after, Done, Undo, Redo | Pass. Picks were made by a script, so this tests the steps, not the eye |
| LT and RT | Pass: both swap the screens |
| **Refresh** | Pass: AYN's refresh ran on both screens and ended by itself |
| **Software curve**, both screens: drag on the Top, D-pad with Y held on the Bottom, Peek, Undo, Stock | Pass: after each step the display driver had a table, or none, as it should. Read from the driver, not judged by eye |
| Software profile (Top) with picture sliders moved: save, Stock, load | Pass: the same slider values came back |
| Software curves after switching 120 Hz and 60 Hz, and after leaving the app | Pass: both stayed |
| Software curves after 12 seconds of sleep | Pass: both there within about 2 seconds of waking. Repeated with the app fully stopped: the same |
| Live updates through the bridge, software curve | About 50 ms each during a drag (it was 210 ms) |
| **Apply** on the Top with live apply off, after undoing a software edit | Pass: the old software curve is cleared |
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
| **Stock** with a DTBO backup present | Pass: no flashing offer. It was tried on a curve already at factory; the reset and Undo are covered by the automated tests |
| Thor restarted, then the bridge script run again | Pass |
| Bake DTBO, Flash DTBO, restart | Pass: the Thor started normally, and before the bridge ran its live device tree held exactly the baked commands for both rates (246 bytes each, 36 before) |
| Flash stock curve (named Reflash Stock in 0.7), restart | Pass: the partition matched the original byte for byte, and the live commands were the same as before the test |

## Not tested

- Root mode on a rooted Thor
- How the software curves, the picture sliders and a finished calibration look, judged by eye. **Sharp** may turn out to do little
- The other checks above marked with a DTBO, a game or a restart were made with 0.7 and not repeated
- Recovering with fastboot. The DTBO test used the app's own backup
- Writing a DTBO on slot a. The test Thor runs from slot b
- **Other file** on the Thor (reading older scripts is covered by the automated tests)
