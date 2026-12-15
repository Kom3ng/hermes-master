package moe.okay.hermes_master.feature.chat.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import moe.okay.hermes_master.R
import moe.okay.hermes_master.core.designsystem.icon.HermesIcons
import moe.okay.hermes_master.core.model.AttachmentKind
import moe.okay.hermes_master.core.model.ChatAttachment
import moe.okay.hermes_master.core.model.ComposerAttachment
import moe.okay.hermes_master.core.model.formatAttachmentSize
import moe.okay.hermes_master.core.storage.AttachmentBitmapCache
import moe.okay.hermes_master.core.storage.AttachmentReader

@Composable
fun ComposerAttachmentStrip(
    attachments: List<ComposerAttachment>,
    isUploading: Boolean,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(attachments, key = { it.id }) { item ->
            when (item.kind) {
                AttachmentKind.IMAGE -> ComposerImageAttachmentTile(
                    item = item,
                    isUploading = isUploading,
                    onRemove = { onRemove(item.id) },
                )

                AttachmentKind.FILE -> ComposerFileAttachmentChip(
                    item = item,
                    isUploading = isUploading,
                    onRemove = { onRemove(item.id) },
                )
            }
        }
    }
}

@Composable
private fun ComposerImageAttachmentTile(
    item: ComposerAttachment,
    isUploading: Boolean,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, item.uriString) {
        value = AttachmentReader.decodeLocalThumbnail(context, item.uriString, maxSidePx = 256)
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.size(width = 88.dp, height = 84.dp),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = HermesIcons.Image,
                    contentDescription = item.displayName,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(28.dp)
                        .align(Alignment.Center),
                )
            }

            if (item.sizeBytes > 0L) {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall,
                    color = Color.Black.copy(alpha = 0.62f),
                    contentColor = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(4.dp),
                ) {
                    Text(
                        text = formatAttachmentSize(item.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }

            if (isUploading) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                        .semantics { }
                        .clickable(
                            onClickLabel = stringResource(R.string.attach_remove_a11y, item.displayName),
                            onClick = onRemove,
                        ),
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.68f),
                        contentColor = Color.White,
                        modifier = Modifier
                            .padding(4.dp)
                            .size(22.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = HermesIcons.Close,
                                contentDescription = stringResource(R.string.attach_remove_a11y, item.displayName),
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerFileAttachmentChip(
    item: ComposerAttachment,
    isUploading: Boolean,
    onRemove: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .defaultMinSize(minHeight = 56.dp)
            .widthIn(min = 148.dp, max = 230.dp),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = attachmentFileIcon(item.mimeType, item.displayName),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.sizeBytes > 0L) {
                    Text(
                        text = formatAttachmentSize(item.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            if (isUploading) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .size(18.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                IconButton(
                    onClick = onRemove,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = HermesIcons.Close,
                        contentDescription = stringResource(R.string.attach_remove_a11y, item.displayName),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MessageAttachmentsStrip(
    attachments: List<ChatAttachment>,
    onLoadRemoteMedia: suspend (String) -> ByteArray?,
    onImageClick: (ChatAttachment, Bitmap?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val images = attachments.filter { it.kind == AttachmentKind.IMAGE }
    val files = attachments.filter { it.kind == AttachmentKind.FILE }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (images.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                images.forEach { image ->
                    MessageImageThumbnail(
                        attachment = image,
                        onLoadRemoteMedia = onLoadRemoteMedia,
                        onClick = { bmp -> onImageClick(image, bmp) },
                    )
                }
            }
        }

        if (files.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                files.forEach { file ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = attachmentFileIcon(file.mimeType, file.displayName),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Column {
                                Text(
                                    text = file.displayName,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = file.sizeBytes?.takeIf { it > 0L }?.let(::formatAttachmentSize)
                                    ?: file.remotePath
                                if (!subtitle.isNullOrBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private sealed interface RemoteBitmapState {
    data object Loading : RemoteBitmapState
    data class Loaded(val bitmap: Bitmap) : RemoteBitmapState
    data object Unavailable : RemoteBitmapState
}

@Composable
private fun MessageImageThumbnail(
    attachment: ChatAttachment,
    onLoadRemoteMedia: suspend (String) -> ByteArray?,
    onClick: (Bitmap?) -> Unit,
) {
    val context = LocalContext.current
    val loadState by produceState<RemoteBitmapState>(
        initialValue = RemoteBitmapState.Loading,
        attachment.localUri,
        attachment.remotePath,
    ) {
        val local = attachment.localUri
        if (!local.isNullOrBlank()) {
            val decoded = AttachmentReader.decodeLocalThumbnail(context, local, maxSidePx = 640)
            if (decoded != null) {
                value = RemoteBitmapState.Loaded(decoded)
                return@produceState
            }
        }
        val remote = attachment.remotePath
        if (!remote.isNullOrBlank()) {
            val cacheKey = "remote:$remote"
            AttachmentBitmapCache.get(cacheKey)?.let {
                value = RemoteBitmapState.Loaded(it)
                return@produceState
            }
            val bytes = runCatching { onLoadRemoteMedia(remote) }.getOrNull()
            if (bytes != null) {
                val decoded = AttachmentReader.decodeSampledBitmapFromBytes(bytes, maxSidePx = 1024)
                if (decoded != null) {
                    AttachmentBitmapCache.put(cacheKey, decoded)
                    value = RemoteBitmapState.Loaded(decoded)
                    return@produceState
                }
            }
        }
        value = RemoteBitmapState.Unavailable
    }

    val loadedBitmap = (loadState as? RemoteBitmapState.Loaded)?.bitmap
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .size(144.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = loadedBitmap != null) {
                onClick(loadedBitmap)
            },
    ) {
        when (val state = loadState) {
            is RemoteBitmapState.Loaded -> {
                Image(
                    bitmap = state.bitmap.asImageBitmap(),
                    contentDescription = attachment.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            RemoteBitmapState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }

            RemoteBitmapState.Unavailable -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = HermesIcons.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                    Text(
                        text = attachment.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun ImagePreviewDialog(
    attachment: ChatAttachment,
    initialBitmap: Bitmap?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val fullBitmap by produceState<Bitmap?>(initialValue = initialBitmap, attachment.localUri) {
        val local = attachment.localUri
        if (!local.isNullOrBlank()) {
            AttachmentReader.decodeLocalThumbnail(context, local, maxSidePx = 2048)?.let {
                value = it
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(onClick = onDismiss),
        ) {
            val bmp = fullBitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = attachment.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 64.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = attachment.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = Color.White.copy(alpha = 0.16f),
                        contentColor = Color.White,
                    ),
                ) {
                    Icon(
                        imageVector = HermesIcons.Close,
                        contentDescription = stringResource(R.string.attach_preview_close),
                    )
                }
            }
        }
    }
}

private fun attachmentFileIcon(mimeType: String, displayName: String): ImageVector {
    val lowerMime = mimeType.lowercase()
    val lowerName = displayName.lowercase()
    return when {
        lowerMime == "application/pdf" || lowerName.endsWith(".pdf") -> HermesIcons.PictureAsPdf
        lowerMime.startsWith("audio/") -> HermesIcons.AudioFile
        lowerMime.contains("zip") ||
            lowerMime.contains("tar") ||
            lowerMime.contains("gzip") ||
            lowerName.endsWith(".zip") ||
            lowerName.endsWith(".tar.gz") -> HermesIcons.FolderZip
        lowerMime.startsWith("text/") ||
            lowerMime.contains("json") ||
            lowerName.endsWith(".md") ||
            lowerName.endsWith(".kt") ||
            lowerName.endsWith(".py") -> HermesIcons.Document
        else -> HermesIcons.Document
    }
}
