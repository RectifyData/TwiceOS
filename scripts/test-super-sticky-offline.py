#!/usr/bin/env python3
"""No hardware required. Super-partition tools are mocked at the process boundary."""
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

SOURCE = Path(__file__).with_name("super-sticky-offline.py")
spec = importlib.util.spec_from_file_location("super_sticky_offline", SOURCE)
module = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = module
spec.loader.exec_module(module)


def sample(size=8 * 1024**3):
    return {"enabled": True, "super_device": {"total_size": str(size), "used_size": str(4 * 1024**3)},
            "block_devices": [{"name": "super", "size": str(size)}],
            "groups": [{"name": "main", "maximum_size": str(7 * 1024**3)}],
            "partitions": [{"name": "system", "group_name": "main", "is_dynamic": True,
                            "size": str(3 * 1024**3)}]}


class OfflineProvisionTests(unittest.TestCase):
    def test_offline_lpdump_can_have_enabled_false(self):
        for enabled in (False, None):
            d = sample()
            if enabled is None:
                d.pop("enabled")
            else:
                d["enabled"] = enabled
            with mock.patch.object(module, "run_tool", return_value=json.dumps(d)):
                self.assertIn("system", module.metadata(Path("offline-super.img"))["partitions"])

    def test_rejects_duplicate_and_unknown_group(self):
        d = sample()
        with mock.patch.object(module, "run_tool", return_value=json.dumps(d)):
            parsed = module.metadata(Path("fake"))
        self.assertEqual(parsed["occupied"]["main"], 3 * 1024**3)
        d["partitions"].append(d["partitions"][0].copy())
        with mock.patch.object(module, "run_tool", return_value=json.dumps(d)):
            with self.assertRaisesRegex(module.ProvisionError, "Duplicate"):
                module.metadata(Path("fake"))
        d["partitions"][1]["name"] = "vendor"
        d["partitions"][1]["group_name"] = "ghost"
        with mock.patch.object(module, "run_tool", return_value=json.dumps(d)):
            with self.assertRaisesRegex(module.ProvisionError, "ungrouped"):
                module.metadata(Path("fake"))

    def test_never_accepts_multi_slot_or_virtual_ab(self):
        for slots, flags in [("2", "none"), ("1", "virtual_ab_device"), ("3", "none")]:
            with mock.patch.object(module, "run_tool",
                                   return_value="Metadata slot count: " + slots +
                                   "\nHeader flags: " + flags + "\n"):
                with self.assertRaises(module.ProvisionError):
                    module.geometry(Path("fake"))
        with mock.patch.object(module, "run_tool",
                               return_value="Metadata slot count: 1\nHeader flags: none\n"):
            self.assertTrue(module.geometry(Path("fake")))

    def test_rejects_wrong_sizes_and_metadata_ambiguity(self):
        for key, bad in [("total_size", "-1"), ("used_size", "999999999999999999999"),
                         ("total_size", 0)]:
            d = sample()
            d["super_device"][key] = bad
            with mock.patch.object(module, "run_tool", return_value=json.dumps(d)):
                with self.assertRaises(module.ProvisionError):
                    module.metadata(Path("fake"))
        d = sample()
        d["block_devices"].append(d["block_devices"][0].copy())
        with mock.patch.object(module, "run_tool", return_value=json.dumps(d)):
            with self.assertRaisesRegex(module.ProvisionError, "Split"):
                module.metadata(Path("fake"))

    def test_attribute_parser_only_trusts_single_entry(self):
        plain = ("Partition table:\n Name: system\n Group: main\n"
                 " Attributes: readonly\n Extents:\n Name: twiceos_guest\n"
                 " Group: main\n Attributes: readonly\n Extents:\n")
        with mock.patch.object(module, "run_tool", return_value=plain):
            self.assertEqual(module.partition_attributes(Path("after"), module.GUEST), {"readonly"})
        for value in (plain.replace(" Attributes: readonly\n Extents:\n",
                                    " Attributes: none\n Extents:\n"),
                      plain + " Name: twiceos_guest\n Group: main\n Attributes: readonly\n"):
            with mock.patch.object(module, "run_tool", return_value=value):
                self.assertNotEqual(module.partition_attributes(Path("after"), module.GUEST),
                                    {"readonly"}) if "none" in value else self.assertRaisesRegex(
                                        module.ProvisionError, "ambiguous",
                                        module.partition_attributes, Path("after"), module.GUEST)

    def test_plan_refuses_truncated_source_and_missing_reserve(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, guest = root / "super.img", root / "system.img"
            source.write_bytes(b"\0" * 4096)
            data = bytearray(4096)
            data[1080:1082] = b"\x53\xef"
            guest.write_bytes(data)
            with mock.patch.object(module, "run_tool", side_effect=lambda *args: (
                    "Metadata slot count: 1\nHeader flags: none\n" if "--json" not in args
                    else json.dumps(sample()))):
                with self.assertRaisesRegex(module.ProvisionError, "full raw super"):
                    module.plan(source, guest, "main")
                with self.assertRaisesRegex(module.ProvisionError, "Reserve"):
                    module.plan(source, guest, "main", 1)

    def test_refuses_block_devices_and_links(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            p = root / "source"
            p.symlink_to("/dev/null")
            with self.assertRaisesRegex(module.ProvisionError, "symlink"):
                module.regular_file(p, "test")
            with self.assertRaisesRegex(module.ProvisionError, "regular offline"):
                module.regular_file(Path("/dev/null"), "test")

    def test_host_partitions_must_be_bit_exact_after_assembly(self):
        d = {"total": 8 * 1024**3, "groups": {"main": 7 * 1024**3},
             "partitions": {"system": {"size": 3 * 1024**3, "group": "main"}}}
        after = {"total": d["total"], "groups": dict(d["groups"]),
                 "partitions": {**d["partitions"],
                                module.GUEST: {"size": 4096, "group": "main"}}}
        with mock.patch.object(module, "metadata", side_effect=[d, after]):
            # Metadata and extraction both checked; mismatched host hashes are fatal.
            with mock.patch.object(module, "geometry"), mock.patch.object(
                    module, "partition_attributes", return_value={"readonly"}):
                with mock.patch.object(module, "unpack", side_effect=[
                        {"system": {"size": 100, "sha256": "a" * 64}},
                        {"system": {"size": 100, "sha256": "b" * 64},
                         module.GUEST: {"size": 4096, "sha256": "c" * 64}}
                ]):
                    with self.assertRaisesRegex(module.ProvisionError, "content changed"):
                        module.verify_repack(Path("old"), Path("new"),
                                             {"size": 4096, "sha256": "c" * 64}, "main")

    def test_failure_never_publishes_or_mutates_original(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, guest, output = root / "super.img", root / "guest.img", root / "new-super.img"
            source.write_bytes(b"S" * 4096)
            guest.write_bytes(b"G" * 4096)
            ssum = module.sha256(source)
            gsum = module.sha256(guest)
            result = {"source_bytes": 4096, "guest_bytes": 4096,
                      "source_sha256": ssum, "guest_sha256": gsum}
            with mock.patch.object(module, "plan", return_value=result), \
                 mock.patch.object(module, "run_tool", return_value=""), \
                 mock.patch.object(module, "verify_repack",
                                   side_effect=module.ProvisionError("Host partition content changed")):
                with self.assertRaisesRegex(module.ProvisionError, "Host partition"):
                    module.build(source, guest, output, "main", gsum)
            self.assertEqual(ssum, module.sha256(source))
            self.assertFalse(output.exists())
            self.assertFalse(output.with_suffix(".img.twiceos.json").exists())

    def test_success_publishes_digest_manifest_without_flash(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, guest, output = root / "super.img", root / "guest.img", root / "new-super.img"
            source.write_bytes(b"S" * 4096)
            guest.write_bytes(b"G" * 4096)
            ssum = module.sha256(source)
            gsum = module.sha256(guest)
            result = {"source_bytes": 4096, "guest_bytes": 4096,
                      "source_sha256": ssum, "guest_sha256": gsum}
            with mock.patch.object(module, "plan", return_value=result), \
                 mock.patch.object(module, "run_tool", return_value=""), \
                 mock.patch.object(module, "verify_repack") as checked:
                built = module.build(source, guest, output, "main", gsum)
                checked.assert_called_once()
            self.assertTrue(output.is_file())
            self.assertEqual(ssum, module.sha256(source))
            self.assertEqual(built["output_sha256"], module.sha256(output))
            with open(str(output) + ".twiceos.json", encoding="utf-8") as mf:
                self.assertEqual(json.load(mf)["guest_sha256"], gsum)

    def test_repack_requires_guest_bytes_exactly_equal(self):
        before = {"total": 8 * 1024**3, "groups": {"main": 7 * 1024**3},
                  "partitions": {"system": {"size": 3 * 1024**3, "group": "main"}}}
        after = {"total": before["total"], "groups": dict(before["groups"]),
                 "partitions": {**before["partitions"],
                                module.GUEST: {"size": 8192, "group": "main"}}}
        original = {"system": {"size": 100, "sha256": "a" * 64}}
        changed = dict(original)
        changed[module.GUEST] = {"size": 8192, "sha256": "b" * 64}
        with mock.patch.object(module, "metadata", side_effect=[before, after]), \
             mock.patch.object(module, "geometry"), \
             mock.patch.object(module, "partition_attributes", return_value={"readonly"}), \
             mock.patch.object(module, "unpack", side_effect=[original, changed]):
            with self.assertRaisesRegex(module.ProvisionError, "Retained guest"):
                module.verify_repack(Path("old"), Path("new"),
                                     {"size": 4096, "sha256": "b" * 64}, "main")


if __name__ == "__main__":
    unittest.main()
