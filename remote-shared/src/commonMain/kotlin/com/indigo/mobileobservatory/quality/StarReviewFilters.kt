package com.indigo.mobileobservatory.quality

import com.indigo.mobileobservatory.ui.components.WorkspaceMenu
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.ObservatoryBackButton
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun reviewStatus(status: String, fallback: String? = null): String = when (status) {
    "valid" -> stringResource(Res.string.star_review_valid)
    "few" -> stringResource(Res.string.seq_history_few)
    "incomparable" -> stringResource(Res.string.star_review_incomparable)
    "pending" -> stringResource(Res.string.seq_history_pending)
    "unmeasured" -> stringResource(Res.string.seq_history_unmeasured)
    "legacy" -> stringResource(Res.string.seq_history_legacy)
    "simulated" -> stringResource(Res.string.seq_history_simulated)
    "timeout" -> stringResource(Res.string.seq_history_timeout)
    "cancelled" -> stringResource(Res.string.seq_history_cancelled)
    "failed" -> stringResource(Res.string.seq_history_failed)
    "unsupported" -> stringResource(Res.string.seq_history_unsupported)
    else -> fallback ?: stringResource(Res.string.star_review_unknown)
}

@Composable
internal fun reviewSortName(sort: String) = when (sort) {
    "hfr" -> "HFR"
    "fwhm" -> "FWHM"
    "eccentricity" -> stringResource(Res.string.star_review_eccentricity)
    "stars" -> stringResource(Res.string.star_review_stars)
    else -> stringResource(Res.string.star_review_capture)
}

@Composable
private fun filterLabel(field: String) = stringResource(when (field) {
    "group" -> Res.string.star_review_group
    "night" -> Res.string.star_review_night
    "filter" -> Res.string.star_review_filter
    "camera" -> Res.string.star_review_camera
    "exposure" -> Res.string.star_review_exposure
    "bin" -> Res.string.star_review_bin
    else -> Res.string.star_review_status
})

@Composable
private fun optionLabel(field: String, option: ReviewOption?) = when {
    option == null -> stringResource(Res.string.star_review_all)
    field == "status" -> reviewStatus(option.id, option.label)
    option.label.isBlank() -> stringResource(Res.string.star_review_unknown)
    else -> option.label
}

private val filterSaver = listSaver<Map<String, String>, String>(
    save = { applied -> reviewFields.map { applied[it].orEmpty() } },
    restore = { stored -> reviewFields.zip(stored).filter { it.second.isNotEmpty() }.toMap() }
)

/** Edit locally. A single Apply requests one page, even when several facets change. */
@Composable
internal fun StarReviewFilters(
    query: ReviewQuery,
    options: Map<String, List<ReviewOption>>,
    back: () -> Unit,
    apply: (ReviewQuery) -> Unit
) {
    var draft by rememberSaveable(stateSaver = filterSaver) { mutableStateOf(query.filters) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ObservatoryBackButton(back, Modifier.testTag("review-filter-back"))
            Text(
                stringResource(Res.string.star_review_filters),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            InspectionAction(
                onClick = { apply(query.copy(filters = draft)) },
                modifier = Modifier.testTag("review-apply")
            ) { Text(stringResource(Res.string.observatory_apply)) }
        }
        LazyColumn(Modifier.fillMaxWidth().testTag("review-filter-list")) {
            item {
                InspectionAction(
                    onClick = { draft = emptyMap() },
                    enabled = draft.isNotEmpty(),
                    modifier = Modifier.testTag("review-reset")
                ) { Text(stringResource(Res.string.star_review_reset)) }
            }
            items(reviewFields, key = { it }) { field ->
                val choices = options[field].orEmpty()
                val current = draft[field]
                var menu by remember { mutableStateOf(false) }
                Box {
                    Column(
                        Modifier.fillMaxWidth().testTag("review-filter-$field")
                            .clickable(enabled = choices.isNotEmpty() || current != null) { menu = true }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(filterLabel(field), style = MaterialTheme.typography.labelMedium)
                        val option = choices.firstOrNull { it.id == current }
                        Text(
                            if (current != null && option == null) stringResource(Res.string.star_review_unknown)
                            else optionLabel(field, option),
                            color = if (current == null) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    WorkspaceMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.star_review_all)) },
                            onClick = { draft = draft - field; menu = false },
                            modifier = Modifier.semantics { selected = current == null }
                        )
                        choices.forEachIndexed { index, option ->
                            DropdownMenuItem(
                                text = { Text(optionLabel(field, option)) },
                                onClick = { draft = draft + (field to option.id); menu = false },
                                modifier = Modifier.testTag("review-option-$field-$index")
                                    .semantics { selected = current == option.id }
                            )
                        }
                    }
                }
            }
        }
    }
}
