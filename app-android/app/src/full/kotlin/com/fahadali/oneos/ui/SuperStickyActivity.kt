package com.fahadali.oneos.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.fahadali.oneos.core.device.PropReader
import com.fahadali.oneos.core.model.ImageRef
import com.fahadali.oneos.core.model.Images
import com.fahadali.oneos.core.model.OneOsStickyPolicy
import com.fahadali.oneos.core.model.Profiles
import com.fahadali.oneos.core.model.SuperStickyPolicy
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.NativeDsuLock
import com.fahadali.oneos.session.StageCheck
import com.fahadali.oneos.session.LaunchJob
import com.fahadali.oneos.session.PrepareJob
import com.fahadali.oneos.session.RemoveJob
import com.fahadali.oneos.session.LogJob
import com.fahadali.oneos.session.OldStagesJob
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread
import dev.oneuiproject.oneui.R as OuiIcons
import com.fahadali.oneos.R

/** TwiceOS Super Storage uses the same SESL9 toolbar and preference components as Settings. */
class SuperStickyActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "Super Storage"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = SuperStickyFragment()
}

class SuperStickyFragment : InsetPreferenceFragment() {
    private var scanning = false
    private var report: Report? = null
    private var message = "No scan performed."
    private var verificationMessage = "Not verified."
    private var verifiedRecord: SuperStickyPolicy.SuperGuestRecord? = null
    private var verifiedImageName: String? = null
    private var activationMessage = "Not activated."

