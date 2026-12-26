//! MIPI-DSI packets for the kernel's debugfs `tx_cmd` files: building, sending, and the `.sh` form.

use std::fs::OpenOptions;
use std::io::Write;
use std::ops::RangeInclusive;

/// Bottom panel (CH13726A).
pub const TX_CMD_PATH: &str = "/sys/kernel/debug/dri/0/DSI-2/tx_cmd";
/// Top panel (ICNA3520).
pub const TOP_TX_CMD_PATH: &str = "/sys/kernel/debug/dri/0/DSI-1/tx_cmd";
/// How a script names each panel.
pub(crate) const BOTTOM_PANEL: &str = "DSI-2";
pub(crate) const TOP_PANEL: &str = "DSI-1";

pub(crate) fn dcs_long_write(reg: u8, payload: &[u8]) -> Vec<u8> {
    let dlen = (payload.len() + 1) as u16;
    let mut pkt = Vec::with_capacity(8 + payload.len());
    pkt.extend_from_slice(&[
        0x39,
        0x01,
        0x00,
        0x00,
        0x00,
        (dlen >> 8) as u8,
        (dlen & 0xFF) as u8,
        reg,
    ]);
    pkt.extend_from_slice(payload);
    pkt
}

pub(crate) fn dcs_short_write(cmd: u8) -> Vec<u8> {
    vec![0x05, 0x01, 0x00, 0x00, 0x00, 0x00, 0x02, cmd, 0x00]
}

pub fn format_tx_cmd(pkt: &[u8]) -> String {
    pkt.iter()
        .map(|b| format!("0x{b:02x}"))
        .collect::<Vec<_>>()
        .join(" ")
}

pub fn cmds_to_dt_bytes(cmds: &[Vec<u8>]) -> Vec<u8> {
    cmds.iter().flatten().copied().collect()
}

/// One shell line that sends `cmds` to `tx_path`. The app's ScriptBridge parses this exact form.
pub fn shell_command(tx_path: &str, cmds: &[Vec<u8>]) -> String {
    cmds.iter()
        .map(|c| format!("echo '{}' > {tx_path}", format_tx_cmd(c)))
        .collect::<Vec<_>>()
        .join("; ")
}

/// What AYN's "Run script as Root" keeps of a script: the first 255 characters of its row. Its service
/// has 256 bytes for a command and copies the next argument over the rest.
pub const MAX_COMMAND: usize = 255;

/// The longest a whole row may be, comment included.
pub const MAX_ROW: usize = 1023;

/// A profile the user can run by itself, as one row (AYN runs only one) without a `#!` line.
///
/// The packets don't fit in `MAX_COMMAND`, so they are a comment at the end of the row. The command in
/// front reads them back from the file. It looks in Download, in the folders in it, and at the path it
/// was started with (`sh <file>`), so `file_name` has to stay the file's name. Afterwards it starts the
/// bridge's way back to the app, if the bridge has left one.
pub fn build_sh_script(tx_path: &str, cmds: &[Vec<u8>], file_name: &str) -> Result<String, String> {
    // Anything the shell could take for its own becomes "?", which matches any one character.
    let name: String = file_name.chars().map(|c| if c.is_ascii_alphanumeric() || "._-".contains(c) { c } else { '?' }).collect();
    let command = format!(
        "for p in $(cat \"$0\" /data/media/0/Download{{,/*}}/{name}|sed 's/.*#//');do echo $p|sed 's/../ 0x&/g;s/ //'>{tx_path};done;\
         setsid sh /data/local/tmp/thor_handback.sh >/dev/null& sleep 1 #"
    );
    if command.len() > MAX_COMMAND {
        return Err(format!("The file name is too long: {file_name}"));
    }
    let packets: Vec<String> = cmds.iter().map(|c| c.iter().map(|b| format!("{b:02x}")).collect()).collect();
    let row = format!("{command}{}\n", packets.join(" "));
    if row.len() > MAX_ROW + 1 {
        return Err("The script is too long for one row".into());
    }
    Ok(row)
}

/// Every complete long-write packet (0x39) in a script. Reads `build_sh_script`'s form and the older
/// ones: `echo '0x39 ...' > path`, one per row or all in one row, in either kind of quotes. Damaged
/// packets, whose length byte doesn't match, are left out. So are the ones for `other_panel` (its
/// debugfs folder): one script can hold both panels, and they share register numbers.
fn script_packets(contents: &str, other_panel: &str) -> Vec<Vec<u8>> {
    let mut found: Vec<Option<Vec<u8>>> = Vec::new();
    for row in contents.lines() {
        if let Some((command, packets)) = row.split_once(" #").filter(|(c, _)| c.starts_with("for p in ")) {
            if !command.contains(other_panel) {
                found.extend(packets.split_whitespace().map(|hex| {
                    (0..hex.len()).step_by(2).map(|i| u8::from_str_radix(hex.get(i..i + 2)?, 16).ok()).collect()
                }));
            }
            continue;
        }
        for command in row.split(';').filter(|c| !c.contains(other_panel)) {
            found.extend(command.split(['"', '\'']).map(|text| {
                text.split_whitespace()
                    .map(|t| u8::from_str_radix(t.strip_prefix("0x").or_else(|| t.strip_prefix("0X")).unwrap_or(t), 16).ok())
                    .collect()
            }));
        }
    }
    let whole = |p: &Vec<u8>| p.len() > 8 && p[0] == 0x39 && usize::from(p[5]) << 8 | usize::from(p[6]) == p.len() - 7;
    found.into_iter().flatten().filter(whole).collect()
}

/// The payload of each register in `wanted`, in register order, from a saved `.sh` profile.
pub(crate) fn read_script_registers(
    contents: &str,
    other_panel: &str,
    wanted: RangeInclusive<u8>,
    what: &str,
) -> Result<Vec<Vec<u8>>, String> {
    let first = *wanted.start();
    let mut regs: Vec<Option<Vec<u8>>> = vec![None; wanted.clone().count()];
    for bytes in script_packets(contents, other_panel) {
        if wanted.contains(&bytes[7]) {
            regs[(bytes[7] - first) as usize] = Some(bytes[8..].to_vec());
        }
    }
    regs.into_iter()
        .enumerate()
        .map(|(i, r)| r.ok_or_else(|| format!("Missing register 0x{:02X} in {what}", first as usize + i)))
        .collect()
}

/// The Bottom mode a script switches to: 120 (RAM bypass, B9 00), 60 (RAM on, B9 11), or 0 if it doesn't.
pub fn script_hz(contents: &str) -> i32 {
    script_packets(contents, TOP_PANEL)
        .iter()
        .filter_map(|p| match p[7..] {
            [0xB9, 0x00] => Some(120),
            [0xB9, 0x11] => Some(60),
            _ => None,
        })
        .last()
        .unwrap_or(0)
}

/// Sends packets to the Bottom panel. Needs root.
pub fn send_commands(cmds: &[Vec<u8>]) -> Result<(), String> {
    for pkt in cmds {
        let text = format!("{}\n", format_tx_cmd(pkt));
        let mut file = OpenOptions::new()
            .write(true)
            .open(TX_CMD_PATH)
            .map_err(|e| format!("Failed to open {TX_CMD_PATH} (are you root?): {e}"))?;
        file.write_all(text.as_bytes())
            .map_err(|e| format!("Failed writing to {TX_CMD_PATH}: {e}"))?;
    }
    Ok(())
}
