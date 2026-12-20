package com.indigo.mobileobservatory.remote.shared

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
            RemoteWorkspaceApp()
        }
    }
}
