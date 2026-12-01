#!/usr/bin/env python3
"""TwiceOS Super Sticky offline image provisioner.

Creates a NEW super.img with a dedicated, read-only twiceos_guest partition.
Never opens a block device, runs adb/fastboot, or changes the source backup.
Requires official AOSP lpdump, lpadd and lpunpack installed on the host.
This is for a SINGLE-SLOT, non-virtual-A/B super image only.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile

GUEST = "twiceos_guest"
MIB = 1024 * 1024
DEFAULT_RESERVE = 1024 * MIB
MAX_OUTPUT = 1024 * 1024
NAME = re.compile(r"^[A-Za-z0-9_]+$")
HEX = re.compile(r"^[0-9a-fA-F]{64}$")


class ProvisionError(Exception):
    pass


def value(v, label):
    if type(v) not in (str, int) or not str(v).isdigit():
        raise ProvisionError("Invalid " + label)
    n = int(v)
    if n < 0 or n >= 2**63:
        raise ProvisionError("Out-of-range " + label)
    return n


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as src:
        for block in iter(lambda: src.read(4 * MIB), b""):
            digest.update(block)
    return digest.hexdigest()


def regular_file(path, label):
    if path.is_symlink():
        raise ProvisionError(label + " cannot be a symlink")
    try:
        st = path.stat()
    except OSError as error:
        raise ProvisionError(label + " unavailable: " + str(error)) from error
    if not stat.S_ISREG(st.st_mode):
        raise ProvisionError(label + " must be a regular offline file, never a device")
    if st.st_size <= 0:
        raise ProvisionError(label + " is empty")
    return st.st_size


def run_tool(*args):
    try:
        completed = subprocess.run(args, capture_output=True, text=True, check=True)
    except (OSError, subprocess.CalledProcessError) as error:
        raise ProvisionError("Tool failed: " + str(args[0]) + " (" + str(error) + ")") from error
    if len(completed.stdout) > MAX_OUTPUT:
        raise ProvisionError("Tool output unreasonably large")
    return completed.stdout


def metadata(image):
    try:
        data = json.loads(run_tool("lpdump", "--json", str(image)))
    except (ValueError, TypeError) as error:
        raise ProvisionError("lpdump did not return valid JSON") from error
    # Host-side lpdump does not set the Android-only ro.boot.dynamic_partitions
    # property. Even valid offline super images normally report enabled=false.
    # The parsed liblp tables, not the runtime property, establish validity here.
    if type(data) is not dict or data.get("retrofit", False):
        raise ProvisionError("Unsupported or retrofit dynamic partition layout")
    dev = data.get("super_device")
    if type(dev) is not dict:
        raise ProvisionError("Missing super_device")
    total = value(dev.get("total_size"), "super total_size")
    used = value(dev.get("used_size"), "super used_size")
    if total <= 0 or used > total or total % 4096:
        raise ProvisionError("Invalid super capacity")
    blocks = data.get("block_devices")
    if type(blocks) is not list or len(blocks) != 1 or type(blocks[0]) is not dict:
        raise ProvisionError("Split or missing super block devices are not supported")
    if value(blocks[0].get("size"), "block device size") != total:
        raise ProvisionError("Super size and backing block device disagree")
    groups = data.get("groups")
    parts = data.get("partitions")
    if type(groups) is not list or not groups or type(parts) is not list or not parts:
        raise ProvisionError("Missing partition inventory")
    group_map = {}
    for group in groups:
        if type(group) is not dict or not NAME.fullmatch(str(group.get("name", ""))):
            raise ProvisionError("Invalid group")
        name = group["name"]
        if name in group_map:
            raise ProvisionError("Duplicate group")
        group_map[name] = value(group.get("maximum_size"), "group maximum_size")
    part_map = {}
    occupied = {name: 0 for name in group_map}
    for part in parts:
        if type(part) is not dict or not NAME.fullmatch(str(part.get("name", ""))):
            raise ProvisionError("Invalid logical partition")
        name = part["name"]
        group = part.get("group_name")
        if name in part_map or group not in group_map or part.get("is_dynamic") is not True:
            raise ProvisionError("Duplicate, non-dynamic or ungrouped partition")
        size = value(part.get("size"), "partition size")
        if size % 4096:
            raise ProvisionError("Partition size not block aligned")
        part_map[name] = {"size": size, "group": group}
        occupied[group] += size
    for name, size in occupied.items():
        maximum = group_map[name]
        if maximum and size > maximum:
            raise ProvisionError("Overfull group: " + name)
    return {"total": total, "used": used, "groups": group_map,
            "occupied": occupied, "partitions": part_map}


def geometry(image):
    plain = run_tool("lpdump", str(image))
    slots = re.findall(r"(?m)^Metadata slot count: ([0-9]+)$", plain)
    flags = re.findall(r"(?m)^Header flags: ([^\r\n]+)$", plain)
    if len(slots) != 1 or slots[0] != "1" or len(flags) != 1 or flags[0] != "none":
        raise ProvisionError("Only single-slot non-virtual-A/B super is supported")
    return plain


def partition_attributes(image, partition):
    """Read the actual liblp read-only attribute, not the JSON omission."""
    plain = run_tool("lpdump", str(image))
    entries = re.findall(
        r"(?m)^\s*Name: ([A-Za-z0-9_]+)\s*\n\s*Group: [A-Za-z0-9_]+\s*\n\s*Attributes: ([^\r\n]+)",
        plain,
    )
    matches = [attrs.strip() for name, attrs in entries if name == partition]
    if len(matches) != 1:
        raise ProvisionError("Guest partition attributes missing or ambiguous")
    return set(matches[0].split(","))


def guest_format(image):
    with open(image, "rb") as src:
        header = src.read(2048)
    if len(header) < 1082:
        raise ProvisionError("Guest image too short")
    ext4 = header[1080:1082] == b"\x53\xef"
    erofs = header[1024:1028] == b"\xe2\xe1\xf5\xe0"
    if not (ext4 or erofs):
        raise ProvisionError("Guest must be a raw ext4 or EROFS image")


def plan(source, guest, group, reserve=DEFAULT_RESERVE):
    size = regular_file(source, "Source super backup")
    gsize = regular_file(guest, "Guest system image")
    if source.resolve() == guest.resolve():
        raise ProvisionError("The source and guest cannot be the same file")
    if size % 4096 or gsize % 4096:
        raise ProvisionError("Raw images must be 4096-byte aligned")
    if reserve < 512 * MIB:
        raise ProvisionError("Reserve must be at least 512 MiB")
    guest_format(guest)
    geometry(source)
    meta = metadata(source)
    if size != meta["total"]:
        raise ProvisionError("Require a full raw super backup, not a sparse or truncated image")
    if GUEST in meta["partitions"]:
        raise ProvisionError("Reserved guest already exists: refusing to replace it")
    if not NAME.fullmatch(group) or group not in meta["groups"]:
        raise ProvisionError("Requested group absent or invalid")
    if group.endswith("_a") or group.endswith("_b") or any(
            name.endswith("_a") or name.endswith("_b") for name in meta["partitions"]):
        raise ProvisionError("A/B metadata is unsupported; no super modification allowed")
    if meta["total"] - meta["used"] < gsize + reserve:
        raise ProvisionError("Super has insufficient headroom after OTA reserve")
    maximum = meta["groups"][group]
    if maximum and maximum - meta["occupied"][group] < gsize:
        raise ProvisionError("Guest would exceed its logical partition group maximum")
    return {"guest_partition": GUEST, "group": group, "guest_bytes": gsize,
            "source_bytes": size, "super_total": meta["total"],
            "super_reported_used": meta["used"], "reserved_bytes": reserve,
            "remaining_reported_headroom": meta["total"] - meta["used"] - gsize,
            "source_sha256": sha256(source), "guest_sha256": sha256(guest)}


def unpack(super_file, destination):
    destination.mkdir()
    run_tool("lpunpack", str(super_file), str(destination))
    results = {}
    for path in destination.iterdir():
        if path.is_symlink() or not path.is_file() or not path.name.endswith(".img"):
            raise ProvisionError("Unexpected lpunpack file: " + path.name)
        name = path.name[:-4]
        if name in results:
            raise ProvisionError("Duplicate unpacked partition")
        results[name] = {"size": path.stat().st_size, "sha256": sha256(path)}
    return results


def verify_repack(before, after, guest_digest, group, scratch_parent=None):
    b, a = metadata(before), metadata(after)
    geometry(after)
    if a["total"] != b["total"] or a["groups"] != b["groups"]:
        raise ProvisionError("Host super geometry or groups changed")
    target = a["partitions"].get(GUEST)
    if target is None or target["group"] != group or target["size"] <= 0:
        raise ProvisionError("Guest logical partition not found in rebuilt image")
    if partition_attributes(after, GUEST) != {"readonly"}:
        raise ProvisionError("Guest must have exactly the read-only liblp attribute")
    for name, entry in b["partitions"].items():
        if a["partitions"].get(name) != entry:
            raise ProvisionError("Original logical partition changed: " + name)
    if len(a["partitions"]) != len(b["partitions"]) + 1:
        raise ProvisionError("Unexpected extra logical partitions")
    with tempfile.TemporaryDirectory(prefix="twiceos-compare-", dir=scratch_parent) as t:
        root = Path(t)
        original = unpack(before, root / "old")
        updated = unpack(after, root / "new")
        if set(original) != set(b["partitions"]):
            raise ProvisionError("Source partition extraction differs from metadata")
        for name, original_digest in original.items():
            if updated.get(name) != original_digest:
                raise ProvisionError("Host partition content changed: " + name)
        if updated.get(GUEST) != guest_digest:
            raise ProvisionError("Retained guest does not match verified input bytes")


def build(source, guest, output, group, expected_sha, reserve=DEFAULT_RESERVE):
    result = plan(source, guest, group, reserve)
    if not HEX.fullmatch(expected_sha) or result["guest_sha256"] != expected_sha.lower():
        raise ProvisionError("Guest SHA-256 differs from explicitly pinned expected value")
    if output.is_symlink() or output.exists() or not output.parent.is_dir():
        raise ProvisionError("Output already exists or destination directory missing")
    if output.resolve() in (source.resolve(), guest.resolve()):
        raise ProvisionError("Refusing to overwrite an input")
    # Temporary build and unpack verification need multiple full-image copies.
    required = 3 * result["source_bytes"] + 2 * result["guest_bytes"]
    if shutil.disk_usage(output.parent).free < required:
        raise ProvisionError("Not enough disk space for a safe verified rebuild")
    with tempfile.TemporaryDirectory(prefix=".twiceos-super-", dir=output.parent) as tmp:
        candidate = Path(tmp) / "super.img"
        shutil.copyfile(source, candidate)
        run_tool("lpadd", "--readonly", str(candidate), GUEST, group, str(guest))
        if candidate.stat().st_size != result["source_bytes"]:
            raise ProvisionError("Rebuilt super must remain a full-size raw image")
        expected = {"size": result["guest_bytes"], "sha256": result["guest_sha256"]}
        verify_repack(source, candidate, expected, group, scratch_parent=Path(tmp))
        if sha256(source) != result["source_sha256"] or sha256(guest) != result["guest_sha256"]:
            raise ProvisionError("Source or guest changed during image assembly")
        result["output_sha256"] = sha256(candidate)
        manifest = output.with_suffix(output.suffix + ".twiceos.json")
        if manifest.exists() or manifest.is_symlink():
            raise ProvisionError("Refusing to overwrite the manifest")
        temp_manifest = Path(tmp) / "manifest.json"
        temp_manifest.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
        os.chmod(candidate, 0o600)
        os.replace(candidate, output)
        try:
            os.replace(temp_manifest, manifest)
        except OSError:
            output.unlink()
            raise
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--super", required=True, type=Path, help="Full raw source super image")
    parser.add_argument("--guest", required=True, type=Path, help="4096-aligned raw ext4/EROFS guest")
    parser.add_argument("--group", required=True, help="Existing logical partition group")
    parser.add_argument("--reserve-mib", type=int, default=1024)
    parser.add_argument("--build", action="store_true", help="Offline assembly; never flashes hardware")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--guest-sha256", help="Pinned 64-char SHA-256; mandatory for --build")
    args = parser.parse_args()
    try:
        if args.reserve_mib < 512:
            raise ProvisionError("At least 512 MiB of headroom must remain")
        if args.build:
            if args.output is None or args.guest_sha256 is None:
                raise ProvisionError("--build requires --output and --guest-sha256")
            result = build(args.super, args.guest, args.output, args.group,
                           args.guest_sha256, args.reserve_mib * MIB)
        else:
            result = plan(args.super, args.guest, args.group, args.reserve_mib * MIB)
        print(json.dumps(result, indent=2, sort_keys=True))
        return 0
    except ProvisionError as error:
        print("REFUSED: " + str(error), file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
