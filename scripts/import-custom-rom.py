#!/usr/bin/env python3
"""
TwiceOS Custom ROM Importer.

Supports device-specific custom ROM archives in the two most common formats:
  1. Brotli sparse transfer lists: system.new.dat.br + system.transfer.list
     (plus optional system_ext.new.dat.br / product.new.dat.br)
  2. A/B OTA payload.bin (delegates extraction to payload-stream.py / payload-dumper)
  3. Raw ext4 / EROFS system.img

Produces a 4096-byte aligned raw system.raw + JSON manifest with SHA-256 and
Super Storage provisioning command.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import zipfile

BLOCK_SIZE = 4096


def detect_filesystem(header: bytes) -> str | None:
    if len(header) < 1082:
        return None
    if header[1080] == 0x53 and header[1081] == 0xEF:
        return "ext4"
    if header[1024:1028] == b"\xe2\xe1\xf5\xe0":
        return "erofs"
    return None


def parse_range_set(spec: str) -> list[tuple[int, int]]:
    nums = [int(x) for x in spec.split(",")]
    if len(nums) < 1 or nums[0] != len(nums) - 1 or nums[0] % 2 != 0:
        raise ValueError(f"Malformed transfer.list range set: {spec!r}")
    return [(nums[i], nums[i + 1]) for i in range(1, len(nums), 2)]


def sdat2img(transfer_list_text: str, new_dat_path: pathlib.Path, out_img_path: pathlib.Path) -> int:
    """Pure-Python sdat2img: applies transfer.list 'new' commands onto a raw image."""
    lines = [ln.strip() for ln in transfer_list_text.splitlines() if ln.strip()]
    if len(lines) < 4:
        raise ValueError("transfer.list is too short")
    version = int(lines[0])
    if version not in (1, 2, 3, 4):
        raise ValueError(f"Unsupported transfer.list version: {version}")

    commands: list[tuple[str, list[tuple[int, int]]]] = []
    max_block = 0
    start_idx = 4 if version >= 2 else 2
    for line in lines[start_idx:]:
        parts = line.split(" ", 1)
        cmd = parts[0]
        if cmd in ("new", "erase", "zero") and len(parts) == 2:
            ranges = parse_range_set(parts[1])
            for begin, end in ranges:
                if end > max_block:
                    max_block = end
            commands.append((cmd, ranges))

    total_bytes = max_block * BLOCK_SIZE
    with open(new_dat_path, "rb") as src, open(out_img_path, "wb") as dst:
        dst.truncate(total_bytes)
        for cmd, ranges in commands:
            if cmd != "new":
                continue
            for begin, end in ranges:
                count = end - begin
                dst.seek(begin * BLOCK_SIZE)
                remaining = count * BLOCK_SIZE
                while remaining > 0:
                    chunk = src.read(min(remaining, 1024 * 1024))
                    if not chunk:
                        raise EOFError("Unexpected EOF in .new.dat")
                    dst.write(chunk)
                    remaining -= len(chunk)
    return total_bytes


def decompress_brotli(br_path: pathlib.Path, out_path: pathlib.Path) -> None:
    try:
        import brotli  # type: ignore

        with open(br_path, "rb") as src, open(out_path, "wb") as dst:
            decompressor = brotli.Decompressor()
            while True:
                chunk = src.read(1024 * 1024)
                if not chunk:
                    break
                dst.write(decompressor.process(chunk))
        return
    except ImportError:
        pass

    brotli_bin = shutil.which("brotli")
    if not brotli_bin:
        raise RuntimeError("Neither Python 'brotli' module nor 'brotli' CLI found in PATH.")
    subprocess.run([brotli_bin, "-d", "-f", str(br_path), "-o", str(out_path)], check=True)


def inspect_rom_zip(zip_path: pathlib.Path) -> dict[str, object]:
    with zipfile.ZipFile(zip_path, "r") as zf:
        names = set(zf.namelist())
    if "payload.bin" in names:
        return {"format": "payload.bin", "partitions": ["payload.bin"]}
    dat_br = sorted(n for n in names if n.endswith(".new.dat.br"))
    if dat_br:
        parts = [n[: -len(".new.dat.br")] for n in dat_br]
        missing = [f"{p}.transfer.list" for p in parts if f"{p}.transfer.list" not in names]
        if missing:
            raise ValueError(f"Missing transfer list(s) in ROM zip: {', '.join(missing)}")
        return {"format": "brotli_dat", "partitions": parts}
    dat_raw = sorted(n for n in names if n.endswith(".new.dat"))
    if dat_raw:
        parts = [n[: -len(".new.dat")] for n in dat_raw]
        return {"format": "raw_dat", "partitions": parts}
    raise ValueError("Unsupported ROM zip: expected payload.bin or *.new.dat.br + *.transfer.list")


def sha256_file(path: pathlib.Path) -> tuple[str, int]:
    h = hashlib.sha256()
    total = 0
    with open(path, "rb") as f:
        while True:
            buf = f.read(1024 * 1024)
            if not buf:
                break
            h.update(buf)
            total += len(buf)
    return h.hexdigest(), total


def main() -> int:
    ap = argparse.ArgumentParser(description="Import a custom ROM zip (brotli .dat.br or payload.bin) for TwiceOS.")
    ap.add_argument("--rom", required=True, type=pathlib.Path, help="Path to custom ROM .zip or raw .img")
    ap.add_argument("--output", required=True, type=pathlib.Path, help="Output raw system image path (e.g. system.raw)")
    ap.add_argument("--inspect-only", action="store_true", help="Only inspect ROM format without extracting")
    args = ap.parse_args()

    if not args.rom.is_file():
        print(f"ERROR: ROM file not found: {args.rom}", file=sys.stderr)
        return 2

    if zipfile.is_zipfile(args.rom):
        info = inspect_rom_zip(args.rom)
        if args.inspect_only:
            print(json.dumps(info, indent=2))
            return 0
        if info["format"] == "payload.bin":
            print(
                "Detected payload.bin ROM. Extract system/system_ext/product with scripts/payload-stream.py "
                "or payload-dumper-go, then run again on the raw system.img.",
                file=sys.stderr,
            )
            return 3
        with tempfile.TemporaryDirectory(prefix="twiceos-import-") as tmp:
            tmp_dir = pathlib.Path(tmp)
            with zipfile.ZipFile(args.rom, "r") as zf:
                if "system.transfer.list" not in zf.namelist():
                    raise ValueError("ROM zip does not contain system.transfer.list")
                tl_text = zf.read("system.transfer.list").decode("utf-8")
                new_dat = tmp_dir / "system.new.dat"
                if info["format"] == "brotli_dat":
                    br_file = tmp_dir / "system.new.dat.br"
                    with zf.open("system.new.dat.br") as src, open(br_file, "wb") as dst:
                        shutil.copyfileobj(src, dst)
                    decompress_brotli(br_file, new_dat)
                else:
                    with zf.open("system.new.dat") as src, open(new_dat, "wb") as dst:
                        shutil.copyfileobj(src, dst)
            args.output.parent.mkdir(parents=True, exist_ok=True)
            sdat2img(tl_text, new_dat, args.output)
            fmt = str(info["format"])
    else:
        if args.inspect_only:
            with open(args.rom, "rb") as f:
                fs = detect_filesystem(f.read(4096))
            print(json.dumps({"format": "raw", "filesystem": fs, "size_bytes": args.rom.stat().st_size}, indent=2))
            return 0
        shutil.copyfile(args.rom, args.output)
        fmt = "raw"

    with open(args.output, "rb") as f:
        fs = detect_filesystem(f.read(4096))
    sha, size = sha256_file(args.output)
    manifest = {
        "source": str(args.rom),
        "source_format": fmt,
        "output": str(args.output),
        "filesystem": fs,
        "size_bytes": size,
        "aligned_4096": size % BLOCK_SIZE == 0,
        "sha256": sha,
        "super_storage_command": (
            f"python3 scripts/super-sticky-offline.py --super super.img "
            f"--guest {args.output.name} --group main --reserve-mib 1024 "
            f"--build --output super-with-guest.img --guest-sha256 {sha}"
        ),
    }
    manifest_path = args.output.with_suffix(args.output.suffix + ".twiceos.json")
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n")
    print(json.dumps(manifest, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
