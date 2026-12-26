//! Curve, packet and profile tests. DTBO tests live next to their code in dtbo.rs.

use crate::bottom_panel::*;
use crate::dsi::*;
use crate::sliders::*;
use crate::top_panel::*;


#[test]
fn roundtrip_10bit_taps() {
    let enc = encode_10bit_taps(&R60);
    let dec = decode_10bit_taps(&enc);
    assert_eq!(dec.as_slice(), &R60);
}

#[test]
fn scale_curve_stays_monotonic() {
    let p = TuneParams::default();
    let (r, g, b) = generate_curves(p);
    for arr in [&r, &g, &b] {
        assert_eq!(arr[0], 0);
        assert!(arr.windows(2).all(|w| w[0] <= w[1]));
        assert!(arr[33] <= 1023);
    }
}

#[test]
fn sh_roundtrip_parse() {
    let p = TuneParams::default();
    let (r, g, b) = generate_curves(p);
    let cmds = build_120hz_init_cmds(&r, &g, &b);
    let sh: String = cmds
        .iter()
        .map(|c| format!("echo \"{}\" > \"$TX\"\n", format_tx_cmd(c)))
        .collect();
    let (r2, g2, b2) = parse_sh_curves(&sh).unwrap();
    assert_eq!(r, r2);
    assert_eq!(g, g2);
    assert_eq!(b, b2);
}

#[test]
fn top_sh_roundtrip_parse() {
    let params = TuneParams::default();
    let (r, g, b) = generate_icna_curves(params);
    let commands = build_icna_gamma_cmds(&r, &g, &b);
    let script: String = commands
        .iter()
        .map(|command| format!("echo \"{}\" > \"$TX\"\n", format_tx_cmd(command)))
        .collect();
    let (parsed_r, parsed_g, parsed_b) = parse_top_sh_curves(&script).unwrap();
    assert_eq!(r, parsed_r);
    assert_eq!(g, parsed_g);
    assert_eq!(b, parsed_b);
}

/// AYN's runner takes one row, so a saved profile must be exactly one, with nothing before it.
#[test]
fn saved_scripts_are_one_row_and_reload() {
    let (r, g, b) = generate_curves(TuneParams::default());
    for (hz, cmds) in [(120, build_120hz_init_cmds(&r, &g, &b)), (60, build_60hz_init_cmds(&r, &g, &b))] {
        let sh = build_sh_script(TX_CMD_PATH, &cmds, "My curve.sh").unwrap();
        assert_eq!(sh.lines().count(), 1);
        let (command, packets) = sh.split_once(" #05").unwrap();
        assert!(command.contains("/My?curve.sh|") && command.len() + 2 <= MAX_COMMAND);
        assert_eq!(packets.split(' ').count(), cmds.len());
        assert_eq!(parse_sh_curves(&sh).unwrap(), (r, g, b));
        assert_eq!(script_hz(&sh), hz);
    }

    let (r, g, b) = generate_icna_curves(TuneParams::default());
    let sh = build_sh_script(TOP_TX_CMD_PATH, &build_icna_gamma_cmds(&r, &g, &b), "top.sh").unwrap();
    assert!(build_sh_script(TOP_TX_CMD_PATH, &[], &"x".repeat(200)).is_err());
    assert_eq!(sh.lines().count(), 1);
    assert_eq!(parse_top_sh_curves(&sh).unwrap(), (r, g, b));
    assert_eq!(script_hz(&sh), 0);
}

/// The two modes differ in one byte only: register B9 on page 50.
#[test]
fn sixty_and_120_hz_differ_only_in_the_ram_mode() {
    let a = build_120hz_init_cmds(&R60, &G60, &B60);
    let b = build_60hz_init_cmds(&R60, &G60, &B60);
    let diff: Vec<_> = a.iter().zip(&b).filter(|(x, y)| x != y).collect();
    assert_eq!(diff.len(), 1);
    assert_eq!((&diff[0].0[7..], &diff[0].1[7..]), (&[0xB9, 0x00][..], &[0xB9, 0x11][..]));
    assert_eq!(b, build_60hz_restore_cmds());
}

