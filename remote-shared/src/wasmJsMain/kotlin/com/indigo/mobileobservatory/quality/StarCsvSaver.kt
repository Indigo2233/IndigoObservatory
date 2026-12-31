@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.quality

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberStarCsvSaver(done: (Boolean?) -> Unit): (String) -> Unit =
    { content -> done(saveCsv(content)) }

private fun saveCsv(content: String): Boolean = js(
    """(() => {
        try {
            const url = URL.createObjectURL(new Blob([content], {type:'text/csv;charset=utf-8'}));
            const a = document.createElement('a');
            a.download = 'star-quality.csv';
            a.href = url;
            document.body.appendChild(a);
            a.click();
            a.remove();
            setTimeout(() => URL.revokeObjectURL(url), 1000);
            return true;
        } catch (_) { return false; }
    })()"""
)
