package com.indigo.mobileobservatory.remote.hostguard

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Parcel
import com.indigo.mobileobservatory.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

/**
 * Production privilege bridge supporting both Direct Root (`su`) and Shizuku (`UserService`).
 * Degrades cleanly to [HostPrivilegeTier.NONE] when neither Root nor Shizuku is present.
 */
internal class AndroidHostPrivilegeBackend(
    private val context: Context
) : PrivilegedShellRunner {
    private val bindMutex = Mutex()
    @Volatile private var shizukuBinder: IBinder? = null
    @Volatile private var directRootAvailable: Boolean? = null

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ObservatoryShizukuUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("host_guard_keeper")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private var activeConnection: ServiceConnection? = null

    fun isShizukuRunning(): Boolean = runCatching {
        Shizuku.pingBinder()
    }.getOrDefault(false)

    fun isShizukuPermissionGranted(): Boolean = runCatching {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return false
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestShizukuPermission(requestCode: Int = 4801): Boolean = runCatching {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return false
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        Shizuku.requestPermission(requestCode)
        true
    }.getOrDefault(false)

    fun invalidateRootCache() {
        directRootAvailable = null
    }

    override suspend fun probePrivilegeTier(): HostPrivilegeTier = withContext(Dispatchers.IO) {
        if (checkDirectRoot()) return@withContext HostPrivilegeTier.ROOT
        if (isShizukuPermissionGranted()) {
            val shizukuUid = runCatching { Shizuku.getUid() }.getOrDefault(2000)
            return@withContext if (shizukuUid == 0) {
                HostPrivilegeTier.ROOT
            } else {
                HostPrivilegeTier.SHIZUKU_SHELL
            }
        }
        HostPrivilegeTier.NONE
    }

    override suspend fun runShell(command: String, requireRoot: Boolean): ShellCommandResult =
        withContext(Dispatchers.IO) {
            if (checkDirectRoot()) {
                return@withContext ObservatoryShizukuUserService.executeLocalShell(
                    command = command,
                    timeoutMs = 8_000L,
                    shellBinary = "su"
                )
            }
            if (isShizukuPermissionGranted()) {
                val shizukuIsRoot = runCatching { Shizuku.getUid() == 0 }.getOrDefault(false)
                if (!requireRoot || shizukuIsRoot) {
                    val binder = ensureShizukuUserService()
                    if (binder != null) {
                        return@withContext transactShellOverBinder(binder, command, 8_000L)
                    }
                }
            }
            ShellCommandResult(
                exitCode = 126,
                stderr = if (requireRoot) "Root required" else "Shizuku or Root required"
            )
        }

    override suspend fun setPhysicalDisplayPower(poweredOn: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            // 1. Prefer Shizuku UserService in-process reflection (works for both Shizuku ADB & Shizuku Root)
            if (isShizukuPermissionGranted()) {
                val binder = ensureShizukuUserService()
                if (binder != null && transactDisplayPowerOverBinder(binder, poweredOn)) {
                    return@withContext true
                }
            }
            // 2. If running with Direct Root (Magisk / KernelSU) without Shizuku, invoke app_process helper
            if (checkDirectRoot()) {
                val classpath = context.applicationInfo.sourceDir
                val arg = if (poweredOn) "on" else "off"
                val cmd = "CLASSPATH='$classpath' app_process /system/bin " +
                    "${RootDisplayPowerEntry::class.java.name} $arg"
                val res = ObservatoryShizukuUserService.executeLocalShell(
                    command = cmd,
                    timeoutMs = 5_000L,
                    shellBinary = "su"
                )
                return@withContext res.isSuccess && res.stdout.contains("OK")
            }
            false
        }

    fun close() {
        val conn = activeConnection
        activeConnection = null
        shizukuBinder = null
        if (conn != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
        }
    }

    private fun checkDirectRoot(): Boolean {
        directRootAvailable?.let { return it }
        val res = ObservatoryShizukuUserService.executeLocalShell(
            command = "id -u",
            timeoutMs = 3_500L,
            shellBinary = "su"
        )
        val ok = res.isSuccess && res.stdout.trim() == "0"
        directRootAvailable = ok
        return ok
    }

    private suspend fun ensureShizukuUserService(): IBinder? = bindMutex.withLock {
        shizukuBinder?.takeIf { it.isBinderAlive && it.pingBinder() }?.let { return it }
        if (!isShizukuPermissionGranted()) return null
        val deferred = CompletableDeferred<IBinder?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service != null && service.pingBinder()) {
                    shizukuBinder = service
                    if (!deferred.isCompleted) deferred.complete(service)
                } else if (!deferred.isCompleted) {
                    deferred.complete(null)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                shizukuBinder = null
            }
        }
        val bound = runCatching {
            activeConnection = connection
            Shizuku.bindUserService(userServiceArgs, connection)
            true
        }.getOrDefault(false)
        if (!bound) return null
        return withTimeoutOrNull(4_000L) { deferred.await() }
    }

    private fun transactShellOverBinder(
        binder: IBinder,
        command: String,
        timeoutMs: Long
    ): ShellCommandResult = runCatching {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(ObservatoryShizukuUserService.DESCRIPTOR)
            data.writeString(command)
            data.writeLong(timeoutMs)
            binder.transact(ObservatoryShizukuUserService.TRANSACTION_RUN_SHELL, data, reply, 0)
            reply.readException()
            val code = reply.readInt()
            val out = reply.readString().orEmpty()
            val err = reply.readString().orEmpty()
            ShellCommandResult(code, out, err)
        } finally {
            data.recycle()
            reply.recycle()
        }
    }.getOrElse { error ->
        ShellCommandResult(exitCode = -1, stderr = error.message ?: "Shizuku binder failed")
    }

    private fun transactDisplayPowerOverBinder(binder: IBinder, poweredOn: Boolean): Boolean =
        runCatching {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeInterfaceToken(ObservatoryShizukuUserService.DESCRIPTOR)
                data.writeInt(if (poweredOn) 1 else 0)
                binder.transact(
                    ObservatoryShizukuUserService.TRANSACTION_SET_DISPLAY_POWER,
                    data,
                    reply,
                    0
                )
                reply.readException()
                reply.readInt() != 0
            } finally {
                data.recycle()
                reply.recycle()
            }
        }.getOrDefault(false)
}

/**
 * CLI main entry invoked via `su -c "CLASSPATH=<apk> app_process ... RootDisplayPowerEntry off|on"`
 * when the device is rooted with Magisk/KernelSU without Shizuku installed.
 */
object RootDisplayPowerEntry {
    @JvmStatic
    fun main(args: Array<String>) {
        val poweredOn = args.firstOrNull()?.equals("off", ignoreCase = true) != true
        val ok = DisplayPowerReflector.setInternalDisplayPower(poweredOn)
        if (ok) {
            println("OK")
        } else {
            System.err.println("FAIL")
            kotlin.system.exitProcess(1)
        }
    }
}
