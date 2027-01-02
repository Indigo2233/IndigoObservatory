package com.indigo.mobileobservatory.remote.hostguard

import android.annotation.SuppressLint
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.system.Os
import dalvik.system.PathClassLoader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged UserService process (`UID 2000 shell` or `UID 0 root`).
 * Also usable in-process when invoked from a root helper.
 *
 * Implements:
 * 1. Bounded privileged shell command execution (`sh -c ...`)
 * 2. scrcpy-style physical display power control (`SurfaceControl.setDisplayPowerMode`),
 *    cutting OLED/LCD hardware power to 0 mW while Android believes the screen is still ON.
 * 3. Mandatory Shizuku `destroy` transaction (`FIRST_CALL_TRANSACTION + 16777114`), always
 *    restoring display power before exiting so the panel can never stay dark on unbind.
 */
class ObservatoryShizukuUserService : Binder() {
    @Volatile
    private var panelTurnedOffByUs = false

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        return when (code) {
            TRANSACTION_RUN_SHELL -> {
                data.enforceInterface(DESCRIPTOR)
                val command = data.readString().orEmpty()
                val timeoutMs = data.readLong().coerceIn(500L, 15_000L)
                val result = executeLocalShell(command, timeoutMs)
                reply?.writeNoException()
                reply?.writeInt(result.exitCode)
                reply?.writeString(result.stdout)
                reply?.writeString(result.stderr)
                true
            }
            TRANSACTION_SET_DISPLAY_POWER -> {
                data.enforceInterface(DESCRIPTOR)
                val poweredOn = data.readInt() != 0
                val ok = DisplayPowerReflector.setInternalDisplayPower(poweredOn)
                if (ok) {
                    panelTurnedOffByUs = !poweredOn
                }
                reply?.writeNoException()
                reply?.writeInt(if (ok) 1 else 0)
                true
            }
            TRANSACTION_GET_UID -> {
                data.enforceInterface(DESCRIPTOR)
                reply?.writeNoException()
                reply?.writeInt(runCatching { Os.getuid() }.getOrDefault(-1))
                true
            }
            TRANSACTION_SHIZUKU_DESTROY -> {
                if (panelTurnedOffByUs) {
                    runCatching { DisplayPowerReflector.setInternalDisplayPower(true) }
                    panelTurnedOffByUs = false
                }
                reply?.writeNoException()
                exitProcess(0)
            }
            else -> super.onTransact(code, data, reply, flags)
        }
    }

    companion object {
        internal const val DESCRIPTOR =
            "com.indigo.mobileobservatory.remote.hostguard.IObservatoryShizukuUserService"
        internal const val TRANSACTION_RUN_SHELL = IBinder.FIRST_CALL_TRANSACTION + 1
        internal const val TRANSACTION_SET_DISPLAY_POWER = IBinder.FIRST_CALL_TRANSACTION + 2
        internal const val TRANSACTION_GET_UID = IBinder.FIRST_CALL_TRANSACTION + 3
        /** Shizuku's reserved `void destroy() = 16777114;` Binder transaction code (`16777115`). */
        internal const val TRANSACTION_SHIZUKU_DESTROY = IBinder.FIRST_CALL_TRANSACTION + 16_777_114

        internal fun executeLocalShell(
            command: String,
            timeoutMs: Long = 8_000L,
            shellBinary: String = "sh"
        ): ShellCommandResult = runCatching {
            val process = ProcessBuilder(shellBinary, "-c", command).start()
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroyForcibly()
                return ShellCommandResult(
                    exitCode = 124,
                    stderr = "command timed out after ${timeoutMs}ms"
                )
            }
            val out = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val err = process.errorStream.bufferedReader().use { it.readText() }.trim()
            ShellCommandResult(process.exitValue(), out, err)
        }.getOrElse { error ->
            ShellCommandResult(exitCode = -1, stderr = error.message ?: error.javaClass.simpleName)
        }
    }
}

/**
 * Reflection bridge modeled after `scrcpy`'s `SurfaceControl` / `DisplayControl` wrapper.
 * Must run as `UID 2000 (shell)` or `UID 0 (root)` to pass SurfaceFlinger permission checks.
 */
internal object DisplayPowerReflector {
    private const val POWER_MODE_OFF = 0
    private const val POWER_MODE_NORMAL = 2

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    fun setInternalDisplayPower(poweredOn: Boolean): Boolean = runCatching {
        val surfaceControl = Class.forName("android.view.SurfaceControl")
        val setPowerMode = surfaceControl.getMethod(
            "setDisplayPowerMode",
            IBinder::class.java,
            Int::class.javaPrimitiveType
        )
        val tokens = resolvePhysicalDisplayTokens(surfaceControl)
        if (tokens.isEmpty()) return false
        val mode = if (poweredOn) POWER_MODE_NORMAL else POWER_MODE_OFF
        var anySucceeded = false
        for (token in tokens) {
            runCatching {
                setPowerMode.invoke(null, token, mode)
                anySucceeded = true
            }
        }
        anySucceeded
    }.getOrDefault(false)

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun resolvePhysicalDisplayTokens(surfaceControl: Class<*>): List<IBinder> {
        val result = mutableListOf<IBinder>()

        // 1. Android 10–13: SurfaceControl.getInternalDisplayToken()
        runCatching {
            val method = surfaceControl.getMethod("getInternalDisplayToken")
            (method.invoke(null) as? IBinder)?.let(result::add)
        }
        if (result.isNotEmpty()) return result

        // 2. Android 10–13 multi-display: SurfaceControl.getPhysicalDisplayIds()
        runCatching {
            val getIds = surfaceControl.getMethod("getPhysicalDisplayIds")
            val getToken = surfaceControl.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
            val ids = getIds.invoke(null) as? LongArray ?: LongArray(0)
            for (id in ids) {
                (getToken.invoke(null, id) as? IBinder)?.let(result::add)
            }
        }
        if (result.isNotEmpty()) return result

        // 3. Android 14+ (API 34+): DisplayControl moved into /system/framework/services.jar
        if (Build.VERSION.SDK_INT >= 34) {
            runCatching {
                val loader = PathClassLoader(
                    "/system/framework/services.jar",
                    ClassLoader.getSystemClassLoader()
                )
                val displayControl = loader.loadClass("com.android.server.display.DisplayControl")
                val getIds = displayControl.getMethod("getPhysicalDisplayIds")
                val getToken = displayControl.getMethod("getPhysicalDisplayToken", Long::class.javaPrimitiveType)
                val ids = getIds.invoke(null) as? LongArray ?: LongArray(0)
                for (id in ids) {
                    (getToken.invoke(null, id) as? IBinder)?.let(result::add)
                }
            }
        }
        if (result.isNotEmpty()) return result

        // 4. Legacy Android 8–9 fallback: SurfaceControl.getBuiltInDisplay(0)
        runCatching {
            val method = surfaceControl.getMethod("getBuiltInDisplay", Int::class.javaPrimitiveType)
            (method.invoke(null, 0) as? IBinder)?.let(result::add)
        }
        return result
    }
}
