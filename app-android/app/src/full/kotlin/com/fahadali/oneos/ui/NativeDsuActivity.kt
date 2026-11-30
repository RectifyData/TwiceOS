package com.fahadali.oneos.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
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
import java.io.PushbackInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** Experimental native DSU screen. Never writes physical partitions. */
class NativeDsuActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private lateinit var buttons: List<Button>
    private var busy = false
    private val maxImage = 64L shl 30
    private val userdata = 8L shl 30

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "TwiceOS Sticky Mode"
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        statusText = TextView(this).apply { text = "Experimental • Native DSU only. Back up your device first. Existing OneOS images and raw/gzip GSIs may not boot natively." }
        column.addView(statusText)
        fun button(label: String, click: () -> Unit) = Button(this).apply {
            text = label
            setOnClickListener { if (!busy) click() }
            column.addView(this)
        }
        buttons = listOf(
            button("Check DSU status") { runJob { command("status") } },
            button("Install raw / gzip image (one-shot)") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/octet-stream"
                }, 41)
            },
            button("Enable one-shot") { confirm("Enable one-shot", "Use the installed guest at the next restart.") { change("enable -s", false) } },
            button("Make guest the default (Sticky Mode)") { confirmSticky() },
            button("Return to One UI") { confirm("Return to One UI", "Disable the guest for future boots, retaining its apps and data. Restart manually after success.") { change("disable", true) } },
            button("Return to One UI and restart") { confirm("Return and restart", "Save your work. TwiceOS will verify that DSU is disabled before restarting.") { change("disable", true, reboot = true) } },
            button("Restart into enabled guest") { confirm("Restart", "Save your work before restarting.") { rebootGuest() } }
        )
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun confirmSticky() {
        val checks = arrayOf("Guest reached its home screen", "Calls, connectivity and storage tested", "Return controls accessible and backup available")
        val done = BooleanArray(checks.size)
        val dialog = AlertDialog.Builder(this)
            .setTitle("Make guest the default")
            .setMultiChoiceItems(checks, done) { d, i, checked ->
                done[i] = checked
                (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = done.all { it }
            }
            .setPositiveButton("Enable Sticky Mode") { _, _ -> if (done.all { it }) change("enable", false) }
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
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    @Deprecated("Activity result is used for the document picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode == 41 && resultCode == Activity.RESULT_OK && !busy) {
            confirm("Install native DSU", "A new DSU requires an empty DSU slot and at least 8 GiB guest userdata plus image and temporary storage. This does not overwrite One UI.") {
                runJob { install(uri) }
            }
        }
    }

    private fun runJob(work: () -> String) {
        if (busy || !NativeDsuLock.tryAcquire()) return
        busy = true
        buttons.forEach { it.isEnabled = false }
        statusText.text = "Working… Keep TwiceOS open."
        thread(name = "twiceos-native-dsu") {
            val message = runCatching(work).getOrElse { "Failed: ${it.message ?: it.javaClass.simpleName}" }
            NativeDsuLock.release()
            runOnUiThread {
                if (!isDestroyed) {
                    busy = false
                    buttons.forEach { it.isEnabled = true }
                    statusText.text = message
                }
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
        val stage = StageCheck.readStatus(applicationContext)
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
        checkIdleHost()
        val before = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
        check(!before.installed && !before.running && !before.enabled) { "An existing DSU must be removed through Android's DSU controls first." }
        val temp = File.createTempFile("twiceos-dsu-", ".img", cacheDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val source = contentResolver.openInputStream(uri) ?: error("Cannot open file")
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
                            check(bytes <= maxImage && cacheDir.usableSpace > userdata + 512L * 1024 * 1024) { "Insufficient storage or oversized image" }
                            digest.update(buffer, 0, n)
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            check(bytes > 4096 && bytes % 4096 == 0L) { "Expected aligned raw system image." }
            val header = ByteArray(4)
            temp.inputStream().use { check(it.read(header) == 4) }
            check(!header.contentEquals(byteArrayOf(0x3a, 0xff.toByte(), 0x26, 0xed.toByte()))) { "Convert sparse images to raw first." }
            check(cacheDir.usableSpace > bytes + userdata + 512L * 1024 * 1024) { "Insufficient space for DSU allocation." }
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
            return "DSU installed for one-shot boot. Restart manually.\nImage: ${image?.name ?: "Imported GSI"}\nSHA-256: $hash\nTest this guest before enabling Sticky Mode."
        } finally {
            temp.delete()
        }
    }
}
