package com.virtualstage.hook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorOsKeepAliveHooksTest {

    @Suppress("unused")
    private class FakeHansPackage(
        private val uid: Int,
        private val pkgName: String?
    ) {
        fun getUid(): Int = uid
        fun getPkgName(): String? = pkgName
    }

    @Test
    fun `isHansPackageExempt matches either uid or package name`() {
        val exemptByUid = FakeHansPackage(uid = 10363, pkgName = "com.example.other")
        val exemptByPkg = FakeHansPackage(uid = 10999, pkgName = "com.tencent.mobileqq")
        val notExempt = FakeHansPackage(uid = 10888, pkgName = "com.example.other")

        val uidCheck: (Int) -> Boolean = { it == 10363 }
        val pkgCheck: (String) -> Boolean = { it == "com.tencent.mobileqq" }

        assertTrue(ColorOsKeepAliveHooks.isHansPackageExempt(exemptByUid, uidCheck, pkgCheck))
        assertTrue(ColorOsKeepAliveHooks.isHansPackageExempt(exemptByPkg, uidCheck, pkgCheck))
        assertFalse(ColorOsKeepAliveHooks.isHansPackageExempt(notExempt, uidCheck, pkgCheck))
        assertFalse(ColorOsKeepAliveHooks.isHansPackageExempt(null, uidCheck, pkgCheck))
    }
}
