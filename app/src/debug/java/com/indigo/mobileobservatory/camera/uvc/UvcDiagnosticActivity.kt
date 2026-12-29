package com.indigo.mobileobservatory.camera.uvc

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.indigo.mobileobservatory.R
import com.indigo.mobileobservatory.ui.screens.UvcDiagnosticLabels
import com.indigo.mobileobservatory.ui.screens.UvcSettingsLabels
import com.indigo.mobileobservatory.ui.screens.UvcDiagnosticScreen
import com.indigo.mobileobservatory.ui.theme.MobileObservatoryTheme
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The debug launcher never opens a camera from an intent or creates the observing ViewModel. */
class UvcDiagnosticActivity : ComponentActivity() {
    private data class Still(val session: Long, val bitmap: Bitmap, val jpeg: ByteArray?, val metadata: String)

    private lateinit var session: UvcSession
    private val events = mutableStateListOf<String>()
    private var firstFrame by mutableStateOf<Still?>(null)
    private var displayError by mutableStateOf<String?>(null)
    private var decode: Job? = null
    private var exporting by mutableStateOf<Still?>(null)
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        // Do not look up the current selection or controls after returning from the picker.
        val still = exporting
        if (uri == null || still == null) {
            exporting = null
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = checkNotNull(contentResolver.openOutputStream(uri))
                    writeUvcArchive(output, still.metadata, still.jpeg) { stream ->
                        check(still.bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    }
                }
                Toast.makeText(this@UvcDiagnosticActivity, R.string.uvc_saved, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                appendEvent(getString(R.string.uvc_save_failed))
                Toast.makeText(this@UvcDiagnosticActivity, R.string.uvc_save_failed, Toast.LENGTH_LONG).show()
            } finally {
                exporting = null
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        session = UvcSession(this, ::appendEvent, ::showFrame)
        val labels = UvcDiagnosticLabels(
            title = getString(R.string.uvc_check), connect = getString(R.string.uvc_connect),
            select = getString(R.string.uvc_select), refresh = getString(R.string.uvc_refresh),
            start = getString(R.string.uvc_start), stop = getString(R.string.uvc_stop),
            stopping = getString(R.string.uvc_stopping), permission = getString(R.string.uvc_permission),
            waiting = getString(R.string.uvc_waiting), receiving = getString(R.string.uvc_receiving),
            firstFrame = getString(R.string.uvc_first_frame), log = getString(R.string.uvc_log),
            copy = getString(R.string.uvc_copy), readback = getString(R.string.uvc_readback),
            save = getString(R.string.uvc_save), settings = UvcSettingsLabels(
                mode = getString(R.string.uvc_mode),
                unavailable = getString(R.string.uvc_mode_unavailable),
                automaticMode = getString(R.string.uvc_mode_auto), exposureMode = getString(R.string.uvc_ae),
                keep = getString(R.string.uvc_keep), manual = getString(R.string.uvc_manual),
                auto = getString(R.string.uvc_auto), exposureUs = getString(R.string.uvc_exposure),
                longExposure = getString(R.string.uvc_long_exposure), off = getString(R.string.uvc_off),
                halfSecond = getString(R.string.uvc_half_second), oneSecond = getString(R.string.uvc_one_second),
                trialHint = getString(R.string.uvc_trial_hint),
                gain = getString(R.string.uvc_gain), optional = getString(R.string.uvc_optional),
                invalid = getString(R.string.uvc_invalid)
            )
        )
        val red = getSharedPreferences("mobile_observatory", MODE_PRIVATE).getBoolean("red_night_mode", false)
        setContent {
            val state by session.state.collectAsStateWithLifecycle()
            SideEffect { window.decorView.keepScreenOn = state.running }
            val still = firstFrame?.takeIf { it.session == state.session }
            LaunchedEffect(state.attachment) {
                if (firstFrame?.session != state.session) firstFrame = null
                displayError = null
            }
            MobileObservatoryTheme(redNightMode = red) {
                UvcDiagnosticScreen(
                    labels, state.devices.map { it.id to it.label }, state.busy, state.running, state.stopping,
                    selected = state.selectedId, attachment = state.attachment, modes = state.modes,
                    readback = state.readback, firstFrame = still?.bitmap?.asImageBitmap(),
                    metadata = still?.metadata, saving = exporting != null, displayError = state.failure ?: displayError,
                    events = events, refresh = session::refresh, select = session::select,
                    start = { attachment, draft ->
                        decode?.cancel()
                        firstFrame = null
                        displayError = null
                        session.start(attachment, draft)
                    },
                    save = {
                        if (still != null && exporting == null && !session.state.value.busy &&
                            still.session == session.state.value.session) {
                            exporting = still.copy(metadata = captureRecord(
                                still.session, still.metadata, events, session.state.value.failure
                            ))
                            try {
                                saveFile.launch("uvc-${System.currentTimeMillis()}-${still.session}.zip")
                            } catch (_: android.content.ActivityNotFoundException) {
                                exporting = null
                                appendEvent(getString(R.string.uvc_save_failed))
                            }
                        }
                    },
                    stop = { decode?.cancel(); session.stop() },
                    copyLog = ::copyLog
                )
            }
        }
    }

    override fun onStop() {
        decode?.cancel()
        super.onStop()
    }

    private fun appendEvent(message: String) {
        if (events.size == 256) events.removeAt(0)
        events.add(message.take(1024))
    }

    private fun copyLog() {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.uvc_check), events.joinToString("\n")))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.uvc_copied, Toast.LENGTH_SHORT).show()
    }

    private fun showFrame(frame: UvcFrame) {
        decode?.cancel()
        decode = lifecycleScope.launch {
            val decoded = withContext(Dispatchers.Default) {
                val image = try {
                    if (frame.format == "MJPEG") {
                        BitmapFactory.decodeByteArray(frame.data, 0, frame.data.size)
                            ?.takeIf { it.width == frame.width && it.height == frame.height }
                    } else {
                        // The native callback has already validated and normalized packed luma to ARGB.
                        Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888).apply {
                            copyPixelsFromBuffer(ByteBuffer.wrap(frame.data))
                        }
                    }
                } catch (_: RuntimeException) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
                image?.let { it to stillBrightness(it) }
            }
            if (!session.state.value.accepts(frame.session)) return@launch
            if (decoded != null) {
                val (bitmap, brightness) = decoded
                appendEvent("session=${frame.session} seq=${frame.sequence} $brightness")
                firstFrame = Still(frame.session, bitmap, frame.data.takeIf { frame.format == "MJPEG" },
                    "${frame.metadata}\n$brightness")
            } else {
                val message = getString(R.string.uvc_decode_failed)
                displayError = message
                appendEvent(message)
            }
        }
    }

    // One bounded, decoded still per session. Keep the original image even
    // if a large bitmap leaves insufficient memory for a temporary copy.
    private fun stillBrightness(image: Bitmap): String {
        val unavailable = "Still luma unavailable"
        return try {
            val pixels = IntArray(image.width * image.height)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            UvcNative.brightness(pixels) ?: unavailable
        } catch (_: OutOfMemoryError) {
            unavailable
        } catch (_: IllegalStateException) {
            unavailable
        }
    }
}
