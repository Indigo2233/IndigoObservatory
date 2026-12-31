package com.indigo.mobileobservatory.quality

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** The dark theme's primary is a filled button background. Its light accent is legible on
 * surfaces too and stays red in night mode. Do not recolor the surrounding camera workspace. */
@Composable
internal fun InspectionAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) = TextButton(onClick, modifier, enabled,
    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
    content = content)
