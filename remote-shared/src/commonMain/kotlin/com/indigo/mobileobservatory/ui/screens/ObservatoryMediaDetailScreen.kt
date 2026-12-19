package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryActionButton
import com.indigo.mobileobservatory.ui.components.ObservatoryButtonTone
import com.indigo.mobileobservatory.ui.components.ObservatoryCard
import com.indigo.mobileobservatory.ui.components.ObservatoryItemLine
import com.indigo.mobileobservatory.ui.components.ObservatorySubpageHeader
import com.indigo.mobileobservatory.ui.model.ObservatoryActions
import com.indigo.mobileobservatory.ui.model.ObservatoryMediaItem
import com.indigo.mobileobservatory.ui.model.ObservatorySessionUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun ObservatoryMediaDetailScreen(
    state: ObservatorySessionUi,
    item: ObservatoryMediaItem,
    actions: ObservatoryActions,
    modifier: Modifier = Modifier,
    onOpenFullscreen: (ImageBitmap) -> Unit = {},
    contentSlot: (@Composable (Modifier) -> Unit)? = null
) {
    LaunchedEffect(item.id) {
        actions.media.preview(item)
    }
    val preview = state.mediaPreview?.takeIf { it.itemId == item.id }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ObservatorySubpageHeader(
            title = item.name,
            onBack = actions.navigation::closePage
        )
        val previewModifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
        if (contentSlot != null) {
            contentSlot(previewModifier)
        } else if (preview?.bitmap != null) {
            Box(
                modifier = previewModifier
                    .background(Color.Black)
                    .clickable { preview.bitmap?.let(onOpenFullscreen) }
                    .testTag("media-preview-image")
            ) {
                Image(
                    bitmap = preview.bitmap,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            Box(
                modifier = previewModifier
                    .background(Color.Black)
                    .testTag("media-preview-placeholder")
            ) {
                if (preview?.loading == true) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.InsertDriveFile,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            preview?.error ?: stringResource(Res.string.observatory_media_preview_unavailable),
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
        ObservatoryCard(title = item.name) {
            ObservatoryItemLine(
                stringResource(Res.string.observatory_media_title),
                "${item.kind.uppercase().ifBlank { "FILE" }} · ${formatMediaDetailSize(item.sizeBytes)}"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (state.media.canDownload) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_media_download),
                        onClick = { actions.media.download(item) },
                        enabled = state.canControl,
                        tone = ObservatoryButtonTone.PRIMARY,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (state.media.canPlateSolve) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_media_plate_solve),
                        onClick = { actions.media.plateSolve(item) },
                        enabled = state.canControl,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                if (state.media.canShare) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_media_share),
                        onClick = { actions.media.share(item) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (state.media.canEdit) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_media_edit),
                        onClick = { actions.media.edit(item) },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (state.media.canPostStack) {
                    ObservatoryActionButton(
                        text = stringResource(Res.string.observatory_media_post_stack),
                        onClick = { actions.media.postStack(item) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (state.canControl) {
                ObservatoryActionButton(
                    text = stringResource(Res.string.observatory_media_move_trash),
                    onClick = { actions.media.moveToTrash(item) },
                    enabled = state.canControl,
                    tone = ObservatoryButtonTone.DANGER,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatMediaDetailSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "${formatOne(bytes / 1_073_741_824.0)} GB"
    bytes >= 1_048_576L -> "${formatOne(bytes / 1_048_576.0)} MB"
    bytes >= 1024L -> "${formatOne(bytes / 1024.0)} KB"
    else -> "$bytes B"
}

private fun formatOne(value: Double): String {
    val rounded = kotlin.math.round(value * 10.0) / 10.0
    val text = rounded.toString()
    return if (text.contains('.')) text else "$text.0"
}

