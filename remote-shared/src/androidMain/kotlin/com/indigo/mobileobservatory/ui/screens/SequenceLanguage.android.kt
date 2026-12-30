package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable

@Composable
internal actual fun sequenceUsesChinese(): Boolean =
    androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "zh"
