# Offline Super Sticky image provisioner

The offline tool creates a **new raw super image** containing the original logical partitions plus one read-only partition named `twiceos_guest`. The original super backup is never modified. This is a concrete offline provisioning backend, not an on-device installer, OTA integration, automatic guest boot, or hardware-verified recovery method.

Prerequisites: a byte-complete **raw** `super.img` backup (not `super_empty.img`), a **raw**, 4096-byte aligned ext4/EROFS guest image, AOSP `lpdump`, `lpadd` and `lpunpack` tools in PATH, and plenty of free disk space. The tool supports only **single-slot, non-Virtual-A/B, one-block-device** super layouts. It refuses A/B or split metadata, preexisting guest partitions, unsupported formats, invalid group quotas, insufficient OTA reserve, symlinks, device inputs, and accidental overwrites.

First do a read-only plan:

```bash
python3 scripts/super-sticky-offline.py --super original-super.img --guest guest-system.img --group main
```

Then explicitly build from pinned bytes:

```bash
python3 scripts/super-sticky-offline.py --super original-super.img \
  --guest guest-system.img --group main --reserve-mib 1024 \
  --build --output super-with-guest.img \
  --guest-sha256 YOUR_EXPECTED_64_CHARACTER_SHA256
```

The assembler makes a temporary copy, invokes AOSP `lpadd --readonly`, reads and checks the new metadata, unpacks **all original host partitions** from the original and rebuilt super, verifies each original logical partition byte-for-byte by SHA-256 and file size, verifies the extracted guest image's complete SHA-256, and checks the source/guest did not change while building. Only then does it atomically publish the output and JSON digest manifest. Failed checks leave the source untouched, with no published output.

**It does not flash anything** and it deliberately does not run `adb`, `fastboot`, or live `lpflash`. Flashing a new super image is dangerous and device-specific; **do not flash this artifact without an independently validated OEM recovery, full restore plan, AVB compatibility, and a safe offline flashing path.** An OEM OTA or firmware update may remove the guest partition. Surviving a /data-only factory reset is conditional on super being left untouched; the guest's userdata and startup registration do not survive. The current OneOS switcher still requires the staged regular `system.raw` file, so it cannot yet boot directly from `twiceos_guest`.

The JSON manifest holds the original SHA-256, guest SHA-256, output SHA-256, capacities, partition name and group. Treat the manifest as diagnostics, not a signature.
