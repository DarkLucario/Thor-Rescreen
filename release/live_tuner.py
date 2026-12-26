"""Thor Rescreen: Live GUI tuner for AYN Thor Bottom (CH13726A) & Top (ICNA3520) curves over ADB."""
import math
import os
import re
import subprocess
import threading
import tkinter as tk
from tkinter import ttk, messagebox, filedialog

import dtbo_baker

R60 = [0, 134, 166, 207, 229, 266, 296, 320, 356, 383, 408, 431,
       469, 503, 531, 559, 572, 585, 612, 637, 661, 674, 686, 698,
       712, 727, 739, 751, 765, 770, 773, 777, 780, 783]

G60 = [0, 208, 230, 231, 254, 274, 295, 315, 346, 372, 395, 416,
       453, 486, 512, 537, 550, 562, 586, 609, 632, 643, 654, 665,
       676, 687, 698, 709, 720, 726, 729, 732, 735, 736]

B60 = [0, 226, 240, 255, 279, 309, 336, 359, 394, 423, 446, 469,
       505, 538, 566, 592, 605, 617, 643, 665, 689, 700, 711, 723,
       735, 746, 758, 770, 781, 787, 790, 793, 796, 798]

ICNA_STOCK = [
    0, 2, 5, 9, 15, 22, 42, 69, 103, 123,
    1021, 1304, 1380, 1459, 1541, 1625, 1800, 1891, 1985, 2032,
]

TX_BOTTOM = "/sys/kernel/debug/dri/0/DSI-2/tx_cmd"
TX_TOP = "/sys/kernel/debug/dri/0/DSI-1/tx_cmd"
BASE_DIR = os.path.dirname(os.path.abspath(__file__))


# The slider maths, the same as native/src/sliders.rs. native/testdata/slider_curves.txt checks both.

# Rough gray (0-255) each curve point controls, from black to white.
BOTTOM_GRAYS = [
    0, 10, 13, 16, 20, 24, 32, 40, 48, 60, 76, 96, 112, 128, 140, 152, 160,
    168, 180, 190, 200, 208, 216, 224, 232, 240, 244, 249, 250, 251, 252, 253, 254, 255,
]
TOP_GRAYS = [0, 16, 18, 22, 26, 30, 38, 44, 50, 56, 128, 147, 152, 158, 164, 168, 172, 176, 216, 255]
# Bottom points where Low, Mid, High and White have full effect. The Top uses the same grays.
ANCHORS = [1, 9, 19, 33]
# The Top points nearest those grays, for summing up a loaded curve as slider values.
TOP_ANCHORS = [1, 9, 17, 19]


def gray_position(gray):
    """The (fractional) Bottom point that controls a gray."""
    i = max(k for k, g in enumerate(BOTTOM_GRAYS) if g <= gray)
    if i == 33:
        return 33.0
    return i + (gray - BOTTOM_GRAYS[i]) / (BOTTOM_GRAYS[i + 1] - BOTTOM_GRAYS[i])


def anchor_factor(pos, factors):
    if pos <= ANCHORS[0]:
        return factors[0]
    for i in range(3):
        if pos <= ANCHORS[i + 1]:
            u = (pos - ANCHORS[i]) / (ANCHORS[i + 1] - ANCHORS[i])
            return factors[i] + (factors[i + 1] - factors[i]) * (0.5 - 0.5 * math.cos(math.pi * u))
    return factors[3]


def make_rising(values):
    """Closest rising curve: points that would cross meet at their average."""
    blocks = []
    for v in values:
        blocks.append((v, 1))
        while len(blocks) > 1 and blocks[-2][0] > blocks[-1][0]:
            y, ny = blocks.pop()
            x, nx = blocks.pop()
            blocks.append(((x * nx + y * ny) / (nx + ny), nx + ny))
    return [mean for mean, n in blocks for _ in range(n)]


