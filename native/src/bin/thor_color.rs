//! Sets a screen's software curve and picture controls while the picture keeps running. Runs as root, on the Thor only:
//!
//!   LD_LIBRARY_PATH=/apex/com.android.vndk.v33/lib64:/vendor/lib64 thor_color T|B off|<102 numbers> [<5 numbers>]
//!
//! It asks Android's display service, through Qualcomm's own library. Never write the table to the display
//! driver directly: doing that next to the running service crashed the Thor (docs/DISPLAY_FINDINGS.md).

#[cfg(not(target_os = "android"))]
fn main() {
    eprintln!("This program only works on the Thor.");
}

#[cfg(target_os = "android")]
fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if let Err(e) = android::run(&args) {
        eprintln!("Software curve: {e}");
        std::process::exit(1);
    }
}

#[cfg(target_os = "android")]
mod android {
    use std::ffi::{c_char, c_int, c_void, CStr};
    use std::ptr::null_mut;
    use thor_120hz::software::{parse_args, Adjustment, Memory, Picture, Screen, TABLE};

    extern "C" {
        fn dlopen(name: *const c_char, flags: c_int) -> *mut c_void;
        fn dlsym(lib: *mut c_void, name: *const c_char) -> *mut c_void;
    }
    const RTLD_NOW: c_int = 2;

    /// The library's gamma table: red, green, blue.
    #[repr(C)]
    struct Lut {
        flags: u32,
        len: u32,
        reserved: u32,
        colors: [[u32; TABLE]; 3],
    }

    type Init = unsafe extern "C" fn(*mut u64, u32) -> c_int;
    type Deinit = unsafe extern "C" fn(u64, u32) -> c_int;
    type Info = unsafe extern "C" fn(u64, u32, *mut u8) -> c_int;
    type Set<T> = unsafe extern "C" fn(u64, u32, u32, *mut T) -> c_int;
    type Get<T> = unsafe extern "C" fn(u64, u32, *mut u32, *mut T) -> c_int;

    /// Sharpness: the first word says that only the second, the strength, counts. 50 is the library's middle.
    type Sharpness = [i32; 11];

    /// What the firmware had set, while the picture controls are in use.
    const MEMORY: &str = "/data/local/tmp/thor_rescreen_picture_";

    unsafe fn find(lib: *mut c_void, name: &CStr) -> Result<*mut c_void, String> {
        let f = dlsym(lib, name.as_ptr());
        if f.is_null() { Err(format!("this firmware has no {}", name.to_string_lossy())) } else { Ok(f) }
    }

    pub fn run(args: &[String]) -> Result<(), String> {
        let request = parse_args(args).ok_or("bad curve")?;
        // The service numbers the screens differently when listing them and when changing their colors.
        let (listed, number, panel) = match request.screen {
            Screen::Top => (0, 0, "icna3520"),
            Screen::Bottom => (1, 3, "ch13726a"),
        };
        unsafe {
            let lib = dlopen(c"/vendor/lib64/libsdm-disp-vndapis.so".as_ptr(), RTLD_NOW);
            if lib.is_null() {
                return Err("this firmware has no display color library".into());
            }
            let init: Init = std::mem::transmute(find(lib, c"disp_api_init")?);
            let deinit: Deinit = std::mem::transmute(find(lib, c"disp_api_deinit")?);
            let info: Info = std::mem::transmute(find(lib, c"disp_api_get_display_info")?);

            let mut client = 0;
            check(init(&mut client, 0), "the display service refused")?;
            let mut about = vec![0u8; 4096];
            let e = info(client, listed, about.as_mut_ptr());
            let result = if e != 0 || !about.windows(panel.len()).any(|w| w == panel.as_bytes()) {
                Err("this is not the screen it was made for".into())
            } else {
                set_curve(lib, client, number, request.table).and_then(|_| set_picture(lib, client, number, request.picture))
            };
            deinit(client, 0); // it keeps the settings
            result
        }
    }

    fn check(e: c_int, what: &str) -> Result<(), String> {
        if e == 0 { Ok(()) } else { Err(format!("{what} ({e})")) }
    }

    unsafe fn set_curve(lib: *mut c_void, client: u64, number: u32, table: Option<Box<[[u32; TABLE]; 3]>>) -> Result<(), String> {
        let set: Set<Lut> = std::mem::transmute(find(lib, c"disp_api_set_global_gclut_config")?);
        let mut lut = table.map(|t| Box::new(Lut { flags: 0, len: TABLE as u32, reserved: 0, colors: *t }));
        let data = lut.as_mut().map_or(null_mut(), |l| &mut **l as *mut Lut);
        check(set(client, number, !data.is_null() as u32, data), "the display service did not take the curve")
    }

    unsafe fn set_picture(lib: *mut c_void, client: u64, number: u32, picture: Picture) -> Result<(), String> {
        let file = format!("{MEMORY}{number}");
        let memory = std::fs::read_to_string(&file).ok().and_then(|t| Memory::from_text(&t));
        let factory = picture == Picture::FACTORY;
        if factory && memory.is_none() {
            return Ok(()); // never touched, so leave the firmware's own settings alone
        }
        let get: Get<Adjustment> = std::mem::transmute(find(lib, c"disp_api_get_global_pa_config")?);
        let set: Set<Adjustment> = std::mem::transmute(find(lib, c"disp_api_set_global_pa_config")?);
        let sharpen: Set<Sharpness> = std::mem::transmute(find(lib, c"disp_api_set_global_de_config")?);

        let (mut on, mut now) = (0, Adjustment::default());
        check(get(client, number, &mut on, &mut now), "the display service did not show its picture settings")?;
        let firmware = Memory::firmware_from(memory, if on == 0 { Adjustment::default() } else { now });
        let mut ours = firmware.with(picture);
        // Remembered first: if this program stops halfway, the firmware's settings are still known.
        let new = Memory { firmware, ours };
        if memory != Some(new) {
            std::fs::write(&file, new.to_text()).map_err(|e| format!("could not remember the firmware's settings: {e}"))?;
        }
        // Never "off": that leaves the last adjustment in the display driver.
        check(set(client, number, 1, &mut ours), "the display service did not take the picture settings")?;
        let mut sharpness: Sharpness = [0; 11];
        sharpness[..2].copy_from_slice(&[1, picture.sharpness]);
        let on = picture.sharpness != Picture::FACTORY.sharpness;
        let data = if on { &mut sharpness as *mut Sharpness } else { null_mut() };
        check(sharpen(client, number, on as u32, data), "the display service did not take the sharpness")?;
        if factory {
            let _ = std::fs::remove_file(&file);
        }
        Ok(())
    }
}