    private data class Candidate(
        val image: ImageRef,
        val tested: Boolean,
    ) {
        val name: String get() = image.name
        val bytes: Long get() = image.rawBytes
    }
    private data class Report(
        val profile: String,
        val capacity: SuperStickyPolicy.Capacity,
        val candidates: List<Candidate>,
        val detectedGuest: SuperStickyPolicy.DetectedGuest?,
    )
    private data class SuperScan(
        val capacity: SuperStickyPolicy.Capacity,
        val detectedGuest: SuperStickyPolicy.DetectedGuest?,
    )

    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        fun group(title: String) = PreferenceCategory(ctx).apply { this.title = title; screen.addPreference(this) }
        fun info(g: PreferenceCategory, k: String, t: String, s: String, icon: Int = 0) {
            g.addPreference(Preference(ctx).apply {
                key = k; title = t; summary = s; isSelectable = false
                isIconSpaceReserved = icon != 0
                if (icon != 0) setIcon(icon)
            })
        }
        val safety = group("High risk • Experimental")
        info(safety, "warning", "Storage feasibility only", "No partition write is enabled. One UI's logical partitions remain intact. Arithmetic headroom is not verified spare storage or OTA-safe capacity.", OuiIcons.drawable.ic_oui_lock)
        val storage = group("Internal storage")
        storage.addPreference(Preference(ctx).apply {
            key = "scan"; title = if (scanning) "Scanning…" else "Scan super capacity"
            summary = "Read-only • Samsung Galaxy host"
            setIcon(OuiIcons.drawable.ic_oui_refresh)
            isEnabled = !scanning
            setOnPreferenceClickListener { startScan(); true }
        })
        info(storage, "result", "Scan result", message)
        report?.let { r ->
            info(storage, "total", "Super capacity", fmt(r.capacity.total))
            info(storage, "used", "Reported used", fmt(r.capacity.used))
            info(storage, "free", "Arithmetic headroom (not allocatable)", fmt(r.capacity.reportedHeadroom))
            info(storage, "guest", "Retained guest system scan", r.detectedGuest?.let {
                "Logical partition found: " + SuperStickyPolicy.GUEST_PARTITION_NAME +
                    " • " + fmt(it.bytes) + " • group " + it.group +
                    "\nNot trusted until its contents match a pinned catalogue image."
            } ?: "No reserved TwiceOS guest partition detected in current super metadata.")
            if (r.detectedGuest != null) {
                storage.addPreference(Preference(ctx).apply {
                    key = "verify"
                    title = if (scanning) "Checking retained system…" else "Verify retained guest system"
                    summary = "Read-only SHA-256 of the entire reserved partition. No boot or storage changes."
                    setIcon(OuiIcons.drawable.ic_oui_lock)
                    isEnabled = !scanning
                    setOnPreferenceClickListener { startVerification(); true }
                })
                info(storage, "verify_result", "Verification", verificationMessage)
                if (verifiedRecord != null) {
                    storage.addPreference(Preference(ctx).apply {
                        key = "activate"
                        title = if (scanning) "Activating…" else "Activate retained guest in super"
                        summary = "Use ${verifiedImageName ?: SuperStickyPolicy.GUEST_PARTITION_NAME} directly from super (no /data system.raw copy)."
                        setIcon(OuiIcons.drawable.ic_oui_manage_storage_outline)
                        isEnabled = !scanning
                        setOnPreferenceClickListener { confirmActivation(); true }
                    })
                    storage.addPreference(Preference(ctx).apply {
                        key = "deactivate"
                        title = "Deactivate super guest backend"
                        summary = "Remove super_guest.id and return to normal /data staging."
                        setIcon(OuiIcons.drawable.ic_oui_folder_open)
                        isEnabled = !scanning
                        setOnPreferenceClickListener { confirmDeactivation(); true }
                    })
                    storage.addPreference(Preference(ctx).apply {
                        key = "open_sticky"
                        title = "Configure OneOS Sticky boot"
                        summary = "Pair this persistent super guest with automatic boot on One UI startup."
                        setIcon(OuiIcons.drawable.ic_oui_lock)
                        isEnabled = !scanning
                        setOnPreferenceClickListener {
                            startActivity(Intent(ctx, OneOsStickyActivity::class.java))
                            true
                        }
                    })
                    info(storage, "activate_result", "Activation", activationMessage)
                }
            }
            val roms = group("Existing ROM catalog • " + r.profile)
            for ((index, candidate) in r.candidates.withIndex()) {
                val fit = SuperStickyPolicy.fit(r.capacity, candidate.bytes)
                val status = when (fit) {
                    SuperStickyPolicy.Fit.TOO_LARGE -> "Does not fit reported headroom"
                    SuperStickyPolicy.Fit.ARITHMETIC_FIT -> "Fits reported headroom • Tap for offline provision command"
                    SuperStickyPolicy.Fit.INVALID -> "Unknown image size"
                }
                val summaryText = fmt(candidate.bytes) + " • " + status +
                    if (candidate.tested) "\nOneOS runtime tested" else "\nOneOS runtime not yet tested"
                if (fit == SuperStickyPolicy.Fit.ARITHMETIC_FIT) {
                    roms.addPreference(Preference(ctx).apply {
                        key = "image_" + index
                        title = candidate.name
                        summary = summaryText
                        setOnPreferenceClickListener {
                            showProvisionDialog(candidate.image)
                            true
                        }
                    })
                } else {
                    info(roms, "image_" + index, candidate.name, summaryText)
                }
            }
        }
        val layout = group("Intended storage layout")
        info(layout, "system", "Guest system", "Goal: keep the guest system image in dedicated unused super space beside One UI. No allocation or mounting is implemented.")
        info(layout, "data", "Shared /data capacity", "Host and guest use the same physical userdata capacity, with private application data isolated. No fixed userdata split.")
        info(layout, "reset", "Factory reset resilience", "A /data-only reset should leave a guest system image in super untouched. Guest apps, data and startup registration would still be lost. Post-reset rediscovery is not implemented.")
        info(layout, "ota", "Firmware and recovery", "Restoring stock firmware (via Odin3/Odin4, even with HOME_CSC), OTA resizing, or recovery actions that rewrite super will delete the guest stored in leftover super space. Never treat this as a backup.")
        screen.addBottomInset()
        preferenceScreen = screen
    }

    private fun startScan() {
        if (scanning) return
        if (SuperStickyPolicy.isRunningInGuest(PropReader().get(SuperStickyPolicy.GUEST_PROP))) {
            message = "Running inside guest (ro.twiceos.guest=1). Return to One UI before scanning or installing another guest."
            onCreatePreferences(null, null)
            return
        }
        if (!Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            message = "Only Samsung Galaxy hosts are supported. Run from One UI."
            onCreatePreferences(null, null)
            return
        }
        if (!NativeDsuLock.tryAcquire()) {
            message = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        if (LaunchJob.state.busy || PrepareJob.state.busy || RemoveJob.state.busy ||
            StageCheck.state.busy || LogJob.state.busy || OldStagesJob.state.busy) {
            NativeDsuLock.release()
            message = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        val app = requireContext().applicationContext
        val host = requireActivity()
        scanning = true
        report = null
        verificationMessage = "Not verified."
        verifiedRecord = null
        verifiedImageName = null
        activationMessage = "Not activated."
        message = "Reading logical partition metadata…"
        onCreatePreferences(null, null)
        thread(name = "twiceos-super-scan") {
            val outcome = try {
                runCatching {
                    val checked = StageCheck.runBlocking(app, StageCheck.Mode.STAGE_ONLY)
                    OneOsStickyPolicy.unsupportedHostReason(checked.facts.sdk, checked.facts.oneUi)?.let { error(it) }
                    check(checked.status.complete && !checked.status.sessionActive) { "Return to One UI before scanning." }
                    val profile = Profiles.resolve(checked.facts).profile?.takeIf { it.enabled }
                        ?: error("No enabled OneOS profile matches this Galaxy.")
                    val scan = readCapacity()
                    Report(profile.label, scan.capacity, profile.images().map { image ->
                        Candidate(image, profile.choice(image.id)?.tested == true)
                    }, scan.detectedGuest)
                }
            } finally {
                NativeDsuLock.release()
            }
            host.runOnUiThread {
                scanning = false
                report = outcome.getOrNull()
                message = outcome.fold({ "Read-only scan complete. No storage changed." },
                    { "Scan unavailable: " + (it.message ?: it.javaClass.simpleName) })
                if (isAdded && !host.isDestroyed) onCreatePreferences(null, null)
            }
        }
    }

    /**
     * An optional recovery check after a /data wipe and app reinstall.
     * Only read an existing, named, currently mapped logical partition.
     * No arbitrary path from the JSON report is ever executed as shell input.
     */
    private fun startVerification() {
        val previous = report ?: return
        val guest = previous.detectedGuest ?: return
        if (scanning) return
        if (!NativeDsuLock.tryAcquire()) {
            verificationMessage = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        if (LaunchJob.state.busy || PrepareJob.state.busy || RemoveJob.state.busy ||
            StageCheck.state.busy || LogJob.state.busy || OldStagesJob.state.busy) {
            NativeDsuLock.release()
            verificationMessage = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        val host = requireActivity()
        val app = requireContext().applicationContext
        scanning = true
        verificationMessage = "Checking metadata and hashing retained system (read-only)…"
        onCreatePreferences(null, null)
        thread(name = "twiceos-verify-super") {
            val outcome = try {
                runCatching {
                    val checked = StageCheck.runBlocking(app, StageCheck.Mode.STAGE_ONLY)
                    OneOsStickyPolicy.unsupportedHostReason(checked.facts.sdk, checked.facts.oneUi)?.let { error(it) }
                    check(checked.status.complete && !checked.status.sessionActive) {
                        "Guest session is active. Return to One UI."
                    }
                    val freshProfile = Profiles.resolve(checked.facts).profile?.takeIf { it.enabled }
                        ?: error("Unsupported Galaxy profile.")
                    check(freshProfile.label == previous.profile) { "Device profile changed." }
                    val fresh = readCapacity().detectedGuest
                        ?: error("Reserved guest partition disappeared.")
                    check(fresh == guest) { "Guest partition size or group changed; re-scan." }
                    val eligible = freshProfile.images().filter { it.rawBytes == guest.bytes }
                    check(eligible.isNotEmpty()) { "No pinned guest image has this exact partition size." }
                    val suffixOutput = StringBuilder()
                    val suffixEnd = RootShell("/system/bin/getprop ro.boot.slot_suffix").run(
                        null, { line -> if (suffixOutput.length < 128) suffixOutput.append(line) },
                        { 15_000L }, 30_000L,
                    )
                    check(suffixEnd.exitCode == 0 && suffixEnd.error == null && !suffixEnd.killed &&
                        !suffixEnd.cancelled) { "Could not determine current logical partition slot." }
                    val path = SuperStickyPolicy.mappedGuestPath(suffixOutput.toString().trim())
                        ?: error("Unknown slot suffix: refused to read a block device.")
                    val result = StringBuilder()
                    var overflow = false
                    val end = RootShell(
                        "/system/bin/sh -c 'test -b $path && /system/bin/sha256sum $path'"
                    ).run(null, { line ->
                        if (result.length + line.length + 1 < 4096) result.append(line).append('\n')
                        else overflow = true
                    }, { 10L * 60_000L }, 45L * 60_000L)
                    check(end.exitCode == 0 && !end.cancelled && !end.killed &&
                        end.error == null && !overflow) {
                        "Could not read the reserved guest partition without errors."
                    }
                    val sha256 = SuperStickyPolicy.parseBlockHash(result.toString(), path)
                        ?: error("Unexpected SHA-256 output.")
                    val found = SuperStickyPolicy.verifiedCatalogImage(guest.bytes, sha256, eligible)
                        ?: error("Guest bytes do not match any pinned compatible image.")
                    val record = SuperStickyPolicy.SuperGuestRecord(guest.bytes, sha256, path)
                    Pair(
                        record to found.name,
                        "Verified read-only: " + found.name +
                            " (SHA-256 " + sha256.take(12) + "…)\n" +
                            "Guest bytes survive /data-only factory resets while super is untouched. " +
                            "Tap \"Activate retained guest in super\" below to boot directly from this partition."
                    )
                }
            } finally {
                NativeDsuLock.release()
            }
            host.runOnUiThread {
                scanning = false
                val pair = outcome.getOrNull()
                verifiedRecord = pair?.first?.first
                verifiedImageName = pair?.first?.second
                verificationMessage = pair?.second ?: (
                    "Verification failed: " + (outcome.exceptionOrNull()?.message ?: "unknown error")
                )
                if (isAdded && !host.isDestroyed) onCreatePreferences(null, null)
            }
        }
    }

    private fun showProvisionDialog(image: ImageRef) {
        val cmd = SuperStickyPolicy.offlineProvisionCommand(image)
        AlertDialog.Builder(requireContext())
            .setTitle("Provision ${image.name} into super")
            .setMessage(
                "Run this on a PC with a raw super.img backup and AOSP lpdump/lpadd/lpunpack:\n\n" +
                    cmd +
                    "\n\nPinned SHA-256:\n" + image.rawSha256.lowercase()
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Copy command") { _, _ ->
                val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("Super Sticky command", cmd))
                Toast.makeText(requireContext(), "Provision command copied", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun confirmActivation() {
        val record = verifiedRecord ?: return
        AlertDialog.Builder(requireContext())
            .setTitle("Activate retained guest in super")
            .setMessage(
                "TwiceOS will mount ${record.devicePath} read-only instead of /data/local/tmp/oneos/system.raw. " +
                    "Activating a new guest overrides any previous guest in super and resets all guest data at " +
                    "${SuperStickyPolicy.GUEST_DATA_DIR}. One UI partitions are not modified."
            )
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Activate & reset guest data") { _, _ -> startActivation() }
            .show()
    }

    private fun confirmDeactivation() {
        AlertDialog.Builder(requireContext())
            .setTitle("Deactivate super guest backend")
            .setMessage("Remove super_guest.id and return to normal /data system.raw staging?")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Deactivate") { _, _ -> startDeactivation() }
            .show()
    }

    private fun startActivation() {
        val record = verifiedRecord ?: return
        val formatted = SuperStickyPolicy.formatSuperGuestId(record.bytes, record.sha256, record.devicePath)
            ?: return
        if (scanning) return
        if (!NativeDsuLock.tryAcquire()) {
            activationMessage = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        val host = requireActivity()
        scanning = true
        activationMessage = "Activating super guest backend…"
        onCreatePreferences(null, null)
        thread(name = "twiceos-activate-super") {
            val outcome = try {
                runCatching {
                    val guestData = SuperStickyPolicy.GUEST_DATA_DIR
                    val cmd = "/system/bin/sh -c '" +
                        "mkdir -p /data/local/tmp/oneos && " +
                        "chmod 0755 /data/local/tmp/oneos && " +
                        "rm -rf $guestData && " +
                        "mkdir -p $guestData && " +
                        "chmod 0700 $guestData && " +
                        "printf \"%s\\n\" \"$formatted\" > /data/local/tmp/oneos/super_guest.id.tmp && " +
                        "chown 0:0 /data/local/tmp/oneos/super_guest.id.tmp && " +
                        "chmod 0600 /data/local/tmp/oneos/super_guest.id.tmp && " +
                        "mv -f /data/local/tmp/oneos/super_guest.id.tmp /data/local/tmp/oneos/super_guest.id && " +
                        "rm -f /data/local/tmp/oneos/system.raw.id'"
                    val end = RootShell(cmd).run(null, {}, { 15_000L }, 30_000L)
                    check(end.exitCode == 0 && end.error == null && !end.killed && !end.cancelled) {
                        "Failed to write super_guest.id."
                    }
                    "Activated: ${verifiedImageName ?: SuperStickyPolicy.GUEST_PARTITION_NAME} (${record.devicePath}). " +
                        "TwiceOS will mount this super partition read-only instead of /data/local/tmp/oneos/system.raw."
                }
            } finally {
                NativeDsuLock.release()
            }
            host.runOnUiThread {
                scanning = false
                activationMessage = outcome.getOrElse {
                    "Activation failed: " + (it.message ?: it.javaClass.simpleName)
                }
                if (isAdded && !host.isDestroyed) {
                    if (outcome.isSuccess) Toast.makeText(host, "Super Storage activated", Toast.LENGTH_SHORT).show()
                    onCreatePreferences(null, null)
                }
            }
        }
    }

    private fun startDeactivation() {
        if (scanning) return
        if (!NativeDsuLock.tryAcquire()) {
            activationMessage = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        val host = requireActivity()
        scanning = true
        activationMessage = "Deactivating super guest backend…"
        onCreatePreferences(null, null)
        thread(name = "twiceos-deactivate-super") {
            val outcome = try {
                runCatching {
                    val end = RootShell("/system/bin/rm -f /data/local/tmp/oneos/super_guest.id")
                        .run(null, {}, { 15_000L }, 30_000L)
                    check(end.exitCode == 0 && end.error == null && !end.killed && !end.cancelled) {
                        "Failed to remove super_guest.id."
                    }
                    "Deactivated. TwiceOS will use normal /data system.raw staging."
                }
            } finally {
                NativeDsuLock.release()
            }
            host.runOnUiThread {
                scanning = false
                activationMessage = outcome.getOrElse {
                    "Deactivation failed: " + (it.message ?: it.javaClass.simpleName)
                }
                if (isAdded && !host.isDestroyed) onCreatePreferences(null, null)
            }
        }
    }

    private fun readCapacity(): SuperScan {
        val output = StringBuilder()
        var truncated = false
        val end = RootShell("/system/bin/lpdump --json").run(null, { line ->
            if (output.length + line.length + 1 <= 256 * 1024) output.append(line).append('\n')
            else truncated = true
        }, { 30_000L }, 60_000L)
        check(end.exitCode == 0 && !end.cancelled && !end.killed && end.error == null && !truncated) {
            "lpdump JSON unavailable, root denied or output incomplete."
        }
        val json = JSONObject(output.toString())
        check(json.optBoolean("enabled", false)) { "Dynamic partition support not reported." }
        val device = json.optJSONObject("super_device") ?: json.optJSONObject("superDevice")
            ?: error("No logical partition metadata reported.")
        fun value(snake: String, camel: String): String? {
            val key = if (device.has(snake)) snake else camel
            return if (device.isNull(key)) null else device.optString(key, "").takeIf { it.isNotEmpty() }
        }
        val capacity = SuperStickyPolicy.capacity(value("total_size", "totalSize"), value("used_size", "usedSize"))
            ?: error("Incomplete or inconsistent super capacity.")
        val partitions = json.optJSONArray("partitions")
            ?: error("Partition inventory missing; guest retention could not be checked.")
        var detected: SuperStickyPolicy.DetectedGuest? = null
        for (index in 0 until partitions.length()) {
            val part = partitions.optJSONObject(index) ?: error("Invalid partition entry.")
            if (part.optString("name") != SuperStickyPolicy.GUEST_PARTITION_NAME) continue
            check(part.optBoolean("isDynamic", part.optBoolean("is_dynamic", false))) {
                "Guest name appears outside dynamic partitions; cannot recognise."
            }
            check(detected == null) { "Duplicate guest partition metadata: unsafe to recognise." }
            fun text(snake: String, camel: String): String =
                part.optString(if (part.has(snake)) snake else camel, "")
            detected = SuperStickyPolicy.detectGuest(
                part.optString("name"), text("size", "size"), text("group_name", "groupName")
            ) ?: error("Malformed retained guest metadata.")
            check(detected.bytes <= capacity.used) { "Guest size exceeds reported used space." }
            val groups = json.optJSONArray("groups") ?: error("Partition groups unavailable.")
            val groupName = detected.group
            check((0 until groups.length()).count {
                groups.optJSONObject(it)?.optString("name") == groupName
            } == 1) { "Guest partition group is missing or ambiguous." }
        }
        return SuperScan(capacity, detected)
    }

    private fun fmt(bytes: Long) = String.format(Locale.US, "%.2f GiB (%d bytes)", bytes / 1073741824.0, bytes)
}
