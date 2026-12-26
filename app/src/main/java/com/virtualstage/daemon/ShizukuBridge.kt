package com.virtualstage.daemon

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import android.util.Log
import android.view.Surface
import com.virtualstage.BuildConfig
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

internal data class ShizukuStatusSnapshot(
    val binderAlive: Boolean = false,
    val permissionGranted: Boolean = false,
    val serviceBound: Boolean = false,
    val shizukuUid: Int = -1,
    val shizukuVersion: Int = -1
)

internal object ShizukuBridge {
    private const val TAG = "VirtualStage-Shizuku"
    private const val REQUEST_CODE = 1001

    private val initialized = AtomicBoolean(false)
    private val bindLock = Any()
    @Volatile private var appContext: Context? = null
    @Volatile private var userService: IStageUserService? = null
    @Volatile private var isBinding = false
    @Volatile private var connectLatch: CountDownLatch? = null
    @Volatile private var userServiceArgs: Shizuku.UserServiceArgs? = null

    private val _status = MutableStateFlow(ShizukuStatusSnapshot())
    val status: StateFlow<ShizukuStatusSnapshot> = _status.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.i(TAG, "Shizuku binder received")
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.i(TAG, "Shizuku binder dead")
        synchronized(bindLock) {
            userService = null
            isBinding = false
            connectLatch?.countDown()
            connectLatch = null
        }
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE) {
            Log.i(TAG, "Shizuku permission result: $grantResult")
            refreshStatus()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            synchronized(bindLock) {
                isBinding = false
                if (service != null && service.isBinderAlive) {
                    userService = IStageUserService.Stub.asInterface(service)
                    Log.i(TAG, "StageUserService connected: $name")
                } else {
                    userService = null
                    Log.w(TAG, "StageUserService connected with dead binder")
                }
                connectLatch?.countDown()
                connectLatch = null
            }
            refreshStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(bindLock) {
                userService = null
                isBinding = false
                connectLatch?.countDown()
                connectLatch = null
            }
            Log.i(TAG, "StageUserService disconnected: $name")
            refreshStatus()
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext ?: context
        if (initialized.compareAndSet(false, true)) {
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
            }.onFailure { t ->
                Log.w(TAG, "Shizuku listener init failed: ${t.message}")
            }
        }
        refreshStatus()
    }

    fun refreshStatus(): ShizukuStatusSnapshot {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = alive && runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val uid = if (alive) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
        val ver = if (alive) runCatching { Shizuku.getVersion() }.getOrDefault(-1) else -1
        val bound = userService?.asBinder()?.isBinderAlive == true
        val snap = ShizukuStatusSnapshot(
            binderAlive = alive,
            permissionGranted = granted,
            serviceBound = bound,
            shizukuUid = uid,
            shizukuVersion = ver
        )
        _status.value = snap
        return snap
    }

    fun isReady(): Boolean {
        val snap = refreshStatus()
        return snap.binderAlive && snap.permissionGranted
    }

    fun isBound(): Boolean = userService?.asBinder()?.isBinderAlive == true

    fun requestPermission(): Boolean {
        val snap = refreshStatus()
        if (!snap.binderAlive) return false
        if (snap.permissionGranted) return true
        return runCatching {
            Shizuku.requestPermission(REQUEST_CODE)
            true
        }.getOrDefault(false)
    }

    fun ensureBound(timeoutMs: Long = 6000L): Boolean {
        val cur = userService
        if (cur != null && cur.asBinder().isBinderAlive) return true
        val snap = refreshStatus()
        if (!snap.binderAlive || !snap.permissionGranted) return false
        val ctx = appContext ?: return false

        val latch: CountDownLatch
        val shouldCallBind: Boolean
        synchronized(bindLock) {
            val recheck = userService
            if (recheck != null && recheck.asBinder().isBinderAlive) return true
            if (isBinding && connectLatch != null) {
                latch = connectLatch!!
                shouldCallBind = false
            } else {
                latch = CountDownLatch(1)
                connectLatch = latch
                isBinding = true
                shouldCallBind = true
            }
        }

        if (shouldCallBind) {
            try {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(ctx.packageName, StageUserService::class.java.name)
                )
                    .daemon(true)
                    .processNameSuffix("shizuku")
                    .debuggable(BuildConfig.DEBUG)
                    .version(BuildConfig.VERSION_CODE)
                userServiceArgs = args
                Shizuku.bindUserService(args, serviceConnection)
            } catch (t: Throwable) {
                Log.e(TAG, "bindUserService failed: ${t.message}", t)
                synchronized(bindLock) {
                    isBinding = false
                    connectLatch?.countDown()
                    connectLatch = null
                }
                refreshStatus()
                return false
            }
        }

        val awaited = runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        refreshStatus()
        return awaited && userService?.asBinder()?.isBinderAlive == true
    }

    fun unbind(destroy: Boolean = false) {
        val args = userServiceArgs ?: appContext?.let {
            Shizuku.UserServiceArgs(ComponentName(it.packageName, StageUserService::class.java.name))
                .daemon(true)
                .processNameSuffix("shizuku")
                .debuggable(BuildConfig.DEBUG)
                .version(BuildConfig.VERSION_CODE)
        }
        if (destroy) {
            runCatching { userService?.destroy() }
        }
        if (args != null) {
            runCatching { Shizuku.unbindUserService(args, serviceConnection, destroy) }
        }
        synchronized(bindLock) {
            userService = null
            isBinding = false
            connectLatch?.countDown()
            connectLatch = null
        }
        refreshStatus()
    }

    fun executeCommand(cmd: String): String? {
        val svc = userService
        if (svc == null || !svc.asBinder().isBinderAlive) return null
        return try {
            svc.executeCommand(cmd)
        } catch (t: Throwable) {
            Log.d(TAG, "Shizuku executeCommand('$cmd') failed: ${t.message}")
            if (svc.asBinder().isBinderAlive.not()) {
                synchronized(bindLock) { userService = null }
                refreshStatus()
            }
            null
        }
    }

    fun attachPreviewSurface(displayId: Int, surface: Surface, deathToken: IBinder): DirectSurfaceState {
        val svc = userService
        if (svc == null || !svc.asBinder().isBinderAlive) {
            return DirectSurfaceState(ok = false, active = false, error = "Shizuku UserService not bound")
        }
        return try {
            val raw = svc.attachPreviewSurface(displayId, surface, deathToken)
            parseDirectSurfaceState(raw)
        } catch (t: Throwable) {
            Log.d(TAG, "Shizuku attachPreviewSurface D#$displayId failed: ${t.message}")
            if (svc.asBinder().isBinderAlive.not()) {
                synchronized(bindLock) { userService = null }
                refreshStatus()
            }
            DirectSurfaceState(ok = false, active = false, error = t.message ?: t.javaClass.simpleName)
        }
    }

    fun detachPreviewSurface(displayId: Int, deathToken: IBinder) {
        val svc = userService
        if (svc == null || !svc.asBinder().isBinderAlive) return
        try {
            svc.detachPreviewSurface(displayId, deathToken)
        } catch (t: Throwable) {
            Log.d(TAG, "Shizuku detachPreviewSurface D#$displayId failed: ${t.message}")
        }
    }

    fun queryPreviewSurfaceState(displayId: Int, deathToken: IBinder?): DirectSurfaceState? {
        val svc = userService
        if (svc == null || !svc.asBinder().isBinderAlive) return null
        return try {
            parseDirectSurfaceState(svc.queryPreviewSurfaceState(displayId, deathToken))
        } catch (t: Throwable) {
            Log.d(TAG, "Shizuku queryPreviewSurfaceState D#$displayId failed: ${t.message}")
            if (svc.asBinder().isBinderAlive.not()) {
                synchronized(bindLock) { userService = null }
                refreshStatus()
            }
            null
        }
    }

    @Throws(IOException::class)
    fun openStreamConnection(readTimeoutMs: Int): DaemonClient.DaemonConnection {
        val svc = userService
        if (svc == null || !svc.asBinder().isBinderAlive) {
            throw IOException("Shizuku UserService not bound")
        }
        val pair = ParcelFileDescriptor.createSocketPair()
        val localFd = pair[0]
        val remoteFd = pair[1]
        try {
            svc.openStream("", remoteFd)
        } catch (t: Throwable) {
            runCatching { remoteFd.close() }
            runCatching { localFd.close() }
            throw IOException("Shizuku openStream failed: ${t.message}", t)
        }
        runCatching { remoteFd.close() }
        val conn = SocketPairDaemonConnection(localFd)
        if (readTimeoutMs > 0) {
            conn.setSoTimeout(readTimeoutMs)
        }
        return conn
    }

    private class SocketPairDaemonConnection(
        private val pfd: ParcelFileDescriptor
    ) : DaemonClient.DaemonConnection {
        private val rawFd = pfd.fileDescriptor
        override val inputStream: InputStream = FileInputStream(rawFd)
        override val outputStream: OutputStream = FileOutputStream(rawFd)

        override fun setSoTimeout(timeoutMs: Int) {
            runCatching {
                val tv = if (timeoutMs > 0) StructTimeval.fromMillis(timeoutMs.toLong()) else StructTimeval.fromMillis(0L)
                Os.setsockoptTimeval(rawFd, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, tv)
            }
        }

        override fun shutdownInput() {
            runCatching { Os.shutdown(rawFd, OsConstants.SHUT_RD) }
        }

        override fun close() {
            runCatching { pfd.close() }
        }
    }
}
