package com.virtualstage.daemon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskUnstageCoordinatorTest {

    private class FakeUnstageBackend(
        slots: Map<Int, Pair<Int, List<Int>>>
    ) : TaskUnstageCoordinator.UnstageBackend {
        val slotOwners = linkedMapOf<Int, Int>()
        val slotTasks = linkedMapOf<Int, MutableList<Int>>()
        val releasedSlots = mutableListOf<Int>()
        val pendingReap = mutableListOf<Pair<Int, Int>>()
        val failingMoveTaskIds = mutableSetOf<Int>()
        var recentsStarts = false

        init {
            slots.forEach { (displayId, entry) ->
                slotOwners[displayId] = entry.first
                slotTasks[displayId] = entry.second.toMutableList()
            }
        }

        override fun snapshotSlots(): List<TaskUnstageCoordinator.SlotRef> =
            slotOwners.map { (did, owner) -> TaskUnstageCoordinator.SlotRef(did, owner) }

        override fun queryTaskIdsOnDisplay(displayId: Int): List<Int> =
            slotTasks[displayId]?.toList() ?: emptyList()

        override fun tryStartFromRecents(taskId: Int): Boolean {
            if (!recentsStarts) return false
            slotTasks.values.forEach { it.remove(taskId) }
            return true
        }

        override fun moveTaskToDisplay0Front(taskId: Int) {
            if (taskId in failingMoveTaskIds) throw RuntimeException("move front denied")
            slotTasks.values.forEach { it.remove(taskId) }
        }

        override fun moveTaskToDisplay0Bottom(taskId: Int) {
            if (taskId in failingMoveTaskIds) throw RuntimeException("move bottom denied")
            slotTasks.values.forEach { it.remove(taskId) }
        }

        override fun markAnimatedReturnPendingReap(displayId: Int, taskId: Int) {
            pendingReap.add(displayId to taskId)
        }

        override fun releaseSlotIfPresent(displayId: Int) {
            releasedSlots.add(displayId)
            slotOwners.remove(displayId)
            slotTasks.remove(displayId)
        }

        override fun sleepMs(ms: Long) {
            // No real sleep in JVM unit tests
        }
    }

    private val coordinator = TaskUnstageCoordinator()

    @Test
    fun singleUnstageDoesNotReleaseSlotWhenTaskFailsToMove() {
        val backend = FakeUnstageBackend(mapOf(10 to (100 to listOf(100))))
        backend.failingMoveTaskIds.add(100)

        val res = coordinator.unstageSingle(100, false, backend)

        assertFalse(res.unstaged)
        assertTrue(res.error.contains("move bottom denied"))
        assertTrue(backend.releasedSlots.isEmpty())
        assertTrue(backend.slotOwners.containsKey(10))
    }

    @Test
    fun singleUnstageReleasesSlotOnlyAfterTaskLeaves() {
        val backend = FakeUnstageBackend(mapOf(10 to (100 to listOf(100))))

        val res = coordinator.unstageSingle(100, false, backend)

        assertTrue(res.unstaged)
        assertFalse(res.animatedReturn)
        assertEquals(listOf(10), backend.releasedSlots)
    }

    @Test
    fun singleUnstageHandlesAnimatedRecentsReturn() {
        val backend = FakeUnstageBackend(mapOf(10 to (100 to listOf(100))))
        backend.recentsStarts = true

        val res = coordinator.unstageSingle(100, true, backend)

        assertTrue(res.unstaged)
        assertTrue(res.animatedReturn)
        assertEquals(listOf(10 to 100), backend.pendingReap)
        assertTrue(backend.releasedSlots.isEmpty())
    }

    @Test
    fun unstageAllPartialFailureReleasesOnlyEmptiedSlots() {
        val backend = FakeUnstageBackend(
            mapOf(
                10 to (101 to listOf(101)),
                20 to (202 to listOf(202))
            )
        )
        backend.failingMoveTaskIds.add(202)

        val res = coordinator.unstageAll(false, backend)

        assertFalse(res.unstagedAll)
        assertEquals(listOf(202), res.failedTaskIds)
        assertEquals(listOf(10), backend.releasedSlots)
        assertTrue(backend.slotOwners.containsKey(20))
    }

    @Test
    fun unstageAllForceReleasesAllSlotsEvenWhenMigrationThrows() {
        val backend = FakeUnstageBackend(
            mapOf(
                10 to (101 to listOf(101)),
                20 to (202 to listOf(202))
            )
        )
        backend.failingMoveTaskIds.add(101)
        backend.failingMoveTaskIds.add(202)

        val res = coordinator.unstageAll(true, backend)

        assertTrue(res.unstagedAll)
        assertTrue(res.failedTaskIds.isEmpty())
        assertEquals(listOf(10, 20), backend.releasedSlots)
    }
}
