//! The functions behind the app's NativeLib.java, over a minimal zero-dependency JNI layer.
//!
//! Curves cross as one int array: red, green, blue back to back, each from black to white
//! (34 points each on the Bottom, 20 on the Top), in the panels' own register values.

use std::ffi::{c_char, c_void, CStr, CString};
use std::fs;
use std::ptr;

use crate::bottom_panel::{
    build_120hz_init_cmds, build_60hz_init_cmds, build_gamma_cmds, generate_curves, parse_sh_curves, B60, G60, R60,
};
use crate::dsi::{build_sh_script, script_hz, shell_command, TOP_TX_CMD_PATH, TX_CMD_PATH};
use crate::dtbo::{bake_file, is_patched};
use crate::sliders::{slider_weights, TuneParams, BOTTOM_GRAYS, FIX_SLIDERS, TOP_GRAYS};
use crate::top_panel::{build_icna_gamma_cmds, generate_icna_curves, parse_top_sh_curves, ICNA_STOCK};

type JNIEnv = *mut *const JNINativeInterface;
type JClass = *mut c_void;
type JString = *mut c_void;
type JIntArray = *mut c_void;
type JDoubleArray = *mut c_void;
type JInt = i32;
type JDouble = f64;
type JBoolean = u8;
type JSize = i32;

/// Places in the JNI function table, from the NDK's jni.h.
const NEW_STRING_UTF: usize = 167;
const GET_STRING_UTF_CHARS: usize = 169;
const RELEASE_STRING_UTF_CHARS: usize = 170;
const GET_ARRAY_LENGTH: usize = 171;
const NEW_INT_ARRAY: usize = 179;
const NEW_DOUBLE_ARRAY: usize = 182;
const GET_INT_ARRAY_REGION: usize = 203;
const GET_DOUBLE_ARRAY_REGION: usize = 206;
const SET_INT_ARRAY_REGION: usize = 211;
const SET_DOUBLE_ARRAY_REGION: usize = 214;

#[repr(C)]
pub struct JNINativeInterface {
    table: [*const c_void; 232],
}

/// A function of the JNI table. F must be its C signature.
unsafe fn function<F: Copy>(env: JNIEnv, place: usize) -> F {
    std::mem::transmute_copy(&(**env).table[place])
}

unsafe fn new_jstring(env: JNIEnv, s: &str) -> JString {
    let new: unsafe extern "C" fn(JNIEnv, *const c_char) -> JString = function(env, NEW_STRING_UTF);
    let text = CString::new(s.replace('\0', "")).unwrap_or_default();
    new(env, text.as_ptr())
}

unsafe fn get_string(env: JNIEnv, js: JString) -> String {
    if js.is_null() {
        return String::new();
    }
    let get: unsafe extern "C" fn(JNIEnv, JString, *mut JBoolean) -> *const c_char = function(env, GET_STRING_UTF_CHARS);
    let release: unsafe extern "C" fn(JNIEnv, JString, *const c_char) = function(env, RELEASE_STRING_UTF_CHARS);
    let chars = get(env, js, ptr::null_mut());
    if chars.is_null() {
        return String::new();
    }
    let out = CStr::from_ptr(chars).to_string_lossy().into_owned();
    release(env, js, chars);
    out
}

/// `new` and `set` are the table places for T.
unsafe fn new_array<T>(env: JNIEnv, values: &[T], new: usize, set: usize) -> *mut c_void {
    let new: unsafe extern "C" fn(JNIEnv, JSize) -> *mut c_void = function(env, new);
    let set: unsafe extern "C" fn(JNIEnv, *mut c_void, JSize, JSize, *const T) = function(env, set);
    let array = new(env, values.len() as JSize);
    if !array.is_null() && !values.is_empty() {
        set(env, array, 0, values.len() as JSize, values.as_ptr());
    }
    array
}

/// `get` is the table place for T.
unsafe fn get_array<T: Default + Clone>(env: JNIEnv, array: *mut c_void, get: usize) -> Vec<T> {
    if array.is_null() {
        return Vec::new();
    }
    let length: unsafe extern "C" fn(JNIEnv, *mut c_void) -> JSize = function(env, GET_ARRAY_LENGTH);
    let get: unsafe extern "C" fn(JNIEnv, *mut c_void, JSize, JSize, *mut T) = function(env, get);
    let mut out = vec![T::default(); length(env, array).max(0) as usize];
    if !out.is_empty() {
        get(env, array, 0, out.len() as JSize, out.as_mut_ptr());
    }
    out
}

