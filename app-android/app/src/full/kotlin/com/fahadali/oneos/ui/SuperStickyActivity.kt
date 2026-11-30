package com.fahadali.oneos.ui

import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.fahadali.oneos.core.model.SuperStickyPolicy
import com.fahadali.oneos.core.root.RootShell
import com.fahadali.oneos.session.NativeDsuLock
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

/** Read-only research screen. No partition writer or allocator exists. */
class SuperStickyActivity : AppCompatActivity() {
    private lateinit var result: TextView
    private lateinit var scan: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Super Sticky"
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        column.addView(TextView(this).apply {
            text = "HIGH RISK • Experimental storage research\n\nThe scanner only reads Android logical partition metadata. Reported headroom is NOT safe allocation capacity. Installation is unavailable. One UI is never modified."
        })
        scan = Button(this).apply {
            text = "Scan super capacity (read-only)"
            setOnClickListener { startScan() }
        }
        column.addView(scan)
        result = TextView(this).apply { text = "No scan performed." }
        result.setTextIsSelectable(true)
        column.addView(result)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun startScan() {
        if (!Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            result.text = "Only Samsung Galaxy hosts are supported. Run from One UI."
            return
        }
        if (!NativeDsuLock.tryAcquire()) {
            result.text = "Another TwiceOS operation is active. Retry when it completes."
            return
        }
        scan.isEnabled = false
        result.text = "Reading logical partition metadata…"
        thread(name = "twiceos-super-scan") {
            val message = try {
                runCatching { readCapacity() }.getOrElse { "Scan unavailable: " + (it.message ?: it.javaClass.simpleName) }
            } finally {
                NativeDsuLock.release()
            }
            runOnUiThread {
                if (!isDestroyed && !isFinishing) {
                    result.text = message
                    scan.isEnabled = true
                }
            }
        }
    }

    private fun readCapacity(): String {
        val output = StringBuilder()
        var truncated = false
        val end = RootShell("/system/bin/lpdump --json").run(null, { line ->
            if (output.length + line.length + 1 <= 256 * 1024) output.append(line).append('\n')
            else truncated = true
        }, { 30_000L }, 60_000L)
        check(end.exitCode == 0 && !end.cancelled && !end.killed && end.error == null && !truncated) {
            "lpdump JSON unavailable, root denied or output incomplete. No capacity inferred."
        }
        val json = JSONObject(output.toString())
        val device = json.optJSONObject("super_device") ?: json.optJSONObject("superDevice")
            ?: error("No logical partition metadata reported.")
        fun value(snake: String, camel: String): String? {
            val key = if (device.has(snake)) snake else camel
            return if (device.isNull(key)) null else device.optString(key, "").takeIf { it.isNotEmpty() }
        }
        val capacity = SuperStickyPolicy.capacity(value("total_size", "totalSize"), value("used_size", "usedSize"))
            ?: error("Incomplete or inconsistent super capacity.")
        fun fmt(bytes: Long) = String.format(Locale.US, "%.2f GiB (%d bytes)", bytes / 1073741824.0, bytes)
        return "Reported super total: " + fmt(capacity.total) +
            "\nReported used: " + fmt(capacity.used) +
            "\nReported headroom: " + fmt(capacity.reportedHeadroom) +
            "\n\nThis is diagnostic only. Metadata, alignment, update reservations, other slots and snapshots may reduce available space. No allocation is authorized. Guest data and Sticky configuration remain in /data."
    }
}
