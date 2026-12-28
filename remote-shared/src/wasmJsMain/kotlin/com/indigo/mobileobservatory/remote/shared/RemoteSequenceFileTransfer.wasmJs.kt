@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.remote.shared

import kotlin.coroutines.resume
import kotlin.js.JsAny
import kotlinx.coroutines.suspendCancellableCoroutine

internal actual val remoteSequenceFilePicker: RemoteSequenceFilePicker? = RemoteSequenceFilePicker {
    suspendCancellableCoroutine { continuation ->
        val handle = startJsonFilePick { status, name, content ->
            if (continuation.isActive) {
                val result = when (status) {
                    0 -> PickedSequenceJson(name = name, json = content)
                    -1 -> null
                    413 -> PickedSequenceJson(name = name, json = "", error = "File exceeds 400 KB limit")
                    else -> PickedSequenceJson(name = name, json = "", error = content.ifBlank { "Could not read file" })
                }
                continuation.resume(result)
            }
        }
        continuation.invokeOnCancellation { cancelJsonFilePick(handle) }
    }
}

internal actual fun downloadSequenceJsonFile(fileName: String, json: String): String? {
    triggerJsonDownload(fileName, json)
    return fileName
}

private fun startJsonFilePick(
    onResult: (Int, String, String) -> Unit
): JsAny = js(
    """(() => {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.json,application/json,text/json';
    input.style.display = 'none';
    let settled = false;
    const complete = (status, name, content) => {
        if (settled) return;
        settled = true;
        input.remove();
        onResult(status, name, content);
    };
    input.addEventListener('change', async () => {
        const file = input.files && input.files[0];
        if (!file) { complete(-1, '', ''); return; }
        if (!file.size) { complete(400, file.name, 'File is empty'); return; }
        if (file.size > 400000) { complete(413, file.name, ''); return; }
        try {
            const text = await file.text();
            complete(0, file.name, text);
        } catch (err) {
            complete(500, file.name, String(err && err.message ? err.message : err));
        }
    });
    input.addEventListener('cancel', () => complete(-1, '', ''));
    document.body.appendChild(input);
    input.click();
    return { cancel: () => complete(-1, '', '') };
})()"""
)

private fun cancelJsonFilePick(handle: JsAny) {
    js("handle.cancel()")
}

private fun triggerJsonDownload(fileName: String, content: String) {
    js(
        """(() => {
        const blob = new Blob([content], { type: 'application/json;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const anchor = document.createElement('a');
        anchor.href = url;
        anchor.download = fileName;
        anchor.style.display = 'none';
        document.body.appendChild(anchor);
        anchor.click();
        anchor.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    })()"""
    )
}