def scale_curve(top, stock, low, mid, high, white, master=1.0):
    """Applies slider factors (1.0 = factory) to one color. Point 0 is black and never moves."""
    out = []
    for i in range(1, len(stock)):
        pos = gray_position(TOP_GRAYS[i]) if top else i
        s = anchor_factor(pos, (low, mid, high, white)) * master
        # On the Top a lower value is brighter, so a factor divides there.
        v = stock[i] / max(s, 1e-3) if top else stock[i] * s
        out.append(max(0.0, min(2047.0 if top else 1023.0, v)))
    return [stock[0]] + [int(v + 0.5) for v in make_rising(out)]


def level(top, stock, value):
    """A panel value as a slider-style level: 75 = factory, higher = brighter, on both panels."""
    if stock <= 0:
        return 75.0
    return 75.0 * stock / max(value, 0.5) if top else 75.0 * value / stock


def enc_10bit(taps):
    buf = []
    for i in range(0, len(taps), 4):
        chunk = taps[i:i + 4]
        msb = 0
        los = []
        for j, v in enumerate(chunk):
            msb |= ((v >> 8) & 0x03) << (2 * j)
            los.append(v & 0xFF)
        buf.append(msb)
        buf.extend(los)
    return buf


def dec_10bit(buf):
    taps = []
    for i in range(0, len(buf), 5):
        msb = buf[i]
        for j in range(1, min(5, len(buf) - i)):
            lo = buf[i + j]
            hi = (msb >> (2 * (j - 1))) & 0x03
            taps.append((hi << 8) | lo)
    return taps


def pkt_bytes(reg, payload):
    dlen = len(payload) + 1
    body = " ".join(f"0x{b:02x}" for b in payload)
    return f"0x39 0x01 0x00 0x00 0x00 0x00 0x{dlen:02x} 0x{reg:02x}" + (f" {body}" if body else "")


def pkt(reg, taps):
    return pkt_bytes(reg, enc_10bit(taps))


def build_bottom_gamma_cmds(r, g, b):
    return [
        pkt_bytes(0xF0, [0x52]),
        pkt(0xB2, r[0:12]), pkt(0xB3, r[12:24]), pkt(0xB4, r[24:34]),
        pkt(0xB5, g[0:12]), pkt(0xB6, g[12:24]), pkt(0xB7, g[24:34]),
        pkt(0xB8, b[0:12]), pkt(0xB9, b[12:24]), pkt(0xBA, b[24:34]),
    ]


def build_bottom_mode_cmds(r, g, b, hz=120):
    """Display off, RAM bypass (120 Hz) or RAM on (60 Hz), curves, display on."""
    return [
        "0x05 0x01 0x00 0x00 0x00 0x00 0x02 0x28 0x00",
        pkt_bytes(0xF0, [0x50]),
        pkt_bytes(0xB9, [0x00 if hz == 120 else 0x11]),
    ] + build_bottom_gamma_cmds(r, g, b) + [
        "0x05 0x01 0x00 0x00 0x00 0x00 0x02 0x29 0x00",
    ]


def one_row_script(cmds, tx_path, file_name):
    """One row without a #! line. AYN's "Run script as Root" keeps only its first 255 characters, so the
    packets are a comment that the command in front reads back from the file. See native/src/dsi.rs.
    The whole row stays under 1024."""
    name = re.sub(r"[^A-Za-z0-9._-]", "?", file_name)
    command = (f"for p in $(cat \"$0\" /data/media/0/Download{{,/*}}/{name}|sed 's/.*#//');"
               f"do echo $p|sed 's/../ 0x&/g;s/ //'>{tx_path};done;"
               "setsid sh /data/local/tmp/thor_handback.sh >/dev/null& sleep 1 #")
    if len(command) > 255:
        raise ValueError(f"The file name is too long: {file_name}")
    row = command + " ".join(c.replace("0x", "").replace(" ", "") for c in cmds)
    if len(row) >= 1024:
        raise ValueError("The script is too long for one row")
    return row + "\n"


