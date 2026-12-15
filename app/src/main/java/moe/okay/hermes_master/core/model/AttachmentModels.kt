package moe.okay.hermes_master.core.model

import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class AttachmentKind {
    IMAGE,
    FILE,
}

enum class AttachmentUploadStatus {
    READY,
    UPLOADING,
    UPLOADED,
    FAILED,
}

data class ComposerAttachment(
    val id: String,
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val sizeBytes: Long,
    val status: AttachmentUploadStatus = AttachmentUploadStatus.READY,
    val errorMessage: String? = null,
)

data class ChatAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val sizeBytes: Long? = null,
    val localUri: String? = null,
    val remotePath: String? = null,
    val refText: String? = null,
)

class OutgoingAttachmentPayload(
    val id: String,
    val displayName: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val bytes: ByteArray,
    val localUri: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OutgoingAttachmentPayload) return false
        return id == other.id &&
            displayName == other.displayName &&
            mimeType == other.mimeType &&
            kind == other.kind &&
            bytes.contentEquals(other.bytes) &&
            localUri == other.localUri
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + kind.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + (localUri?.hashCode() ?: 0)
        return result
    }
}

fun formatAttachmentSize(bytes: Long): String {
    val safeBytes = bytes.coerceAtLeast(0L)
    return when {
        safeBytes < 1024L -> "$safeBytes B"
        safeBytes < 1024L * 1024L -> "${(safeBytes / 1024L).coerceAtLeast(1L)} KB"
        else -> String.format(Locale.US, "%.1f MB", safeBytes / (1024.0 * 1024.0))
    }
}

fun sniffRasterImageMime(bytes: ByteArray): String? {
    if (bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() &&
        bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() &&
        bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() &&
        bytes[5] == 0x0A.toByte() &&
        bytes[6] == 0x1A.toByte() &&
        bytes[7] == 0x0A.toByte()
    ) {
        return "image/png"
    }
    if (bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() &&
        bytes[1] == 0xD8.toByte() &&
        bytes[2] == 0xFF.toByte()
    ) {
        return "image/jpeg"
    }
    if (bytes.size >= 6) {
        val header = String(bytes, 0, 6, Charsets.US_ASCII)
        if (header == "GIF87a" || header == "GIF89a") {
            return "image/gif"
        }
    }
    if (bytes.size >= 12) {
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val webp = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riff == "RIFF" && webp == "WEBP") {
            return "image/webp"
        }
    }
    return null
}

private val IMAGE_ATTACHED_MARKER_REGEX = Regex("""\[Image attached at:\s*([^\]]+)]""", RegexOption.IGNORE_CASE)
private val FILE_REF_TOKEN_REGEX = Regex("""@file:(`[^`]+`|"[^"]+"|'[^']+'|\S+)""")

fun parseHistoryAttachmentsAndText(
    rawText: String,
    contentArray: JsonArray? = null,
): Pair<String, List<ChatAttachment>> {
    val attachments = mutableListOf<ChatAttachment>()
    val seenKeys = HashSet<String>()

    fun addUniqueAttachment(attachment: ChatAttachment) {
        val dedupeKey = "${attachment.kind}:${attachment.remotePath ?: attachment.localUri ?: attachment.refText ?: attachment.displayName}"
        if (seenKeys.add(dedupeKey)) {
            attachments.add(attachment)
        }
    }

    contentArray?.forEachIndexed { idx, part ->
        val obj = part as? JsonObject ?: return@forEachIndexed
        val partType = (obj["type"] as? JsonPrimitive)?.contentOrNull
        if (partType == "image_url" || partType == "input_image") {
            val imageUrlObj = obj["image_url"] as? JsonObject
            val rawUrl = (imageUrlObj?.get("url") as? JsonPrimitive)?.contentOrNull
                ?: (obj["url"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["path"] as? JsonPrimitive)?.contentOrNull
                ?: (obj["file_path"] as? JsonPrimitive)?.contentOrNull
            if (!rawUrl.isNullOrBlank()) {
                val cleaned = rawUrl.trim()
                val isInlineData = cleaned.startsWith("data:", ignoreCase = true)
                val name = if (isInlineData) {
                    "image-${idx + 1}.png"
                } else {
                    attachmentBaseName(cleaned, fallback = "image-${idx + 1}.png")
                }
                addUniqueAttachment(
                    ChatAttachment(
                        id = "hist-img-${attachments.size}",
                        displayName = name,
                        mimeType = guessMimeFromFileName(name, fallback = "image/png"),
                        kind = AttachmentKind.IMAGE,
                        localUri = cleaned.takeIf { isInlineData },
                        remotePath = cleaned.takeUnless { isInlineData },
                    ),
                )
            }
        }
    }

    var workingText = IMAGE_ATTACHED_MARKER_REGEX.replace(rawText) { match ->
        val path = match.groupValues[1].trim()
        if (path.isNotEmpty()) {
            val name = attachmentBaseName(path, fallback = "image.png")
            addUniqueAttachment(
                ChatAttachment(
                    id = "hist-img-${attachments.size}",
                    displayName = name,
                    mimeType = guessMimeFromFileName(name, fallback = "image/png"),
                    kind = AttachmentKind.IMAGE,
                    remotePath = path,
                ),
            )
        }
        ""
    }

    val cleanedLines = mutableListOf<String>()
    workingText.lines().forEach { line ->
        val matches = FILE_REF_TOKEN_REGEX.findAll(line).toList()
        matches.forEach { match ->
            val fullToken = match.value
            val quoted = match.groupValues[1]
            val cleanRefPath = stripOuterRefQuotes(quoted).trim()
            if (cleanRefPath.isNotEmpty()) {
                val name = attachmentBaseName(cleanRefPath, fallback = "attachment")
                addUniqueAttachment(
                    ChatAttachment(
                        id = "hist-file-${attachments.size}",
                        displayName = name,
                        mimeType = guessMimeFromFileName(name, fallback = "application/octet-stream"),
                        kind = AttachmentKind.FILE,
                        remotePath = cleanRefPath,
                        refText = fullToken,
                    ),
                )
            }
        }
        val lineWithoutPureFileRefs = FILE_REF_TOKEN_REGEX.replace(line, "").trim()
        if (matches.isEmpty() || lineWithoutPureFileRefs.isNotEmpty()) {
            cleanedLines.add(if (matches.isEmpty()) line else lineWithoutPureFileRefs)
        }
    }

    val finalText = cleanedLines.joinToString("\n").trim()
    return finalText to attachments
}

private fun stripOuterRefQuotes(value: String): String {
    if (value.length >= 2) {
        val first = value.first()
        val last = value.last()
        if ((first == '`' && last == '`') ||
            (first == '"' && last == '"') ||
            (first == '\'' && last == '\'')
        ) {
            return value.substring(1, value.length - 1)
        }
    }
    return value
}

fun attachmentBaseName(path: String, fallback: String): String {
    val clean = path.substringBefore('?').substringBefore('#').trimEnd('/', '\\')
    val lastSlash = clean.lastIndexOfAny(charArrayOf('/', '\\'))
    val base = if (lastSlash >= 0) clean.substring(lastSlash + 1) else clean
    return base.ifBlank { fallback }
}

fun guessMimeFromFileName(fileName: String, fallback: String): String {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "pdf" -> "application/pdf"
        "txt", "log", "md", "markdown" -> "text/plain"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "zip" -> "application/zip"
        "mp3", "wav", "ogg", "m4a", "flac" -> "audio/$ext"
        "mp4", "webm", "mov" -> "video/$ext"
        else -> fallback
    }
}
