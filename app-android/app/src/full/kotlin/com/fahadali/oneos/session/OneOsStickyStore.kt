package com.fahadali.oneos.session

import android.content.Context
import com.fahadali.oneos.core.model.OneOsStickyPolicy

/** Persistent store for OneOS Sticky Mode state and boot-loop circuit breaker. */
object OneOsStickyStore {
    private const val PREFS = "oneos_sticky"
    private const val KEY_MODE = "mode"
    private const val KEY_TARGET_IMAGE = "target_image_id"
    private const val KEY_FAILURES = "consecutive_failures"
    private const val KEY_COOLDOWN = "cooldown_seconds"
    private const val KEY_LAST_VERIFIED_MS = "last_verified_completed_ms"
    private const val KEY_PENDING_FAILURE_LOGS = "pending_failure_logs"
    private const val KEY_EXPLICITLY_DISABLED = "explicitly_disabled"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): OneOsStickyPolicy.GuardState {
        val p = prefs(ctx)
        val mode = runCatching {
            OneOsStickyPolicy.Mode.valueOf(
                p.getString(KEY_MODE, OneOsStickyPolicy.Mode.OFF.name) ?: OneOsStickyPolicy.Mode.OFF.name
            )
        }.getOrDefault(OneOsStickyPolicy.Mode.OFF)
        return OneOsStickyPolicy.GuardState(
            mode = mode,
            targetImageId = p.getString(KEY_TARGET_IMAGE, "") ?: "",
            consecutiveFailures = p.getInt(KEY_FAILURES, 0).coerceAtLeast(0),
            cooldownSeconds = OneOsStickyPolicy.sanitizeCooldown(
                p.getInt(KEY_COOLDOWN, OneOsStickyPolicy.DEFAULT_COOLDOWN_SECONDS)
            ),
            lastVerifiedCompletedEpochMs = p.getLong(KEY_LAST_VERIFIED_MS, 0L).coerceAtLeast(0L),
        )
    }

    fun save(ctx: Context, state: OneOsStickyPolicy.GuardState) {
        val editor = prefs(ctx).edit()
            .putString(KEY_MODE, state.mode.name)
            .putString(KEY_TARGET_IMAGE, state.targetImageId)
            .putInt(KEY_FAILURES, state.consecutiveFailures.coerceAtLeast(0))
            .putInt(KEY_COOLDOWN, OneOsStickyPolicy.sanitizeCooldown(state.cooldownSeconds))
            .putLong(KEY_LAST_VERIFIED_MS, state.lastVerifiedCompletedEpochMs.coerceAtLeast(0L))
        if (state.enabled) editor.putBoolean(KEY_EXPLICITLY_DISABLED, false)
        editor.apply()
    }

    fun disable(ctx: Context): OneOsStickyPolicy.GuardState {
        val next = load(ctx).copy(mode = OneOsStickyPolicy.Mode.OFF)
        prefs(ctx).edit().putBoolean(KEY_EXPLICITLY_DISABLED, true).apply()
        save(ctx, next)
        return next
    }

    fun isExplicitlyDisabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_EXPLICITLY_DISABLED, false)

    fun recordLaunchAttempt(ctx: Context): OneOsStickyPolicy.GuardState {
        val next = OneOsStickyPolicy.recordLaunchAttempt(load(ctx))
        save(ctx, next)
        return next
    }

    fun recordSessionSuccess(ctx: Context, nowEpochMs: Long = System.currentTimeMillis()): OneOsStickyPolicy.GuardState {
        val next = OneOsStickyPolicy.recordSessionSuccess(load(ctx), nowEpochMs)
        save(ctx, next)
        return next
    }

    fun resetBootLoopGuard(ctx: Context): OneOsStickyPolicy.GuardState {
        val next = OneOsStickyPolicy.resetBootLoopGuard(load(ctx))
        save(ctx, next)
        return next
    }

    fun setPendingFailureLogs(ctx: Context, pending: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_PENDING_FAILURE_LOGS, pending).apply()
    }

    fun consumePendingFailureLogs(ctx: Context): Boolean {
        val p = prefs(ctx)
        val pending = p.getBoolean(KEY_PENDING_FAILURE_LOGS, false)
        if (pending) p.edit().putBoolean(KEY_PENDING_FAILURE_LOGS, false).apply()
        return pending
    }
}
