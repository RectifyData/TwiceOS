package com.fahadali.oneos.core.model

import org.junit.Assert.*
import org.junit.Test

class SuperStickyPolicyTest {
    @Test fun calculatesReportedHeadroom() {
        assertEquals(2147483648L, SuperStickyPolicy.capacity("10737418240", "8589934592")?.reportedHeadroom)
        assertEquals(0L, SuperStickyPolicy.capacity("100", "100")?.reportedHeadroom)
    }

    @Test fun comparesOnlyReportedHeadroom() {
        val cap = SuperStickyPolicy.capacity("100", "60")!!
        assertEquals(SuperStickyPolicy.Fit.ARITHMETIC_FIT, SuperStickyPolicy.fit(cap, 40))
        assertEquals(SuperStickyPolicy.Fit.TOO_LARGE, SuperStickyPolicy.fit(cap, 41))
        assertEquals(SuperStickyPolicy.Fit.INVALID, SuperStickyPolicy.fit(cap, 0))
        assertEquals(SuperStickyPolicy.Fit.INVALID, SuperStickyPolicy.fit(SuperStickyPolicy.Capacity(100, 101), 1))
    }

    @Test fun factoryResetRetainsSystemOnlyIfSuperSurvives() {
        val normal = SuperStickyPolicy.projectedAfterFactoryReset(true)
        assertEquals(true, normal.systemImageRetained)
        assertFalse(normal.guestApplicationDataRetained)
        assertFalse(normal.automaticStartupRetained)
        assertEquals(false, SuperStickyPolicy.projectedAfterFactoryReset(false).systemImageRetained)
        assertNull(SuperStickyPolicy.projectedAfterFactoryReset(null).systemImageRetained)
    }

    @Test fun discoversButNeverAuthenticatesSuperGuest() {
        val found = SuperStickyPolicy.detectGuest("twiceos_guest", "4294967296", "example_dynamic_partitions")
        assertEquals(SuperStickyPolicy.DetectedGuest(4294967296L, "example_dynamic_partitions"), found)
        assertNull(SuperStickyPolicy.detectGuest("system", "4294967296", "example_dynamic_partitions"))
        assertNull(SuperStickyPolicy.detectGuest("twiceos_guest", "-1", "example_dynamic_partitions"))
        assertNull(SuperStickyPolicy.detectGuest("twiceos_guest", "5000", "example_dynamic_partitions"))
        assertNull(SuperStickyPolicy.detectGuest("twiceos_guest", "4096", ""))
    }

    @Test fun factoryResetReadOnlyAuthenticationRequiresExactPinnedImage() {
        val pinned = Images.ALL.first()
        assertEquals(pinned, SuperStickyPolicy.verifiedCatalogImage(
            pinned.rawBytes, pinned.rawSha256.uppercase(), listOf(pinned)
        ))
        assertNull(SuperStickyPolicy.verifiedCatalogImage(pinned.rawBytes, "0".repeat(64), listOf(pinned)))
        assertNull(SuperStickyPolicy.verifiedCatalogImage(pinned.rawBytes + 4096, pinned.rawSha256, listOf(pinned)))
        assertNull(SuperStickyPolicy.verifiedCatalogImage(pinned.rawBytes, "invalid", listOf(pinned)))
        assertNull(SuperStickyPolicy.verifiedCatalogImage(pinned.rawBytes, pinned.rawSha256, emptyList()))
    }

    @Test fun slotSuffixIsRestrictedToKnownAospValues() {
        assertEquals("/dev/block/mapper/twiceos_guest", SuperStickyPolicy.mappedGuestPath(""))
        assertEquals("/dev/block/mapper/twiceos_guest_a", SuperStickyPolicy.mappedGuestPath("_a"))
        assertEquals("/dev/block/mapper/twiceos_guest_b", SuperStickyPolicy.mappedGuestPath("_b"))
        assertNull(SuperStickyPolicy.mappedGuestPath(null))
        assertNull(SuperStickyPolicy.mappedGuestPath("_c"))
        assertNull(SuperStickyPolicy.mappedGuestPath("../system"))
    }

    @Test fun blockHashRejectsForeignOrAmbiguousOutput() {
        val d = "/dev/block/mapper/twiceos_guest"
        val sha = "a".repeat(64)
        assertEquals(sha, SuperStickyPolicy.parseBlockHash("$sha  $d\\n".replace("\\n", "\n")))
        assertNull(SuperStickyPolicy.parseBlockHash("$sha  /dev/block/mapper/system"))
        assertNull(SuperStickyPolicy.parseBlockHash("$sha  $d\n$sha  $d"))
        assertNull(SuperStickyPolicy.parseBlockHash("permission denied"))
        assertNull(SuperStickyPolicy.parseBlockHash("0".repeat(63) + "  $d"))
    }

    @Test fun rejectsMissingOrInvalidMetadata() {
        for ((total, used) in listOf(null to "1", "100" to null, "0" to "0", "100" to "-1",
            "100" to "101", "1.2" to "1", "9223372036854775808" to "0")) {
            assertNull(SuperStickyPolicy.capacity(total, used))
        }
    }

    @Test fun formatsAndParsesSuperGuestIdStrictly() {
        val sha = "b".repeat(64)
        val dev = "/dev/block/mapper/twiceos_guest"
        val formatted = SuperStickyPolicy.formatSuperGuestId(4294967296L, sha.uppercase(), dev)
        assertEquals("4294967296 $sha $dev", formatted)
        assertEquals(
            SuperStickyPolicy.SuperGuestRecord(4294967296L, sha, dev),
            SuperStickyPolicy.parseSuperGuestId(formatted!!),
        )
        assertNull(SuperStickyPolicy.formatSuperGuestId(5000L, sha, dev))
        assertNull(SuperStickyPolicy.formatSuperGuestId(4096L, "short", dev))
        assertNull(SuperStickyPolicy.formatSuperGuestId(4096L, sha, "/dev/block/mapper/system"))
        assertNull(SuperStickyPolicy.parseSuperGuestId("4096 $sha /dev/block/mapper/system"))
    }

    @Test fun detectsGuestPropStrictly() {
        assertTrue(SuperStickyPolicy.isRunningInGuest("1"))
        assertTrue(SuperStickyPolicy.isRunningInGuest(" 1 \n"))
        assertFalse(SuperStickyPolicy.isRunningInGuest("0"))
        assertFalse(SuperStickyPolicy.isRunningInGuest(""))
        assertFalse(SuperStickyPolicy.isRunningInGuest(null))
        assertEquals("/data/twiceos/guest", SuperStickyPolicy.GUEST_DATA_DIR)
    }
}
