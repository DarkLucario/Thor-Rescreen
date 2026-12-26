//! How the Low / Mid / High / White sliders shape a curve. Shared by both panels.

use std::f64::consts::PI;

/// Where the four sliders (Low, Mid, High, White) act, as Bottom point numbers. The Top uses the same
/// scale through `gray_position`, so a slider has the same share of effect at the same gray on both.
pub const ANCHORS: [f64; 4] = [1.0, 9.0, 19.0, 33.0];

/// Rough gray (0-255) each curve point controls, dark to bright, from docs/tapmaps (2026-12-17).
/// Estimated from their neighbors: Bottom's even points and 29-33, Top's 15, 18 and 19. Those were
/// not tested or showed no visible change.
pub const BOTTOM_GRAYS: [i32; 34] = [
    0, 10, 13, 16, 20, 24, 32, 40, 48, 60, 76, 96, 112, 128, 140, 152, 160,
    168, 180, 190, 200, 208, 216, 224, 232, 240, 244, 249, 250, 251, 252, 253, 254, 255,
];
pub const TOP_GRAYS: [i32; 20] = [
    0, 16, 18, 22, 26, 30, 38, 44, 50, 56, 128, 147, 152, 158, 164, 168, 172, 176, 216, 255,
];

/// A gray's place on the shared scale: the (fractional) Bottom point that controls it.
pub fn gray_position(gray: i32) -> f64 {
    let g = gray.clamp(0, 255);
    let i = BOTTOM_GRAYS.iter().rposition(|&b| b <= g).unwrap_or(0);
    if i == 33 {
        return 33.0;
    }
    i as f64 + (g - BOTTOM_GRAYS[i]) as f64 / (BOTTOM_GRAYS[i + 1] - BOTTOM_GRAYS[i]) as f64
}

/// Slider factor at a position: each slider has full effect at its own anchor and blends smoothly
/// (cosine) to the next one. Before Low it is Low, after White it is White.
pub fn anchor_factor(pos: f64, f: [f64; 4]) -> f64 {
    blend(pos, ANCHORS, f)
}

fn blend(pos: f64, at: [f64; 4], f: [f64; 4]) -> f64 {
    if pos <= at[0] {
        return f[0];
    }
    for i in 0..3 {
        if pos <= at[i + 1] {
            let u = (pos - at[i]) / (at[i + 1] - at[i]);
            return f[i] + (f[i + 1] - f[i]) * (0.5 - 0.5 * (PI * u).cos());
        }
    }
    f[3]
}

/// The curve point each slider (Low, Mid, High, White) sits on in the app, nearest to its anchor. The Top's
/// Low is further in: points 1-5 hold 2 to 22 there, so a slider step rounded to no change at all.
const BOTTOM_SLIDER_POINTS: [usize; 4] = [1, 9, 19, 33];
const TOP_SLIDER_POINTS: [usize; 4] = [6, 9, 17, 19];

/// How far each curve point follows each slider in the app: four rows (Low, Mid, High, White) of one
/// weight per point. A slider moves its own point fully (1) and the other sliders' points not at all
/// (0), so each can show and set the height of the line at its point. Black never moves.
pub fn slider_weights(top: bool) -> Vec<f64> {
    let (grays, points) =
        if top { (&TOP_GRAYS[..], TOP_SLIDER_POINTS) } else { (&BOTTOM_GRAYS[..], BOTTOM_SLIDER_POINTS) };
    let own = points.map(|p| gray_position(grays[p]));
    let mut out = Vec::with_capacity(4 * grays.len());
    for s in 0..4 {
        let only = std::array::from_fn(|i| if i == s { 1.0 } else { 0.0 });
        out.push(0.0);
        out.extend(grays[1..].iter().map(|&g| blend(gray_position(g), own, only)));
    }
    out
}

/// Closest rising curve (isotonic fit). Where points would cross, they meet at their average, so a
/// slider that runs into its neighbors moves them along instead of having no effect.
pub(crate) fn make_rising(v: &mut [f64]) {
    let mut blocks: Vec<(f64, usize)> = Vec::with_capacity(v.len());
    for &x in v.iter() {
        blocks.push((x, 1));
        while blocks.len() > 1 && blocks[blocks.len() - 2].0 > blocks[blocks.len() - 1].0 {
            let (b, nb) = blocks.pop().unwrap();
            let (a, na) = blocks.pop().unwrap();
            blocks.push(((a * na as f64 + b * nb as f64) / (na + nb) as f64, na + nb));
        }
    }
    let mut i = 0;
    for (mean, n) in blocks {
        v[i..i + n].fill(mean);
        i += n;
    }
}

/// Slider factors for one panel: 1.0 = factory. The default is the 120 Hz fix for the Bottom.
#[derive(Clone, Copy, Debug)]
pub struct TuneParams {
    pub master: f64,
    pub r_low: f64,
    pub r_mid: f64,
    pub r_high: f64,
    pub r_white: f64,
    pub g_low: f64,
    pub g_mid: f64,
    pub g_high: f64,
    pub g_white: f64,
    pub b_low: f64,
    pub b_mid: f64,
    pub b_high: f64,
    pub b_white: f64,
}

/// The 120 Hz fix as slider values (75 = factory): master, then low, mid, high, white for red, green, blue.
pub const FIX_SLIDERS: [i32; 13] = [75, 44, 48, 51, 51, 29, 40, 50, 51, 36, 44, 51, 52];

impl Default for TuneParams {
    fn default() -> Self {
        Self::from_factors(FIX_SLIDERS.map(|v| v as f64 / 75.0))
    }
}

impl TuneParams {
    /// From the app's slider order: master, then Low / Mid / High / White for red, green and blue.
    pub fn from_factors(f: [f64; 13]) -> Self {
        Self {
            master: f[0],
            r_low: f[1], r_mid: f[2], r_high: f[3], r_white: f[4],
            g_low: f[5], g_mid: f[6], g_high: f[7], g_white: f[8],
            b_low: f[9], b_mid: f[10], b_high: f[11], b_white: f[12],
        }
    }
}
