#!/usr/bin/env python3
"""Unit tests for scripts/import-custom-rom.py (brotli .dat.br + transfer.list & payload.bin)."""
import importlib.util
import pathlib
import tempfile
import unittest
import zipfile

REPO = pathlib.Path(__file__).resolve().parent.parent
SPEC = importlib.util.spec_from_file_location("import_custom_rom", REPO / "scripts" / "import-custom-rom.py")
MOD = importlib.util.module_from_spec(SPEC)
assert SPEC and SPEC.loader
SPEC.loader.exec_module(MOD)


class ImportCustomRomTests(unittest.TestCase):
    def test_detects_payload_bin_zip(self):
        with tempfile.TemporaryDirectory() as tmp:
            zp = pathlib.Path(tmp) / "rom.zip"
            with zipfile.ZipFile(zp, "w") as zf:
                zf.writestr("payload.bin", b"CrAU")
            info = MOD.inspect_rom_zip(zp)
            self.assertEqual(info["format"], "payload.bin")

    def test_detects_brotli_dat_zip(self):
        with tempfile.TemporaryDirectory() as tmp:
            zp = pathlib.Path(tmp) / "rom.zip"
            with zipfile.ZipFile(zp, "w") as zf:
                zf.writestr("system.new.dat.br", b"dummy")
                zf.writestr("system.transfer.list", "4\n1\n0\n0\n")
            info = MOD.inspect_rom_zip(zp)
            self.assertEqual(info["format"], "brotli_dat")
            self.assertEqual(info["partitions"], ["system"])

    def test_sdat2img_reconstructs_ext4_header(self):
        with tempfile.TemporaryDirectory() as tmp:
            td = pathlib.Path(tmp)
            block = bytearray(4096)
            block[1080] = 0x53
            block[1081] = 0xEF
            new_dat = td / "system.new.dat"
            new_dat.write_bytes(bytes(block))
            out_img = td / "system.raw"
            tl = "4\n1\n0\n0\nnew 2,0,1\n"
            size = MOD.sdat2img(tl, new_dat, out_img)
            self.assertEqual(size, 4096)
            self.assertEqual(MOD.detect_filesystem(out_img.read_bytes()), "ext4")


if __name__ == "__main__":
    unittest.main()