def read_packets(text, top):
    """Register -> payload of every complete long write to one panel in a script, in one row or many.

    One script can hold both panels, which share register numbers.
    """
    regs = {}
    other_panel = "DSI-2" if top else "DSI-1"
    # one_row_script's form becomes the older "echo '0x.. 0x..' > path".
    text = re.sub(r"^for p in .*?>(/sys/\S+?);.* #([0-9a-fA-F ]+)$",
                  lambda m: ";".join(f"echo '{' '.join(re.findall('..', p))}' > {m[1]}" for p in m[2].split()), text, flags=re.M)
    text = "\n".join(c for c in re.split(r"[;\n]", text) if other_panel not in c)
    for part in re.split(r"""["'\n]""", text):
        try:
            toks = [int(t, 16) for t in part.split()]
        except ValueError:
            continue
        if len(toks) > 8 and toks[0] == 0x39 and (toks[5] << 8 | toks[6]) == len(toks) - 7:
            regs[toks[7]] = toks[8:]
    return regs


def enc_icna_half(taps, trailer):
    out = [0] * 16
    for k in range(5):
        a = min(2047, max(0, taps[2 * k]))
        b = min(2047, max(0, taps[2 * k + 1]))
        out[3 * k] = (((b >> 8) & 0x0F) << 4) | ((a >> 8) & 0x0F)
        out[3 * k + 1] = a & 0xFF
        out[3 * k + 2] = b & 0xFF
    out[15] = trailer
    return out


def dec_icna_half(buf):
    taps = [0] * 10
    for k in range(5):
        hi = buf[3 * k]
        taps[2 * k] = ((hi & 0x0F) << 8) | buf[3 * k + 1]
        taps[2 * k + 1] = (((hi >> 4) & 0x0F) << 8) | buf[3 * k + 2]
    return taps


def build_top_gamma_cmds(r, g, b):
    return [
        pkt_bytes(0x9C, [0xA5, 0xA5]),
        pkt_bytes(0xFD, [0x5A, 0x5A]),
        pkt_bytes(0x9F, [0x0A]),
        pkt_bytes(0xB9, enc_icna_half(r[0:10], 0x00)),
        pkt_bytes(0xBA, enc_icna_half(r[10:20], 0x88)),
        pkt_bytes(0xBB, enc_icna_half(g[0:10], 0x00)),
        pkt_bytes(0xBC, enc_icna_half(g[10:20], 0x88)),
        pkt_bytes(0xBD, enc_icna_half(b[0:10], 0x00)),
        pkt_bytes(0xBE, enc_icna_half(b[10:20], 0x88)),
        pkt_bytes(0x9F, [0x00]),
    ]


def cmds_to_dt_bytes(cmds):
    out = bytearray()
    for c in cmds:
        out.extend(int(tok, 16) for tok in c.split())
    return bytes(out)


