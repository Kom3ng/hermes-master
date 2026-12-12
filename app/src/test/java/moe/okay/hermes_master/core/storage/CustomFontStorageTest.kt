package moe.okay.hermes_master.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomFontStorageTest {

    @Test
    fun isSupportedFontHeaderAcceptsTrueTypeOpenTypeAndCollections() {
        assertTrue(CustomFontStorage.isSupportedFontHeader(byteArrayOf(0x00, 0x01, 0x00, 0x00, 0x00)))
        assertTrue(CustomFontStorage.isSupportedFontHeader("true".toByteArray()))
        assertTrue(CustomFontStorage.isSupportedFontHeader("OTTO".toByteArray()))
        assertTrue(CustomFontStorage.isSupportedFontHeader("ttcf".toByteArray()))
    }

    @Test
    fun isSupportedFontHeaderRejectsEmptyShortAndNonFontPayloads() {
        assertFalse(CustomFontStorage.isSupportedFontHeader(byteArrayOf()))
        assertFalse(CustomFontStorage.isSupportedFontHeader(byteArrayOf(0x00, 0x01, 0x00)))
        assertFalse(CustomFontStorage.isSupportedFontHeader(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())))
        assertFalse(CustomFontStorage.isSupportedFontHeader("<!DOCT".toByteArray()))
    }

    @Test
    fun sanitizeFontDisplayNameStripsPathsAndExtensionsSafely() {
        assertEquals("Iosevka-Regular", CustomFontStorage.sanitizeFontDisplayName("Iosevka-Regular.ttf"))
        assertEquals("FiraCode", CustomFontStorage.sanitizeFontDisplayName("/storage/emulated/0/Download/FiraCode.OTF"))
        assertEquals("CascadiaMono", CustomFontStorage.sanitizeFontDisplayName("C:\\Fonts\\CascadiaMono.ttc"))
        assertEquals("Custom Font", CustomFontStorage.sanitizeFontDisplayName("   "))
        assertEquals("Custom Font", CustomFontStorage.sanitizeFontDisplayName(null))
        assertEquals("Custom Font", CustomFontStorage.sanitizeFontDisplayName(".ttf"))
    }
}
