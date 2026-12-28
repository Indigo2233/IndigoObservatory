package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_forward
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_frame_counter
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_next_frame
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_pause
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_play
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_prev_frame
import com.indigo.mobileobservatory.remote.shared.resources.media_parity_rewind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Shared media surface, frame slider and transport.
 * The parent must provide a bounded height through [modifier].
 */
@Composable
fun ObservatoryMediaPlayer(
    image: ImageBitmap?,
    imageDescription: String,
    frameIndex: Int,
    frameCount: Int,
    playing: Boolean,
    canPlay: Boolean,
    loading: Boolean,
    error: String?,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    subtitle: String? = null,
    placeholder: (@Composable () -> Unit)? = null,
    onImageClick: (() -> Unit)? = null,
    imageContent: (@Composable (Modifier) -> Unit)? = null,
    imageTestTag: String = "media-player-image",
    playerTestTag: String = "observatory-media-player"
) {
    val safeCount = frameCount.coerceAtLeast(1)
    val safeIndex = frameIndex.coerceIn(0, safeCount - 1)
    Column(
        modifier = modifier.background(Color.Black).testTag(playerTestTag),
        verticalArrangement = Arrangement.Top
    ) {
        header?.invoke()
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(onImageClick?.let { Modifier.clickable(onClick = it) } ?: Modifier),
            contentAlignment = Alignment.Center
        ) {
            when {
                image != null -> if (imageContent != null) {
                    Box(Modifier.fillMaxSize().testTag(imageTestTag)) {
                        imageContent(Modifier.fillMaxSize())
                    }
                } else {
                    Image(
                        bitmap = image,
                        contentDescription = imageDescription,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().testTag(imageTestTag)
                    )
                }
                error != null -> Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(12.dp)
                )
                loading -> CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(30.dp)
                )
                placeholder != null -> placeholder?.invoke()
            }
        }
        if (safeCount > 1) {
            MediaFrameControls(
                frameIndex = safeIndex,
                frameCount = safeCount,
                playing = playing,
                canPlay = canPlay,
                onTogglePlay = onTogglePlay,
                onSeek = onSeek,
                onStep = onStep,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun MediaFrameControls(
    frameIndex: Int,
    frameCount: Int,
    playing: Boolean,
    canPlay: Boolean,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val lastIndex = (frameCount - 1).coerceAtLeast(1)
    var dragging by remember { mutableStateOf(false) }
    var sliderValue by remember { mutableFloatStateOf(frameIndex.toFloat()) }
    // pointerInput and Slider handlers survive recompositions; always call the latest lambdas.
    val currentOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentOnStep by rememberUpdatedState(onStep)
    LaunchedEffect(frameIndex) {
        if (!dragging) sliderValue = frameIndex.toFloat()
    }
    Column(
        modifier = modifier
            .background(Color(0xCC000000))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Slider(
            value = sliderValue.coerceIn(0f, (frameCount - 1).toFloat()),
            onValueChange = { value ->
                dragging = true
                sliderValue = value
            },
            onValueChangeFinished = {
                dragging = false
                currentOnSeek(sliderValue.roundToInt().coerceIn(0, frameCount - 1))
            },
            valueRange = 0f..lastIndex.toFloat(),
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .testTag("media-player-slider"),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = Color.White.copy(alpha = 0.3f)
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RepeatableMediaButton(
                    icon = Icons.Default.FastRewind,
                    description = stringResource(Res.string.media_parity_rewind),
                    onClick = { currentOnStep(-20) },
                    enabled = frameCount > 1,
                    testTag = "media-player-rewind"
                )
                RepeatableMediaButton(
                    icon = Icons.Default.SkipPrevious,
                    description = stringResource(Res.string.media_parity_prev_frame),
                    onClick = { currentOnStep(-1) },
                    enabled = frameCount > 1,
                    testTag = "media-player-prev"
                )
                IconButton(
                    onClick = { currentOnTogglePlay() },
                    enabled = canPlay,
                    modifier = Modifier.size(44.dp).testTag("media-player-play")
                ) {
                    Icon(
                        imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(
                            if (playing) Res.string.media_parity_pause else Res.string.media_parity_play
                        ),
                        tint = if (canPlay) Color.White else Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(28.dp)
                    )
                }
                RepeatableMediaButton(
                    icon = Icons.Default.SkipNext,
                    description = stringResource(Res.string.media_parity_next_frame),
                    onClick = { currentOnStep(1) },
                    enabled = frameCount > 1,
                    testTag = "media-player-next"
                )
                RepeatableMediaButton(
                    icon = Icons.Default.FastForward,
                    description = stringResource(Res.string.media_parity_forward),
                    onClick = { currentOnStep(20) },
                    enabled = frameCount > 1,
                    testTag = "media-player-forward"
                )
            }
            Text(
                text = stringResource(Res.string.media_parity_frame_counter, frameIndex + 1, frameCount),
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("media-player-counter")
            )
        }
    }
}

@Composable
private fun RepeatableMediaButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 20.dp
) {
    val scope = rememberCoroutineScope()
    var repeatJob by remember { mutableStateOf<Job?>(null) }
    // The pointerInput coroutine is kept for the key's lifetime, so its press and
    // repeat loop must read the current click callback and enabled state.
    val currentOnClick by rememberUpdatedState(onClick)
    val currentEnabled by rememberUpdatedState(enabled)
    Box(
        modifier = modifier
            .size(size)
            .testTag(testTag)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        if (currentEnabled) {
                            currentOnClick()
                            repeatJob?.cancel()
                            repeatJob = scope.launch {
                                delay(300)
                                while (true) {
                                    if (!currentEnabled) break
                                    currentOnClick()
                                    delay(33)
                                }
                            }
                        }
                        try {
                            tryAwaitRelease()
                        } finally {
                            repeatJob?.cancel()
                            repeatJob = null
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
            modifier = Modifier.size(iconSize)
        )
    }
}
