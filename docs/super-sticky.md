# Super Sticky (high-risk research)

Super Sticky is an optional proposed internal storage backend for OneOS Sticky on Samsung Galaxy devices. One UI would still boot normally before any guest framework switch. It is not a replacement for verified boot or a native ROM installer.

## Implemented
- Settings → Sticky Mode → Super Sticky: explicit read-only scanner.
- AOSP `lpdump --json` diagnostic reports super total, used and arithmetic headroom in bytes and GiB. Missing, invalid, unsupported or denied metadata returns an error rather than guessing.
- Match the exact enabled Galaxy profile and compare existing catalog raw image sizes with reported headroom. Distinguish runtime-tested images from untested images; arithmetic fit does not validate installation.
- Shared SESL9 ToolbarActivity and InsetPreferenceFragment for Super Sticky and DSU Sticky; consistent theme and insets.
- No raw writes, logical partition creation, resizing, mapping, mounting or guest installation. Scanner is not invoked automatically.

## Constraints
Reported headroom is not free extents or a safe allocation limit. Logical partition metadata, alignment, group limits, alternate slots, virtual A/B snapshots, OTA reserve and firmware-specific behavior must be accounted for. Do not assume factory reset or firmware updates preserve a guest. Guest userdata and configuration remain on /data with the current implementation. A locked boot chain still verifies the host.

## Gates for future development
Require exact device/firmware evidence, an OEM-supported safe allocation mechanism, reserved update capacity, recovery verification and independent stock restoration before enabling any storage changes. A successful scan is never authorization to modify partitions. No automatic fallback to repartitioning.

References: [AOSP lpdump](https://android.googlesource.com/platform/system/extras/+/refs/heads/main/partition_tools/lpdump.cc), [JSON schema](https://android.googlesource.com/platform/system/extras/+/refs/heads/main/partition_tools/dynamic_partitions_device_info.proto).

## Integration findings
The current OneOS root and switch scripts require a root-owned regular `system.raw` file and a verified identity record. Guest prepare attaches it through a read-only loop device. Supporting an independent logical storage backend requires a coordinated change to staging, verification, startup, cleanup, recovery and signed file sets. A block-device alias or symlink is not a compatible substitute. The intended model stores the guest system persistently in supported dedicated super storage, while both systems share the physical /data capacity with separate private app data. This is not implemented by the scanner.
