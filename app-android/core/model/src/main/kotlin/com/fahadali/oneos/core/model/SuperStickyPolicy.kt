package com.fahadali.oneos.core.model

/** Diagnostic arithmetic only. Reported headroom is not an allocation budget. */
object SuperStickyPolicy {
    data class Capacity(val total: Long, val used: Long) {
        val reportedHeadroom: Long get() = total - used
    }

    enum class Fit { INVALID, TOO_LARGE, ARITHMETIC_FIT }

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
