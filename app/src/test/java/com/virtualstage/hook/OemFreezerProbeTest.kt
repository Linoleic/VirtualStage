package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OemFreezerProbeTest {

    @Test
    fun `filterAndFormatSignatures selects freezer keywords and caps count`() {
        val methods = listOf(
            ProbeMethodSig("getInstance", emptyList(), "OplusHansManager"),
            ProbeMethodSig("freezeUid", listOf("int", "String"), "boolean"),
            ProbeMethodSig("unfreezeUid", listOf("int"), "void"),
            ProbeMethodSig("onScreenStateChanged", listOf("boolean"), "void"),
            ProbeMethodSig("killFrozenProcess", listOf("int"), "int")
        )
        val formatted = OemFreezerProbe.filterAndFormatSignatures(
            "com.android.server.am.OplusHansManager",
            methods,
            maxEntries = 2
        )
        assertTrue(formatted.startsWith("[OEMProbe] Found com.android.server.am.OplusHansManager: "))
        assertTrue(formatted.contains("freezeUid(int,String)->boolean"))
        assertTrue(formatted.contains("unfreezeUid(int)->void"))
        assertFalse(formatted.contains("getInstance"))
        assertFalse(formatted.contains("killFrozenProcess"))
    }

    @Test
    fun `filterAndFormatSignatures handles empty match cleanly`() {
        val formatted = OemFreezerProbe.filterAndFormatSignatures(
            "com.example.Empty",
            listOf(ProbeMethodSig("toString", emptyList(), "String"))
        )
        assertEquals("[OEMProbe] Found com.example.Empty (no matching freezer methods)", formatted)
    }
}
