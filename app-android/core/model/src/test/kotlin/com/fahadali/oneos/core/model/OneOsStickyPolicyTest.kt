package com.fahadali.oneos.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneOsStickyPolicyTest {
    @Test fun enableRequiresStagedAndVerifiedSession() {
        assertFalse(OneOsStickyPolicy.canEnable(false, true, "lineage"))
        assertFalse(OneOsStickyPolicy.canEnable(true, false, "lineage"))
        assertFalse(OneOsStickyPolicy.canEnable(true, true, ""))
        assertFalse(OneOsStickyPolicy.canEnable(true, true, null))
        assertTrue(OneOsStickyPolicy.canEnable(true, true, "lineage"))
    }

    @Test fun bootDecisionFailsClosed() {
        val base = OneOsStickyPolicy.GuardState(
            mode = OneOsStickyPolicy.Mode.STICKY,
            targetImageId = "pixelos",
            consecutiveFailures = 0,
            lastVerifiedCompletedEpochMs = 1_700_000_000_000L,
        )
        assertEquals(
            OneOsStickyPolicy.Decision.LAUNCH,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(base, "pixelos", true),
        )
        assertEquals(
            OneOsStickyPolicy.Decision.SKIP_DISABLED,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(base.copy(mode = OneOsStickyPolicy.Mode.OFF), "pixelos", true),
        )
        assertEquals(
            OneOsStickyPolicy.Decision.SKIP_STAGE_NOT_READY,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(base, "pixelos", false),
        )
        assertEquals(
            OneOsStickyPolicy.Decision.SKIP_IMAGE_MISMATCH,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(base, "other", true),
        )
        assertEquals(
            OneOsStickyPolicy.Decision.SKIP_BOOTLOOP_GUARD,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(
                base.copy(consecutiveFailures = OneOsStickyPolicy.MAX_CONSECUTIVE_FAILURES),
                "pixelos",
                true,
            ),
        )
    }

    @Test fun oneShotDisarmsAndBootLoopGuardTrips() {
        val oneShot = OneOsStickyPolicy.GuardState(
            mode = OneOsStickyPolicy.Mode.ONE_SHOT,
            targetImageId = "lineage",
        )
        val afterAttempt = OneOsStickyPolicy.recordLaunchAttempt(oneShot)
        assertEquals(OneOsStickyPolicy.Mode.OFF, afterAttempt.mode)
        assertEquals(1, afterAttempt.consecutiveFailures)
        assertFalse(OneOsStickyPolicy.isBootLoopTripped(afterAttempt))

        val sticky = OneOsStickyPolicy.GuardState(
            mode = OneOsStickyPolicy.Mode.STICKY,
            targetImageId = "lineage",
        )
        val fail1 = OneOsStickyPolicy.recordLaunchAttempt(sticky)
        assertEquals(OneOsStickyPolicy.Mode.STICKY, fail1.mode)
        assertFalse(OneOsStickyPolicy.isBootLoopTripped(fail1))
        val fail2 = OneOsStickyPolicy.recordLaunchAttempt(fail1)
        assertTrue(OneOsStickyPolicy.isBootLoopTripped(fail2))

        val recovered = OneOsStickyPolicy.recordSessionSuccess(fail1, 12345L)
        assertEquals(0, recovered.consecutiveFailures)
        assertEquals(12345L, recovered.lastVerifiedCompletedEpochMs)
    }

    @Test fun cooldownIsClamped() {
        assertEquals(OneOsStickyPolicy.MIN_COOLDOWN_SECONDS, OneOsStickyPolicy.sanitizeCooldown(0))
        assertEquals(OneOsStickyPolicy.MAX_COOLDOWN_SECONDS, OneOsStickyPolicy.sanitizeCooldown(999))
        assertEquals(20, OneOsStickyPolicy.sanitizeCooldown(20))
    }

    @Test fun hostVersionRequiresOneUi8AndApi36() {
        val oneUi70 = OneUiVersion.parse("70000")
        val oneUi80 = OneUiVersion.parse("80000")
        val oneUi85 = OneUiVersion.parse("80500")
        val oneUi90 = OneUiVersion.parse("90000")
        assertFalse(OneOsStickyPolicy.isHostSupported(35, oneUi80))
        assertFalse(OneOsStickyPolicy.isHostSupported(36, oneUi70))
        assertFalse(OneOsStickyPolicy.isHostSupported(36, null))
        assertTrue(OneOsStickyPolicy.isHostSupported(36, oneUi80))
        assertTrue(OneOsStickyPolicy.isHostSupported(36, oneUi85))
        assertTrue(OneOsStickyPolicy.isHostSupported(37, oneUi90))
    }

    @Test fun singleBootFailureFallsBackWhenSuperStorageDisabled() {
        val afterFirstFail = OneOsStickyPolicy.GuardState(
            mode = OneOsStickyPolicy.Mode.STICKY,
            targetImageId = "lineage",
            consecutiveFailures = 1,
        )
        assertEquals(
            OneOsStickyPolicy.Decision.SKIP_BOOTLOOP_GUARD,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(afterFirstFail, "lineage", true, superStorageActive = false),
        )
        assertEquals(
            OneOsStickyPolicy.Decision.LAUNCH,
            OneOsStickyPolicy.shouldAutoLaunchOnBoot(afterFirstFail, "lineage", true, superStorageActive = true),
        )
    }

    @Test fun superStorageAutoBootsByDefaultAfterFactoryReset() {
        val freshAfterReset = OneOsStickyPolicy.GuardState() // mode = OFF, failures = 0
        assertTrue(OneOsStickyPolicy.shouldAutoBootRetainedSuperGuest(freshAfterReset, superGuestMapped = true, explicitlyDisabledByUser = false))
        assertFalse(OneOsStickyPolicy.shouldAutoBootRetainedSuperGuest(freshAfterReset, superGuestMapped = false, explicitlyDisabledByUser = false))
        assertFalse(OneOsStickyPolicy.shouldAutoBootRetainedSuperGuest(freshAfterReset, superGuestMapped = true, explicitlyDisabledByUser = true))
        assertFalse(
            OneOsStickyPolicy.shouldAutoBootRetainedSuperGuest(
                freshAfterReset.copy(consecutiveFailures = OneOsStickyPolicy.MAX_CONSECUTIVE_FAILURES),
                superGuestMapped = true,
                explicitlyDisabledByUser = false,
            )
        )
    }
}
