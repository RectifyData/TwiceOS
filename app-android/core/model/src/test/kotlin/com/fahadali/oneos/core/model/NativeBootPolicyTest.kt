package com.fahadali.oneos.core.model

import org.junit.Assert.*
import org.junit.Test

class NativeBootPolicyTest {
    @Test fun statusFailsClosed() {
        assertEquals(NativeBootPolicy.Status(false, false, false), NativeBootPolicy.parseStatus("normal\n"))
        assertEquals(NativeBootPolicy.Status(true, true, false), NativeBootPolicy.parseStatus("running\ninstalled\ndisabled\n"))
        assertNull(NativeBootPolicy.parseStatus("permission denied"))
        assertNull(NativeBootPolicy.parseStatus("normal\ninstalled\nenabled"))
        assertNull(NativeBootPolicy.parseStatus("installed\nenabled\ndisabled"))
    }

    @Test fun existingCatalogOnly() {
        val image = Images.ALL.first()
        assertEquals(image, NativeBootPolicy.catalogImage(image.rawSha256, image.rawBytes))
        assertNull(NativeBootPolicy.catalogImage(image.rawSha256, image.rawBytes + 1))
    }

    @Test fun stickyRequiresCompletedGuest() {
        assertFalse(NativeBootPolicy.canEnableSticky(NativeBootPolicy.Status(false, true, true), true))
        assertFalse(NativeBootPolicy.canEnableSticky(NativeBootPolicy.Status(true, true, true), false))
        assertTrue(NativeBootPolicy.canEnableSticky(NativeBootPolicy.Status(true, true, false), true))
    }

    @Test fun noImplicitWipe() {
        val cmd = NativeBootPolicy.installCommand(4L shl 30, 8L shl 30)
        assertFalse(cmd.contains("--wipe"))
        assertFalse(cmd.contains("--reboot"))
        assertTrue(cmd.contains("--no-reboot"))
        assertThrows(IllegalArgumentException::class.java) { NativeBootPolicy.installCommand(-1, 8L shl 30) }
    }

    @Test fun optionalDebloat() {
        val app = Debloat.App(Debloat.Rating.SAFE, "com.example.app", "Example", 1, setOf("image"), listOf("/system/app/Example"), "")
        assertEquals(emptyList<Debloat.App>(), Debloat.effective(listOf(app), setOf(app.pkg), false))
        assertEquals(listOf(app), Debloat.effective(listOf(app), setOf(app.pkg), true))
    }
}
