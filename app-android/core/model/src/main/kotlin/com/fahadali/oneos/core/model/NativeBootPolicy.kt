package com.fahadali.oneos.core.model

/** Native DSU and permanent installation are distinct operations. */
object NativeBootPolicy {
    enum class Mode { ONE_SHOT, STICKY, GLUE }
    data class Status(val running: Boolean, val installed: Boolean, val enabled: Boolean)

    /** AOSP gsi_tool prints these standalone tokens; unknown or contradictory status fails closed. */
    fun parseStatus(output: String): Status? {
        val tokens = output.lineSequence().map { it.trim() }.toSet()
        if ("normal" in tokens) return if (tokens.none { it in setOf("running", "installed", "enabled", "disabled") }) Status(false, false, false) else null
        val running = "running" in tokens
        val installed = "installed" in tokens
        val enabled = "enabled" in tokens
        val disabled = "disabled" in tokens
        if ((!running && !installed) || enabled == disabled) return null
        return Status(running, installed, enabled)
    }

    fun catalogImage(rawSha256: String, bytes: Long): ImageRef? =
        Images.ALL.firstOrNull { it.rawBytes == bytes && it.rawSha256.equals(rawSha256, ignoreCase = true) }

    /** No validated native recovery payload is shipped in the inherited catalog today. */
    fun glueReason(image: ImageRef?): String = if (image == null)
        "Imported GSIs cannot use Glue Mode."
    else
        "Glue Mode is not available for ${image.name}: no validated device-native installer and stock recovery package are registered."

    fun installCommand(imageBytes: Long, userdataBytes: Long): String {
        require(imageBytes in 1..(64L shl 30))
        require(userdataBytes in (2L shl 30)..(64L shl 30))
        return "/system/bin/gsi_tool install --no-reboot --gsi-size $imageBytes --userdata-size $userdataBytes"
    }
}
