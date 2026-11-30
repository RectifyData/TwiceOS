# TwiceOS native boot roadmap

**Status: proposed; not implemented or hardware-verified.**

## Architecture

Introduce a BootBackend abstraction: native Android DSU is the preferred backend on verified devices; retain the existing OneOS container backend as an explicitly selected legacy option until parity is established. Native permanent installation is a separate backend, never a DSU operation. Never silently fall back.

| Mode | Host partitions | Guest persistence | Eligibility |
| --- | --- | --- | --- |
| Temporary DSU | Unchanged | One-shot boot | Compatible curated and imported GSIs |
| Persistent DSU | Unchanged | Sticky across reboots | Compatible curated and imported GSIs after test |
| Permanent override | Native installation may replace host | Permanent | Exact validated device-native ROM packages only |

## 1. DSU installation

- [ ] Probe gsid/DynamicSystem service, privileges, partition layout, AVB/key policy, architecture, VINTF, vendor/API, filesystem and storage (including separate guest userdata).
- [ ] Implement install/progress/cancel/status/enable/disable/discard; reconcile actual service state after interruptions.
- [ ] Accept raw/sparse IMG, compressed IMG and validated DSU ZIP; verify digests, bounded extraction, no arbitrary install scripts or implicit repartitioning.
- [ ] Default to one-shot boot. Identify actual guest session; preserve host data/keys. Revalidate existing container overlays and bridges for native DSU rather than assuming compatibility.
- [ ] Document unsupported devices and device-specific recovery; retain legacy hot-switch only as explicit choice.

## 2. Persistent boot

- [ ] Offer DSU sticky mode after successful test and explicit guest confirmation.
- [ ] Guest TwiceOS companion: reboot to One UI by disabling sticky without discarding the installation; host can re-enable guest. Separate discard action.
- [ ] Boot confirmation notification tied to image digest, device and session; reject stale/replayed approval.
- [ ] Validate repeated reboot, failed first boot, interruptions, absent companion and recovery exit. Do not claim automatic rollback until hardware-tested.

## 3. Custom ROMs and generic GSIs

- [ ] Reconcile catalog: Images.kt includes experimental LineageOS 24 and PixelOS, but no explicit /e/OS entry in inspected main. Confirm /e/OS source and integration.
- [ ] Candidate additions: crDroid, Evolution X, Project Matrixx, RisingOS, BlissROMs and AOSP, subject to artifact availability, licensing and compatibility. Keep existing ROMs.
- [ ] Catalog metadata: source, version, Android/API, architecture, vendor requirements, GApps/microG variants, digest, per-device evidence, backend and native installation eligibility.
- [ ] Arbitrary imported GSIs: DSU temporary/persistent boot only; permanently prohibit override in both UI and privileged backend even after successful boot. Catalog membership alone does not permit override.

## 4. Pre-boot package disabler/uninstaller

- [ ] Reuse Debloater.kt, DebloatActivity.kt, Debloat.kt and docs/debloat inventories; adapt for DSU, not blind reuse of container mounts.
- [ ] Searchable guest-only inventory, safe/caution/protected classifications, dependencies, profiles, restore.
- [ ] Select changes before boot; apply guest-only disable/per-user uninstall before setup where supported. Offline physical deletion requires a validated mutable-image pipeline and signature/AVB checks; rebuild EROFS instead of editing it in place.
- [ ] Protect SystemUI, Settings, setup, critical providers, telephony, keyboard, launcher, TwiceOS and dependencies. Distinguish per-user uninstall from actual image space savings. Never invoke host package changes by accident.

## 5. KernelSU / KernelSU Next

- [ ] Detect existing driver and manager ABI, GKI/KMI versus legacy; offer compatible guest root or no guest root.
- [ ] DSU shares the host kernel. Manager APK alone cannot add a kernel driver. Never blindly patch shared boot/init_boot or load a second competing driver.
- [ ] Adapt guest-specific manager/daemon and authorization with default-deny grants. Validate isolation of host grants/modules, safe mode and return. If isolation is not verified, guest root remains unavailable.
- [ ] Legacy devices need compatible kernel integration; optional shared kernel modifications are a distinct device-specific operation, not part of guest installation.

## 6. Permanent override (last, experimental)

- [ ] Exact device + native ROM installation package allowlist, matching tested guest digest or documented equivalent build; verify firmware, partition and AVB compatibility.
- [ ] Successful boot and notification confirmation unlock separate destructive installation review. Test calls/SMS, data, Wi-Fi, Bluetooth, camera, storage, encryption and reboot. Notification must not directly start irreversible writes.
- [ ] Independent native/recovery installer, validated stock restore artifacts, external data backup, explicit wipe disclosure, power and storage gates, interruption recovery and rollback where supported. No arbitrary DSU-to-physical image copying. No default EFS, modem, bootloader or unrelated partition changes.
- [ ] Hard-deny generic GSI imports and unverified device combinations. Never infer permanent installation safety or data retention from DSU boot success.

## Additional features

- [ ] Floating quick-switch menu in host and guest, ROM compatibility dashboard, guest storage allocation, resumable verified downloads, profile import/export, private local logs and recovery guide.
- [ ] Review CustomRomRule/Gates so recognized guest companion operations do not weaken host device checks.
- [ ] Preserve existing root broker and legacy isolation mechanisms.

## Release gates

Unit tests: policy, state transitions, archive validation, stale approvals, host/guest identity. Fake-backend integration tests: cancellation, interruption and error states. Hardware tests: supported Samsung GKI and legacy/non-DSU devices; repeated reboot, return, failed boot, data/credential isolation, root grant isolation and stock recovery. Build and publish APK prereleases only with known test results, device limitations and unverified override disabled. This document does not change runtime code or represent an APK release.

References: [AOSP DSU](https://source.android.com/docs/core/ota/dynamic-system-updates), [DSU sticky mode](https://developer.android.com/topic/dsu), [KernelSU Next](https://github.com/KernelSU-Next/KernelSU-Next), [existing root compatibility](guest-root-provider-compatibility.md).
