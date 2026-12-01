package com.fahadali.oneos.core.model

/** Native DSU lifecycle and persistent guest boot policy. */
object NativeBootPolicy {
    enum class Mode { ONE_SHOT, STICKY }
    data class Status(val running: Boolean, val installed: Boolean, val enabled: Boolean)

    /** AOSP gsi_tool prints these standalone tokens; unknown or contradictory status fails closed. */
    fun parseStatus(output: String): Status? {
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines == listOf("normal")) return Status(false, false, false)
        // AOSP prints status first, followed by optional rooted slot diagnostics.
        // Reject stray output, duplicate tokens and partial status (fail closed).
        val end = lines.indexOfFirst { it == "enabled" || it == "disabled" }
        if (end !in 1..2) return null
        val prefix = lines.take(end)
        if (prefix != listOf("running") && prefix != listOf("installed") &&
            prefix != listOf("running", "installed")) return null
        if (lines.drop(end + 1).any { !isStatusDiagnostic(it) }) return null
        return Status("running" in prefix, "installed" in prefix, lines[end] == "enabled")
    }

    private val slotLine = Regex("""\\[\\d+] [a-zA-Z0-9._-]+""")
    private val sha1 = Regex("[a-fA-F0-9]{40}")

    private fun isStatusDiagnostic(line: String): Boolean = when {
        slotLine.matches(line) -> true
        line.startsWith("installed: ") && line.length > "installed: ".length -> true
        line.startsWith("AVB public key (sha1): ") ->
            line.substringAfter(": ").let { it == "[NONE]" || sha1.matches(it) }
        else -> false
    }

    enum class RawFilesystem { EXT4, EROFS }

    /** Recognise raw filesystem headers before passing a user document to gsi_tool. */
    fun rawFilesystem(firstBlock: ByteArray): RawFilesystem? {
        if (firstBlock.size < 1082) return null
        fun byte(index: Int) = firstBlock[index].toInt() and 0xff
        // ext4 magic at superblock + 0x38 (offset 1080).
        if (byte(1080) == 0x53 && byte(1081) == 0xef) return RawFilesystem.EXT4
        // EROFS superblock begins at offset 1024, magic 0xe0f5e1e2 little endian.
        if (byte(1024) == 0xe2 && byte(1025) == 0xe1 &&
            byte(1026) == 0xf5 && byte(1027) == 0xe0) return RawFilesystem.EROFS
        return null
    }

    fun catalogImage(rawSha256: String, bytes: Long): ImageRef? =
        Images.ALL.firstOrNull { it.rawBytes == bytes && it.rawSha256.equals(rawSha256, ignoreCase = true) }

    /** Only the actual running, fully booted guest can become persistent. */
    fun canEnableSticky(status: Status, bootCompleted: Boolean): Boolean =
        status.running && status.installed && bootCompleted

    fun installCommand(imageBytes: Long, userdataBytes: Long): String {
        require(imageBytes in 1..(64L shl 30))
        require(userdataBytes in (2L shl 30)..(64L shl 30))
        return "/system/bin/gsi_tool install --no-reboot --gsi-size $imageBytes --userdata-size $userdataBytes"
    }
}
