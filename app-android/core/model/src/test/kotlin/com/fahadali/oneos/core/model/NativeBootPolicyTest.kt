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
        assertNull(NativeBootPolicy.parseStatus("normal\npermission denied"))
        assertNull(NativeBootPolicy.parseStatus("installed\nenabled\nerror"))
        assertNull(NativeBootPolicy.parseStatus("installed\ninstalled\nenabled"))
        assertNull(NativeBootPolicy.parseStatus("running\ninstalled"))
        assertEquals(NativeBootPolicy.Status(false, true, true),
            NativeBootPolicy.parseStatus("installed\nenabled\n[0] dsuslot\ninstalled: system_gsi\nAVB public key (sha1): [NONE]\n"))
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

    @Test fun rawImageHeadersOnly() {
        val ext4 = ByteArray(4096)
        ext4[1080] = 0x53
        ext4[1081] = 0xef.toByte()
        assertEquals(NativeBootPolicy.RawFilesystem.EXT4, NativeBootPolicy.rawFilesystem(ext4))
        val erofs = ByteArray(4096)
        erofs[1024] = 0xe2.toByte()
        erofs[1025] = 0xe1.toByte()
        erofs[1026] = 0xf5.toByte()
        erofs[1027] = 0xe0.toByte()
        assertEquals(NativeBootPolicy.RawFilesystem.EROFS, NativeBootPolicy.rawFilesystem(erofs))
        assertNull(NativeBootPolicy.rawFilesystem(ByteArray(4096)))
        assertNull(NativeBootPolicy.rawFilesystem(byteArrayOf(0x3a, -1, 0x26, -0x13)))
        assertNull(NativeBootPolicy.rawFilesystem(ByteArray(1024)))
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
