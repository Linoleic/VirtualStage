package com.virtualstage.daemon

import android.os.IBinder
import org.json.JSONObject

internal data class DirectSurfaceHandle(
    val viaShizuku: Boolean,
    val deathToken: IBinder,
    val rootNonce: String? = null
)

internal data class DirectSurfaceState(
    val ok: Boolean = false,
    val active: Boolean = false,
    val displayId: Int = -1,
    val logicalWidth: Int = 0,
    val logicalHeight: Int = 0,
    val rotation: Int = 0,
    val slotWidth: Int = 0,
    val slotHeight: Int = 0,
    val error: String = ""
)

internal fun parseDirectSurfaceState(raw: String?): DirectSurfaceState {
    if (raw.isNullOrBlank()) {
        return DirectSurfaceState(ok = false, active = false, error = "empty response")
    }
    return try {
        val obj = JSONObject(raw)
        DirectSurfaceState(
            ok = obj.optBoolean("ok", false),
            active = obj.optBoolean("active", false),
            displayId = obj.optInt("displayId", -1),
            logicalWidth = obj.optInt("logicalWidth", 0),
            logicalHeight = obj.optInt("logicalHeight", 0),
            rotation = obj.optInt("rotation", 0),
            slotWidth = obj.optInt("slotWidth", 0),
            slotHeight = obj.optInt("slotHeight", 0),
            error = obj.optString("error", "")
        )
    } catch (t: Throwable) {
        DirectSurfaceState(ok = false, active = false, error = t.message ?: "invalid response")
    }
}
