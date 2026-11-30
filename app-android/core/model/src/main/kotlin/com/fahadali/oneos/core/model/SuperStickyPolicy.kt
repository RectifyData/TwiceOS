package com.fahadali.oneos.core.model

/** Diagnostic arithmetic only. Reported headroom is not an allocation budget. */
object SuperStickyPolicy {
    data class Capacity(val total: Long, val used: Long) {
        val reportedHeadroom: Long get() = total - used
    }

    fun capacity(total: String?, used: String?): Capacity? {
        val t = total?.toLongOrNull() ?: return null
        val u = used?.toLongOrNull() ?: return null
        if (t <= 0 || u < 0 || u > t) return null
        return Capacity(t, u)
    }
}
