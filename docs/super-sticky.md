# Super Sticky (high-risk research)

Super Sticky is an optional proposed internal storage backend for OneOS Sticky on Samsung Galaxy devices. One UI would still boot normally before any guest framework switch. It is not a replacement for verified boot or a native ROM installer.

## Implemented
- Settings → Sticky Mode → Super Sticky: explicit read-only scanner.
- AOSP `lpdump --json` diagnostic reports super total, used and arithmetic headroom in bytes and GiB. Missing, invalid, unsupported or denied metadata returns an error rather than guessing.
- No raw writes, logical partition creation, resizing, mapping, mounting or guest installation. Scanner is not invoked automatically.

## Constraints
Reported headroom is not free extents or a safe allocation limit. Logical partition metadata, alignment, group limits, alternate slots, virtual A/B snapshots, OTA reserve and firmware-specific behavior must be accounted for. Do not assume factory reset or firmware updates preserve a guest. Guest userdata and configuration remain on /data with the current implementation. A locked boot chain still verifies the host.

## Gates for future development
Require exact device/firmware evidence, an OEM-supported safe allocation mechanism, reserved update capacity, recovery verification and independent stock restoration before enabling any storage changes. A successful scan is never authorization to modify partitions. No automatic fallback to repartitioning.

References: [AOSP lpdump](https://android.googlesource.com/platform/system/extras/+/refs/heads/main/partition_tools/lpdump.cc), [JSON schema](https://android.googlesource.com/platform/system/extras/+/refs/heads/main/partition_tools/dynamic_partitions_device_info.proto).
