package com.indigo.mobileobservatory.remote.shared

internal actual val remoteMediaPicker: RemoteMediaPicker?
    get() = AndroidRemoteMediaPickerBridge.current()