class LiveTunerApp:
    def __init__(self, root):
        self.root = root
        root.title("Thor Rescreen — Live Gamma Tuner")
        root.geometry("620x920")

        self.busy = False
        self.pending_job = None
        self.is_top = False
        # Parsed profiles can contain tap values that the anchor sliders cannot
        # represent. Keep the exact taps until the user changes a slider.
        self.loaded_curves = {False: None, True: None}
        self.save_dir = BASE_DIR
        self.auto_var = tk.BooleanVar(value=True)

        keys = [
            "master",
            "r_low", "r_mid", "r_high", "r_white",
            "g_low", "g_mid", "g_high", "g_white",
            "b_low", "b_mid", "b_high", "b_white",
        ]
        self.vals_bottom = {
            "master": 75,
            "r_low": 44, "r_mid": 48, "r_high": 51, "r_white": 51,
            "g_low": 29, "g_mid": 40, "g_high": 50, "g_white": 51,
            "b_low": 36, "b_mid": 44, "b_high": 51, "b_white": 52,
        }
        self.vals_top = {k: 75 for k in keys}
        self.vars = {k: tk.IntVar(value=self.vals_bottom[k]) for k in keys}

        frame = ttk.Frame(root, padding=12)
        frame.pack(fill="both", expand=True)

        tab_row = ttk.Frame(frame)
        tab_row.grid(row=0, column=0, columnspan=2, sticky="ew", pady=(0, 8))
        self.btn_bottom = ttk.Button(tab_row, text="Bottom (CH13726A)", command=lambda: self.switch_tab(False))
        self.btn_bottom.pack(side="left", expand=True, fill="x", padx=3)
        self.btn_top = ttk.Button(tab_row, text="Top (ICNA3520)", command=lambda: self.switch_tab(True))
        self.btn_top.pack(side="left", expand=True, fill="x", padx=3)

        self.canvas = tk.Canvas(frame, width=580, height=200, bg="#141418", highlightthickness=1, highlightbackground="#333")
        self.canvas.grid(row=1, column=0, columnspan=2, pady=(0, 8))

        sections = [
            ("Master Brightness", [("Master Brightness", "master")]),
            ("White", [("Red White", "r_white"), ("Green White", "g_white"), ("Blue White", "b_white")]),
            ("Red", [("Red Low", "r_low"), ("Red Mid", "r_mid"), ("Red High", "r_high")]),
            ("Green", [("Green Low", "g_low"), ("Green Mid", "g_mid"), ("Green High", "g_high")]),
            ("Blue", [("Blue Low", "b_low"), ("Blue Mid", "b_mid"), ("Blue High", "b_high")]),
        ]

        r_idx = 2
        for sec_i, (sec_title, items) in enumerate(sections):
            if sec_i > 0:
                ttk.Separator(frame, orient="horizontal").grid(row=r_idx, column=0, columnspan=2, sticky="ew", pady=4)
                r_idx += 1
            ttk.Label(frame, text=sec_title, font=("TkDefaultFont", 9, "bold")).grid(row=r_idx, column=0, columnspan=2, sticky="w")
            r_idx += 1
            for label, key in items:
                ttk.Label(frame, text=label, width=20).grid(row=r_idx, column=0, sticky="w", pady=1)
                s = tk.Scale(
                    frame, from_=1, to=100, resolution=1, orient="horizontal",
                    variable=self.vars[key], length=350, showvalue=True,
                    command=lambda _v, k=key: self.on_slider(k)
                )
                s.grid(row=r_idx, column=1, sticky="ew", padx=6)
                s.bind("<ButtonRelease-1>", self.on_release)
                r_idx += 1

        ttk.Separator(frame, orient="horizontal").grid(row=r_idx, column=0, columnspan=2, sticky="ew", pady=6)
        r_idx += 1

        ttk.Checkbutton(
            frame, text="Auto-apply on slider release", variable=self.auto_var
        ).grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=2)
        r_idx += 1

        ttk.Separator(frame, orient="horizontal").grid(row=r_idx, column=0, columnspan=2, sticky="ew", pady=6)
        r_idx += 1

        self.btns1 = ttk.Frame(frame)
        self.btns1.grid(row=r_idx, column=0, columnspan=2, pady=3, sticky="ew")
        self.btn_init = ttk.Button(self.btns1, text="Init 120Hz (B9 00)", command=self.init_120hz)
        self.btn_init.pack(side="left", padx=3)
        ttk.Button(self.btns1, text="Apply", command=self.apply_curve).pack(side="left", padx=3)
        ttk.Button(self.btns1, text="Load .sh", command=self.load_saved_sh).pack(side="left", padx=3)
        ttk.Button(self.btns1, text="Stock (75)", command=self.reset_stock_sliders).pack(side="left", padx=3)
        r_idx += 1

        self.btns2 = ttk.Frame(frame)
        self.btns2.grid(row=r_idx, column=0, columnspan=2, pady=3, sticky="ew")
        self.btn_restore = ttk.Button(self.btns2, text="Restore 60Hz", command=self.restore_60hz)
        self.btn_restore.pack(side="left", padx=3)
        ttk.Button(self.btns2, text="Save .sh", command=self.save_sh).pack(side="left", padx=3)
        ttk.Button(self.btns2, text="Save Folder", command=self.choose_folder).pack(side="left", padx=3)
        self.btn_bake = ttk.Button(self.btns2, text="Bake DTBO", command=self.bake_dtbo)
        self.btn_bake.pack(side="left", padx=3)
        r_idx += 1

        self.status = ttk.Label(frame, text="Ready. Click 'Init 120Hz (B9 00)' first if just booted.")
        self.status.grid(row=r_idx, column=0, columnspan=2, sticky="w", pady=4)

        self.switch_tab(False)

    def active_dict(self):
        return self.vals_top if self.is_top else self.vals_bottom

    def switch_tab(self, top):
        self.is_top = top
        self.btn_bottom.state(["disabled"] if not top else ["!disabled"])
        self.btn_top.state(["disabled"] if top else ["!disabled"])
        for w in (self.btn_init, self.btn_restore, self.btn_bake):
            if top:
                w.pack_forget()
            elif not w.winfo_ismapped():
                w.pack(side="left", padx=3)
        cur = self.active_dict()
        for k, v in cur.items():
            self.vars[k].set(v)
        self.draw_curves()
        self.status.config(
            text="Top (ICNA3520 / DSI-1): 75 = Stock." if top else "Bottom (CH13726A / DSI-2): 75 = Stock."
        )

    def on_slider(self, key):
        self.loaded_curves[self.is_top] = None
        self.active_dict()[key] = self.vars[key].get()
        self.draw_curves()

    def s(self, key):
        return self.vars[key].get() / 75.0

    def current_curves(self):
        exact = self.loaded_curves[self.is_top]
        if exact is not None:
            return tuple(list(channel) for channel in exact)
        m = self.s("master")
        curves = []
        for color, stock in zip("rgb", self.stock_curves()):
            factors = [self.s(f"{color}_{name}") for name in ("low", "mid", "high", "white")]
            curves.append(scale_curve(self.is_top, stock, *factors, master=m))
        return tuple(curves)

    def stock_curves(self):
        return (ICNA_STOCK,) * 3 if self.is_top else (R60, G60, B60)

    def draw_curves(self):
        """Levels as in the app: dark grays left, bright right, up = brighter, factory flat at 75."""
        c = self.canvas
        c.delete("all")
        w, h, pad, top_level = 580, 200, 18, 125.0

        def y(lv):
            return h - pad - max(0.0, min(top_level, lv)) / top_level * (h - 2 * pad)

        for lv in (25, 50, 100):
            c.create_line(pad, y(lv), w - pad, y(lv), fill="#24242c")
        c.create_line(pad, y(75), w - pad, y(75), fill="#8888aa", dash=(4, 4))
        c.create_text(pad + 2, y(75) - 8, text="75 = factory", fill="#8888aa", anchor="w")

        grays = TOP_GRAYS if self.is_top else BOTTOM_GRAYS
        for stock, curve, col in zip(self.stock_curves(), self.current_curves(), ("#ff5555", "#55dd55", "#5599ff")):
            points = []
            for i in range(1, len(stock)):
                x = pad + gray_position(grays[i]) / 33.0 * (w - 2 * pad)
                points.extend((x, y(level(self.is_top, stock[i], curve[i]))))
            c.create_line(*points, fill=col, width=2)

    def choose_folder(self):
        d = filedialog.askdirectory(initialdir=self.save_dir, title="Select .sh Save Folder")
        if d:
            self.save_dir = d
            self.status.config(text=f"Save folder: {d}")

    def load_saved_sh(self):
        path = filedialog.askopenfilename(
            initialdir=self.save_dir,
            title="Load Saved .sh Profile",
            filetypes=[("Shell scripts", "*.sh"), ("All files", "*.*")],
        )
        if not path:
            return
        self.save_dir = os.path.dirname(path)
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            reg_bytes = read_packets(f.read(), self.is_top)

        if self.is_top:
            if not all(r in reg_bytes for r in range(0xB9, 0xBF)):
                messagebox.showerror("Invalid .sh", "Selected .sh does not contain Top B9..BE packets.")
                return
            r = dec_icna_half(reg_bytes[0xB9]) + dec_icna_half(reg_bytes[0xBA])
            g = dec_icna_half(reg_bytes[0xBB]) + dec_icna_half(reg_bytes[0xBC])
            b = dec_icna_half(reg_bytes[0xBD]) + dec_icna_half(reg_bytes[0xBE])
            cmds = build_top_gamma_cmds(r, g, b)
        else:
            if not all(r in reg_bytes for r in range(0xB2, 0xBB)):
                messagebox.showerror("Invalid .sh", "Selected .sh does not contain Bottom B2..BA packets.")
                return
            r = dec_10bit(reg_bytes[0xB2] + reg_bytes[0xB3] + reg_bytes[0xB4])
            g = dec_10bit(reg_bytes[0xB5] + reg_bytes[0xB6] + reg_bytes[0xB7])
            b = dec_10bit(reg_bytes[0xB8] + reg_bytes[0xB9] + reg_bytes[0xBA])
            cmds = build_bottom_gamma_cmds(r, g, b)

        # The sliders are only a lossy summary of a custom curve. Retain the
        # decoded taps for preview, Apply, Save, and Bake until edited.
        self.loaded_curves[self.is_top] = (list(r), list(g), list(b))

        cur = self.active_dict()
        summary = {"master": 75.0}
        for color, stock, curve in zip("rgb", self.stock_curves(), (r, g, b)):
            for name, i in zip(("low", "mid", "high", "white"), TOP_ANCHORS if self.is_top else ANCHORS):
                summary[f"{color}_{name}"] = level(self.is_top, stock[i], curve[i])
        for k, lv in summary.items():
            val = max(1, min(100, int(round(lv))))
            cur[k] = val
            self.vars[k].set(val)

        self.draw_curves()
        if self.auto_var.get():
            self.send_cmds(cmds, TX_TOP if self.is_top else TX_BOTTOM, f"Loaded & applied {os.path.basename(path)}")
        else:
            self.status.config(text=f"Loaded {os.path.basename(path)}")

    def reset_stock_sliders(self):
        self.loaded_curves[self.is_top] = None
        cur = self.active_dict()
        for k in cur:
            cur[k] = 75
            self.vars[k].set(75)
        self.draw_curves()
        if self.auto_var.get():
            self.apply_curve()
        else:
            self.status.config(text="Sliders reset to stock (75)")

    def on_release(self, _evt=None):
        self.draw_curves()
        if self.auto_var.get():
            self.apply_curve()

    def send_cmds(self, cmds, tx_path, msg):
        if self.busy:
            self.pending_job = (cmds, tx_path, msg)
            return
        self.busy = True
        self.status.config(text=msg)

        def worker():
            script = "; ".join(f'echo "{c}" > {tx_path}' for c in cmds)
            proc = subprocess.run(["adb", "shell", f"su -c '{script}'"], capture_output=True, text=True)

            def done():
                self.busy = False
                if proc.returncode == 0:
                    self.status.config(text=f"OK: {msg}")
                else:
                    self.status.config(text=f"Error ({proc.returncode}): {proc.stderr.strip()}")
                if self.pending_job is not None:
                    nxt = self.pending_job
                    self.pending_job = None
                    self.send_cmds(*nxt)

            self.root.after(0, done)

        threading.Thread(target=worker, daemon=True).start()

    def apply_curve(self):
        r, g, b = self.current_curves()
        if self.is_top:
            self.send_cmds(build_top_gamma_cmds(r, g, b), TX_TOP, "Applied Top (ICNA3520) curve")
        else:
            self.send_cmds(build_bottom_gamma_cmds(r, g, b), TX_BOTTOM, "Applied live F0=52 curve")

    def init_120hz(self):
        self.send_cmds(build_bottom_mode_cmds(*self.current_curves()), TX_BOTTOM, "Initialized 120Hz (B9 00) + curve")

    def restore_60hz(self):
        self.send_cmds(build_bottom_mode_cmds(R60, G60, B60, hz=60), TX_BOTTOM, "Restored 60Hz (B9 11) + stock curve")

    def save_sh(self):
        default_name = "apply_top_curve.sh" if self.is_top else "apply_120hz_curve.sh"
        path = filedialog.asksaveasfilename(
            initialdir=self.save_dir,
            initialfile=default_name,
            defaultextension=".sh",
            filetypes=[("Shell scripts", "*.sh")],
            title="Save .sh Profile",
        )
        if not path:
            return
        self.save_dir = os.path.dirname(path)
        curves = self.current_curves()
        cmds, tx_path = (build_top_gamma_cmds, TX_TOP) if self.is_top else (build_bottom_mode_cmds, TX_BOTTOM)
        try:
            script = one_row_script(cmds(*curves), tx_path, os.path.basename(path))
        except ValueError as e:
            messagebox.showerror("Not saved", str(e))
            return
        with open(path, "w", encoding="utf-8", newline="\n") as f:
            f.write(script)
        self.status.config(text=f"Saved {os.path.basename(path)}")
        messagebox.showinfo("Saved", f"Saved to:\n{path}")

    def bake_dtbo(self):
        bypass_bytes = cmds_to_dt_bytes(build_bottom_mode_cmds(*self.current_curves()))
        ram_bytes = cmds_to_dt_bytes(build_bottom_mode_cmds(R60, G60, B60, hz=60))

        dtsi_path = os.path.join(BASE_DIR, "dtbo_patch_commands.dtsi")
        with open(dtsi_path, "w", encoding="utf-8") as f:
            f.write("qcom,mdss-dsi-bypass-ram-command = [" + " ".join(f"{x:02x}" for x in bypass_bytes) + "];\n")
            f.write("qcom,mdss-dsi-ram-command = [" + " ".join(f"{x:02x}" for x in ram_bytes) + "];\n")

        slot = subprocess.run(["adb", "shell", "getprop ro.boot.slot_suffix"], capture_output=True, text=True).stdout.strip()
        part = f"/dev/block/bootdevice/by-name/dtbo{slot}"
        stock_img = os.path.join(BASE_DIR, f"dtbo_stock{slot}.img")
        patched_img = os.path.join(BASE_DIR, f"dtbo_patched{slot}.img")

        # Into a separate file: the device may already be patched, and that must never replace the stock backup.
        dump_img = os.path.join(BASE_DIR, f"dtbo_dump{slot}.img")
        if os.path.exists(dump_img):
            os.remove(dump_img)
        remote = "/data/local/tmp/dtbo_dump.img"
        pull_cmd = f"dd if={part} of={remote} && chmod 644 {remote}"
        p1 = subprocess.run(["adb", "shell", f"su -c '{pull_cmd}'"], capture_output=True, text=True)
        p2 = subprocess.run(["adb", "pull", remote, dump_img], capture_output=True, text=True)
        if p1.returncode != 0 or p2.returncode != 0 or not os.path.exists(dump_img):
            messagebox.showinfo(
                "DTSI Saved (ADB DTBO Pull Skipped)",
                f"Saved DTSI snippet to:\n{dtsi_path}\n\nCould not pull {part} from device."
            )
            return

        try:
            dtbo_baker.adopt_dump(dump_img, stock_img)
            with open(stock_img, "rb") as f:
                patched_dtbo, replaced = dtbo_baker.patch_dtbo_image(f.read(), bypass_bytes, ram_bytes)
        except (OSError, ValueError) as e:
            messagebox.showerror("DTBO Patch Error", f"Saved DTSI to {dtsi_path}, but DTBO patch failed:\n{e}")
            return

        with open(patched_img, "wb") as f:
            f.write(patched_dtbo)

        self.status.config(text=f"Baked DTBO ({replaced} props patched): {os.path.basename(patched_img)}")
        messagebox.showinfo(
            "DTBO Baked (Not Flashed)",
            f"Backup saved:\n{stock_img}\n\n"
            f"Patched DTBO ({replaced} properties updated):\n{patched_img}\n\n"
            f"DTSI snippet:\n{dtsi_path}\n\n"
            f"To flash manually:\nadb reboot bootloader\nfastboot flash dtbo{slot} \"{patched_img}\""
        )


if __name__ == "__main__":
    root = tk.Tk()
    LiveTunerApp(root)
    root.mainloop()
