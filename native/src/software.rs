//! The software curves: a color table the display chip applies before the picture reaches a panel.
//!
//! A curve has the Bottom's 34 points per color on both screens, 0-1023, higher = brighter. A point's
//! factory value is its own gray, so the factory curve changes nothing. The chip's picture controls go with it.

use crate::sliders::BOTTOM_GRAYS;

pub const POINTS: usize = 34;
pub const MAX: i32 = 1023;
/// Entries per color in the display chip's table.
pub const TABLE: usize = 1024;

/// The factory curve of one color.
pub fn stock() -> [i32; POINTS] {
    BOTTOM_GRAYS.map(|g| (g * MAX * 2 + 255) / 510)
}

/// The display chip's table for red, green and blue: straight lines between the curve's points.
/// None unless there are three curves of whole numbers in range that never fall.
pub fn table(curves: &[i32]) -> Option<[[u32; TABLE]; 3]> {
    if curves.len() != 3 * POINTS || curves.iter().any(|v| !(0..=MAX).contains(v)) {
        return None;
    }
    let at = stock();
    let mut out = [[0; TABLE]; 3];
    for (color, points) in out.iter_mut().zip(curves.chunks(POINTS)) {
        if points.windows(2).any(|p| p[0] > p[1]) {
            return None;
        }
        let mut i = 0;
        for (x, entry) in color.iter_mut().enumerate() {
            let x = x as i32;
            while i + 2 < POINTS && x > at[i + 1] {
                i += 1;
            }
            let (x0, x1) = (at[i], at[i + 1]);
            let (a, b) = (points[i], points[i + 1]);
            *entry = (a + ((b - a) * (x - x0) * 2 + (x1 - x0)) / (2 * (x1 - x0))) as u32;
        }
    }
    Some(out)
}

#[derive(Debug, PartialEq)]
pub enum Screen {
    Top,
    Bottom,
}

/// The display chip's picture controls, 0-100 each. 50 is what the firmware set, or nothing.
#[derive(Debug, PartialEq, Clone, Copy)]
pub struct Picture {
    pub brightness: i32,
    pub contrast: i32,
    pub color: i32,
    pub hue: i32,
    pub sharpness: i32,
}

impl Picture {
    pub const FACTORY: Picture = Picture { brightness: 50, contrast: 50, color: 50, hue: 50, sharpness: 50 };
}

/// The display service's picture adjustment. It takes hue -180 to 180 degrees, saturation and contrast -1 to 1,
/// and brightness -255 to 255.
#[repr(C)]
#[derive(Debug, PartialEq, Clone, Copy, Default)]
pub struct Adjustment {
    pub flags: u32,
    pub hue: i32,
    pub saturation: f32,
    pub brightness: f32,
    pub contrast: f32,
    pub saturation_threshold: f32,
}

/// How far the Hue slider turns the colors each way. All 180 degrees would make its steps too coarse.
const HUE_REACH: f32 = 60.0;

impl Adjustment {
    /// The firmware's own adjustment (the Top's has extra saturation) with the sliders on top: 50 leaves a
    /// value alone, 0 and 100 are the lowest and highest the service takes.
    pub fn with(self, p: Picture) -> Adjustment {
        let toward = |from: f32, slider: i32, most: f32| {
            let t = (slider - 50) as f32 / 50.0;
            from + t * if t < 0.0 { from + most } else { most - from }
        };
        Adjustment {
            flags: 0,
            hue: (self.hue + toward(0.0, p.hue, HUE_REACH).round() as i32).clamp(-180, 180),
            saturation: toward(self.saturation, p.color, 1.0),
            brightness: toward(self.brightness, p.brightness, 255.0),
            contrast: toward(self.contrast, p.contrast, 1.0),
            saturation_threshold: self.saturation_threshold,
        }
    }

    fn words(self) -> [u32; 5] {
        [self.hue as u32, self.saturation.to_bits(), self.brightness.to_bits(), self.contrast.to_bits(), self.saturation_threshold.to_bits()]
    }

    fn from_words(w: &[u32]) -> Adjustment {
        let f = |i: usize| f32::from_bits(w[i]);
        Adjustment { flags: 0, hue: w[0] as i32, saturation: f(1), brightness: f(2), contrast: f(3), saturation_threshold: f(4) }
    }
}

/// The firmware's adjustment and the one set last, as kept in a file between two runs of the helper.
#[derive(Debug, PartialEq, Clone, Copy)]
pub struct Memory {
    pub firmware: Adjustment,
    pub ours: Adjustment,
}

impl Memory {
    pub fn to_text(self) -> String {
        let all: Vec<String> = self.firmware.words().iter().chain(&self.ours.words()).map(|w| w.to_string()).collect();
        all.join(" ")
    }

    pub fn from_text(text: &str) -> Option<Memory> {
        let w: Vec<u32> = text.split_whitespace().map(|t| t.parse().ok()).collect::<Option<_>>()?;
        (w.len() == 10).then(|| Memory { firmware: Adjustment::from_words(&w), ours: Adjustment::from_words(&w[5..]) })
    }

    /// The firmware's adjustment, given what is set now. If that isn't ours, the firmware changed it, such as
    /// after a restart.
    pub fn firmware_from(memory: Option<Memory>, now: Adjustment) -> Adjustment {
        match memory {
            Some(m) if m.ours.words() == now.words() => m.firmware,
            _ => Adjustment { flags: 0, ..now },
        }
    }
}

/// What the helper program is asked for: `T off`, or `B`, the 102 numbers of a curve and optionally 5 for the
/// picture controls.
pub struct Request {
    pub screen: Screen,
    /// None switches the table off.
    pub table: Option<Box<[[u32; TABLE]; 3]>>,
    pub picture: Picture,
}

pub fn parse_args(args: &[String]) -> Option<Request> {
    let screen = match args.first()?.as_str() {
        "T" => Screen::Top,
        "B" => Screen::Bottom,
        _ => return None,
    };
    if args.len() == 2 && args[1] == "off" {
        return Some(Request { screen, table: None, picture: Picture::FACTORY });
    }
    let numbers: Vec<i32> = args[1..].iter().map(|a| a.parse().ok()).collect::<Option<_>>()?;
    let (curve, picture) = numbers.split_at_checked(3 * POINTS)?;
    let picture = match *picture {
        [] => Picture::FACTORY,
        [brightness, contrast, color, hue, sharpness] if picture.iter().all(|v| (0..=100).contains(v)) => {
            Picture { brightness, contrast, color, hue, sharpness }
        }
        _ => return None,
    };
    let table = Box::new(table(curve)?);
    Some(Request { screen, table: (curve != stock().repeat(3)).then_some(table), picture })
}
