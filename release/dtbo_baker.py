"""Pure-Python FDT & Qualcomm DTBO patcher for CH13726A 120Hz gamma commands.

The app uses native/src/dtbo.rs. This copy exists so the desktop tuner needs nothing but Python;
test_live_tuner.py checks that it refuses what the app refuses.
"""
import os
import struct

FDT_MAGIC = 0xD00DFEED
DTBO_MAGIC = 0xD7B7AB1E
FDT_BEGIN_NODE = 1
FDT_END_NODE = 2
FDT_PROP = 3
FDT_NOP = 4
FDT_END = 9


def _align4(n: int) -> int:
    return (n + 3) & ~3


BYPASS_PROP = "qcom,mdss-dsi-bypass-ram-command"
RAM_PROP = "qcom,mdss-dsi-ram-command"
# Opens the CH13726A gamma page. AYN's own commands never do; Rescreen's always do.
GAMMA_PAGE_PACKET = bytes([0x39, 0x01, 0x00, 0x00, 0x00, 0x00, 0x02, 0xF0, 0x52])


def is_patched(dtbo: bytes) -> bool:
    """True when the image already holds a Rescreen curve. Raises ValueError if it isn't a Thor DTBO."""
    patch_dtbo_image(dtbo, b"", b"")
    return GAMMA_PAGE_PACKET in dtbo


def adopt_dump(dump_path: str, stock_path: str) -> None:
    """Keeps a fresh copy of the partition as the stock backup, unless it is patched.

    A patched copy is deleted and the existing backup stays. Raises ValueError without a usable one.
    """
    with open(dump_path, "rb") as f:
        patched = is_patched(f.read())
    if not patched:
        os.replace(dump_path, stock_path)
        return
    os.remove(dump_path)
    if not os.path.exists(stock_path):
        raise ValueError("The device's DTBO is already patched and there is no stock backup to bake from")
    with open(stock_path, "rb") as f:
        if is_patched(f.read()):
            raise ValueError("The saved stock backup is itself patched")


def _u32s(buf: bytes, off: int, count: int) -> tuple:
    if off < 0 or off + 4 * count > len(buf):
        raise ValueError(f"Unexpected end of data at {hex(off)}")
    return struct.unpack_from(f">{count}I", buf, off)


def patch_fdt_bytes(dtb: bytes, bypass_cmd: bytes, ram_cmd: bytes) -> tuple[bytes, int]:
    """Rebuild an FDT blob, replacing qcom,mdss-dsi-bypass-ram-command & ram-command inside ch13726a."""
    (magic, totalsize, off_struct, off_strings, off_rsv,
     version, last_comp, boot_cpu, sz_strings, sz_struct) = _u32s(dtb, 0, 10)
    if magic != FDT_MAGIC:
        raise ValueError(f"Invalid FDT magic: {hex(magic)}")
    if not (40 <= off_rsv <= off_struct and off_struct + sz_struct <= off_strings
            and off_strings + sz_strings <= totalsize <= len(dtb)):
        raise ValueError("Corrupt FDT header offsets")

    def get_str(off: int) -> str:
        end = dtb.find(b"\x00", off_strings + off)
        return dtb[off_strings + off:end].decode("ascii", "replace")

    pos = off_struct
    end = off_struct + sz_struct
    out_struct = bytearray()
    path = []
    in_ch13726a = False
    ch_depth = 0
    replaced = 0

    while pos < end:
        tok, = _u32s(dtb, pos, 1)
        pos += 4
        if tok == FDT_BEGIN_NODE:
            nul = dtb.find(b"\x00", pos)
            name = dtb[pos:nul].decode("ascii", "replace")
            name_padded_len = _align4((nul - pos) + 1)
            out_struct += struct.pack(">I", FDT_BEGIN_NODE)
            out_struct += dtb[pos:pos + name_padded_len]
            pos += name_padded_len
            path.append(name)
            if "ch13726a" in name.lower():
                in_ch13726a = True
                ch_depth = len(path)
        elif tok == FDT_END_NODE:
            out_struct += struct.pack(">I", FDT_END_NODE)
            if not path:
                raise ValueError("Corrupt FDT nodes")
            if in_ch13726a and len(path) == ch_depth:
                in_ch13726a = False
            path.pop()
        elif tok == FDT_PROP:
            plen, nameoff = _u32s(dtb, pos, 2)
            pos += 8
            if pos + _align4(plen) > end or nameoff >= sz_strings:
                raise ValueError("Corrupt FDT property")
            pval = dtb[pos:pos + plen]
            pos += _align4(plen)
            pname = get_str(nameoff)
            if in_ch13726a and pname == BYPASS_PROP:
                pval = bypass_cmd
                replaced += 1
            elif in_ch13726a and pname == RAM_PROP:
                pval = ram_cmd
                replaced += 1
            out_struct += struct.pack(">III", FDT_PROP, len(pval), nameoff)
            out_struct += pval
            pad = (-len(pval)) & 3
            if pad:
                out_struct += b"\x00" * pad
        elif tok == FDT_NOP:
            out_struct += struct.pack(">I", FDT_NOP)
        elif tok == FDT_END:
            out_struct += struct.pack(">I", FDT_END)
            break
        else:
            raise ValueError(f"Unknown FDT token {tok}")

    rsv_block = dtb[off_rsv:off_struct]
    str_block = dtb[off_strings:off_strings + sz_strings]

    new_off_struct = off_rsv + len(rsv_block)
    new_sz_struct = len(out_struct)
    new_off_strings = new_off_struct + new_sz_struct
    new_totalsize = new_off_strings + len(str_block)

    header = struct.pack(
        ">10I", FDT_MAGIC, new_totalsize, new_off_struct, new_off_strings,
        off_rsv, version, last_comp, boot_cpu, len(str_block), new_sz_struct
    )
    extra_pre = dtb[40:off_rsv]
    return header + extra_pre + rsv_block + bytes(out_struct) + str_block, replaced


