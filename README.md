# TwiceOS

Run a second Android OS alongside Samsung One UI on rooted Samsung Galaxy devices — built with Samsung's One UI (SESL9) design system.

## Requirements
- Rooted Samsung Galaxy device (KernelSU, APatch, or Magisk)
- **One UI 8.0 or newer (Android API 36+)** for Sticky Mode (**Auto-Boot** and **Super Storage**)

## Sticky Mode

To configure Sticky Mode, open:

**Settings > More > Sticky Mode**

TwiceOS separates **boot behavior** from **persistent storage** into two clear options:

### 1. Auto-Boot
- Persists every reboot as the first system that boots (similar to DSU's sticky mode, plus a One-Shot next-boot option).
- Displays a live, cancelable countdown notification on One UI startup so you can tap **Cancel — stay in One UI** at any time.
- Includes a **boot-loop circuit breaker** that automatically pauses Auto-Boot after 2 consecutive failed launches so One UI remains reachable.

### 2. Super Storage
- Installs and mounts the guest system image (`twiceos_guest`) from leftover **`super`** partition space instead of duplicating `system.raw` onto `/data`.
- Because the guest system lives in `super`, a **`/data`-only factory reset** does not erase the guest system bytes — reinstall TwiceOS, scan & verify `twiceos_guest` against its pinned SHA-256, and reactivate it.
- Installing or activating a new guest in `super` overrides any previous guest in `super` and resets guest data stored at `/data/twiceos/guest`.
- **Important:** Restoring stock firmware (or flashing an OTA / full `super` image) **will delete** the guest stored in leftover `super` space.

### Offline Super Storage provisioning
Use `scripts/super-sticky-offline.py` on a PC with a raw `super.img` backup and AOSP `lpdump`, `lpadd`, and `lpunpack`:

```bash
python3 scripts/super-sticky-offline.py --super original-super.img \
  --guest guest-system.img --group main --reserve-mib 1024 \
  --build --output super-with-guest.img \
  --guest-sha256 <64-char-sha256>
```

You can also tap any fitting ROM in **Super Storage** inside the app to copy its exact pinned provisioning command.

## Inside the Guest System (`ro.twiceos.guest=1`)
- Every TwiceOS guest session declares `ro.twiceos.guest=1`.
- When TwiceOS is opened inside the guest, it automatically switches to guest-specific controls:
  - **Guest addons & runtime**
  - **Back to One UI**
- Installing another guest to override the current one is blocked while booted inside the guest — return to One UI first.
- Guest application data is stored at `/data/twiceos/guest`.

## Built-in User Manual
Open **Settings > Help > User manual** (or from **Sticky Mode > Open User manual**) for an in-app reference covering Auto-Boot, Super Storage, guest mode, and recovery.

## Recovery (Odin3 / Odin4)
If you run into a bootloop or issue:
1. Restore your stock Samsung firmware via **Odin3 / Odin4** while keeping **`HOME_CSC`** to preserve your personal data.
2. Note that **restoring stock firmware will delete the guest system stored in leftover `super` space**.

## Repository layout
- `app-android/` — TwiceOS Android app (Kotlin, Samsung One UI SESL9)
- `switcher/` — Guest preparation, property setup (`ro.twiceos.guest=1`), and userspace switching scripts
- `scripts/` — Offline `super` provisioner, overlay/patch builders, and verification tests
- `docs/` — Architecture, device compatibility, and technical notes
