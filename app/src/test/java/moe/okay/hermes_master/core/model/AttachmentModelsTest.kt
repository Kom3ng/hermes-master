package moe.okay.hermes_master.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AttachmentModelsTest {

    @Test
    fun sniffRasterImageMime_detectsPngJpegGifWebpAndRejectsOthers() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val gif87 = "GIF87a...".toByteArray(Charsets.US_ASCII)
        val gif89 = "GIF89a...".toByteArray(Charsets.US_ASCII)
        val webp = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)
        val pdf = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".toByteArray(Charsets.UTF_8)

        assertEquals("image/png", sniffRasterImageMime(png))
        assertEquals("image/jpeg", sniffRasterImageMime(jpg))
        assertEquals("image/gif", sniffRasterImageMime(gif87))
        assertEquals("image/gif", sniffRasterImageMime(gif89))
        assertEquals("image/webp", sniffRasterImageMime(webp))
        assertNull(sniffRasterImageMime(pdf))
        assertNull(sniffRasterImageMime(svg))
        assertNull(sniffRasterImageMime(ByteArray(0)))
    }

    @Test
    fun formatAttachmentSize_formatsBytesKilobytesAndMegabytes() {
        assertEquals("0 B", formatAttachmentSize(0))
        assertEquals("512 B", formatAttachmentSize(512))
        assertEquals("1 KB", formatAttachmentSize(1024))
        assertEquals("42 KB", formatAttachmentSize(42 * 1024))
        assertEquals("1.5 MB", formatAttachmentSize((1.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun parseHistoryAttachmentsAndText_extractsMarkersRefsAndMultimodalParts() {
        val multimodal = JsonArray(
            listOf(
                buildJsonObject {
                    put("type", JsonPrimitive("image_url"))
                    putJsonObject("image_url") {
                        put("url", "/home/hermes/cache/images/chart.png")
                    }
                },
                buildJsonObject {
                    put("type", JsonPrimitive("text"))
                    put("text", "ignored when rawText supplied")
                },
            ),
        )
        val rawText = """
            [Image attached at: /home/hermes/images/shot.png]
            @file:attachments/spec.pdf
            @file:"my report.txt"
            Please review both files.
        """.trimIndent()

        val (cleanedText, attachments) = parseHistoryAttachmentsAndText(
            rawText = rawText,
            contentArray = multimodal,
        )

        assertEquals("Please review both files.", cleanedText)
        assertEquals(4, attachments.size)
        assertEquals(AttachmentKind.IMAGE, attachments[0].kind)
        assertEquals("/home/hermes/cache/images/chart.png", attachments[0].remotePath)
        assertEquals(AttachmentKind.IMAGE, attachments[1].kind)
        assertEquals("shot.png", attachments[1].displayName)
        assertEquals(AttachmentKind.FILE, attachments[2].kind)
        assertEquals("spec.pdf", attachments[2].displayName)
        assertEquals("attachments/spec.pdf", attachments[2].remotePath)
        assertEquals(AttachmentKind.FILE, attachments[3].kind)
        assertEquals("my report.txt", attachments[3].displayName)
        assertEquals("my report.txt", attachments[3].remotePath)
    }

    @Test
    fun parseHistoryAttachmentsAndText_imageOnlyTurnProducesEmptyCaptionAndImageAttachment() {
        val (cleanedText, attachments) = parseHistoryAttachmentsAndText(
            rawText = "[Image attached at: /tmp/screenshot.webp]",
            contentArray = null,
        )

        assertEquals("", cleanedText)
        assertEquals(1, attachments.size)
        assertEquals(AttachmentKind.IMAGE, attachments[0].kind)
        assertEquals("screenshot.webp", attachments[0].displayName)
        assertEquals("image/webp", attachments[0].mimeType)
    }
}
