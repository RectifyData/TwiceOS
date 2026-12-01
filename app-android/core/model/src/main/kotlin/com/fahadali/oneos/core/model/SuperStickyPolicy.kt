package com.fahadali.oneos.core.model

/** Diagnostic arithmetic only. Reported headroom is not an allocation budget. */
object SuperStickyPolicy {
    data class Capacity(val total: Long, val used: Long) {
        val reportedHeadroom: Long get() = total - used
    }

    enum class Fit { INVALID, TOO_LARGE, ARITHMETIC_FIT }

    /** A fixed name for *discovery only*: a name match is never authentication. */
    const val GUEST_PARTITION_NAME = "twiceos_guest"
    data class DetectedGuest(val bytes: Long, val group: String)

    fun detectGuest(name: String?, bytes: String?, group: String?): DetectedGuest? {
        if (name != GUEST_PARTITION_NAME) return null
        val size = bytes?.toLongOrNull() ?: return null
        if (size < 4096 || size % 4096L != 0L || group.isNullOrBlank()) return null
        return DetectedGuest(size, group)
    }

    private val SHA256 = Regex("[0-9a-fA-F]{64}")

    /** A/B metadata names are unsuffixed in lpdump JSON, unlike mapper nodes. */
    fun mappedGuestPath(slotSuffix: String?): String? {
        if (slotSuffix !in listOf("", "_a", "_b")) return null
        return "/dev/block/mapper/" + GUEST_PARTITION_NAME + slotSuffix
    }

    /**
     * After /data was erased, authenticate a previously reserved system image
     * against the *pinned* raw-byte SHA-256 and length from this app's catalogue.
     * This never authorizes a mount, write, or boot by itself.
     */
    fun verifiedCatalogImage(
        imageBytes: Long,
        observedSha256: String,
        allowedImages: List<ImageRef>,
    ): ImageRef? {
        if (imageBytes < 4096 || !SHA256.matches(observedSha256)) return null
        return allowedImages.firstOrNull {
            it.rawBytes == imageBytes && it.rawSha256.equals(observedSha256, ignoreCase = true)
        }
    }

    /** A single sha256sum result for the one fixed root-owned mapper path. */
    fun parseBlockHash(output: String, device: String = "/dev/block/mapper/twiceos_guest"): String? {
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size != 1) return null
        val line = lines.single()
        val match = Regex("^([0-9a-fA-F]{64})[\\t ]+\\*?(.+)$").matchEntire(line)
            ?: return null
        if (match.groupValues[2] != device) return null
        return match.groupValues[1].lowercase()
    }

    /** Design projection only. A factory reset does not currently restore or activate a guest. */
    data class ResetProjection(
        val systemImageRetained: Boolean?,
        val guestApplicationDataRetained: Boolean,
        val automaticStartupRetained: Boolean,
    )

    /** /data-only reset must not be presented as erasing an image outside /data. */
    fun projectedAfterFactoryReset(superUnchanged: Boolean?): ResetProjection =
        ResetProjection(
            systemImageRetained = superUnchanged,
            guestApplicationDataRetained = false,
            automaticStartupRetained = false,
        )

    /** Size comparison alone. This can never authorize a partition change. */
    fun fit(capacity: Capacity, rawImageBytes: Long): Fit = when {
        capacity.total <= 0 || capacity.used < 0 || capacity.used > capacity.total ||
            rawImageBytes <= 0 -> Fit.INVALID
        rawImageBytes > capacity.reportedHeadroom -> Fit.TOO_LARGE
        else -> Fit.ARITHMETIC_FIT
    }

    fun capacity(total: String?, used: String?): Capacity? {
        val t = total?.toLongOrNull() ?: return null
        val u = used?.toLongOrNull() ?: return null
        if (t <= 0 || u < 0 || u > t) return null
        return Capacity(t, u)
    }
}