#[test]
fn ready_made_scripts_are_one_row_and_load() {
    let new = include_str!("../../device-scripts/New120hzCurve.sh");
    let fix = include_str!("../../device-scripts/apply_120hz_fix.sh");
    let stock = include_str!("../../device-scripts/restore_60hz.sh");
    for (sh, hz) in [(new, 120), (fix, 120), (stock, 60)] {
        assert_eq!(sh.trim_end().lines().count(), 1);
        assert!(sh.find(" #").unwrap() + 2 <= MAX_COMMAND);
        assert!(parse_sh_curves(sh).is_ok());
        assert_eq!(script_hz(sh), hz);
    }
    assert_eq!(parse_sh_curves(stock).unwrap(), (R60, G60, B60));
    assert_eq!(include_str!("../../device-scripts/ThorRescreen_Fix_Bootloop.sh").trim_end().lines().count(), 1);
}

#[test]
fn a_cut_off_packet_is_not_loaded() {
    let sh = build_sh_script(TX_CMD_PATH, &build_gamma_cmds(&R60, &G60, &B60), "a.sh").unwrap();
    assert!(parse_sh_curves(&sh).is_ok());
    let cut = &sh[..sh.len() - 3];
    assert!(parse_sh_curves(cut).is_err());
}

#[test]
fn malformed_shell_profiles_are_rejected() {
    assert!(parse_sh_curves("#!/system/bin/sh\necho not-a-packet\n").is_err());
    assert!(parse_top_sh_curves("#!/system/bin/sh\necho not-a-packet\n").is_err());
}

#[test]
fn generated_curves_clamp_and_stay_monotonic() {
    let params = TuneParams {
        master: 4.0,
        r_low: 4.0,
        r_mid: 4.0,
        r_high: 4.0,
        r_white: 4.0,
        g_low: 4.0,
        g_mid: 4.0,
        g_high: 4.0,
        g_white: 4.0,
        b_low: 4.0,
        b_mid: 4.0,
        b_high: 4.0,
        b_white: 4.0,
    };
    let (red, green, blue) = generate_curves(params);
    for curve in [&red, &green, &blue] {
        assert!(curve.iter().all(|value| *value <= 1023));
        assert!(curve.windows(2).all(|pair| pair[0] <= pair[1]));
    }
}

#[test]
fn top_curve_high_and_mid_both_take_effect() {
    let base = TuneParams::default();
    let baseline = generate_icna_curves(base);

    let mut changed_high = base;
    changed_high.r_high = 0.8;
    assert_ne!(baseline.0, generate_icna_curves(changed_high).0);

    let mut changed_mid = base;
    changed_mid.r_mid += 0.25;
    assert_ne!(baseline.0, generate_icna_curves(changed_mid).0);
}


const FIX_R: [u16; 34] = [0, 79, 98, 123, 138, 163, 185, 202, 227, 245, 262, 277, 304, 329, 350, 372, 384, 396, 416, 433, 449, 458, 466, 475, 484, 494, 503, 511, 520, 524, 526, 528, 530, 532];
const FIX_G: [u16; 34] = [0, 80, 90, 94, 110, 126, 144, 161, 183, 198, 212, 227, 254, 282, 307, 333, 352, 368, 389, 406, 421, 429, 437, 445, 453, 462, 470, 478, 487, 492, 495, 497, 500, 500];
const FIX_B: [u16; 34] = [0, 108, 116, 126, 143, 165, 186, 205, 230, 248, 263, 279, 306, 333, 358, 383, 400, 414, 436, 452, 469, 476, 485, 493, 503, 511, 520, 530, 539, 544, 547, 549, 552, 553];

fn top(low: f64, mid: f64, high: f64, white: f64) -> [u16; 20] {
    scale_icna_curve_3pt(&ICNA_STOCK, low, mid, high, white, 1.0)
}

#[test]
fn top_at_75_is_the_factory_curve() {
    assert_eq!(top(1.0, 1.0, 1.0, 1.0), ICNA_STOCK);
}

#[test]
fn top_sliders_move_only_their_own_grays() {
    let low = top(0.8, 1.0, 1.0, 1.0);
    let white = top(1.0, 1.0, 1.0, 1.05);
    for k in 0..20 {
        if low[k] != ICNA_STOCK[k] { assert!(TOP_GRAYS[k] < 60, "Low moved point {k}"); }
        if white[k] != ICNA_STOCK[k] { assert!(TOP_GRAYS[k] > 190, "White moved point {k}"); }
    }
    // Darker means a higher value on this panel.
    assert!(low[4] > ICNA_STOCK[4] && white[19] < ICNA_STOCK[19]);
}

