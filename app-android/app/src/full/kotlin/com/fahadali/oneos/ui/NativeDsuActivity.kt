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
import com.fahadali.oneos.core.model.GlueCompatibility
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
    private var catalogId: String? = null
    private val maxImage = 64L shl 30
    private val userdata = 8L shl 30

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Native DSU"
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
            button("Enable Sticky Mode") { confirm("Sticky Mode", "Enable only after you have tested this guest. One UI stays installed.") { change("enable", false) } },
            button("Return to One UI") { confirm("Return to One UI", "Disable the guest. Restart manually after success.") { change("disable", true) } },
            button("Glue Mode") {
                runJob { glueCompatibility() }
            }
        )
        setContentView(ScrollView(this).apply { addView(column) })
    }

    /** Read-only: inspect actual stock device properties and block-device presence. */
    private fun glueCompatibility(): String {
        val data = shell("""
            echo model=${'getprop ro.product.model)
            echo device=\$(getprop ro.product.device)
            echo vendor_model=\$(getprop ro.product.vendor.model)
            echo bootloader=\$(getprop ro.bootloader)
            echo soc=\$(getprop ro.soc.model)
            echo platform=\$(getprop ro.board.platform)
            echo locked=\$(getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.product.model)
            echo device=${'getprop ro.product.device)
            echo vendor_model=\$(getprop ro.product.vendor.model)
            echo bootloader=\$(getprop ro.bootloader)
            echo soc=\$(getprop ro.soc.model)
            echo platform=\$(getprop ro.board.platform)
            echo locked=\$(getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.product.device)
            echo vendor_model=${'getprop ro.product.vendor.model)
            echo bootloader=\$(getprop ro.bootloader)
            echo soc=\$(getprop ro.soc.model)
            echo platform=\$(getprop ro.board.platform)
            echo locked=\$(getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.product.vendor.model)
            echo bootloader=${'getprop ro.bootloader)
            echo soc=\$(getprop ro.soc.model)
            echo platform=\$(getprop ro.board.platform)
            echo locked=\$(getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.bootloader)
            echo soc=${'getprop ro.soc.model)
            echo platform=\$(getprop ro.board.platform)
            echo locked=\$(getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.soc.model)
            echo platform=${'getprop ro.board.platform)
            echo locked=\$(getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.board.platform)
            echo locked=${'getprop ro.boot.flash.locked)
            echo verified=\$(getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.boot.flash.locked)
            echo verified=${'getprop ro.boot.verifiedbootstate)
            echo dynamic=\$(getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.boot.verifiedbootstate)
            echo dynamic=${'getprop ro.boot.dynamic_partitions)
            echo retrofit=\$(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.boot.dynamic_partitions)
            echo retrofit=${'getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=\$(getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.boot.dynamic_partitions_retrofit)
            echo ab=${'getprop ro.build.ab_update)
            echo virtual=\$(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.build.ab_update)
            echo virtual=${'getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
    }

}(getprop ro.virtual_ab.enabled)
            if [ -b /dev/block/by-name/super ]; then echo super=1; elif [ -d /dev/block/by-name ]; then echo super=0; fi
            if [ -b /dev/block/by-name/system ] || [ -b /dev/block/by-name/system_a ]; then echo system=1; elif [ -d /dev/block/by-name ]; then echo system=0; fi
            if [ -x /system/bin/gsi_tool ] && /system/bin/gsi_tool status >/dev/null 2>&1; then echo dsu=1; else echo dsu=0; fi
        """.trimIndent())
        return GlueCompatibility.select(GlueCompatibility.fromProbe(data)).describe() +
            "\n\n" + NativeBootPolicy.glueReason(catalogId?.let { com.fahadali.oneos.core.model.Images.byId(it) })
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

    private fun change(verb: String, allowRunning: Boolean) = runJob {
        val state = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
        check(state.installed || state.running) { "No DSU installed." }
        if (!state.running) checkIdleHost()
        if (!allowRunning && verb == "enable -s") check(!state.running) { "Return to One UI first." }
        if (verb == "enable") check(state.running) { "Boot the guest once and enable Sticky Mode from the guest after testing. Install TwiceOS in the guest if necessary; guest root is required." }
        command(verb)
        val observed = command("status")
        val after = NativeBootPolicy.parseStatus(observed) ?: error("Could not verify DSU state")
        check(after.enabled == (verb != "disable")) { "DSU did not report the requested state." }
        "DSU command completed. Restart manually.\n" + observed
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
            catalogId = image?.id
            checkIdleHost()
            val current = NativeBootPolicy.parseStatus(command("status")) ?: error("Unknown DSU state")
            check(!current.running && !current.installed && !current.enabled) { "DSU state changed. Installation cancelled." }
            shell(NativeBootPolicy.installCommand(bytes, userdata), RootShell.Feed { out ->
                temp.inputStream().use { it.copyTo(out, 1024 * 1024) }
            })
            val after = NativeBootPolicy.parseStatus(command("status")) ?: error("Could not verify installed DSU")
            check(after.installed && after.enabled && !after.running) { "Installation not confirmed by DSU service." }
            return "DSU installed for one-shot boot. Restart manually.\nImage: ${image?.name ?: "Imported GSI"}\nSHA-256: $hash\nGlue Mode remains unavailable."
        } finally {
            temp.delete()
        }
    }
}
