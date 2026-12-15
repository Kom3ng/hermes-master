package moe.okay.hermes_master.core.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.okay.hermes_master.core.model.AttachmentKind
import moe.okay.hermes_master.core.model.ComposerAttachment
import moe.okay.hermes_master.core.model.OutgoingAttachmentPayload
import moe.okay.hermes_master.core.model.formatAttachmentSize
import moe.okay.hermes_master.core.model.guessMimeFromFileName
import moe.okay.hermes_master.core.model.sniffRasterImageMime

object AttachmentBitmapCache {
    private val cache = LruCache<String, Bitmap>(24)

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

object AttachmentReader {
    const val MAX_ATTACHMENTS_PER_MESSAGE = 10
    const val MAX_UPLOAD_BYTES = 12 * 1024 * 1024L
    const val MAX_IMAGE_DIMENSION_PX = 2048

    private val NON_RASTER_IMAGE_MIMES = setOf("image/svg+xml", "image/x-icon", "image/vnd.microsoft.icon")

    suspend fun inspectUri(context: Context, uri: Uri): Result<ComposerAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            var displayName: String? = null
            var reportedSize = -1L

            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx)
                        }
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }

            val resolvedName = displayName
                ?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "attachment"

            val rawMime = resolver.getType(uri)?.takeIf { it.isNotBlank() }
                ?: guessMimeFromFileName(resolvedName, fallback = "application/octet-stream")
            val normalizedMime = rawMime.lowercase()
            val isImage = normalizedMime.startsWith("image/") && normalizedMime !in NON_RASTER_IMAGE_MIMES

            if (!isImage && reportedSize > MAX_UPLOAD_BYTES) {
                throw IllegalArgumentException(
                    "$resolvedName (${formatAttachmentSize(reportedSize)}) exceeds the ${formatAttachmentSize(MAX_UPLOAD_BYTES)} limit",
                )
            }

            ComposerAttachment(
                id = "att-${UUID.randomUUID()}",
                uriString = uri.toString(),
                displayName = resolvedName,
                mimeType = rawMime,
                kind = if (isImage) AttachmentKind.IMAGE else AttachmentKind.FILE,
                sizeBytes = reportedSize.coerceAtLeast(0L),
            )
        }
    }

    suspend fun readPayload(context: Context, attachment: ComposerAttachment): Result<OutgoingAttachmentPayload> =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(attachment.uriString)
                when (attachment.kind) {
                    AttachmentKind.FILE -> {
                        val rawBytes = readBoundedBytes(context, uri, MAX_UPLOAD_BYTES, attachment.displayName)
                        OutgoingAttachmentPayload(
                            id = attachment.id,
                            displayName = attachment.displayName,
                            mimeType = attachment.mimeType.ifBlank { "application/octet-stream" },
                            kind = AttachmentKind.FILE,
                            bytes = rawBytes,
                            localUri = attachment.uriString,
                        )
                    }

                    AttachmentKind.IMAGE -> {
                        val rawBytes = readUpToLimitOrNull(context, uri, MAX_UPLOAD_BYTES)
                        val sniffed = rawBytes?.let(::sniffRasterImageMime)
                        if (rawBytes != null && sniffed != null) {
                            OutgoingAttachmentPayload(
                                id = attachment.id,
                                displayName = attachment.displayName,
                                mimeType = sniffed,
                                kind = AttachmentKind.IMAGE,
                                bytes = rawBytes,
                                localUri = attachment.uriString,
                            )
                        } else {
                            val jpegBytes = normalizeImageToJpeg(context, uri)
                            if (jpegBytes.size > MAX_UPLOAD_BYTES) {
                                throw IllegalArgumentException(
                                    "${attachment.displayName} exceeds ${formatAttachmentSize(MAX_UPLOAD_BYTES)} after compression",
                                )
                            }
                            OutgoingAttachmentPayload(
                                id = attachment.id,
                                displayName = replaceExtensionWithJpg(attachment.displayName),
                                mimeType = "image/jpeg",
                                kind = AttachmentKind.IMAGE,
                                bytes = jpegBytes,
                                localUri = attachment.uriString,
                            )
                        }
                    }
                }
            }
        }

    suspend fun decodeLocalThumbnail(
        context: Context,
        uriString: String,
        maxSidePx: Int = 256,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val cacheKey = "local:$uriString@$maxSidePx"
        AttachmentBitmapCache.get(cacheKey)?.let { return@withContext it }

        val decoded = runCatching {
            if (uriString.startsWith("data:", ignoreCase = true)) {
                val base64Part = uriString.substringAfter(";base64,", "")
                if (base64Part.isNotEmpty()) {
                    val bytes = java.util.Base64.getDecoder().decode(base64Part)
                    decodeSampledBitmapFromBytes(bytes, maxSidePx)
                } else {
                    null
                }
            } else {
                val uri = Uri.parse(uriString)
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val width = info.size.width.coerceAtLeast(1)
                    val height = info.size.height.coerceAtLeast(1)
                    val largest = max(width, height)
                    if (largest > maxSidePx) {
                        val scale = maxSidePx.toFloat() / largest.toFloat()
                        decoder.setTargetSize(
                            (width * scale).roundToInt().coerceAtLeast(1),
                            (height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }
        }.getOrNull()

        if (decoded != null) {
            AttachmentBitmapCache.put(cacheKey, decoded)
        }
        decoded
    }

    suspend fun decodeSampledBitmapFromBytes(bytes: ByteArray, maxSidePx: Int = 1024): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val largest = max(bounds.outWidth, bounds.outHeight)
                var sampleSize = 1
                while (largest / sampleSize > maxSidePx && sampleSize < 32) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }.getOrNull()
        }

    private fun readBoundedBytes(context: Context, uri: Uri, maxBytes: Long, displayName: String): ByteArray {
        val stream = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Unable to open $displayName")
        return stream.use { input ->
            val buffer = ByteArray(16 * 1024)
            val out = ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IllegalArgumentException(
                        "$displayName exceeds the ${formatAttachmentSize(maxBytes)} upload limit",
                    )
                }
                out.write(buffer, 0, read)
            }
            val result = out.toByteArray()
            if (result.isEmpty()) {
                throw IllegalArgumentException("$displayName is empty")
            }
            result
        }
    }

    private fun readUpToLimitOrNull(context: Context, uri: Uri, maxBytes: Long): ByteArray? {
        val stream = context.contentResolver.openInputStream(uri) ?: return null
        return stream.use { input ->
            val buffer = ByteArray(16 * 1024)
            val out = ByteArrayOutputStream()
            var total = 0L
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    return@use null
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }
    }

    private fun normalizeImageToJpeg(context: Context, uri: Uri): ByteArray {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val width = info.size.width.coerceAtLeast(1)
            val height = info.size.height.coerceAtLeast(1)
            val largest = max(width, height)
            if (largest > MAX_IMAGE_DIMENSION_PX) {
                val scale = MAX_IMAGE_DIMENSION_PX.toFloat() / largest.toFloat()
                decoder.setTargetSize(
                    (width * scale).roundToInt().coerceAtLeast(1),
                    (height * scale).roundToInt().coerceAtLeast(1),
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
            for (quality in intArrayOf(88, 75, 60)) {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                if (bytes.size <= MAX_UPLOAD_BYTES || quality == 60) {
                    return bytes
                }
            }
            return ByteArray(0)
        } finally {
            bitmap.recycle()
        }
    }

    private fun replaceExtensionWithJpg(displayName: String): String {
        val dot = displayName.lastIndexOf('.')
        val stem = if (dot > 0) displayName.substring(0, dot) else displayName
        return "$stem.jpg"
    }
}