def patch_dtbo_image(dtbo: bytes, bypass_cmd: bytes, ram_cmd: bytes) -> tuple[bytes, int]:
    """Patch all matching ch13726a DTB entries in a Qualcomm/Android DTBO image."""
    (magic, total_size, header_size, dt_entry_size, dt_entry_count,
     dt_entries_offset, page_size, version) = _u32s(dtbo, 0, 8)
    if magic != DTBO_MAGIC:
        raise ValueError(f"Invalid DTBO magic: {hex(magic)}")
    table_end = dt_entries_offset + dt_entry_count * dt_entry_size
    if (dt_entry_size < 32 or not 32 <= header_size <= dt_entries_offset
            or not table_end <= total_size <= len(dtbo)):
        raise ValueError("Invalid DTBO entry layout")

    entries = []
    for i in range(dt_entry_count):
        off = dt_entries_offset + i * dt_entry_size
        fields = list(_u32s(dtbo, off, 8))
        extra = dtbo[off + 32:off + dt_entry_size]
        entries.append((fields, extra))

    total_replaced = 0
    new_blobs = []
    for fields, _extra in entries:
        dt_size, dt_offset = fields[0], fields[1]
        if dt_offset < table_end or dt_offset + dt_size > total_size:
            raise ValueError("A DTB entry lies outside the DTBO image")
        blob = dtbo[dt_offset:dt_offset + dt_size]
        if b"ch13726a" in blob.lower():
            new_blob, rep = patch_fdt_bytes(blob, bypass_cmd, ram_cmd)
            total_replaced += rep
            new_blobs.append(new_blob)
        else:
            new_blobs.append(blob)

    if total_replaced < 2:
        raise ValueError("Bottom panel commands not found; this DTBO can't be patched")

    out_header_area_size = table_end
    cur_offset = out_header_area_size
    new_entry_bytes = bytearray()
    payload = bytearray()

    for (fields, extra), blob in zip(entries, new_blobs):
        fields[0] = len(blob)
        fields[1] = cur_offset
        new_entry_bytes += struct.pack(">8I", *fields) + extra
        payload += blob
        pad = (-len(blob)) & 3
        if pad:
            payload += b"\x00" * pad
        cur_offset += len(blob) + pad

    new_total_size = out_header_area_size + len(payload)
    new_hdr = struct.pack(
        ">8I", magic, new_total_size, header_size, dt_entry_size,
        dt_entry_count, dt_entries_offset, page_size, version
    )
    between = dtbo[32:dt_entries_offset]
    return new_hdr + between + bytes(new_entry_bytes) + bytes(payload), total_replaced