#[test]
fn a_slider_acts_the_same_at_the_same_gray_on_both_panels() {
    let f = [0.6, 0.8, 1.1, 0.9];
    for g in [16, 24, 40, 128, 140, 168, 216, 255] {
        let b = BOTTOM_GRAYS.iter().position(|&x| x == g);
        if let Some(b) = b {
            assert_eq!(anchor_factor(gray_position(g), f), anchor_factor(b as f64, f));
        }
    }
    assert!(TOP_GRAYS.windows(2).all(|w| gray_position(w[0]) < gray_position(w[1])));
}

#[test]
fn gray_labels_agree_with_the_tap_maps() {
    // The patches TapFinder shows. A point that moved some patches but not the ones on either side
    // must control a gray between those two.
    const PATCHES: [i32; 32] = [
        0, 1, 2, 3, 4, 6, 8, 10, 12, 16, 20, 24, 28, 32, 40, 48,
        56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 208, 224, 232, 240, 248, 255,
    ];
    let maps: [(&str, &[i32]); 2] = [
        (include_str!("../../docs/tapmaps/tapmap_bottom.txt"), &BOTTOM_GRAYS),
        (include_str!("../../docs/tapmaps/tapmap_top.txt"), &TOP_GRAYS),
    ];
    for (map, labels) in maps {
        assert!(labels.windows(2).all(|w| w[0] < w[1]));
        let mut checked = 0;
        for line in map.lines().filter_map(|l| l.strip_prefix("point ")) {
            let (point, rest) = line.split_once(": ").unwrap();
            let Some((_, grays)) = rest.split_once(" -> ") else { continue };
            let hit: Vec<usize> = grays.split(',')
                .map(|g| PATCHES.iter().position(|&p| p == g.trim().parse::<i32>().unwrap()).unwrap()).collect();
            // The longest unbroken run is the point's own range; strays are marking noise. Bottom point 5
            // has two of equal length: the darker one fits its neighbors (3: 4-56, 7: 20-40).
            let mut runs: Vec<&[usize]> = hit.chunk_by(|a, b| a + 1 == *b).collect();
            runs.sort_by_key(|r| std::cmp::Reverse(r.len())); // stable: ties keep the darker run first
            let run = runs[0];
            let below = if run[0] == 0 { -1 } else { PATCHES[run[0] - 1] };
            let above = PATCHES.get(run[run.len() - 1] + 1).copied().unwrap_or(256);
            let label = labels[point.parse::<usize>().unwrap()];
            assert!(below < label && label < above, "point {point}: {label} not in {below}..{above}");
            checked += 1;
        }
        assert!(checked >= 14);
    }
}

#[test]
fn each_color_goes_to_its_own_registers() {
    let regs = |cmds: Vec<Vec<u8>>, of: &[u8]| -> Vec<Vec<u8>> {
        cmds.into_iter().filter(|c| c.len() > 9 && of.contains(&c[7])).collect()
    };
    let all_b: Vec<u8> = (0xB2..=0xBA).collect();
    let all_t: Vec<u8> = (0xB9..=0xBE).collect();
    let base_b = regs(build_gamma_cmds(&R60, &G60, &B60), &all_b);
    let base_t = regs(build_icna_gamma_cmds(&ICNA_STOCK, &ICNA_STOCK, &ICNA_STOCK), &all_t);
    for ch in 0..3 {
        for point in 0..34 {
            let mut c = [R60, G60, B60];
            c[ch][point] ^= 1;
            let new = regs(build_gamma_cmds(&c[0], &c[1], &c[2]), &all_b);
            let moved: Vec<u8> = base_b.iter().zip(&new).filter(|(a, b)| a != b).map(|(a, _)| a[7]).collect();
            assert_eq!(moved, [0xB2 + 3 * ch as u8 + (point / 12) as u8]);
        }
        for point in 0..20 {
            let mut c = [ICNA_STOCK; 3];
            c[ch][point] ^= 1;
            let new = regs(build_icna_gamma_cmds(&c[0], &c[1], &c[2]), &all_t);
            let moved: Vec<u8> = base_t.iter().zip(&new).filter(|(a, b)| a != b).map(|(a, _)| a[7]).collect();
            assert_eq!(moved, [0xB9 + 2 * ch as u8 + (point / 10) as u8]);
        }
    }
}

