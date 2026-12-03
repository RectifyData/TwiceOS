#!/usr/bin/env python3
"""Tests for super_guest.id parsing and validation in oneos_switch.sh and guest_prepare.sh."""
import pathlib
import subprocess
import unittest

REPO = pathlib.Path(__file__).resolve().parent.parent
ONEOS_SWITCH = REPO / "switcher" / "assets" / "oneos_switch.sh"
GUEST_PREPARE = REPO / "switcher" / "assets" / "guest_prepare.sh"

AWK_EXPR = (
    'NF == 3 && $1 ~ /^[0-9]+$/ && $1 >= 4096 && ($1 % 4096) == 0 && '
    'length($2) == 64 && $2 !~ /[^0-9a-f]/ && '
    '($3 == "/dev/block/mapper/twiceos_guest" || '
    '$3 == "/dev/block/mapper/twiceos_guest_a" || '
    '$3 == "/dev/block/mapper/twiceos_guest_b") { print $1 " " $3 }'
)


def parse_super_guest_id(text: str) -> str:
    res = subprocess.run(
        ["awk", AWK_EXPR],
        input=text,
        text=True,
        capture_output=True,
        check=True,
    )
    return res.stdout.strip()


class SuperStickySwitcherTests(unittest.TestCase):
    def test_scripts_contain_super_guest_support(self):
        sw = ONEOS_SWITCH.read_text()
        gp = GUEST_PREPARE.read_text()
        self.assertIn("super_guest.id", sw)
        self.assertIn("ONEOS_SUPER_GUEST_DEV", sw)
        self.assertIn("ONEOS_SUPER_GUEST_DEV", gp)
        self.assertIn("/dev/block/mapper/twiceos_guest", gp)

    def test_accepts_valid_super_guest_id(self):
        sha = "a" * 64
        for dev in (
            "/dev/block/mapper/twiceos_guest",
            "/dev/block/mapper/twiceos_guest_a",
            "/dev/block/mapper/twiceos_guest_b",
        ):
            out = parse_super_guest_id(f"4294967296 {sha} {dev}\n")
            self.assertEqual(out, f"4294967296 {dev}")

    def test_rejects_unaligned_size_bad_sha_or_foreign_device(self):
        sha = "a" * 64
        bad_inputs = [
            f"5000 {sha} /dev/block/mapper/twiceos_guest\n",
            f"0 {sha} /dev/block/mapper/twiceos_guest\n",
            f"4096 {'A' * 64} /dev/block/mapper/twiceos_guest\n",
            f"4096 {'a' * 63} /dev/block/mapper/twiceos_guest\n",
            f"4096 {sha} /dev/block/mapper/system\n",
            f"4096 {sha} /dev/block/mapper/twiceos_guest_c\n",
            f"4096 {sha} /dev/block/mapper/twiceos_guest extra\n",
        ]
        for text in bad_inputs:
            self.assertEqual(parse_super_guest_id(text), "", f"should reject: {text!r}")


if __name__ == "__main__":
    unittest.main()
