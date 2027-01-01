package com.indigo.mobileobservatory.remote.shared

import com.indigo.mobileobservatory.ui.components.LocalSingleSurface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlinx.browser.window

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    ComposeViewport(document.body!!) {
        if (window.location.pathname == "/live") {
            RemoteLiveApp()
        } else {
            CompositionLocalProvider(LocalSingleSurface provides true) { RemoteWorkspaceApp() }
        }
    }
}
