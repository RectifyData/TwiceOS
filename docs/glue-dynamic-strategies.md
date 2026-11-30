# Dynamic Glue Mode strategy selection

The Glue Mode screen now probes the actual host model, codename, vendor model, bootloader, SoC, lock state, verified boot state, partition layout and DSU tool availability. It resolves the inherited exact device profile rather than assuming all Galaxy variants use the same method.

| Detected state | Candidate path |
| --- | --- |
| Locked + green verified boot | OEM-authorized signed package only |
| Locked + yellow | Existing custom trust; validate exact signing chain |
| Unlocked + orange + virtual A/B | Snapshot-aware device-native installer |
| Unlocked + orange + A/B dynamic | Slot-aware device-native installer |
| Unlocked + orange + single-slot dynamic | Device-specific recovery installer |
| Unlocked + orange + retrofit dynamic | Exact retrofit-aware recovery installer |
| Unlocked + orange + static | Exact static-partition recovery installer |
| Unknown, conflicting or unmatched | Block native installation |

These are planning routes, not validated flashing support. The inherited container ROM images still require a native install package, verified signing/rollback compatibility and stock recovery validation for every exact device/firmware combination. Imported GSIs never qualify. No bootloader or partition writes occur during this check. DSU tool availability does not prove DSU bootability; test before enabling Sticky Mode.

Missing properties are intentionally treated conservatively; a vendor/model mismatch or a guest's spoofed model must not grant authorization. The current probe may not identify every Samsung firmware property layout. No permanent installer is enabled.
