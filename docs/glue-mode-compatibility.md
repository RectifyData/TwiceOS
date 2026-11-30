# Glue Mode compatibility and recovery

Glue Mode permanently installs a native ROM, unlike DSU Sticky Mode. The inherited OneOS catalog contains container-specific system images, not validated native installation packages. No current catalog entry is eligible for permanent writes. Imported GSIs are always ineligible.

| Condition | Required handling |
| --- | --- |
| Bootloader locked | Refuse permanent installation unless the exact device supports the signed package through an authorized installation path. |
| AVB key mismatch | Use a device-compatible signed native package; use custom trust only on devices that explicitly support it. |
| Chained vbmeta mismatch | Validate all required descriptors and signatures together in the native build pipeline. |
| Rollback index or firmware mismatch | Reject the package; no downgrade or rollback bypass. |
| Samsung device with unsupported native installer | Keep using Sticky Mode. Never write bootloader, EFS or modem as a generic fallback. |
| Static partitions or incompatible super geometry | Use a validated model-specific native installer only; never automatically repartition. |
| Recovery unavailable | Block Glue Mode. Require verified stock recovery assets and an external backup. |

A successful DSU boot only unlocks an eligibility review, not a flash operation. Never claim compatibility until a complete native install and recovery cycle is hardware-tested. Never automatically relock the bootloader.

References: https://source.android.com/docs/security/features/verifiedboot/device-state and https://source.android.com/docs/core/ota/dynamic-system-updates.