unsafe fn new_int_array(env: JNIEnv, values: &[JInt]) -> JIntArray {
    new_array(env, values, NEW_INT_ARRAY, SET_INT_ARRAY_REGION)
}

unsafe fn new_double_array(env: JNIEnv, values: &[JDouble]) -> JDoubleArray {
    new_array(env, values, NEW_DOUBLE_ARRAY, SET_DOUBLE_ARRAY_REGION)
}

unsafe fn get_int_array(env: JNIEnv, array: JIntArray) -> Vec<JInt> {
    get_array(env, array, GET_INT_ARRAY_REGION)
}

unsafe fn get_double_array(env: JNIEnv, array: JDoubleArray) -> Vec<JDouble> {
    get_array(env, array, GET_DOUBLE_ARRAY_REGION)
}

// ---------------------------------------------------------------- curves <-> flat arrays

type Curves<const N: usize> = ([u16; N], [u16; N], [u16; N]);

fn flatten<const N: usize>((r, g, b): &Curves<N>) -> Vec<i32> {
    r.iter().chain(g).chain(b).map(|&v| v as i32).collect()
}

/// None unless `raw` holds exactly three curves of N points. Values are held to 0..=max.
fn unflatten<const N: usize>(raw: &[i32], max: i32) -> Option<Curves<N>> {
    if raw.len() != 3 * N { return None; }
    let color = |c: usize| std::array::from_fn(|i| raw[c * N + i].clamp(0, max) as u16);
    Some((color(0), color(1), color(2)))
}

fn bottom_curves(raw: &[i32]) -> Option<Curves<34>> { unflatten(raw, 1023) }
fn top_curves(raw: &[i32]) -> Option<Curves<20>> { unflatten(raw, 2047) }

// ---------------------------------------------------------------- NativeLib.java

/// The factory curves.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_stockCurves(env: JNIEnv, _class: JClass, top: JBoolean) -> JIntArray {
    let flat = if top != 0 { flatten(&(ICNA_STOCK, ICNA_STOCK, ICNA_STOCK)) } else { flatten(&(R60, G60, B60)) };
    new_int_array(env, &flat)
}

/// The 120 Hz fix as slider values.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_fixSliders(env: JNIEnv, _class: JClass) -> JIntArray {
    new_int_array(env, &FIX_SLIDERS)
}

/// One color of the factory software curve.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_softwareStock(env: JNIEnv, _class: JClass) -> JIntArray {
    new_int_array(env, &crate::software::stock())
}

/// The gray (0-255) each curve point controls, dark to bright.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_pointGrays(env: JNIEnv, _class: JClass, top: JBoolean) -> JIntArray {
    if top != 0 { new_int_array(env, &TOP_GRAYS) } else { new_int_array(env, &BOTTOM_GRAYS) }
}

/// How far each point follows the Low, Mid, High and White sliders: four rows of one weight per point.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_sliderWeights(env: JNIEnv, _class: JClass, top: JBoolean) -> JDoubleArray {
    new_double_array(env, &slider_weights(top != 0))
}

/// The factory curves with 13 slider factors applied (see TuneParams::from_factors). Empty if not 13.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_sliderCurves(env: JNIEnv, _class: JClass, top: JBoolean, factors: JDoubleArray) -> JIntArray {
    let Ok(f) = <[f64; 13]>::try_from(get_double_array(env, factors)) else { return new_int_array(env, &[]) };
    let p = TuneParams::from_factors(f);
    let flat = if top != 0 { flatten(&generate_icna_curves(p)) } else { flatten(&generate_curves(p)) };
    new_int_array(env, &flat)
}

