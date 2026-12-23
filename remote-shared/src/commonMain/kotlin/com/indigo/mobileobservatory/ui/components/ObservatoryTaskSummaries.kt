package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.observatory_pause
import com.indigo.mobileobservatory.remote.shared.resources.observatory_resume
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sequence_frames_saved
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sequence_progress_frames
import com.indigo.mobileobservatory.remote.shared.resources.observatory_sequence_stop
import com.indigo.mobileobservatory.remote.shared.resources.observatory_solar_scan_status
import com.indigo.mobileobservatory.remote.shared.resources.observatory_solar_scan_stop
import com.indigo.mobileobservatory.ui.theme.ObservatoryTheme
import org.jetbrains.compose.resources.stringResource

@Composable
fun sequenceFrameProgress(done: Int, planned: Int?): String =
    if (planned == null) stringResource(Res.string.observatory_sequence_frames_saved, done)
    else stringResource(Res.string.observatory_sequence_progress_frames, done, planned)

/** Shared persistent task strip shown while a sequence runs outside its own page. */
@Composable
fun SequenceProgressStrip(
    title: String,
    detail: String,
    paused: Boolean,
    canResume: Boolean,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit
) {
    val dimens = ObservatoryTheme.dimens
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = dimens.controlHeight)
                .padding(horizontal = dimens.gapS),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dimens.gapXs)
        ) {
            TextButton(onClick = onOpen, modifier = Modifier.weight(1f)) {
                Column(horizontalAlignment = Alignment.Start) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (paused) {
                TextButton(onClick = onResume, enabled = canResume) {
                    Text(stringResource(Res.string.observatory_resume))
                }
            } else {
                TextButton(onClick = onPause) {
                    Text(stringResource(Res.string.observatory_pause))
                }
            }
            TextButton(onClick = onStop) {
                Text(stringResource(Res.string.observatory_sequence_stop))
            }
        }
    }
}

/** Shared persistent task strip shown while a solar line scan runs outside its page. */
@Composable
fun SolarScanProgressStrip(
    currentLeg: Int,
    totalLegs: Int,
    onOpen: () -> Unit,
    onStop: () -> Unit
) {
    val dimens = ObservatoryTheme.dimens
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = dimens.controlHeight)
                .padding(horizontal = dimens.gapS),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onOpen) {
                Text(
                    stringResource(
                        Res.string.observatory_solar_scan_status,
                        currentLeg.coerceAtLeast(1),
                        totalLegs.coerceAtLeast(1)
                    )
                )
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onStop) {
                Text(stringResource(Res.string.observatory_solar_scan_stop))
            }
        }
    }
}
