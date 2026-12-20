package com.indigo.mobileobservatory.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.*
import com.indigo.mobileobservatory.ui.components.formatDecimal
import com.indigo.mobileobservatory.ui.model.ObservatoryTargetUi
import org.jetbrains.compose.resources.stringResource

data class StarMapSearchItem(
    val id: String,
    val title: String,
    val detail: String = ""
)

fun searchStarMapTargets(
    targets: List<ObservatoryTargetUi>,
    query: String
): List<ObservatoryTargetUi> {
    val needle = query.filterNot { it.isWhitespace() }.lowercase()
    if (needle.isEmpty()) return emptyList()
    return targets.filter { target ->
        sequenceOf(target.id, target.name, target.type)
            .plus(target.aliases.asSequence())
            .any { value ->
                value.filterNot { it.isWhitespace() }.lowercase().contains(needle)
            }
    }.sortedWith(
        compareBy<ObservatoryTargetUi> { target ->
            val id = target.id.filterNot { it.isWhitespace() }.lowercase()
            !id.contains(needle)
        }.thenBy { it.name.lowercase() }
    ).take(40)
}

fun ObservatoryTargetUi.toStarMapSearchItem(): StarMapSearchItem = StarMapSearchItem(
    id = id,
    title = if (type.equals("Solar system", ignoreCase = true)) name else "$id · $name",
    detail = listOfNotNull(
        type.takeIf(String::isNotBlank),
        magnitude?.let { "${formatDecimal(it, 1)} mag" }
    ).joinToString(" · ")
)

/** Shared star-map search dialog used by the native page and remote clients. */
@Composable
fun StarMapSearchDialog(
    query: String,
    onQueryChange: (String) -> Unit,
    results: List<StarMapSearchItem>,
    onSelect: (StarMapSearchItem) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("star-map-search-dialog"),
        title = { Text(stringResource(Res.string.star_map_search)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth().testTag("star-map-search-field"),
                    singleLine = true,
                    label = { Text(stringResource(Res.string.star_map_search_hint)) }
                )
                if (results.isEmpty()) {
                    Text(
                        stringResource(Res.string.star_map_search_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .testTag("star-map-search-results"),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(results, key = { it.id }) { item ->
                            TextButton(
                                onClick = { onSelect(item) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("star-map-search-result-${item.id}")
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.Start
                                ) {
                                    Text(
                                        item.title,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (item.detail.isNotBlank()) {
                                        Text(
                                            item.detail,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        }
    )
}
