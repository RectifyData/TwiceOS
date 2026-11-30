package com.fahadali.oneos.core.model

import org.junit.Assert.*
import org.junit.Test

class GlueCompatibilityTest {
    private val p = Profiles.BUILT_IN.first { it.enabled }
    private fun facts() = GlueCompatibility.Facts(
        p.modelPrefix + "B", p.codename, p.modelPrefix + "B",
        p.modelPrefix.removePrefix("SM-") + "BXXU1ABCDE", p.socModel,
        "0", "orange", "true", "false", "false", "false", true, false, true
    )
    @Test fun recognizedProfilesNeverAuthorizeOverride() {
        val f = facts()
        val plan = GlueCompatibility.select(f)
        assertEquals(p.id, plan.profile?.id)
        assertEquals(GlueCompatibility.Route.SINGLE_DYNAMIC, plan.route)
        assertFalse(plan.canOverride)
    }
    @Test fun selectsLayout() {
        val f = facts()
        assertEquals(GlueCompatibility.Route.VIRTUAL_AB, GlueCompatibility.select(f.copy(ab="true", virtualAb="true")).route)
        assertEquals(GlueCompatibility.Route.AB_DYNAMIC, GlueCompatibility.select(f.copy(ab="true")).route)
        assertEquals(GlueCompatibility.Route.RETROFIT_DYNAMIC, GlueCompatibility.select(f.copy(retrofit="true", superPresent=false)).route)
        assertEquals(GlueCompatibility.Route.STATIC, GlueCompatibility.select(f.copy(dynamic="false", superPresent=false, systemPresent=true)).route)
        assertEquals(GlueCompatibility.Route.UNKNOWN_LAYOUT, GlueCompatibility.select(f.copy(ab="", virtualAb="true")).route)
    }
    @Test fun bootStateAndIdentityFailClosed() {
        val f = facts()
        assertEquals(GlueCompatibility.Route.OEM_SIGNED, GlueCompatibility.select(f.copy(lock="1", verifiedBoot="green")).route)
        assertEquals(GlueCompatibility.Route.CUSTOM_TRUST, GlueCompatibility.select(f.copy(lock="1", verifiedBoot="yellow")).route)
        assertEquals(GlueCompatibility.Route.UNKNOWN_BOOT, GlueCompatibility.select(f.copy(lock="", verifiedBoot="orange")).route)
        assertEquals(GlueCompatibility.Route.UNKNOWN_DEVICE, GlueCompatibility.select(f.copy(vendorModel="SM-A000")).route)
        assertFalse(GlueCompatibility.select(f.copy(lock="1", verifiedBoot="green")).canOverride)
    }
    @Test fun duplicateProbeKeyCannotAuthorize() {
        assertEquals("", GlueCompatibility.fromProbe("locked=0\nlocked=1").lock)
        assertFalse(GlueCompatibility.select(GlueCompatibility.fromProbe("dsu=1")).canOverride)
    }
}
