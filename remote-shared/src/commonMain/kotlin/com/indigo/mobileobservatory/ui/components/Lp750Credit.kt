package com.indigo.mobileobservatory.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.indigo.mobileobservatory.remote.shared.resources.Res
import com.indigo.mobileobservatory.remote.shared.resources.lp750_author_link
import com.indigo.mobileobservatory.remote.shared.resources.lp750_author_url
import com.indigo.mobileobservatory.remote.shared.resources.lp750_credit
import org.jetbrains.compose.resources.stringResource

@Composable
fun Lp750Credit(modifier: Modifier = Modifier) {
    Lp750Credit(modifier = modifier, uriHandler = LocalUriHandler.current)
}

@Composable
fun Lp750Credit(modifier: Modifier = Modifier, uriHandler: UriHandler) {
    val profileUrl = stringResource(Res.string.lp750_author_url)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(Res.string.lp750_credit),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            profileUrl,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(Res.string.lp750_author_link)
                ) { runCatching { uriHandler.openUri(profileUrl) } }
                .wrapContentHeight(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            textDecoration = TextDecoration.Underline
        )
    }
}
