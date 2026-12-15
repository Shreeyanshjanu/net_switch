package com.example.net_switch.priv

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import com.example.net_switch.BuildConfig
import com.example.net_switch.INetworkSwitchService
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

enum class PrivilegeMode { SHIZUKU, ROOT, NONE }

data class ShizukuState(
    val installed: Boolean,
    val running: Boolean,
    val granted: Boolean,
    val uid: Int,
    val legacyVersion: Boolean,
)

/**
 * Executes the privileged telephony commands through Shizuku (shell UID) or root.
 *
 * Process-wide singleton: the Activity and the TileService share one Shizuku
 * binding. All blocking methods MUST be called off the main thread.
 */
class PrivilegeBridge private constructor(private val context: Context) {

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val BINDER_WAIT_MS = 1_500L
        private const val BIND_TIMEOUT_MS = 6_000L
        private const val ROOT_NEGATIVE_TTL_MS = 60_000L

        @Volatile
        private var instance: PrivilegeBridge? = null

        fun get(context: Context): PrivilegeBridge =
            instance ?: synchronized(this) {
                instance ?: PrivilegeBridge(context.applicationContext).also { instance = it }
            }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var service: INetworkSwitchService? = null
    @Volatile private var bindLatch: CountDownLatch? = null
    @Volatile private var rootAvailable: Boolean? = null
    @Volatile private var rootCheckedAt = 0L
    @Volatile private var waitedForBinder = false

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(context.packageName, NetworkSwitchUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("netswitch")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                service = INetworkSwitchService.Stub.asInterface(binder)
            }
            bindLatch?.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    init {
        Shizuku.addBinderDeadListener { service = null }
    }

    // ---------------------------------------------------------------- Shizuku

    fun isShizukuInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (ignored: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * ShizukuProvider receives the binder asynchronously right after process
     * start (e.g. when SystemUI binds the tile first). Wait briefly for it.
     */
    private fun awaitShizukuBinder(): Boolean {
        if (safePing()) return true
        // The provider delivers the binder once at process start (and again whenever
        // Shizuku starts later), so only the first call per process needs to wait.
        if (waitedForBinder || !isShizukuInstalled()) return false
        waitedForBinder = true
        val deadline = SystemClock.elapsedRealtime() + BINDER_WAIT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(100)
            if (safePing()) return true
        }
        return false
    }

    private fun safePing(): Boolean = try {
        Shizuku.pingBinder()
    } catch (ignored: Throwable) {
        false
    }

    fun isShizukuRunning(): Boolean = safePing()

