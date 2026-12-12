package moe.okay.hermes_master.core.storage

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class CustomFontImportFailure {
    UNREADABLE,
    FILE_TOO_LARGE,
    INVALID_FONT_FORMAT,
}

sealed interface CustomFontImportResult {
    data class Success(
        val filePath: String,
        val displayName: String,
    ) : CustomFontImportResult

    data class Failure(
        val reason: CustomFontImportFailure,
    ) : CustomFontImportResult
}

/**
 * Validates and persists user-imported TrueType/OpenType font files inside app-private storage.
 */
object CustomFontStorage {
    const val MAX_FONT_BYTES: Long = 24L * 1024L * 1024L
    private const val CUSTOM_FONTS_DIR = "custom_fonts"

    private val TTF_HEADER = byteArrayOf(0x00, 0x01, 0x00, 0x00)
    private val APPLE_TTF_HEADER = byteArrayOf('t'.code.toByte(), 'r'.code.toByte(), 'u'.code.toByte(), 'e'.code.toByte())
    private val OTF_HEADER = byteArrayOf('O'.code.toByte(), 'T'.code.toByte(), 'T'.code.toByte(), 'O'.code.toByte())
    private val TTC_HEADER = byteArrayOf('t'.code.toByte(), 't'.code.toByte(), 'c'.code.toByte(), 'f'.code.toByte())

    /**
     * Checks the 4-byte SFNT/TrueType/OpenType magic signature of a candidate font file.
     */
    fun isSupportedFontHeader(header: ByteArray): Boolean {
        if (header.size < 4) return false
        return matchesMagic(header, TTF_HEADER) ||
            matchesMagic(header, APPLE_TTF_HEADER) ||
            matchesMagic(header, OTF_HEADER) ||
            matchesMagic(header, TTC_HEADER)
    }

    /**
     * Derives a concise, user-readable font name from a SAF document display name or file path.
     */
    fun sanitizeFontDisplayName(rawName: String?): String {
        val baseName = rawName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        if (baseName.isEmpty()) return "Custom Font"

        val stripped = baseName.replace(
            Regex("\\.(ttf|otf|ttc)$", RegexOption.IGNORE_CASE),
            "",
        ).trim()
        return stripped.ifEmpty { "Custom Font" }
    }

    suspend fun importFontFromUri(
        context: Context,
        uri: Uri,
    ): CustomFontImportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var rawDisplayName: String? = null
        var reportedSize: Long? = null

        try {
            resolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        rawDisplayName = cursor.getString(nameIdx)
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        reportedSize = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to URI segment and streaming byte limit if provider omits metadata columns.
        }

        if ((reportedSize ?: -1L) > MAX_FONT_BYTES) {
            return@withContext CustomFontImportResult.Failure(CustomFontImportFailure.FILE_TOO_LARGE)
        }

        val fontsDir = File(context.filesDir, CUSTOM_FONTS_DIR).apply { mkdirs() }
        val ext = when {
            rawDisplayName?.endsWith(".otf", ignoreCase = true) == true -> "otf"
            rawDisplayName?.endsWith(".ttc", ignoreCase = true) == true -> "ttc"
            else -> "ttf"
        }
        val dest = File(fontsDir, "custom_code_${UUID.randomUUID().toString().take(8)}.$ext")

        try {
            val input = resolver.openInputStream(uri)
                ?: return@withContext CustomFontImportResult.Failure(CustomFontImportFailure.UNREADABLE)

            val headerBuffer = ByteArray(4)
            var headerLen = 0
            var totalBytes = 0L

            input.use { stream ->
                FileOutputStream(dest).use { out ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        if (headerLen < 4) {
                            val toCopy = minOf(4 - headerLen, read)
                            System.arraycopy(buffer, 0, headerBuffer, headerLen, toCopy)
                            headerLen += toCopy
                        }
                        totalBytes += read
                        if (totalBytes > MAX_FONT_BYTES) {
                            dest.delete()
                            return@withContext CustomFontImportResult.Failure(CustomFontImportFailure.FILE_TOO_LARGE)
                        }
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }

            if (totalBytes == 0L || !isSupportedFontHeader(headerBuffer.copyOf(headerLen))) {
                dest.delete()
                return@withContext CustomFontImportResult.Failure(CustomFontImportFailure.INVALID_FONT_FORMAT)
            }

            val parsedTypeface = runCatching { Typeface.createFromFile(dest) }.getOrNull()
            if (parsedTypeface == null) {
                dest.delete()
                return@withContext CustomFontImportResult.Failure(CustomFontImportFailure.INVALID_FONT_FORMAT)
            }

            // Clean up any older imported font files once the replacement is verified.
            fontsDir.listFiles()?.forEach { candidate ->
                if (candidate.absolutePath != dest.absolutePath) {
                    candidate.delete()
                }
            }

            CustomFontImportResult.Success(
                filePath = dest.absolutePath,
                displayName = sanitizeFontDisplayName(rawDisplayName ?: uri.lastPathSegment),
            )
        } catch (_: SecurityException) {
            dest.delete()
            CustomFontImportResult.Failure(CustomFontImportFailure.UNREADABLE)
        } catch (_: Exception) {
            dest.delete()
            CustomFontImportResult.Failure(CustomFontImportFailure.UNREADABLE)
        }
    }

    fun deleteCustomFontFile(context: Context, filePath: String?) {
        if (filePath.isNullOrBlank()) return
        try {
            val fontsDir = File(context.filesDir, CUSTOM_FONTS_DIR).canonicalFile
            val target = File(filePath).canonicalFile
            if (target.parentFile == fontsDir && target.exists()) {
                target.delete()
            }
        } catch (_: Exception) {
            // Ignore canonicalization or cleanup errors for stale paths.
        }
    }

    private fun matchesMagic(header: ByteArray, magic: ByteArray): Boolean =
        header.size >= magic.size &&
            header[0] == magic[0] &&
            header[1] == magic[1] &&
            header[2] == magic[2] &&
            header[3] == magic[3]
}