#[test]
fn white_keeps_working_past_its_neighbors() {
    // Bottom: every step but the ones past the panel's own maximum. Top: brightening only, since
    // stock white is already within 15 steps of the darkest value the register can hold.
    let bottom = |v: i32| scale_curve_3pt(&R60, 1.0, 1.0, 1.0, v as f64 / 75.0, 1.0);
    for v in 2..=97 { assert_ne!(bottom(v), bottom(v - 1), "bottom white {v}"); }
    let t = |v: i32| top(1.0, 1.0, 1.0, v as f64 / 75.0);
    for v in 76..=100 { assert_ne!(t(v), t(v - 1), "top white {v}"); }
}

#[test]
fn the_120hz_fix_curve_is_unchanged() {
    // Sliders 44/48/51/51 etc. as shipped; values from the previous version of this function.
    let f = |v: i32| v as f64 / 75.0;
    assert_eq!(scale_curve_3pt(&R60, f(44), f(48), f(51), f(51), 1.0), FIX_R);
    assert_eq!(scale_curve_3pt(&G60, f(29), f(40), f(50), f(51), 1.0), FIX_G);
    assert_eq!(scale_curve_3pt(&B60, f(36), f(44), f(51), f(52), 1.0), FIX_B);
    // The command-line tool and the ready-made script give the same curve as the app.
    assert_eq!(generate_curves(TuneParams::default()), (FIX_R, FIX_G, FIX_B));
    let script = include_str!("../../device-scripts/apply_120hz_fix.sh");
    assert_eq!(parse_sh_curves(script).unwrap(), (FIX_R, FIX_G, FIX_B));
}

#[test]
fn top_high_now_does_something() {
    assert_ne!(top(1.0, 1.0, 1.2, 1.0), ICNA_STOCK);
}

#[test]
fn bottom_at_75_is_the_factory_curve() {
    let (r, g, b) = generate_curves(TuneParams {
        master: 1.0, r_low: 1.0, r_mid: 1.0, r_high: 1.0, r_white: 1.0,
        g_low: 1.0, g_mid: 1.0, g_high: 1.0, g_white: 1.0,
        b_low: 1.0, b_mid: 1.0, b_high: 1.0, b_white: 1.0,
    });
    assert_eq!((r, g, b), (R60, G60, B60));
}

/// The same file checks the desktop tuner's copy of this maths (desktop/test_live_tuner.py).
#[test]
fn slider_curves_match_the_shared_test_data() {
    let list = |s: &str| -> Vec<i32> { s.trim().split(',').map(|v| v.parse().unwrap()).collect() };
    let mut rows = 0;
    for line in include_str!("../testdata/slider_curves.txt").lines().filter(|l| !l.starts_with('#')) {
        let part: Vec<&str> = line.split('|').collect();
        let mut f = [0.0; 13];
        for (f, v) in f.iter_mut().zip(list(part[1])) {
            *f = v as f64 / 75.0;
        }
        let p = crate::sliders::TuneParams::from_factors(f);
        let got: Vec<i32> = if part[0].trim() == "top" {
            let (r, g, b) = crate::top_panel::generate_icna_curves(p);
            [r, g, b].concat().iter().map(|&v| v as i32).collect()
        } else {
            let (r, g, b) = crate::bottom_panel::generate_curves(p);
            [r, g, b].concat().iter().map(|&v| v as i32).collect()
        };
        assert_eq!(got, list(part[2]), "{line}");
        rows += 1;
    }
    assert!(rows > 20);
}

/// Each slider owns one point: it moves that one fully and the other sliders' points not at all.
#[test]
fn each_app_slider_owns_one_point() {
    for (top, n, own) in [(false, 34, [1, 9, 19, 33]), (true, 20, [6, 9, 17, 19])] {
        let w = slider_weights(top);
        assert_eq!(w.len(), 4 * n);
        for s in 0..4 {
            assert_eq!(w[s * n], 0.0, "black moved");
            for (k, &p) in own.iter().enumerate() {
                assert_eq!(w[s * n + p], if k == s { 1.0 } else { 0.0 });
            }
        }
        for i in 1..n {
            let sum: f64 = (0..4).map(|s| w[s * n + i]).sum();
            assert!((sum - 1.0).abs() < 1e-9, "point {i} follows the sliders by {sum}");
        }
    }
}

