package com.virtualstage.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StageResultTest {

    @Test
    fun parseStatusResultDistinguishesDisconnectedInvalidAndError() {
        assertTrue(StageResultParser.parseStatusResult(null) is StageResult.Disconnected)
        assertTrue(StageResultParser.parseStatusResult("   ") is StageResult.Disconnected)

        val invalid = StageResultParser.parseStatusResult("{broken")
        assertTrue(invalid is StageResult.Failure)
        assertFalse((invalid as StageResult.Failure).retryable)

        val err = StageResultParser.parseStatusResult("""{"ok":false,"error":"permission denied"}""")
        assertTrue(err is StageResult.Failure)
        assertEquals("permission denied", (err as StageResult.Failure).reason)

        val ok = StageResultParser.parseStatusResult(
            """{"ok":true,"pid":42,"sessionHistoryCount":50,"sessionHistoryRevision":57}"""
        )
        assertTrue(ok.isSuccess)
        val status = ok.getOrNull()!!
        assertEquals(42, status.pid)
        assertEquals(50, status.sessionHistoryCount)
        assertEquals(57L, status.sessionHistoryRevision)
    }

    @Test
    fun parseStageTaskResultUsesExplicitFlagAndFallsBackToPositiveId() {
        val explicitFail = StageResultParser.parseStageTaskResult(
            """{"ok":true,"stagedTaskId":12,"staged":false,"operationError":"failed"}"""
        ).getOrNull()!!
        assertFalse(explicitFail.staged)
        assertEquals(12, explicitFail.stagedTaskId)
        assertEquals("failed", explicitFail.operationError)

        val legacyOk = StageResultParser.parseStageTaskResult(
            """{"ok":true,"vdId":7}""",
            idKey = "vdId",
            flagKey = "created"
        ).getOrNull()!!
        assertTrue(legacyOk.staged)
        assertEquals(7, legacyOk.stagedTaskId)
    }

    @Test
    fun parseUnstageSingleResultHandlesExplicitAndLegacyResponses() {
        val failed = StageResultParser.parseUnstageSingleResult(
            """{"ok":true,"unstaged":false,"operationError":"task stuck","stagedTasks":[]}""",
            taskId = 10
        ).getOrNull()!!
        assertFalse(failed.unstagedAll)
        assertEquals(listOf(10), failed.failedTaskIds)
        assertEquals("task stuck", failed.operationError)

        val legacyStillStaged = StageResultParser.parseUnstageSingleResult(
            """{"ok":true,"stagedTasks":[{"taskId":10,"packageName":"com.demo"}]}""",
            taskId = 10
        ).getOrNull()!!
        assertFalse(legacyStillStaged.unstagedAll)

        val legacyRemoved = StageResultParser.parseUnstageSingleResult(
            """{"ok":true,"stagedTasks":[]}""",
            taskId = 10
        ).getOrNull()!!
        assertTrue(legacyRemoved.unstagedAll)
    }

    @Test
    fun parseUnstageAllResultParsesPartialFailures() {
        val partial = StageResultParser.parseUnstageAllResult(
            """{"ok":true,"unstagedAll":false,"failedTaskIds":[11,22],"operationError":"Failed to return tasks: [11, 22]"}"""
        ).getOrNull()!!
        assertFalse(partial.unstagedAll)
        assertEquals(listOf(11, 22), partial.failedTaskIds)

        val legacyEmpty = StageResultParser.parseUnstageAllResult("""{"ok":true,"stagedTasks":[]}""").getOrNull()!!
        assertTrue(legacyEmpty.unstagedAll)
        assertTrue(legacyEmpty.failedTaskIds.isEmpty())
    }

    @Test
    fun parseSaveConfigAckHandlesGlobalPersistedAndLegacy() {
        val failedGlobal = StageResultParser.parseSaveConfigAck(
            """{"ok":true,"daemonApplied":true,"globalPersisted":false}"""
        ).getOrNull()!!
        assertTrue(failedGlobal.daemonApplied)
        assertFalse(failedGlobal.globalPersisted)

        val legacy = StageResultParser.parseSaveConfigAck("""{"ok":true}""").getOrNull()!!
        assertTrue(legacy.daemonApplied)
        assertTrue(legacy.globalPersisted)

        assertNull(StageResultParser.parseSaveConfigAck(null).getOrNull())
    }

    @Test
    fun parseAdbBindAndUnbindAndStatusBindings() {
        val raw = """
            {
              "ok": true,
              "bound": true,
              "boundDisplayId": 12,
              "boundPort": 5557,
              "adbBridge": {
                "running": true,
                "port": 5556,
                "bindings": [
                  {"displayId": 12, "port": 5557, "bindHost": "127.0.0.1", "allowLan": false, "activeClients": 1, "primary": false, "packageName": "com.demo"}
                ]
              }
            }
        """.trimIndent()
        val bindRes = StageResultParser.parseAdbBindResult(raw).getOrNull()!!
        assertTrue(bindRes.ok)
        assertEquals(12, bindRes.displayId)
        assertEquals(5557, bindRes.port)
        assertEquals(1, bindRes.status.adbBridge.bindings.size)
        val b = bindRes.status.adbBridge.bindings.single()
        assertEquals(12, b.displayId)
        assertEquals(5557, b.port)
        assertEquals("com.demo", b.packageName)
        assertEquals(1, b.activeClients)
        assertFalse(b.primary)

        val unbindRes = StageResultParser.parseAdbUnbindResult(
            """{"ok":true,"unbound":true,"unboundDisplayId":12}"""
        ).getOrNull()!!
        assertTrue(unbindRes.ok)
        assertEquals(12, unbindRes.displayId)
    }
}
