package com.fahadali.oneos.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.fahadali.oneos.R
import com.fahadali.oneos.core.device.PropReader
import com.fahadali.oneos.core.model.CustomRomImportPolicy
import com.fahadali.oneos.core.model.Hashes
import com.fahadali.oneos.core.model.NativeBootPolicy
import com.fahadali.oneos.core.model.OneOsStickyPolicy
import com.fahadali.oneos.core.model.OneUiVersion
import com.fahadali.oneos.core.model.SuperStickyPolicy
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.ImageHash
import com.fahadali.oneos.session.SessionPrefs
import dev.oneuiproject.oneui.R as OuiIcons
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

/** On-device Custom ROM importer (Option A) using Samsung's SESL9 preference layout. */
class CustomRomImportActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "Import custom ROM"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = CustomRomImportFragment()
}

class CustomRomImportFragment : InsetPreferenceFragment() {
    private var busy = false
    private val cancelled = AtomicBoolean(false)
    private var statusMessage = "Pick any custom ROM .zip (brotli .new.dat.br or payload.bin) or raw .img built for your phone."
    private var lastDetails: String? = null
    private var lastSuperCmd: String? = null

    private val openDoc = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importRom(uri)
    }

    override fun onCreatePreferences(state: Bundle?, rootKey: String?) {
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        val props = PropReader()
        val inGuest = SuperStickyPolicy.isRunningInGuest(props.get(SuperStickyPolicy.GUEST_PROP))
        val oneUi = OneUiVersion.parse(props.get("ro.build.version.oneui"))
        val unsupportedReason = OneOsStickyPolicy.unsupportedHostReason(Build.VERSION.SDK_INT, oneUi)

        fun group(title: String) = PreferenceCategory(ctx).apply { this.title = title; screen.addPreference(this) }
        fun row(
            g: PreferenceCategory,
            k: String,
            t: String,
            s: String,
            icon: Int = 0,
            enabled: Boolean = true,
            onClick: (() -> Unit)? = null,
        ) {
            g.addDescribedPreference(Preference(ctx).apply {
                key = k; title = t; summary = s
                isIconSpaceReserved = icon != 0
                if (icon != 0) setIcon(icon)
                isEnabled = enabled && !busy
                isSelectable = onClick != null
                if (onClick != null) setOnPreferenceClickListener { onClick(); true }
            })
        }

        if (inGuest) {
            val blocked = group("Guest session (ro.twiceos.guest=1)")
            row(
                blocked,
                "custom_rom_in_guest",
                "Unavailable inside guest",
                "You cannot import or install another custom ROM while booted inside the guest. Return to One UI first.",
                OuiIcons.drawable.ic_oui_lock,
                enabled = false,
            )
            screen.addBottomInset()
            preferenceScreen = screen
            return
        }

        if (unsupportedReason != null) {
            val req = group("Requirements")
            row(req, "custom_rom_req", "One UI 8.0+ (API 36) required", unsupportedReason, OuiIcons.drawable.ic_oui_lock)
        }

        val hostOk = unsupportedReason == null
        val picker = group("On-device custom ROM importer")
        row(
            picker,
            "pick_rom",
            if (busy) "Importing custom ROM…" else "Pick custom ROM (.zip / .img)",
            "Supports brotli *.new.dat.br + *.transfer.list, payload.bin, and raw ext4/EROFS images.",
            OuiIcons.drawable.ic_oui_folder_open,
            hostOk,
        ) {
            openDoc.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }
        if (busy) {
            picker.addDescribedPreference(Preference(ctx).apply {
                key = "cancel_import"
                title = "Cancel import"
                summary = "Stop unpacking and clean up temporary files."
                setIcon(OuiIcons.drawable.ic_oui_lock)
                setOnPreferenceClickListener {
                    cancelled.set(true)
                    statusMessage = "Cancelling…"
                    onCreatePreferences(null, null)
                    true
                }
            })
        }
        row(picker, "status", "Status", statusMessage)
        lastDetails?.let { details ->
            val resultGroup = group("Imported ROM")
            row(resultGroup, "details", "Verified partitions", details, OuiIcons.drawable.ic_oui_manage_storage_outline)
            lastSuperCmd?.let { cmd ->
                row(
                    resultGroup,
                    "copy_super_cmd",
                    "Copy Super Storage command",
                    "Copies the pinned super-sticky-offline.py command for this imported system.raw.",
                    OuiIcons.drawable.ic_oui_lock,
                    hostOk,
                ) {
                    val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("TwiceOS Super Storage command", cmd))
                    Toast.makeText(requireContext(), "Super Storage command copied", Toast.LENGTH_SHORT).show()
                }
            }
            row(
                resultGroup,
                "open_sticky_mode",
                "Open Sticky Mode",
                "Configure Auto-Boot or Super Storage for this guest.",
                OuiIcons.drawable.ic_oui_refresh,
                hostOk,
            ) {
                startActivity(Intent(ctx, StickySettingsActivity::class.java))
            }
            row(
                resultGroup,
                "clear_import_cache",
                "Clean up temporary import cache",
                "Frees temporary unpacked files in app cache.",
                OuiIcons.drawable.ic_oui_delete_outline,
                true,
            ) {
                File(requireContext().cacheDir, "custom_rom_import").deleteRecursively()
                lastDetails = null
                lastSuperCmd = null
                statusMessage = "Temporary import cache cleared."
                Toast.makeText(requireContext(), "Import cache cleared", Toast.LENGTH_SHORT).show()
                onCreatePreferences(null, null)
            }
        }

        val notes = group("How on-device import works")
        row(
            notes,
            "note_formats",
            "Supported formats",
            "1) Brotli sparse transfer lists (system.new.dat.br + system.transfer.list) — unpacked and reconstructed on-device with pure-Kotlin sdat2img.\n" +
                "2) A/B OTA payload.bin — extracted via on-device payload-dumper if installed.\n" +
                "3) Raw ext4 / EROFS .img — validated and hashed directly.",
        )

        screen.addBottomInset()
        preferenceScreen = screen
    }

    private fun importRom(uri: Uri) {
        if (busy) return
        val app = requireContext().applicationContext
        val host = requireActivity()
        busy = true
        cancelled.set(false)
        lastDetails = null
        lastSuperCmd = null
        statusMessage = "Inspecting archive…"
        onCreatePreferences(null, null)

        thread(name = "twiceos-custom-rom-import") {
            val workDir = File(app.cacheDir, "custom_rom_import")
            val outcome = runCatching {
                val name = queryDisplayName(app, uri) ?: "custom-rom"
                val header = ByteArray(4096)
                app.contentResolver.openInputStream(uri)?.use { stream ->
                    var off = 0
                    while (off < header.size) {
                        val r = stream.read(header, off, header.size - off)
                        if (r <= 0) break
                        off += r
                    }
                } ?: error("Cannot open selected file.")

                // Zip magic: PK\x03\x04
                val isZip = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte()
                if (!isZip) {
                    val fs = NativeBootPolicy.rawFilesystem(header)
                        ?: error("Unsupported file: expected a ROM .zip or raw ext4/EROFS .img.")
                    val (sha, bytes) = ImageHash.of(app, uri, { cancelled.get() }) { read ->
                        host.runOnUiThread {
                            if (isAdded && !host.isDestroyed) {
                                statusMessage = "Hashing raw ${fs.name} image (${fmt(read)})…"
                                onCreatePreferences(null, null)
                            }
                        }
                    }
                    SessionPrefs.setChecked(app, uri, sha, bytes)
                    val superCmd = CustomRomImportPolicy.superStorageCommand(name, sha)
                    return@runCatching Pair(
                        "$name • ${fs.name} • ${fmt(bytes)}\nSHA-256: ${sha.take(16)}…",
                        superCmd,
                    )
                }

                val entries = mutableSetOf<String>()
                app.contentResolver.openInputStream(uri)?.use { raw ->
                    ZipInputStream(raw).use { zis ->
                        while (!cancelled.get()) {
                            val e = zis.nextEntry ?: break
                            entries.add(e.name)
                        }
                    }
                }
                if (cancelled.get()) error("Import cancelled.")
                val inspection = CustomRomImportPolicy.inspectZipEntries(entries)
                if (inspection.format == CustomRomImportPolicy.ArchiveFormat.UNSUPPORTED) {
                    error(inspection.error ?: "Unsupported ROM zip.")
                }

                workDir.deleteRecursively()
                workDir.mkdirs()

                if (inspection.format == CustomRomImportPolicy.ArchiveFormat.PAYLOAD_BIN) {
                    val dumper = "/data/local/tmp/oneos/bin/payload-dumper-go"
                    val hasDumper = RootShell("/system/bin/test -x $dumper").run(null, {}, { 10_000L }, 15_000L).exitCode == 0
                    if (!hasDumper) {
                        error("Detected payload.bin ROM ($name). Place payload-dumper-go at $dumper to extract system, system_ext, and product on-device.")
                    }
                    val payloadFile = File(workDir, "payload.bin")
                    val outDir = File(workDir, "payload_out").apply { mkdirs() }
                    host.runOnUiThread {
                        if (isAdded && !host.isDestroyed) {
                            statusMessage = "Extracting payload.bin…"
                            onCreatePreferences(null, null)
                        }
                    }
                    app.contentResolver.openInputStream(uri)?.use { raw ->
                        ZipInputStream(raw).use { zis ->
                            while (!cancelled.get()) {
                                val e = zis.nextEntry ?: break
                                if (e.name == "payload.bin") {
                                    payloadFile.outputStream().use { zis.copyTo(it) }
                                    break
                                }
                            }
                        }
                    }
                    if (cancelled.get()) error("Import cancelled.")
                    val partsArg = CustomRomImportPolicy.payloadDumperArgs()
                    val end = RootShell(
                        "/system/bin/sh -c '\"$dumper\" -p $partsArg -o \"${outDir.absolutePath}\" \"${payloadFile.absolutePath}\"'"
                    ).run(null, {}, { 15L * 60_000L }, 30L * 60_000L)
                    val sysImg = File(outDir, "system.img")
                    check(end.exitCode == 0 && sysImg.isFile) { "payload-dumper-go failed to extract system.img." }
                    val extracted = CustomRomImportPolicy.TARGET_PARTITIONS.filter { File(outDir, "$it.img").isFile }
                    val sha = sha256File(sysImg)
                    val bytes = sysImg.length()
                    SessionPrefs.setChecked(app, Uri.fromFile(sysImg), sha, bytes)
                    val patchNote = autoGeneratePatch(sysImg, sha)
                    val superCmd = CustomRomImportPolicy.superStorageCommand("system.img", sha)
                    return@runCatching Pair(
                        "$name • payload.bin • ${extracted.joinToString(", ")}\nsystem.img: ${fmt(bytes)} • SHA-256: ${sha.take(16)}…\n$patchNote",
                        superCmd,
                    )
                }

                // Brotli .new.dat.br or raw .new.dat + *.transfer.list for system, system_ext, product
                val targets = inspection.targetPartitions
                check("system" in targets) { "ROM zip does not contain system partition." }
                val suffix = if (inspection.format == CustomRomImportPolicy.ArchiveFormat.BROTLI_DAT) ".new.dat.br" else ".new.dat"
                val wantedFiles = targets.flatMap { listOf("$it.transfer.list", "$it$suffix") }.toSet()

                app.contentResolver.openInputStream(uri)?.use { raw ->
                    ZipInputStream(raw).use { zis ->
                        while (!cancelled.get()) {
                            val e = zis.nextEntry ?: break
                            if (e.name in wantedFiles) {
                                File(workDir, e.name).outputStream().use { zis.copyTo(it) }
                            }
                        }
                    }
                }
                if (cancelled.get()) error("Import cancelled.")

                val plans = targets.associateWith { part ->
                    val tl = File(workDir, "$part.transfer.list")
                    check(tl.isFile) { "Missing $part.transfer.list." }
                    CustomRomImportPolicy.parseTransferList(tl.readText())
                        ?: error("Malformed $part.transfer.list.")
                }
                val totalNeeded = plans.values.sumOf { it.outputBytes }
                check(CustomRomImportPolicy.hasEnoughTempSpace(workDir.usableSpace, totalNeeded)) {
                    "Not enough free space to unpack (${fmt(workDir.usableSpace)} free, need ${fmt(totalNeeded)} + 2 GiB headroom)."
                }

                for (part in targets) {
                    if (cancelled.get()) error("Import cancelled.")
                    val plan = plans.getValue(part)
                    val rawDat = if (inspection.format == CustomRomImportPolicy.ArchiveFormat.BROTLI_DAT) {
                        val brFile = File(workDir, "$part.new.dat.br")
                        val outDat = File(workDir, "$part.new.dat")
                        host.runOnUiThread {
                            if (isAdded && !host.isDestroyed) {
                                statusMessage = "Decompressing Brotli $part.new.dat.br…"
                                onCreatePreferences(null, null)
                            }
                        }
                        val cmd = "/system/bin/sh -c '" +
                            "BR=\"\"; for c in /data/local/tmp/oneos/bin/brotli /data/adb/ksu/bin/brotli /system/bin/brotli \$(command -v brotli 2>/dev/null); do " +
                            "[ -x \"\$c\" ] && { BR=\"\$c\"; break; }; done; " +
                            "[ -n \"\$BR\" ] && \"\$BR\" -d -f \"${brFile.absolutePath}\" -o \"${outDat.absolutePath}\"'"
                        val end = RootShell(cmd).run(null, {}, { 10L * 60_000L }, 20L * 60_000L)
                        check(end.exitCode == 0 && outDat.isFile) {
                            "Brotli decompression failed for $part (place brotli binary at /data/local/tmp/oneos/bin/brotli)."
                        }
                        brFile.delete()
                        outDat
                    } else {
                        File(workDir, "$part.new.dat")
                    }

                    val outImg = File(workDir, "$part.raw")
                    applyTransferPlan(plan, rawDat, outImg) { written ->
                        host.runOnUiThread {
                            if (isAdded && !host.isDestroyed) {
                                statusMessage = "Reconstructing $part.raw (${fmt(written)} / ${fmt(plan.outputBytes)})…"
                                onCreatePreferences(null, null)
                            }
                        }
                    }
                    rawDat.delete()
                }

                if (cancelled.get()) error("Import cancelled.")
                val sysRaw = File(workDir, "system.raw")
                val sha = sha256File(sysRaw)
                val bytes = sysRaw.length()
                SessionPrefs.setChecked(app, Uri.fromFile(sysRaw), sha, bytes)
                val patchNote = autoGeneratePatch(sysRaw, sha)
                val superCmd = CustomRomImportPolicy.superStorageCommand("system.raw", sha)
                Pair(
                    "$name • ${targets.joinToString(", ")}\nsystem.raw: ${fmt(bytes)} • SHA-256: ${sha.take(16)}…\n$patchNote",
                    superCmd,
                )
            }

            if (outcome.isFailure) {
                workDir.deleteRecursively()
            }

            host.runOnUiThread {
                busy = false
                if (!isAdded || host.isDestroyed) return@runOnUiThread
                outcome.fold(
                    onSuccess = { (summary, superCmd) ->
                        lastDetails = summary
                        lastSuperCmd = superCmd
                        statusMessage = "Custom ROM ready for TwiceOS."
                        Toast.makeText(host, "Custom ROM imported", Toast.LENGTH_SHORT).show()
                    },
                    onFailure = { e ->
                        statusMessage = "Import failed: ${e.message ?: e.javaClass.simpleName}"
                    },
                )
                onCreatePreferences(null, null)
            }
        }
    }

    private fun applyTransferPlan(
        plan: CustomRomImportPolicy.TransferPlan,
        newDat: File,
        outImg: File,
        onProgress: (Long) -> Unit,
    ) {
        val buf = ByteArray(1 shl 20)
        var written = 0L
        var lastReport = 0L
        newDat.inputStream().use { src ->
            RandomAccessFile(outImg, "rw").use { dst ->
                dst.setLength(plan.outputBytes)
                for (cmd in plan.commands) {
                    if (cancelled.get()) error("Import cancelled.")
                    if (cmd.op != "new") continue
                    for (range in cmd.ranges) {
                        dst.seek(range.first * CustomRomImportPolicy.BLOCK_SIZE)
                        var remaining = (range.last - range.first + 1L) * CustomRomImportPolicy.BLOCK_SIZE
                        while (remaining > 0L) {
                            if (cancelled.get()) error("Import cancelled.")
                            val k = src.read(buf, 0, minOf(remaining, buf.size.toLong()).toInt())
                            if (k < 0) error("Unexpected EOF in system.new.dat")
                            dst.write(buf, 0, k)
                            remaining -= k
                            written += k
                            if (written - lastReport >= 32L * 1024 * 1024) {
                                lastReport = written
                                onProgress(written)
                            }
                        }
                    }
                }
            }
        }
        onProgress(written)
    }

    private fun autoGeneratePatch(sysImg: File, sha256: String): String {
        val propOut = StringBuilder()
        val probeCmd = "/system/bin/sh -c '" +
            "MNT=/data/local/tmp/oneos/import_probe_mnt; mkdir -p \"\$MNT\"; " +
            "umount -l \"\$MNT\" 2>/dev/null || true; " +
            "if mount -o ro,loop \"${sysImg.absolutePath}\" \"\$MNT\" 2>/dev/null; then " +
            "cat \"\$MNT/system/build.prop\" \"\$MNT/build.prop\" 2>/dev/null; " +
            "umount -l \"\$MNT\" 2>/dev/null || true; " +
            "fi'"
        RootShell(probeCmd).run(null, { line ->
            if (propOut.length + line.length + 1 < 64 * 1024) propOut.append(line).append('\n')
        }, { 20_000L }, 30_000L)

        val plan = CustomRomImportPolicy.buildAutoPatchPlan(propOut.toString())
        val safeDisplayId = plan.displayId.replace(Regex("[^A-Za-z0-9._ -]"), "").ifBlank { "custom-rom" }
        val json = """{"family":"${plan.family}","packageSetId":"${plan.packageSetId}","sdk":${plan.sdk ?: -1},"displayId":"$safeDisplayId","sha256":"$sha256"}"""
        val writeCmd = "/system/bin/sh -c '" +
            "mkdir -p /data/local/tmp/oneos && " +
            "printf \"%s\\n\" '\''$json'\'' > /data/local/tmp/oneos/custom_rom_patch.json && " +
            "chmod 0644 /data/local/tmp/oneos/custom_rom_patch.json'"
        RootShell(writeCmd).run(null, {}, { 15_000L }, 20_000L)
        return "Auto-patch generated: family=${plan.family}, guard set=${plan.packageSetId}" +
            (plan.sdk?.let { ", API $it" } ?: "")
    }

    private fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(1 shl 20)
        file.inputStream().use { src ->
            while (true) {
                val k = src.read(buf)
                if (k < 0) break
                md.update(buf, 0, k)
            }
        }
        return Hashes.hex(md.digest())
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun fmt(bytes: Long) = String.format(Locale.US, "%.2f GiB (%d bytes)", bytes / 1073741824.0, bytes)
}
