package com.virtualstage.daemon

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.view.Surface
import java.security.SecureRandom

internal data class PendingSurfaceOffer(
    val displayId: Int,
    val surface: Surface,
    val deathToken: IBinder,
    val createdAtMs: Long
)

internal class PendingSurfaceRegistry(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val lock = Any()
    private val secureRandom = SecureRandom()
    private val pending = LinkedHashMap<String, PendingSurfaceOffer>()

    fun register(displayId: Int, surface: Surface, deathToken: IBinder): String {
        val now = clock()
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val nonce = bytes.joinToString("") { "%02x".format(it) }
        synchronized(lock) {
            pruneExpiredLocked(now)
            pending[nonce] = PendingSurfaceOffer(
                displayId = displayId,
                surface = surface,
                deathToken = deathToken,
                createdAtMs = now
            )
        }
        return nonce
    }

    fun take(nonce: String?): PendingSurfaceOffer? {
        if (nonce.isNullOrBlank()) return null
        val now = clock()
        synchronized(lock) {
            pruneExpiredLocked(now)
            return pending.remove(nonce)
        }
    }

    fun cancel(nonce: String?) {
        if (nonce.isNullOrBlank()) return
        synchronized(lock) {
            pending.remove(nonce)
        }
    }

    private fun pruneExpiredLocked(nowMs: Long) {
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.createdAtMs >= ttlMs) {
                it.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_TTL_MS = 5_000L
    }
}

internal fun isAllowedDirectSurfaceCallerUid(uid: Int): Boolean =
    uid == 0 || uid == Process.SYSTEM_UID || uid == 2000

/**
 * Internal ContentProvider invoked solely by privileged Root/system/shell daemons
 * (via {@code IActivityManager.getContentProviderExternal}) to retrieve a single-use
 * pending {@link Surface} and client {@link IBinder} death token for Direct Surface preview.
 */
class DirectSurfaceProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_TAKE_SURFACE) return null
        if (!isAllowedDirectSurfaceCallerUid(Binder.getCallingUid())) return null
        val offer = registry.take(arg) ?: return null
        return Bundle().apply {
            putInt(EXTRA_DISPLAY_ID, offer.displayId)
            putParcelable(EXTRA_SURFACE, offer.surface)
            putBinder(EXTRA_DEATH_TOKEN, offer.deathToken)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        const val AUTHORITY_SUFFIX = ".directsurface"
        const val METHOD_TAKE_SURFACE = "take_surface"
        const val EXTRA_DISPLAY_ID = "display_id"
        const val EXTRA_SURFACE = "surface"
        const val EXTRA_DEATH_TOKEN = "death_token"

        private val registry = PendingSurfaceRegistry()

        internal fun registerPendingSurface(
            displayId: Int,
            surface: Surface,
            deathToken: IBinder
        ): String = registry.register(displayId, surface, deathToken)

        internal fun cancelPendingSurface(nonce: String?) {
            registry.cancel(nonce)
        }
    }
}