/// Shell command that sends curves to a panel. `init` also switches the Bottom to 120 Hz (RAM bypass).
/// Empty if the array has the wrong length.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_applyCommand(env: JNIEnv, _class: JClass, curves: JIntArray, top: JBoolean, init: JBoolean) -> JString {
    let raw = get_int_array(env, curves);
    let text = if top != 0 {
        top_curves(&raw).map(|(r, g, b)| shell_command(TOP_TX_CMD_PATH, &build_icna_gamma_cmds(&r, &g, &b)))
    } else {
        bottom_curves(&raw).map(|(r, g, b)| {
            let cmds = if init != 0 { build_120hz_init_cmds(&r, &g, &b) } else { build_gamma_cmds(&r, &g, &b) };
            shell_command(TX_CMD_PATH, &cmds)
        })
    };
    new_jstring(env, &text.unwrap_or_default())
}

/// Shell command that puts the Bottom in its own 60 Hz mode with these curves. Empty if the length is wrong.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_init60HzCommand(env: JNIEnv, _class: JClass, curves: JIntArray) -> JString {
    let text = bottom_curves(&get_int_array(env, curves))
        .map(|(r, g, b)| shell_command(TX_CMD_PATH, &build_60hz_init_cmds(&r, &g, &b)));
    new_jstring(env, &text.unwrap_or_default())
}

/// Curves as a standalone .sh profile to be saved as `file_name`; empty if they or the name can't be used.
/// A Bottom profile includes the switch to 120 Hz or 60 Hz.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_shellScript(env: JNIEnv, _class: JClass, curves: JIntArray, top: JBoolean, hz60: JBoolean, file_name: JString) -> JString {
    let name = get_string(env, file_name);
    let raw = get_int_array(env, curves);
    let text = if top != 0 {
        top_curves(&raw).and_then(|(r, g, b)| build_sh_script(TOP_TX_CMD_PATH, &build_icna_gamma_cmds(&r, &g, &b), &name).ok())
    } else {
        bottom_curves(&raw).and_then(|(r, g, b)| {
            let cmds = if hz60 != 0 { build_60hz_init_cmds(&r, &g, &b) } else { build_120hz_init_cmds(&r, &g, &b) };
            build_sh_script(TX_CMD_PATH, &cmds, &name).ok()
        })
    };
    new_jstring(env, &text.unwrap_or_default())
}

/// Curves from a saved .sh profile. Empty if it is not a profile for that panel.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_parseScript(env: JNIEnv, _class: JClass, contents: JString, top: JBoolean) -> JIntArray {
    let text = get_string(env, contents);
    let flat = if top != 0 { parse_top_sh_curves(&text).map(|c| flatten(&c)) } else { parse_sh_curves(&text).map(|c| flatten(&c)) };
    new_int_array(env, &flat.unwrap_or_default())
}

/// The Bottom mode a saved profile switches to: 120, 60, or 0 if it doesn't say.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_scriptHz(env: JNIEnv, _class: JClass, contents: JString) -> JInt {
    script_hz(&get_string(env, contents))
}

/// Bakes the Bottom's 120 Hz and 60 Hz curves into a DTBO image file. Returns "OK: ..." or "ERR: ...".
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_bakeDtbo(env: JNIEnv, _class: JClass, input: JString, output: JString, dtsi: JString, curves: JIntArray, curves60: JIntArray) -> JString {
    let (Some(curves), Some(curves60)) =
        (bottom_curves(&get_int_array(env, curves)), bottom_curves(&get_int_array(env, curves60)))
    else {
        return new_jstring(env, "ERR: invalid exact curve");
    };
    let (input, output, dtsi) = (get_string(env, input), get_string(env, output), get_string(env, dtsi));
    let dtsi = Some(dtsi.as_str()).filter(|p| !p.is_empty());
    new_jstring(env, &match bake_file(&input, &output, dtsi, &curves, &curves60) {
        Ok(replaced) => format!("OK: Baked {replaced} properties -> {output}"),
        Err(e) => format!("ERR: {e}"),
    })
}

/// "stock", "patched" (already holds a Rescreen curve) or "ERR: ..." for a DTBO image file.
#[no_mangle]
pub unsafe extern "C" fn Java_com_thor_fix120hz_curve_NativeLib_dtboState(env: JNIEnv, _class: JClass, img: JString) -> JString {
    let path = get_string(env, img);
    let state = fs::read(&path).map_err(|e| format!("read {path} failed: {e}")).and_then(|raw| is_patched(&raw));
    new_jstring(env, &match state {
        Ok(true) => "patched".to_string(),
        Ok(false) => "stock".to_string(),
        Err(e) => format!("ERR: {e}"),
    })
}