/// The factory software curve is a table that changes nothing, and one point only moves what is around it.
#[test]
fn software_table() {
    use crate::software::{parse_args, stock, table, Picture, Screen, POINTS};
    let flat = stock().repeat(3);
    let t = table(&flat).unwrap();
    assert!(t.iter().all(|c| c.iter().enumerate().all(|(i, &v)| v == i as u32)), "factory changes something");

    let mut edited = flat.clone();
    edited[POINTS + 20] -= 30; // green at gray 200
    let e = table(&edited).unwrap();
    let at = |p: usize| stock()[p] as usize;
    assert_eq!(e[1][at(20)], t[1][at(20)] - 30);
    assert_eq!((e[0], e[2]), (t[0], t[2]));
    assert_eq!(e[1][..=at(19)], t[1][..=at(19)]);
    assert_eq!(e[1][at(21)..], t[1][at(21)..]);
    assert!(e[1].windows(2).all(|w| w[0] <= w[1]));

    let mut falls = flat.clone();
    falls[5] = 1000;
    let mut high = flat.clone();
    high[33] = 1024;
    for bad in [&falls[..], &high[..], &flat[1..], &[]] {
        assert!(table(bad).is_none());
    }

    let args = |text: &str| -> Vec<String> { text.split(' ').map(String::from).collect() };
    let off = parse_args(&args("B off")).unwrap();
    assert!(off.screen == Screen::Bottom && off.table.is_none() && off.picture == Picture::FACTORY);
    let numbers: Vec<String> = edited.iter().map(|v| v.to_string()).collect();
    let curve = numbers.join(" ");
    let got = parse_args(&args(&format!("T {curve}"))).unwrap();
    assert!(got.screen == Screen::Top && *got.table.unwrap() == e && got.picture == Picture::FACTORY);
    let got = parse_args(&args(&format!("T {curve} 0 20 40 60 100"))).unwrap();
    assert_eq!(got.picture, Picture { brightness: 0, contrast: 20, color: 40, hue: 60, sharpness: 100 });
    for bad in ["1", "1 2 3 4", "1 2 3 4 101", "1 2 3 4 -1", "1 2 3 4 5 6"] {
        assert!(parse_args(&args(&format!("T {curve} {bad}"))).is_none(), "accepted {bad}");
    }
    for bad in ["", "T", "X off", "T on", "T 1 2 3", "off"] {
        assert!(parse_args(&args(bad)).is_none(), "accepted {bad}");
    }
}

/// The picture sliders start from what the firmware set and reach the ends of what the display service takes.
#[test]
fn picture_controls() {
    use crate::software::{Adjustment, Memory, Picture};
    // What AYN sets on the Top.
    let ayn = Adjustment { hue: -2, saturation: 0.18, ..Default::default() };
    assert_eq!(ayn.with(Picture::FACTORY), ayn);
    let ends = |v| ayn.with(Picture { brightness: v, contrast: v, color: v, hue: v, sharpness: v });
    assert_eq!(ends(0), Adjustment { hue: -62, saturation: -1.0, brightness: -255.0, contrast: -1.0, ..ayn });
    assert_eq!(ends(100), Adjustment { hue: 58, saturation: 1.0, brightness: 255.0, contrast: 1.0, ..ayn });

    let ours = ends(70);
    let memory = Memory { firmware: ayn, ours };
    assert_eq!(Memory::from_text(&memory.to_text()), Some(memory));
    assert_eq!(Memory::firmware_from(Some(memory), ours), ayn);
    // After a restart, or a change in AYN's settings, what is set now is the firmware's again.
    let other = Adjustment { saturation: 0.3, ..ayn };
    assert_eq!(Memory::firmware_from(Some(memory), other), other);
    assert_eq!(Memory::firmware_from(None, ayn), ayn);
    for bad in ["", "1 2 3", "1 2 3 4 5 6 7 8 9 x"] {
        assert!(Memory::from_text(bad).is_none());
    }
}