    fun hasShizukuPermission(): Boolean {
        if (!safePing()) return false
        return try {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (ignored: Throwable) {
            false
        }
    }

    fun shizukuState(waitForBinder: Boolean = true): ShizukuState {
        val installed = isShizukuInstalled()
        val running = if (waitForBinder) awaitShizukuBinder() else safePing()
        val legacy = running && runCatching { Shizuku.isPreV11() }.getOrDefault(false)
        val granted = running && hasShizukuPermission()
        val uid = if (running) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
        return ShizukuState(installed, running, granted, uid, legacy)
    }

    /** True if the user denied with "don't ask again" – must grant inside the Shizuku app. */
    fun shizukuPermanentlyDenied(): Boolean = try {
        safePing() && Shizuku.shouldShowRequestPermissionRationale()
    } catch (ignored: Throwable) {
        false
    }

    private fun obtainService(): INetworkSwitchService? {
        service?.let { if (it.asBinder().pingBinder()) return it }
        if (!hasShizukuPermission()) return null

        val latch = CountDownLatch(1)
        bindLatch = latch
        mainHandler.post {
            try {
                Shizuku.bindUserService(userServiceArgs, connection)
            } catch (ignored: Throwable) {
                latch.countDown()
            }
        }
        latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        return service
    }

    // ------------------------------------------------------------------- Root

    fun isRootAvailable(): Boolean {
        rootAvailable?.let { cached ->
            if (cached) return true
            if (SystemClock.elapsedRealtime() - rootCheckedAt < ROOT_NEGATIVE_TTL_MS) return false
        }
        val out = ShellRunner.run(listOf("su", "-c", "id"), timeoutMs = 10_000L)
        val ok = out.exitCode == 0 && out.stdout.contains("uid=0")
        rootAvailable = ok
        rootCheckedAt = SystemClock.elapsedRealtime()
        return ok
    }

    fun cachedRootAvailable(): Boolean = rootAvailable == true

    // ------------------------------------------------------------ Public API

    fun activePrivilegeMode(): PrivilegeMode {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return PrivilegeMode.NONE
        if (awaitShizukuBinder() && hasShizukuPermission()) return PrivilegeMode.SHIZUKU
        if (isRootAvailable()) return PrivilegeMode.ROOT
        return PrivilegeMode.NONE
    }

    private fun execGet(mode: PrivilegeMode, slotIndex: Int): ShellRunner.Output = when (mode) {
        PrivilegeMode.SHIZUKU -> {
            val svc = obtainService()
                ?: return ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "Could not start Shizuku service.")
            try {
                ShellRunner.decode(svc.getAllowedNetworkTypes(slotIndex))
            } catch (e: Exception) {
                service = null
                ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "Shizuku call failed: ${e.message}")
            }
        }
        PrivilegeMode.ROOT -> ShellRunner.run(NetworkModeLogic.asRoot(NetworkModeLogic.getCommand(slotIndex)))
        PrivilegeMode.NONE -> ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "No privileged backend.")
    }

    private fun execSet(mode: PrivilegeMode, slotIndex: Int, mask: Long): ShellRunner.Output = when (mode) {
        PrivilegeMode.SHIZUKU -> {
            val svc = obtainService()
                ?: return ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "Could not start Shizuku service.")
            try {
                ShellRunner.decode(svc.setAllowedNetworkTypes(slotIndex, NetworkModeLogic.toBinaryArg(mask)))
            } catch (e: Exception) {
                service = null
                ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "Shizuku call failed: ${e.message}")
            }
        }
        PrivilegeMode.ROOT ->
            ShellRunner.run(NetworkModeLogic.asRoot(NetworkModeLogic.setCommand(slotIndex, mask)))
        PrivilegeMode.NONE -> ShellRunner.Output(ShellRunner.EXIT_ERROR, "", "No privileged backend.")
    }

    /** Reads the REASON_USER allowed-network-types mask for [slotIndex]. */
    fun readAllowedMask(slotIndex: Int, mode: PrivilegeMode = activePrivilegeMode()): Result<Long> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Result.failure(UnsupportedOperationException("Requires Android 12 (API 31) or newer."))
        }
        if (mode == PrivilegeMode.NONE) {
            return Result.failure(SecurityException("Shizuku or root is required to read the network mode."))
        }
        val out = execGet(mode, slotIndex)
        return NetworkModeLogic.interpretGetResult(out.exitCode, out.stdout, out.stderr)
    }

    /** Writes [mask] and verifies it by reading it back from Telephony. */
    fun writeAllowedMask(slotIndex: Int, mask: Long, mode: PrivilegeMode = activePrivilegeMode()): Result<Long> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Result.failure(UnsupportedOperationException("Requires Android 12 (API 31) or newer."))
        }
        if (mode == PrivilegeMode.NONE) {
            return Result.failure(SecurityException("Shizuku or root is required to change the network mode."))
        }
        val out = execSet(mode, slotIndex, mask)
        NetworkModeLogic.interpretSetResult(out.exitCode, out.stdout, out.stderr)
            .onFailure { return Result.failure(it) }

        val readBack = readAllowedMask(slotIndex, mode).getOrElse { return Result.failure(it) }
        // Some OEM builds normalise the stored mask; accept it if the mode matches.
        return if (readBack == mask || NetworkModeLogic.classify(readBack) == NetworkModeLogic.classify(mask)) {
            Result.success(readBack)
        } else {
            Result.failure(
                IllegalStateException(
                    "Telephony reported success but now allows " +
                        "${NetworkModeLogic.classify(readBack).label} (mask ${java.lang.Long.toBinaryString(readBack)})."
                )
            )
        }
    }
}
