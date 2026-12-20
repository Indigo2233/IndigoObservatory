@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.indigo.mobileobservatory.remote.shared

import kotlin.coroutines.resume
import kotlin.js.JsAny
import kotlinx.coroutines.suspendCancellableCoroutine

internal actual val remoteMediaPicker: RemoteMediaPicker? = RemoteMediaPicker { instance, credential ->
    suspendCancellableCoroutine { continuation ->
        val handle = selectAndSend(instance, credential) { status, body ->
            if (continuation.isActive) {
                continuation.resume(if (status == -1) null else RemoteUploadResponse(status, body))
            }
        }
        continuation.invokeOnCancellation { abortUpload(handle) }
    }
}

// Let the browser stream the File directly with its known length. Reading a SER into
// a Ktor byte array or an ArrayBuffer first would require a second multi-GB copy.
@JsFun("""
(instance, credential, complete) => {
    const input = document.createElement('input');
    input.type = 'file';
    input.accept = '.jpg,.jpeg,.png,.fit,.fits,.ser,.pser';
    input.hidden = true;
    const abort = new AbortController();
    const clear = () => {
        input.onchange = input.oncancel = null;
        input.remove();
    };
    input.oncancel = () => { clear(); complete(-1, ''); };
    input.onchange = async () => {
        const file = input.files[0];
        clear();
        if (!file) { complete(-1, ''); return; }
        if (!file.size) { complete(400, ''); return; }
        if (file.size > 8589934592) { complete(413, ''); return; }
        try {
            const query = new URLSearchParams({name: file.name, mime: file.type});
            const result = await fetch('/api/v1/files/import?' + query, {
                method: 'POST', credentials: 'same-origin', mode: 'same-origin', redirect: 'error',
                signal: abort.signal, body: file, headers: {
                    'Content-Type': 'application/octet-stream',
                    'X-Indigo-Instance': instance, 'X-Indigo-Control': credential
                }
            });
            complete(result.status, await result.text());
        } catch (e) {
            if (!abort.signal.aborted) complete(0, '');
        }
    };
    document.body.appendChild(input);
    try { input.click(); } catch (e) { clear(); complete(0, ''); }
    return () => { clear(); abort.abort(); };
}
""")
private external fun selectAndSend(instance: String, credential: String, complete: (Int, String) -> Unit): JsAny

@JsFun("(handle) => handle()")
private external fun abortUpload(handle: JsAny)
