package com.fahadali.oneos.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomRomImportPolicyTest {
    @Test fun inspectsPayloadAndBrotliDatArchives() {
        val payload = CustomRomImportPolicy.inspectZipEntries(setOf("META-INF/com/google/android/update-binary", "payload.bin"))
        assertEquals(CustomRomImportPolicy.ArchiveFormat.PAYLOAD_BIN, payload.format)

        val brotli = CustomRomImportPolicy.inspectZipEntries(
            setOf(
                "system.new.dat.br", "system.transfer.list",
                "system_ext.new.dat.br", "system_ext.transfer.list",
                "product.new.dat.br", "product.transfer.list",
                "vendor.new.dat.br", "vendor.transfer.list",
            )
        )
        assertEquals(CustomRomImportPolicy.ArchiveFormat.BROTLI_DAT, brotli.format)
        assertEquals(listOf("system", "system_ext", "product"), brotli.targetPartitions)
        assertEquals("system,system_ext,product", CustomRomImportPolicy.payloadDumperArgs())

        val missingTl = CustomRomImportPolicy.inspectZipEntries(setOf("system.new.dat.br"))
        assertEquals(CustomRomImportPolicy.ArchiveFormat.UNSUPPORTED, missingTl.format)
    }

    @Test fun parsesTransferListRangesAndCommands() {
        val plan = CustomRomImportPolicy.parseTransferList("4\n10\n0\n0\nnew 2,0,4\nzero 2,4,6\n")
        assertNotNull(plan)
        assertEquals(6L, plan!!.totalBlocks)
        assertEquals(6L * 4096L, plan.outputBytes)
        assertEquals(2, plan.commands.size)
        assertNull(CustomRomImportPolicy.parseRangeSet("3,0,1"))
    }

    @Test fun checksTempSpaceWithHeadroom() {
        assertTrue(CustomRomImportPolicy.hasEnoughTempSpace(10L shl 30, 6L shl 30))
        assertFalse(CustomRomImportPolicy.hasEnoughTempSpace(7L shl 30, 6L shl 30))
    }

    @Test fun autoGeneratesPatchPlanFromBuildProp() {
        val inf = CustomRomImportPolicy.buildAutoPatchPlan(
            "ro.infinity.version=4.1\nro.build.version.sdk=36\nro.build.display.id=InfinityX-4.1-a73xq\n"
        )
        assertEquals("infinityx", inf.family)
        assertEquals(PackageSets.ID_INFINITYX, inf.packageSetId)
        assertEquals(36, inf.sdk)

        val los = CustomRomImportPolicy.buildAutoPatchPlan(
            "ro.lineage.version=24.0\nro.build.version.sdk=36\n"
        )
        assertEquals("lineage", los.family)
        assertEquals(PackageSets.ID_LINEAGE, los.packageSetId)
    }
}
