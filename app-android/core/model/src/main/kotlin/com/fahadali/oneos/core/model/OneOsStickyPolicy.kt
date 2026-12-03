package com.fahadali.oneos.core.model

/**
 * Policy for OneOS Sticky Mode — automatic guest userspace switch on One UI boot,
 * modeled after DSU's one-shot / sticky lifecycle with a boot-loop circuit breaker.
 */
object OneOsStickyPolicy {
    enum class Mode { OFF, ONE_SHOT, STICKY }

    enum class Decision {
        LAUNCH,
        SKIP_DISABLED,
        SKIP_BOOTLOOP_GUARD,
        SKIP_IMAGE_MISMATCH,
        SKIP_STAGE_NOT_READY,
    }

    const val MAX_CONSECUTIVE_FAILURES = 2
    const val MIN_COOLDOWN_SECONDS = 5
    const val MAX_COOLDOWN_SECONDS = 60
    const val DEFAULT_COOLDOWN_SECONDS = 15
    const val MIN_ONE_UI_RAW = 80000
    const val MIN_SDK_INT = 36

    /** Sticky Mode requires One UI 8.0+ (ro.build.version.oneui >= 80000) and Android API 36+. */
    fun isHostSupported(sdkInt: Int, oneUi: OneUiVersion?): Boolean =
        sdkInt >= MIN_SDK_INT && (oneUi?.raw ?: 0) >= MIN_ONE_UI_RAW

    fun unsupportedHostReason(sdkInt: Int, oneUi: OneUiVersion?): String? = when {
        sdkInt < MIN_SDK_INT ->
            "Requires Android API $MIN_SDK_INT+ (this device is API $sdkInt)."
        oneUi == null ->
            "Requires Samsung One UI 8.0+ (One UI version not detected)."
        oneUi.raw < MIN_ONE_UI_RAW ->
            "Requires One UI 8.0+ (this device is One UI $oneUi)."
        else -> null
    }

    data class GuardState(
        val mode: Mode = Mode.OFF,
        val targetImageId: String = "",
        val consecutiveFailures: Int = 0,
        val cooldownSeconds: Int = DEFAULT_COOLDOWN_SECONDS,
        val lastVerifiedCompletedEpochMs: Long = 0L,
    ) {
        val enabled: Boolean get() = mode != Mode.OFF
    }

    fun sanitizeCooldown(seconds: Int): Int =
        seconds.coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS)

    fun failureLimit(superStorageActive: Boolean): Int =
        if (superStorageActive) MAX_CONSECUTIVE_FAILURES else 1

    fun isBootLoopTripped(state: GuardState, superStorageActive: Boolean = true): Boolean =
        state.consecutiveFailures >= failureLimit(superStorageActive)

    /**
     * After a /data-only factory reset, SharedPreferences are wiped while the
     * twiceos_guest partition in super survives. By default, Super Storage keeps
     * booting that retained guest unless the user explicitly disabled Auto-Boot
     * or the boot-loop circuit breaker tripped.
     */
    fun shouldAutoBootRetainedSuperGuest(
        state: GuardState,
        superGuestMapped: Boolean,
        explicitlyDisabledByUser: Boolean,
    ): Boolean = superGuestMapped &&
        !explicitlyDisabledByUser &&
        !isBootLoopTripped(state, superStorageActive = true)

    /**
     * Enabling sticky mode requires a staged (or super-activated) guest image
     * and at least one verified completed guest session for that image.
     */
    fun canEnable(
        guestStaged: Boolean,
        sessionVerifiedCompleted: Boolean,
        targetImageId: String?,
    ): Boolean = guestStaged && sessionVerifiedCompleted && !targetImageId.isNullOrBlank()

    /**
     * Decide on One UI boot whether to schedule the automatic guest switch.
     * Fails closed on any mismatch, missing stage, or tripped boot-loop guard.
     * When Super Storage is disabled, a single failed first boot falls back to One UI.
     */
    fun shouldAutoLaunchOnBoot(
        state: GuardState,
        currentImageId: String?,
        stageReady: Boolean,
        superStorageActive: Boolean = true,
    ): Decision = when {
        state.mode == Mode.OFF -> Decision.SKIP_DISABLED
        isBootLoopTripped(state, superStorageActive) -> Decision.SKIP_BOOTLOOP_GUARD
        !stageReady -> Decision.SKIP_STAGE_NOT_READY
        state.targetImageId.isBlank() || currentImageId != state.targetImageId ->
            Decision.SKIP_IMAGE_MISMATCH
        else -> Decision.LAUNCH
    }

    /**
     * Record a launch attempt *before* executing the switch so an unexpected
     * crash or forced reboot increments the circuit breaker. ONE_SHOT disarms
     * immediately after the attempt.
     */
    fun recordLaunchAttempt(state: GuardState): GuardState = state.copy(
        mode = if (state.mode == Mode.ONE_SHOT) Mode.OFF else state.mode,
        consecutiveFailures = state.consecutiveFailures + 1,
    )

    /**
     * Called once a guest session reaches a healthy completed state, clearing
     * the consecutive-failure counter.
     */
    fun recordSessionSuccess(state: GuardState, nowEpochMs: Long): GuardState = state.copy(
        consecutiveFailures = 0,
        lastVerifiedCompletedEpochMs = nowEpochMs.coerceAtLeast(0L),
    )

    fun resetBootLoopGuard(state: GuardState): GuardState = state.copy(
        consecutiveFailures = 0,
    )
}
