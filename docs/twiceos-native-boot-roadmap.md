# TwiceOS native boot roadmap

**Status: native DSU controls implemented experimentally; hardware verification pending.**

## Architecture

Samsung Galaxy hosts only. Use the existing OneOS container backend for the inherited ROM catalog; native Android DSU remains an optional backend for compatible Galaxy devices and imported GSIs. Never replace host partitions or silently fall back. Automatic OneOS Sticky startup is a risky, experimental, opt-in feature; keep it disabled by default.

| Mode | Host partitions | Guest persistence | Eligibility |
| --- | --- | --- | --- |
| Temporary DSU | Unchanged | One-shot boot | Compatible curated and imported GSIs |
| Sticky Mode → DSU Sticky | Unchanged | Sticky across reboots | Compatible curated and imported GSIs after test |
| Sticky Mode → OneOS Sticky (RISKY, planned) | Unchanged | Automatic framework switch after One UI starts | Existing supported Galaxy profiles and tested guest images only |

## 1. DSU installation

- [ ] Probe gsid/DynamicSystem service, privileges, partition layout, AVB/key policy, architecture, VINTF, vendor/API, filesystem and storage (including separate guest userdata).
- [ ] Implement install/progress/cancel/status/enable/disable/discard; reconcile actual service state after interruptions.
- [ ] Accept raw/sparse IMG, compressed IMG and validated DSU ZIP; verify digests, bounded extraction, no arbitrary install scripts or implicit repartitioning.
- [ ] Default to one-shot boot. Identify actual guest session; preserve host data/keys. Revalidate existing container overlays and bridges for native DSU rather than assuming compatibility.
- [ ] Document unsupported devices and device-specific recovery; retain legacy hot-switch only as explicit choice.

## 2. Sticky Mode

One parent feature, two explicitly selected boot backends and an experimental storage research option (Super Sticky). DSU Sticky uses the Android DSU service; OneOS Sticky uses the existing framework-switching backend. Neither replaces One UI. The planned OneOS option remains unavailable until recovery safeguards are implemented.

### OneOS Sticky — RISKY / experimental (not implemented)

Automatic guest startup after every reboot can leave the display or system unusable, interfere with screen lock and recovery, or repeat a failed framework switch. It must remain off by default and be explicitly enabled only after a manual successful guest session. Require a prominent warning, a tested return-to-One-UI path, a persistent one-attempt-per-boot limit, a recovery bypass accessible independently of the guest, and a failed-start circuit breaker that disables automatic switching. Preserve One UI and guest data; never overwrite host partitions. Do not advertise automatic recovery as working until tested on hardware.

### Super Sticky — HIGH RISK / read-only scanner

Inspect Android logical partition metadata and compare the exact supported Galaxy profile's existing ROM sizes against reported headroom. Both Sticky screens use the existing Samsung SESL9 preference layout. Super Sticky is a proposed storage backend for OneOS Sticky, not a native boot mode. The intended guest system lives in a dedicated super logical partition beside One UI; a conventional /data-only reset would not remove its bytes. Guest app data and current startup registration are still lost, and authenticated post-reset rediscovery is a separate required feature. No allocation, mapping, metadata mutation, host shrinking or flashing is implemented. Reported headroom is not safely allocatable space. See [design and limitations](super-sticky.md).

### Native DSU Sticky

- [ ] Offer DSU sticky mode after successful test and explicit guest confirmation.
- [ ] Guest TwiceOS companion: reboot to One UI by disabling sticky without discarding the installation; host can re-enable guest. Separate discard action.
- [ ] Boot confirmation notification tied to image digest, device and session; reject stale/replayed approval.
- [ ] Validate repeated reboot, failed first boot, interruptions, absent companion and recovery exit. Do not claim automatic rollback until hardware-tested.

## 3. Custom ROMs and generic GSIs

- [ ] Use existing OneOS catalog only; no new ROMs in this milestone. Generic user-supplied GSIs remain guest-only.
- [ ] Catalog metadata: source, version, Android/API, architecture, vendor requirements, GApps/microG variants, digest, per-device evidence, backend eligibility.
- [ ] Arbitrary imported GSIs: DSU temporary/persistent boot only; preserve the host.

## 4. Pre-boot package disabler/uninstaller

- [ ] Reuse Debloater.kt, DebloatActivity.kt, Debloat.kt and docs/debloat inventories; adapt for DSU, not blind reuse of container mounts.
- [ ] Optional, disabled by default; searchable guest-only inventory, safe/caution/protected classifications, dependencies, profiles, restore.
- [ ] Select changes before boot; apply guest-only disable/per-user uninstall before setup where supported. Offline physical deletion requires a validated mutable-image pipeline and signature/AVB checks; rebuild EROFS instead of editing it in place.
- [ ] Protect SystemUI, Settings, setup, critical providers, telephony, keyboard, launcher, TwiceOS and dependencies. Distinguish per-user uninstall from actual image space savings. Never invoke host package changes by accident.

## 5. KernelSU / KernelSU Next

- [ ] Detect existing driver and manager ABI, GKI/KMI versus legacy; offer compatible guest root or no guest root.
- [ ] DSU shares the host kernel. Manager APK alone cannot add a kernel driver. Never blindly patch shared boot/init_boot or load a second competing driver.
- [ ] Adapt guest-specific manager/daemon and authorization with default-deny grants. Validate isolation of host grants/modules, safe mode and return. If isolation is not verified, guest root remains unavailable.
- [ ] Legacy devices need compatible kernel integration; optional shared kernel modifications are a distinct device-specific operation, not part of guest installation.

## Additional features

- [ ] Floating quick-switch menu in host and guest, ROM compatibility dashboard, guest storage allocation, resumable verified downloads, profile import/export, private local logs and recovery guide.
- [ ] Review CustomRomRule/Gates so recognized guest companion operations do not weaken host device checks.
- [ ] Preserve existing root broker and legacy isolation mechanisms.

## Release gates

Unit tests: policy, state transitions, archive validation, stale approvals, host/guest identity. Fake-backend integration tests: cancellation, interruption and error states. Hardware tests: supported Samsung GKI and legacy/non-DSU devices; repeated reboot, return, failed boot, data/credential isolation, root grant isolation and stock recovery. Build and publish APK prereleases only with known test results and device limitations. This document does not change runtime code or represent an APK release.

References: [AOSP DSU](https://source.android.com/docs/core/ota/dynamic-system-updates), [DSU sticky mode](https://developer.android.com/topic/dsu), [KernelSU Next](https://github.com/KernelSU-Next/KernelSU-Next), [existing root compatibility](guest-root-provider-compatibility.md).
