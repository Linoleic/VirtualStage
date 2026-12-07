package com.virtualstage.hook

import android.util.Log
import com.virtualstage.model.StageConstants
import io.github.libxposed.api.XposedInterface

internal data class ProbeMethodSig(
    val name: String,
    val paramTypes: List<String>,
    val returnType: String
)

/**
 * Pure read-only reflection probe for OEM freezer / killer managers when HyperOS hooks
 * are absent (e.g. ColorOS / OxygenOS / OriginOS / OneUI). Installs ZERO hooks.
 */
internal object OemFreezerProbe {

    private val CANDIDATE_CLASSES = listOf(
        "com.android.server.am.OplusHansManager",
        "com.android.server.am.OplusAppStartupManager",
        "com.android.server.am.OplusAthenaAmManager",
        "com.oplus.os.OplusAthenaManager",
        "com.vivo.services.freezer.FreezerManager",
        "com.android.server.am.FreecessController"
    )

    private val KEYWORDS = listOf("freeze", "frozen", "unfreeze", "hans", "kill", "reclaim")

    internal fun filterAndFormatSignatures(
        className: String,
        methods: List<ProbeMethodSig>,
        maxEntries: Int = 12
    ): String {
        val matched = methods.asSequence()
            .filter { sig ->
                val lower = sig.name.lowercase()
                KEYWORDS.any { lower.contains(it) }
            }
            .distinctBy { "${it.name}(${it.paramTypes.joinToString(",")})->${it.returnType}" }
            .take(maxEntries.coerceAtLeast(1))
            .map { "${it.name}(${it.paramTypes.joinToString(",")})->${it.returnType}" }
            .toList()

        return if (matched.isEmpty()) {
            "[OEMProbe] Found $className (no matching freezer methods)"
        } else {
            "[OEMProbe] Found $className: ${matched.joinToString("; ")}"
        }
    }

    fun probeAndLog(xposed: XposedInterface, cl: ClassLoader): Int {
        var foundCount = 0
        for (className in CANDIDATE_CLASSES) {
            val clazz = runCatching { Class.forName(className, false, cl) }.getOrNull() ?: continue
            foundCount++
            val sigs = runCatching {
                clazz.declaredMethods.map { m ->
                    ProbeMethodSig(
                        name = m.name,
                        paramTypes = m.parameterTypes.map { it.simpleName },
                        returnType = m.returnType.simpleName
                    )
                }
            }.getOrDefault(emptyList())
            xposed.log(Log.INFO, StageConstants.HOOK_TAG, filterAndFormatSignatures(className, sigs))
        }
        return foundCount
    }
}
