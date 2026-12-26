//! Curves, panel packets and DTBO patching for the AYN Thor's two screens.
//!
//! The Android app calls this through [`jni`]; `main.rs` is a small command-line version.

pub mod bottom_panel;
pub mod dsi;
pub mod dtbo;
pub mod jni;
pub mod sliders;
pub mod software;
pub mod top_panel;

#[cfg(test)]
mod tests;
