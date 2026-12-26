"""Run: python -m unittest discover -s desktop"""
import os
import struct
import tempfile
import unittest

import dtbo_baker
import live_tuner as t

HERE = os.path.dirname(os.path.abspath(__file__))
EXPECTED = os.path.join(HERE, "..", "native", "testdata", "slider_curves.txt")


def curves(top, sliders):
    f = [v / 75.0 for v in sliders]
    stocks = (t.ICNA_STOCK,) * 3 if top else (t.R60, t.G60, t.B60)
    return [t.scale_curve(top, stock, *f[1 + 4 * c:5 + 4 * c], master=f[0]) for c, stock in enumerate(stocks)]


class SliderCurves(unittest.TestCase):
    def test_same_curves_as_the_app(self):
        rows = 0
        with open(EXPECTED, encoding="utf-8") as f:
            for line in f:
                if line.startswith("#"):
                    continue
                panel, sliders, want = (part.strip() for part in line.split("|"))
                got = [v for color in curves(panel == "top", map(int, sliders.split(","))) for v in color]
                self.assertEqual(got, [int(v) for v in want.split(",")], line[:80])
                rows += 1
        self.assertGreater(rows, 20)

    def test_top_sliders_act_on_their_own_grays(self):
        for slider, near in ((1, 2), (2, 9), (3, 17), (4, 19)):
            sliders = [75] * 13
            sliders[slider] = 60
            red = curves(True, sliders)[0]
            change = [t.level(True, s, v) - 75 for s, v in zip(t.ICNA_STOCK, red)]
            if slider == 4:
                # White is almost at the panel's limit already.
                self.assertGreater(red[19], t.ICNA_STOCK[19])
            else:
                self.assertLess(change[near], -5)
            far = 19 if slider < 3 else 1
            self.assertEqual(red[far], t.ICNA_STOCK[far])

    def test_packets_round_trip(self):
        for half in (t.ICNA_STOCK[:10], t.ICNA_STOCK[10:]):
            self.assertEqual(t.dec_icna_half(t.enc_icna_half(half, 0)), half)

    def test_saved_profiles_are_one_row_and_load_again(self):
        script = t.one_row_script(t.build_bottom_mode_cmds(t.R60, t.G60, t.B60, hz=60), t.TX_BOTTOM, "restore_60hz.sh")
        self.assertEqual(script.count("\n"), 1)
        with open(os.path.join(HERE, "..", "device-scripts", "restore_60hz.sh"), encoding="utf-8") as f:
            self.assertEqual(script, f.read())  # and the same packets as the Rust library's
        top = t.one_row_script(t.build_top_gamma_cmds(t.ICNA_STOCK, t.ICNA_STOCK, t.ICNA_STOCK), t.TX_TOP, "top.sh")
        both = script + top
        for text in (script, both):
            regs = t.read_packets(text, False)
            self.assertEqual(t.dec_10bit(regs[0xB2] + regs[0xB3] + regs[0xB4]), t.R60)
            self.assertEqual(t.dec_10bit(regs[0xB8] + regs[0xB9] + regs[0xBA]), t.B60)
        regs = t.read_packets(both, True)
        self.assertEqual(t.dec_icna_half(regs[0xB9]) + t.dec_icna_half(regs[0xBA]), t.ICNA_STOCK)
        self.assertEqual(t.read_packets(script, True), {})


def test_dtbo():
    """A minimal DTBO with the two Bottom panel commands."""
    names = [dtbo_baker.BYPASS_PROP.encode() + b"\0", dtbo_baker.RAM_PROP.encode() + b"\0"]
    node = b"panel-ch13726a\0\0"
    body = struct.pack(">II", 1, 0) + struct.pack(">I", 1) + node
    body += struct.pack(">III", 3, 4, 0) + b"\1\2\3\4" + struct.pack(">III", 3, 4, len(names[0])) + b"\5\6\7\10"
    body += struct.pack(">III", 2, 2, 9)
    strings = b"".join(names)
    end = 56 + len(body)
    fdt = struct.pack(">10I", 0xD00DFEED, end + len(strings), 56, end, 40, 17, 16, 0, len(strings), len(body))
    fdt += bytes(16) + body + strings
    head = struct.pack(">8I", 0xD7B7AB1E, 64 + len(fdt), 32, 32, 1, 32, 4096, 0)
    return head + struct.pack(">8I", len(fdt), 64, 0, 0, 0, 0, 0, 0) + fdt


class Dtbo(unittest.TestCase):
    def setUp(self):
        self.stock = test_dtbo()
        cmds = [t.cmds_to_dt_bytes(t.build_bottom_mode_cmds(t.R60, t.G60, t.B60, hz)) for hz in (120, 60)]
        self.patched, self.count = dtbo_baker.patch_dtbo_image(self.stock, *cmds)

    def test_patched_images_are_recognized(self):
        self.assertEqual(self.count, 2)
        self.assertFalse(dtbo_baker.is_patched(self.stock))
        self.assertTrue(dtbo_baker.is_patched(self.patched))

    def test_a_patched_device_never_replaces_the_stock_backup(self):
        with tempfile.TemporaryDirectory() as d:
            dump, stock = os.path.join(d, "dump"), os.path.join(d, "stock")

            def pull(data):
                with open(dump, "wb") as f:
                    f.write(data)

            pull(self.patched)
            with self.assertRaises(ValueError):
                dtbo_baker.adopt_dump(dump, stock)
            self.assertFalse(os.path.exists(stock))
            for data in (self.stock, self.patched):
                pull(data)
                dtbo_baker.adopt_dump(dump, stock)
                with open(stock, "rb") as f:
                    self.assertEqual(f.read(), self.stock)

    def test_damaged_images_are_refused(self):
        other = self.stock.replace(b"ch13726a", b"otherpnl")
        for bad in (b"", self.stock[:80], bytes(200), other):
            with self.assertRaises(ValueError):
                dtbo_baker.patch_dtbo_image(bad, b"", b"")


if __name__ == "__main__":
    unittest.main()
