//! Bottom panel (CH13726A, DSI-2): 34 points per color, 0-1023, higher = brighter.
//!
//! Registers are described in docs/GAMMA_MAPPING.md.

use crate::dsi::{dcs_long_write, dcs_short_write, read_script_registers, TOP_PANEL};
use crate::sliders::{anchor_factor, make_rising, TuneParams};

/// Factory 60 Hz curves.
pub const R60: [u16; 34] = [
    0, 134, 166, 207, 229, 266, 296, 320, 356, 383, 408, 431,
    469, 503, 531, 559, 572, 585, 612, 637, 661, 674, 686, 698,
    712, 727, 739, 751, 765, 770, 773, 777, 780, 783,
];

pub const G60: [u16; 34] = [
    0, 208, 230, 231, 254, 274, 295, 315, 346, 372, 395, 416,
    453, 486, 512, 537, 550, 562, 586, 609, 632, 643, 654, 665,
    676, 687, 698, 709, 720, 726, 729, 732, 735, 736,
];

pub const B60: [u16; 34] = [
    0, 226, 240, 255, 279, 309, 336, 359, 394, 423, 446, 469,
    505, 538, 566, 592, 605, 617, 643, 665, 689, 700, 711, 723,
    735, 746, 758, 770, 781, 787, 790, 793, 796, 798,
];

/// Applies the sliders to one color. Point 0 is black and never moves.
pub fn scale_curve_3pt(
    stock: &[u16; 34],
    low_s: f64,
    mid_s: f64,
    high_s: f64,
    white_s: f64,
    master: f64,
) -> [u16; 34] {
    let mut v = [0.0; 34];
    for i in 1..34 {
        let s = anchor_factor(i as f64, [low_s, mid_s, high_s, white_s]) * master;
        v[i] = (stock[i] as f64 * s).clamp(0.0, 1023.0);
    }
    make_rising(&mut v[1..]);
    v.map(|x| x.round() as u16)
}

pub fn generate_curves(p: TuneParams) -> ([u16; 34], [u16; 34], [u16; 34]) {
    (
        scale_curve_3pt(&R60, p.r_low, p.r_mid, p.r_high, p.r_white, p.master),
        scale_curve_3pt(&G60, p.g_low, p.g_mid, p.g_high, p.g_white, p.master),
        scale_curve_3pt(&B60, p.b_low, p.b_mid, p.b_high, p.b_white, p.master),
    )
}

/// Pack 10-bit taps into CH13726A format: 1 MSB byte (2 bits/tap) + up to 4 LSB bytes.
pub fn encode_10bit_taps(taps: &[u16]) -> Vec<u8> {
    let mut buf = Vec::with_capacity((taps.len() + 3) / 4 * 5);
    for chunk in taps.chunks(4) {
        let mut msb = 0u8;
        for (j, &v) in chunk.iter().enumerate() {
            msb |= (((v >> 8) & 0x03) as u8) << (2 * j);
        }
        buf.push(msb);
        for &v in chunk {
            buf.push((v & 0xFF) as u8);
        }
    }
    buf
}

pub fn decode_10bit_taps(buf: &[u8]) -> Vec<u16> {
    let mut taps = Vec::new();
    for chunk in buf.chunks(5) {
        let msb = chunk[0];
        for (j, &lo) in chunk[1..].iter().enumerate() {
            let hi = ((msb >> (2 * j)) & 0x03) as u16;
            taps.push((hi << 8) | lo as u16);
        }
    }
    taps
}

/// Just the curves, without touching the RAM mode.
pub fn build_gamma_cmds(r: &[u16; 34], g: &[u16; 34], b: &[u16; 34]) -> Vec<Vec<u8>> {
    vec![
        dcs_long_write(0xF0, &[0x52]),
        dcs_long_write(0xB2, &encode_10bit_taps(&r[0..12])),
        dcs_long_write(0xB3, &encode_10bit_taps(&r[12..24])),
        dcs_long_write(0xB4, &encode_10bit_taps(&r[24..34])),
        dcs_long_write(0xB5, &encode_10bit_taps(&g[0..12])),
        dcs_long_write(0xB6, &encode_10bit_taps(&g[12..24])),
        dcs_long_write(0xB7, &encode_10bit_taps(&g[24..34])),
        dcs_long_write(0xB8, &encode_10bit_taps(&b[0..12])),
        dcs_long_write(0xB9, &encode_10bit_taps(&b[12..24])),
        dcs_long_write(0xBA, &encode_10bit_taps(&b[24..34])),
    ]
}

/// Display off, RAM mode (register B9 on page 50), curves, display on.
fn build_mode_cmds(ram: u8, r: &[u16; 34], g: &[u16; 34], b: &[u16; 34]) -> Vec<Vec<u8>> {
    let mut cmds = vec![
        dcs_short_write(0x28),
        dcs_long_write(0xF0, &[0x50]),
        dcs_long_write(0xB9, &[ram]),
    ];
    cmds.extend(build_gamma_cmds(r, g, b));
    cmds.push(dcs_short_write(0x29));
    cmds
}

/// 120 Hz mode: RAM bypass (B9 00).
pub fn build_120hz_init_cmds(r: &[u16; 34], g: &[u16; 34], b: &[u16; 34]) -> Vec<Vec<u8>> {
    build_mode_cmds(0x00, r, g, b)
}

/// The panel's own 60 Hz mode: RAM on (B9 11).
pub fn build_60hz_init_cmds(r: &[u16; 34], g: &[u16; 34], b: &[u16; 34]) -> Vec<Vec<u8>> {
    build_mode_cmds(0x11, r, g, b)
}

/// 60 Hz mode with the factory curves.
pub fn build_60hz_restore_cmds() -> Vec<Vec<u8>> {
    build_60hz_init_cmds(&R60, &G60, &B60)
}

/// Reads the curves back out of a saved .sh profile.
pub fn parse_sh_curves(contents: &str) -> Result<([u16; 34], [u16; 34], [u16; 34]), String> {
    let regs = read_script_registers(contents, TOP_PANEL, 0xB2..=0xBA, ".sh file")?;
    let decode_group = |a: usize, b: usize, c: usize| -> Result<[u16; 34], String> {
        let mut raw = Vec::new();
        raw.extend_from_slice(&regs[a]);
        raw.extend_from_slice(&regs[b]);
        raw.extend_from_slice(&regs[c]);
        let taps = decode_10bit_taps(&raw);
        taps.try_into()
            .map_err(|v: Vec<u16>| format!("Expected 34 taps, got {}", v.len()))
    };

    Ok((
        decode_group(0, 1, 2)?,
        decode_group(3, 4, 5)?,
        decode_group(6, 7, 8)?,
    ))
}
