package com.virtualstage.hook

import java.util.Collections

/**
 * Pure-JVM policy helpers for VirtualStage system_server hooks.
 */
internal object HookExemptionPolicy {
    const val FIRST_APPLICATION_UID = 10_000
    const val PER_USER_RANGE = 100_000

    data class ExemptReturnResult(
        val supported: Boolean,
        val value: Any?
    )

    fun isPhantomDisplay(displayId: Int, phantomDisplayIds: Set<Int>): Boolean {
        return displayId > 0 && displayId in phantomDisplayIds
    }

    fun isUidExempt(
        uid: Int,
        stagedUids: Set<Int>,
        blackoutActive: Boolean,
        whitelistUids: Set<Int>,
        whitelistAppIds: Set<Int>
    ): Boolean {
        if (uid <= 0) return false
        if (uid in stagedUids) return true
        if (blackoutActive) {
            if (uid in whitelistUids) return true
            if (uid >= FIRST_APPLICATION_UID && (uid % PER_USER_RANGE) in whitelistAppIds) {
                return true
            }
        }
        return false
    }

    fun defaultExemptReturnValue(
        returnType: Class<*>,
        stringResult: String = "VirtualStage exempt"
    ): ExemptReturnResult {
        return when {
            returnType == Void.TYPE || returnType == Void::class.java ->
                ExemptReturnResult(true, null)
            returnType == Boolean::class.javaPrimitiveType || returnType == Boolean::class.javaObjectType ->
                ExemptReturnResult(true, false)
            returnType == Int::class.javaPrimitiveType || returnType == Int::class.javaObjectType ->
                ExemptReturnResult(true, 0)
            returnType == Long::class.javaPrimitiveType || returnType == Long::class.javaObjectType ->
                ExemptReturnResult(true, 0L)
            returnType == String::class.java ->
                ExemptReturnResult(true, stringResult)
            List::class.java.isAssignableFrom(returnType) ->
                ExemptReturnResult(true, Collections.emptyList<Any>())
            Set::class.java.isAssignableFrom(returnType) ->
                ExemptReturnResult(true, Collections.emptySet<Any>())
            returnType == IntArray::class.java ->
                ExemptReturnResult(true, IntArray(0))
            !returnType.isPrimitive ->
                ExemptReturnResult(true, null)
            else ->
                ExemptReturnResult(false, null)
        }
    }
}
