package com.indigo.mobileobservatory.quality

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

private typealias Save = (String, (Boolean?) -> Unit) -> Unit
private val LocalCsvSave = staticCompositionLocalOf<Save?> { null }

/** A document picker stops the screen and may dispose the inspection session. Keep only
 * the explicitly exported text until the result returns, independent of the camera or grant. */
@Composable
fun ProvideStarCsvDestination(content: @Composable () -> Unit) {
    val destination = rememberDestination()
    CompositionLocalProvider(LocalCsvSave provides destination, content = content)
}

private class PendingCsv(val text: String, val done: (Boolean?) -> Unit)

@Composable
private fun rememberDestination(): Save {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<PendingCsv?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val output = pending ?: return@rememberLauncherForActivityResult
        pending = null
        if (uri == null) output.done(null)
        else scope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(output.text) }
                }.isSuccess
            }
            output.done(success)
        }
    }
    return remember(launcher) {
        { text, callback ->
            if (pending == null) {
                pending = PendingCsv(text, callback)
                try { launcher.launch("star-quality.csv") }
                catch (_: ActivityNotFoundException) { pending = null; callback(false) }
            }
        }
    }
}

@Composable
internal actual fun rememberStarCsvSaver(done: (Boolean?) -> Unit): (String) -> Unit {
    val destination = LocalCsvSave.current ?: rememberDestination()
    return { destination(it, done) }
}
