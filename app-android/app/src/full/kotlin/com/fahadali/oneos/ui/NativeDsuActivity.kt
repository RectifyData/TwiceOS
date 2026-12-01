package com.fahadali.oneos.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import android.content.Context
import com.fahadali.oneos.R
import dev.oneuiproject.oneui.R as OuiIcons
import androidx.appcompat.app.AlertDialog
import com.fahadali.oneos.core.model.NativeBootPolicy
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.StageCheck
import com.fahadali.oneos.session.LaunchJob
import com.fahadali.oneos.session.PrepareJob
import com.fahadali.oneos.session.RemoveJob
import com.fahadali.oneos.session.LogJob
import com.fahadali.oneos.session.OldStagesJob
import com.fahadali.oneos.session.NativeDsuLock
import java.io.File
import java.io.DataInputStream
import java.io.PushbackInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** Experimental native DSU screen. Never writes physical partitions. */
class NativeDsuActivity : ToolbarActivity() {
    override val screenTitle: CharSequence get() = "DSU Sticky"
    override val preferenceInsets = true
    override val layoutRes: Int get() = R.layout.activity_systems
    override fun createFragment(): Fragment = NativeDsuFragment()
}

class NativeDsuFragment : InsetPreferenceFragment() {
    private lateinit var app: Context
    private var message = "No status check performed."
    private var busy = false
    private val maxImage = 64L shl 30
    private val userdata = 8L shl 30

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        app = requireContext().applicationContext
        val ctx = preferenceManager.context
        val screen = preferenceManager.createPreferenceScreen(ctx)
        fun group(title: String) = PreferenceCategory(ctx).apply { this.title = title; screen.addPreference(this) }
        fun row(group: PreferenceCategory, key: String, label: String, detail: String?, icon: Int, click: (() -> Unit)? = null) {
            group.addPreference(Preference(ctx).apply {
                this.key = key; title = label; summary = detail
                isIconSpaceReserved = icon != 0
                if (icon != 0) setIcon(icon)
                isSelectable = click != null
                if (click != null) {
                    isEnabled = !busy
                    setOnPreferenceClickListener { if (!busy) click(); true }
                }
            })
        }
        val status = group("Experimental")
        row(status, "info", "Native DSU only", "Back up your device first. AOSP DSU requires trusted images and OEM support. Imported GSIs may fail verification or boot.", OuiIcons.drawable.ic_oui_lock)
        row(status, "status", "Check DSU status", message, OuiIcons.drawable.ic_oui_refresh) { runJob { command("status") } }
        val boot = group("Guest system")
        row(boot, "install", "Install raw / gzip image", "One-shot boot by default", OuiIcons.drawable.ic_oui_folder_open) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
            }, 41)
        }
        row(boot, "once", "Enable one-shot", null, 0) { confirm("Enable one-shot", "Use the installed guest at the next restart.") { change("enable -s", false) } }
        row(boot, "sticky", "Make guest the default", "DSU Sticky", 0) { confirmSticky() }
        row(boot, "restart", "Restart into enabled guest", null, OuiIcons.drawable.ic_oui_refresh) { confirm("Restart", "Save your work before restarting.") { rebootGuest() } }
        val back = group("Return to One UI")
        row(back, "disable", "Return to One UI", "Retain guest apps and data", 0) { confirm("Return to One UI", "Disable the guest for future boots, retaining its apps and data. Restart manually after success.") { change("disable", true) } }
        row(back, "return", "Return to One UI and restart", null, OuiIcons.drawable.ic_oui_refresh) { confirm("Return and restart", "Save your work. TwiceOS will verify that DSU is disabled before restarting.") { change("disable", true, reboot = true) } }
        screen.addBottomInset()
        preferenceScreen = screen
    }

    override fun onResume() {
        super.onResume()
        if (!busy && isAdded) onCreatePreferences(null, null)
    }

    private fun confirmSticky() {
        val checks = arrayOf("Guest reached its home screen", "Calls, connectivity and storage tested", "Return controls accessible and backup available")
        val done = BooleanArray(checks.size)
        val dialog = AlertDialog.Builder(requireContext())
            .setTitle("Make guest the default")
            .setMultiChoiceItems(checks, done) { d, i, checked ->
                done[i] = checked
                (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = done.all { it }
            }
            .setPositiveButton("Enable DSU Sticky") { _, _ -> if (done.all { it }) change("enable", false) }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false }
        dialog.show()
    }

    private fun rebootGuest() = runJob {
        val state = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
        check(state.installed && state.enabled) { "No enabled guest. Select a boot mode first." }
        if (!state.running) checkIdleHost()
        shell("/system/bin/reboot")
        "Restart requested."
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        AlertDialog.Builder(requireContext()).setTitle(title).setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    @Deprecated("Activity result is used for the document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == 41 && resultCode == Activity.RESULT_OK && !busy) {
            confirm("Install native DSU", "A new DSU needs an empty slot, supported vendor/kernel, OEM image trust, and free space for the image, its temporary copy and 8 GiB guest userdata. Boot failure is possible. One UI partitions are not intentionally replaced.") {
                runJob { install(uri) }
            }
        }
    }

    private fun runJob(work: () -> String) {
        if (busy) return
        if (!NativeDsuLock.tryAcquire()) {
            message = "Another TwiceOS operation is active."
            onCreatePreferences(null, null)
            return
        }
        val host = requireActivity()
        busy = true
        message = "Working… Keep TwiceOS open."
        onCreatePreferences(null, null)
        thread(name = "twiceos-native-dsu") {
            val result = try {
                runCatching(work).getOrElse { "Failed: " + (it.message ?: it.javaClass.simpleName) }
            } finally {
                NativeDsuLock.release()
            }
            host.runOnUiThread {
                busy = false
                message = result
                if (isAdded && !host.isDestroyed) onCreatePreferences(null, null)
            }
        }
    }

    private fun shell(command: String, feed: RootShell.Feed? = null): String {
        val output = StringBuilder()
        val end = RootShell(command).run(feed, { line ->
            if (output.length < 16000) output.append(line).append('\n')
        }, { 180_000L }, 90 * 60_000L)
        check(end.exitCode == 0 && !end.cancelled && !end.killed && end.error == null) {
            end.error ?: end.stderr.take(1000).ifBlank { output.toString().take(1000).ifBlank { "DSU command failed" } }
        }
        return output.toString()
    }

    private fun command(verb: String): String {
        require(verb in setOf("status", "enable", "enable -s", "disable"))
        return shell("/system/bin/gsi_tool $verb")
    }

    private fun checkIdleHost() {
        check(!LaunchJob.state.busy && !PrepareJob.state.busy && !RemoveJob.state.busy && !StageCheck.state.busy && !LogJob.state.busy && !OldStagesJob.state.busy) { "Another TwiceOS job is running." }
        val stage = StageCheck.readStatus(app)
        check(stage.complete && !stage.sessionActive) { "Legacy session is active or could not be checked." }
    }

    private fun change(verb: String, allowRunning: Boolean, reboot: Boolean = false) = runJob {
        val state = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
        check(state.installed || state.running) { "No DSU installed." }
        if (!state.running) checkIdleHost()
        if (!allowRunning && verb == "enable -s") check(!state.running) { "Return to One UI first." }
        if (verb == "enable") {
            val completed = shell("/system/bin/getprop sys.boot_completed").trim() == "1"
            check(NativeBootPolicy.canEnableSticky(state, completed)) { "Boot the guest fully and test it before enabling Sticky Mode. Guest root is required." }
        }
        command(verb)
        val observed = command("status")
        val after = NativeBootPolicy.parseStatus(observed) ?: error("Could not verify DSU state")
        check(after.enabled == (verb != "disable")) { "DSU did not report the requested state." }
        if (reboot) {
            check(verb == "disable" && !after.enabled) { "Return state was not verified." }
            shell("/system/bin/reboot")
            "One UI restart requested."
        } else "DSU command completed. Restart manually.\n" + observed
    }

    private fun install(uri: Uri): String {
        check(Build.MANUFACTURER.equals("samsung", ignoreCase = true)) { "Install DSU only from a Samsung Galaxy host." }
        checkIdleHost()
        val before = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
        check(!before.installed && !before.running && !before.enabled) { "An existing DSU must be removed through Android's DSU controls first." }
        val temp = File.createTempFile("twiceos-dsu-", ".img", app.cacheDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val source = app.contentResolver.openInputStream(uri) ?: error("Cannot open file")
            PushbackInputStream(source, 2).use { input ->
                val a = input.read(); val b = input.read()
                check(a >= 0 && b >= 0) { "Empty image" }
                input.unread(byteArrayOf(a.toByte(), b.toByte()))
                val raw = if (a == 31 && b == 139) GZIPInputStream(input) else input
                raw.use { data ->
                    temp.outputStream().buffered().use { out ->
                        val buffer = ByteArray(1024 * 1024)
                        while (true) {
                            val n = data.read(buffer)
                            if (n < 0) break
                            bytes += n
                            check(bytes <= maxImage && app.cacheDir.usableSpace > userdata + 512L * 1024 * 1024) { "Insufficient storage or oversized image" }
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            check(bytes > 4096 && bytes % 4096 == 0L) { "Expected aligned raw system image." }
            val firstBlock = ByteArray(4096)
            DataInputStream(temp.inputStream()).use { it.readFully(firstBlock) }
            val filesystem = NativeBootPolicy.rawFilesystem(firstBlock)
                ?: error("Not a recognised raw ext4/EROFS system image. Convert sparse images first.")
            check(app.cacheDir.usableSpace > bytes + userdata + 512L * 1024 * 1024) { "Insufficient space for DSU allocation." }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            val image = NativeBootPolicy.catalogImage(hash, bytes)
            checkIdleHost()
            val current = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
            check(!current.running && !current.installed && !current.enabled) { "DSU state changed. Installation cancelled." }
            shell(NativeBootPolicy.installCommand(bytes, userdata), RootShell.Feed { out ->
                temp.inputStream().use { it.copyTo(out, 1024 * 1024) }
            })
            val after = NativeBootPolicy.parseStatus(command("status")) ?: error("Could not verify installed DSU")
            check(after.installed && after.enabled && !after.running) { "Installation not confirmed by DSU service." }
            return "DSU installed for one-shot boot. Restart manually.\nImage: ${image?.name ?: "Imported GSI"}\nFormat: $filesystem\nSHA-256: $hash\nTest this guest before enabling Sticky Mode."
        } finally {
            temp.delete()
        }
    }
}
