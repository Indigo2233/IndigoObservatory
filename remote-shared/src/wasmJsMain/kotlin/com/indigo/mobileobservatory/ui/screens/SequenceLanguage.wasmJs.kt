package com.indigo.mobileobservatory.ui.screens

import androidx.compose.runtime.Composable

@Composable
internal actual fun sequenceUsesChinese(): Boolean =
    androidx.compose.ui.text.intl.Locale.current.language == "zh"
