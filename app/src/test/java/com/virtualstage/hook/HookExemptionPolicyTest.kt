package com.virtualstage.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HookExemptionPolicyTest {

    @Test
    fun isPhantomDisplay_ignoresDefaultAndForeignDisplays() {
        val phantomIds = setOf(5, 8)
        assertFalse(HookExemptionPolicy.isPhantomDisplay(0, phantomIds))
        assertFalse(HookExemptionPolicy.isPhantomDisplay(-1, phantomIds))
        assertFalse(HookExemptionPolicy.isPhantomDisplay(2, phantomIds))
        assertTrue(HookExemptionPolicy.isPhantomDisplay(5, phantomIds))
        assertTrue(HookExemptionPolicy.isPhantomDisplay(8, phantomIds))
    }

    @Test
    fun isUidExempt_handlesStagedBlackoutAndMultiUser() {
        val stagedUids = setOf(10250)
        val whitelistUids = setOf(10380)
        val whitelistAppIds = setOf(10380)

        assertFalse(HookExemptionPolicy.isUidExempt(0, stagedUids, true, whitelistUids, whitelistAppIds))
        assertFalse(HookExemptionPolicy.isUidExempt(-1, stagedUids, true, whitelistUids, whitelistAppIds))

        assertTrue(HookExemptionPolicy.isUidExempt(10250, stagedUids, false, whitelistUids, whitelistAppIds))
        assertTrue(HookExemptionPolicy.isUidExempt(10250, stagedUids, true, whitelistUids, whitelistAppIds))

        assertFalse(HookExemptionPolicy.isUidExempt(10380, stagedUids, false, whitelistUids, whitelistAppIds))
        assertTrue(HookExemptionPolicy.isUidExempt(10380, stagedUids, true, whitelistUids, whitelistAppIds))

        // Multi-user / dual-app UIDs with same appId
        assertTrue(HookExemptionPolicy.isUidExempt(1010380, stagedUids, true, whitelistUids, whitelistAppIds))
        assertTrue(HookExemptionPolicy.isUidExempt(99910380, stagedUids, true, whitelistUids, whitelistAppIds))

        // System UID (< FIRST_APPLICATION_UID) should not match by appId modulo
        assertFalse(HookExemptionPolicy.isUidExempt(1000, stagedUids, true, whitelistUids, setOf(1000)))
    }

    @Test
    fun defaultExemptReturnValue_matchesCommonReturnTypes() {
        val voidRes = HookExemptionPolicy.defaultExemptReturnValue(Void.TYPE)
        assertTrue(voidRes.supported)
        assertNull(voidRes.value)

        val boolRes = HookExemptionPolicy.defaultExemptReturnValue(Boolean::class.javaPrimitiveType!!)
        assertTrue(boolRes.supported)
        assertEquals(false, boolRes.value)

        val intRes = HookExemptionPolicy.defaultExemptReturnValue(Int::class.javaPrimitiveType!!)
        assertTrue(intRes.supported)
        assertEquals(0, intRes.value)

        val longRes = HookExemptionPolicy.defaultExemptReturnValue(Long::class.javaPrimitiveType!!)
        assertTrue(longRes.supported)
        assertEquals(0L, longRes.value)

        val strRes = HookExemptionPolicy.defaultExemptReturnValue(String::class.java)
        assertTrue(strRes.supported)
        assertEquals("VirtualStage exempt", strRes.value)

        val listRes = HookExemptionPolicy.defaultExemptReturnValue(List::class.java)
        assertTrue(listRes.supported)
        assertEquals(emptyList<Any>(), listRes.value)

        val setRes = HookExemptionPolicy.defaultExemptReturnValue(Set::class.java)
        assertTrue(setRes.supported)
        assertEquals(emptySet<Any>(), setRes.value)

        val intArrRes = HookExemptionPolicy.defaultExemptReturnValue(IntArray::class.java)
        assertTrue(intArrRes.supported)
        assertEquals(0, (intArrRes.value as IntArray).size)

        val objRes = HookExemptionPolicy.defaultExemptReturnValue(Any::class.java)
        assertTrue(objRes.supported)
        assertNull(objRes.value)

        val floatRes = HookExemptionPolicy.defaultExemptReturnValue(Float::class.javaPrimitiveType!!)
        assertFalse(floatRes.supported)
    }
}
