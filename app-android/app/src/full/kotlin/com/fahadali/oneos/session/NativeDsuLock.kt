package com.fahadali.oneos.session

import java.util.concurrent.atomic.AtomicBoolean

/** Process-wide gate shared by native DSU and existing hot-switch jobs. */
object NativeDsuLock {
    private val active = AtomicBoolean(false)
    val busy: Boolean get() = active.get()
    fun tryAcquire(): Boolean = active.compareAndSet(false, true)
    fun release() { active.set(false) }
}
