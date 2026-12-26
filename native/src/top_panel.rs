//! Top panel (ICNA3520, DSI-1): 20 points per color, 0-2047, LOWER = brighter.
//!
//! Registers b9-be on page 9f=0a, in order from black (point 0) to white (point 19).

use crate::dsi::{dcs_long_write, read_script_registers, BOTTOM_PANEL};
use crate::sliders::{anchor_factor, gray_position, make_rising, TuneParams, TOP_GRAYS};

/// Factory curve, the same for red, green and blue.
pub const ICNA_STOCK: [u16; 20] = [
    0, 2, 5, 9, 15, 22, 42, 69, 103, 123,
    1021, 1304, 1380, 1459, 1541, 1625, 1800, 1891, 1985, 2032,
];

/// Applies the sliders to one color.
pub fn scale_icna_curve_3pt(
    stock: &[u16; 20],
    low_s: f64,
    mid_s: f64,
    high_s: f64,
    white_s: f64,
    master: f64,
) -> [u16; 20] {
    // Register order runs from black (point 0) to white (point 19), and a lower value is brighter
    // (checked on the panel on 2026-12-06). Each point is scaled in proportion to its own value:
    // value / factor, so a factor above 1 lowers it (brighter) and below 1 raises it (darker), by
    // the same share at every point, as on the Bottom panel. Point 0 is left at stock, like the
    // Bottom panel's point 0. Values must keep rising from black to white.
    let mut v = [stock[0] as f64; 20];
    for k in 1..20 {
        let s = anchor_factor(gray_position(TOP_GRAYS[k]), [low_s, mid_s, high_s, white_s]) * master;
        v[k] = (stock[k] as f64 / s.max(1e-3)).clamp(0.0, 2047.0);
    }
    make_rising(&mut v[1..]);
    v.map(|x| x.round() as u16)
}

pub fn generate_icna_curves(p: TuneParams) -> ([u16; 20], [u16; 20], [u16; 20]) {
    (
        scale_icna_curve_3pt(&ICNA_STOCK, p.r_low, p.r_mid, p.r_high, p.r_white, p.master),
        scale_icna_curve_3pt(&ICNA_STOCK, p.g_low, p.g_mid, p.g_high, p.g_white, p.master),
        scale_icna_curve_3pt(&ICNA_STOCK, p.b_low, p.b_mid, p.b_high, p.b_white, p.master),
    )
}

/// Packs 10 points (half a color) into one register: 15 data bytes plus a fixed trailer.
pub fn encode_icna_half(taps: &[u16], trailer: u8) -> [u8; 16] {
    let mut out = [0u8; 16];
    for k in 0..5 {
        let a = taps[2 * k].min(2047);
        let b = taps[2 * k + 1].min(2047);
        out[3 * k] = ((((b >> 8) & 0x0F) as u8) << 4) | (((a >> 8) & 0x0F) as u8);
        out[3 * k + 1] = (a & 0xFF) as u8;
        out[3 * k + 2] = (b & 0xFF) as u8;
    }
    out[15] = trailer;
    out
}

pub fn decode_icna_half(buf: &[u8]) -> Result<[u16; 10], String> {
    if buf.len() < 15 {
        return Err(format!("Expected >=15 bytes, got {}", buf.len()));
    }
    let mut taps = [0u16; 10];
    for k in 0..5 {
        let hi = buf[3 * k];
        let a_hi = (hi & 0x0F) as u16;
        let b_hi = ((hi >> 4) & 0x0F) as u16;
        taps[2 * k] = (a_hi << 8) | buf[3 * k + 1] as u16;
        taps[2 * k + 1] = (b_hi << 8) | buf[3 * k + 2] as u16;
    }
    Ok(taps)
}

pub fn build_icna_gamma_cmds(r: &[u16; 20], g: &[u16; 20], b: &[u16; 20]) -> Vec<Vec<u8>> {
    vec![
        dcs_long_write(0x9C, &[0xA5, 0xA5]),
        dcs_long_write(0xFD, &[0x5A, 0x5A]),
        dcs_long_write(0x9F, &[0x0A]),
        dcs_long_write(0xB9, &encode_icna_half(&r[0..10], 0x00)),
        dcs_long_write(0xBA, &encode_icna_half(&r[10..20], 0x88)),
        dcs_long_write(0xBB, &encode_icna_half(&g[0..10], 0x00)),
        dcs_long_write(0xBC, &encode_icna_half(&g[10..20], 0x88)),
        dcs_long_write(0xBD, &encode_icna_half(&b[0..10], 0x00)),
        dcs_long_write(0xBE, &encode_icna_half(&b[10..20], 0x88)),
        dcs_long_write(0x9F, &[0x00]),
    ]
}

/// Reads the curves back out of a saved .sh profile.
pub fn parse_top_sh_curves(contents: &str) -> Result<([u16; 20], [u16; 20], [u16; 20]), String> {
    let regs = read_script_registers(contents, BOTTOM_PANEL, 0xB9..=0xBE, "top .sh file")?;
    let join_pair = |a: usize, b: usize| -> Result<[u16; 20], String> {
        let lo = decode_icna_half(&regs[a])?;
        let hi = decode_icna_half(&regs[b])?;
        let mut out = [0u16; 20];
        out[0..10].copy_from_slice(&lo);
        out[10..20].copy_from_slice(&hi);
        Ok(out)
    };
    Ok((join_pair(0, 1)?, join_pair(2, 3)?, join_pair(4, 5)?))
}
