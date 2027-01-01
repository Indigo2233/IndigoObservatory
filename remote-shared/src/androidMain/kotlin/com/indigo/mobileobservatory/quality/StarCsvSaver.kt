package com.indigo.mobileobservatory.quality

import androidx.compose.runtime.saveable.rememberSaveable
import android.widget.Toast
import com.indigo.mobileobservatory.remote.shared.resources.*
import org.jetbrains.compose.resources.stringResource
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


@Composable
private fun rememberDestination(): Save {
    val context = LocalContext.current.applicationContext
    val resolver = context.contentResolver
    val saved = stringResource(Res.string.star_saved)
    val failed = stringResource(Res.string.star_save_failed)
    val scope = rememberCoroutineScope()
    // Only the bounded per-frame text can survive recreation. Never persist a
    // callback, an image or the session/credential that created the report.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<((Boolean?) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val output = pending ?: return@rememberLauncherForActivityResult
        val callback = done
        pending = null
        done = null
        if (uri == null) callback?.invoke(null)
        else scope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(output) }
                }.isSuccess
            }
            if (callback != null) callback(success)
            else Toast.makeText(context, if (success) saved else failed, Toast.LENGTH_SHORT).show()
        }
    }
    return remember(launcher) {
        { text, callback ->
            if (pending == null) {
                pending = text
                done = callback
                try { launcher.launch("star-quality.csv") }
                catch (_: Exception) { pending = null; done = null; callback(false) }
            } else callback(false)
        }
    }
}

@Composable
internal actual fun rememberStarCsvSaver(done: (Boolean?) -> Unit): (String) -> Unit {
    val destination = LocalCsvSave.current ?: rememberDestination()
    return { destination(it, done) }
}
