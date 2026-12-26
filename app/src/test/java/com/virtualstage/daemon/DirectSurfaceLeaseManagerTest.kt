package com.virtualstage.daemon

import android.os.IBinder
import android.os.RemoteException
import android.view.Surface
import java.io.FileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectSurfaceLeaseManagerTest {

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

    private class FakeBackend : DirectSurfaceLeaseManager.SurfaceLeaseBackend {
        var nextHandleId = 1
        var attachAvailable = true
        var activeHandle: Any? = null
        var geometry: DirectSurfaceLeaseManager.Geometry? =
            DirectSurfaceLeaseManager.Geometry(1080, 2400, 0, 1080, 2400)
        val detachedHandles = mutableListOf<Any>()

        override fun attach(displayId: Int, surface: Surface?): DirectSurfaceLeaseManager.AttachHandle? {
            if (!attachAvailable || geometry == null) return null
            val handle = "lease-${nextHandleId++}-d$displayId"
            activeHandle = handle
            return DirectSurfaceLeaseManager.AttachHandle(handle, geometry)
        }

        override fun isLeaseActive(leaseHandle: Any?): Boolean =
            leaseHandle != null && leaseHandle == activeHandle

        override fun detach(leaseHandle: Any?) {
            if (leaseHandle != null) {
                detachedHandles.add(leaseHandle)
                if (activeHandle == leaseHandle) {
                    activeHandle = null
                }
            }
        }

        override fun queryGeometry(displayId: Int): DirectSurfaceLeaseManager.Geometry? = geometry
    }

    private class FakeDeathMonitor : DirectSurfaceLeaseManager.DeathMonitor {
        var throwOnLink = false
        val linked = mutableMapOf<IBinder, IBinder.DeathRecipient>()
        var unlinkCount = 0

        override fun link(token: IBinder, recipient: IBinder.DeathRecipient) {
            if (throwOnLink) throw RemoteException("dead client")
            linked[token] = recipient
        }

        override fun unlink(token: IBinder, recipient: IBinder.DeathRecipient) {
            if (linked.remove(token) === recipient) {
                unlinkCount++
            }
        }

        fun fireBinderDied(token: IBinder) {
            linked[token]?.binderDied()
        }
    }

    private fun fakeSurface(): Surface {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val theUnsafe = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        val allocateInstance = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocateInstance.invoke(theUnsafe, Surface::class.java) as Surface
    }

    @Test
    fun attachAndDetachWithMatchingToken() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)
        val token = FakeBinder()
        var released = 0

        val res = manager.attach(5, fakeSurface(), true, token) { released++ }
        assertTrue(res.ok)
        assertEquals(5, res.displayId)
        assertEquals(1080, res.geometry.logicalWidth)
        assertEquals(2400, res.geometry.logicalHeight)
        assertEquals(1, death.linked.size)

        val state = manager.queryState(5, token)
        assertTrue(state.active)
        assertEquals(1080, state.geometry.logicalWidth)

        assertTrue(manager.detach(5, token))
        assertEquals(1, backend.detachedHandles.size)
        assertEquals(1, death.unlinkCount)
        assertEquals(1, released)
        assertFalse(manager.queryState(5, token).active)
    }

    @Test
    fun detachWithMismatchedTokenIsIgnored() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)
        val ownerToken = FakeBinder()
        val staleToken = FakeBinder()
        var released = 0

        assertTrue(manager.attach(7, fakeSurface(), true, ownerToken) { released++ }.ok)
        assertFalse(manager.detach(7, staleToken))
        assertTrue(backend.detachedHandles.isEmpty())
        assertEquals(0, released)
        assertTrue(manager.queryState(7, ownerToken).active)
    }

    @Test
    fun supersedingAttachReleasesOldSurfaceWithoutDetachingNewLease() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)
        val oldToken = FakeBinder()
        val newToken = FakeBinder()
        var oldReleased = 0
        var newReleased = 0

        assertTrue(manager.attach(3, fakeSurface(), true, oldToken) { oldReleased++ }.ok)
        assertTrue(manager.attach(3, fakeSurface(), true, newToken) { newReleased++ }.ok)

        assertEquals(1, oldReleased)
        assertEquals(0, newReleased)
        assertTrue(backend.detachedHandles.isEmpty())
        assertFalse(manager.queryState(3, oldToken).active)
        assertTrue(manager.queryState(3, newToken).active)
        assertFalse(manager.detach(3, oldToken))
        assertTrue(backend.detachedHandles.isEmpty())
    }

    @Test
    fun binderDiedAutoDetachesAndReleasesSurface() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)
        val token = FakeBinder()
        var released = 0

        assertTrue(manager.attach(9, fakeSurface(), true, token) { released++ }.ok)
        death.fireBinderDied(token)

        assertEquals(1, backend.detachedHandles.size)
        assertEquals(1, released)
        assertFalse(manager.queryState(9, token).active)
    }

    @Test
    fun linkToDeathFailureRollsBackLeaseAndReleasesSurface() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor().apply { throwOnLink = true }
        val manager = DirectSurfaceLeaseManager(backend, death)
        val token = FakeBinder()
        var released = 0

        val res = manager.attach(4, fakeSurface(), true, token) { released++ }
        assertFalse(res.ok)
        assertNull(res.geometry)
        assertEquals(1, backend.detachedHandles.size)
        assertEquals(1, released)
        assertNull(backend.activeHandle)
    }

    @Test
    fun queryStateCleansUpWhenBackendLeaseBecomesInactiveOrMissing() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)
        val token = FakeBinder()
        var released = 0

        assertTrue(manager.attach(6, fakeSurface(), true, token) { released++ }.ok)
        backend.activeHandle = null

        val state = manager.queryState(6, token)
        assertFalse(state.active)
        assertEquals(1, death.unlinkCount)
        assertEquals(1, released)
    }

    @Test
    fun querySlotGeometryPeeksWithoutActiveLease() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)

        val geo = manager.querySlotGeometry(11)
        assertNotNull(geo)
        assertEquals(1080, geo.slotWidth)
        assertEquals(2400, geo.slotHeight)
        assertNull(manager.querySlotGeometry(0))
        assertNull(manager.querySlotGeometry(-3))
        assertTrue(death.linked.isEmpty())
    }

    @Test
    fun releaseAllDetachesAndReleasesEveryActiveLease() {
        val backend = FakeBackend()
        val death = FakeDeathMonitor()
        val manager = DirectSurfaceLeaseManager(backend, death)
        val t1 = FakeBinder()
        val t2 = FakeBinder()
        var r1 = 0
        var r2 = 0

        assertTrue(manager.attach(1, fakeSurface(), true, t1) { r1++ }.ok)
        assertTrue(manager.attach(2, fakeSurface(), true, t2) { r2++ }.ok)
        manager.releaseAll()

        assertEquals(2, backend.detachedHandles.size)
        assertEquals(2, death.unlinkCount)
        assertEquals(1, r1)
        assertEquals(1, r2)
        assertFalse(manager.queryState(1, t1).active)
        assertFalse(manager.queryState(2, t2).active)
    }
}
