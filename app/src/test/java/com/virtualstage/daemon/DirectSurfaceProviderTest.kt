package com.virtualstage.daemon

import android.os.IBinder
import android.view.Surface
import java.io.FileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectSurfaceProviderTest {

    private class FakeBinder : IBinder {
        override fun getInterfaceDescriptor(): String? = null
        override fun pingBinder(): Boolean = true
        override fun isBinderAlive(): Boolean = true
        override fun queryLocalInterface(descriptor: String) = null
        override fun dump(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) = Unit
        override fun transact(code: Int, data: android.os.Parcel, reply: android.os.Parcel?, flags: Int) = false
        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = Unit
        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int) = true
    }

    private fun fakeSurface(): Surface {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val theUnsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val allocateInstance = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocateInstance.invoke(theUnsafe, Surface::class.java) as Surface
    }

    @Test
    fun registerAndTakeIsSingleUse() {
        var now = 1000L
        val registry = PendingSurfaceRegistry(ttlMs = 5000L, clock = { now })
        val surface = fakeSurface()
        val token = FakeBinder()

        val nonce = registry.register(displayId = 2, surface = surface, deathToken = token)
        assertEquals(32, nonce.length)

        val first = registry.take(nonce)
        assertNotNull(first)
        assertEquals(2, first!!.displayId)
        assertTrue(first.surface === surface)
        assertTrue(first.deathToken === token)

        assertNull(registry.take(nonce))
    }

    @Test
    fun cancelRemovesPendingOfferBeforePickup() {
        val registry = PendingSurfaceRegistry(ttlMs = 5000L, clock = { 1000L })
        val nonce = registry.register(displayId = 4, surface = fakeSurface(), deathToken = FakeBinder())

        registry.cancel(nonce)
        assertNull(registry.take(nonce))
    }

    @Test
    fun expiredOfferReturnsNullAndIsPruned() {
        var now = 10_000L
        val registry = PendingSurfaceRegistry(ttlMs = 5000L, clock = { now })
        val nonce = registry.register(displayId = 9, surface = fakeSurface(), deathToken = FakeBinder())

        now = 15_000L
        assertNull(registry.take(nonce))
    }

    @Test
    fun callerUidAllowlistMatchesPrivilegedUidsOnly() {
        assertTrue(isAllowedDirectSurfaceCallerUid(0))
        assertTrue(isAllowedDirectSurfaceCallerUid(1000))
        assertTrue(isAllowedDirectSurfaceCallerUid(2000))
        assertFalse(isAllowedDirectSurfaceCallerUid(10001))
        assertFalse(isAllowedDirectSurfaceCallerUid(10373))
        assertFalse(isAllowedDirectSurfaceCallerUid(-1))
    }
}
