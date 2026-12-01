package com.example.lantouchpad

import android.view.MotionEvent
import org.json.JSONArray
import org.json.JSONObject

/**
 * Converts Android MotionEvent pointer frames into protocol-v3 touch_frame messages.
 * Coordinates are normalized to the selected remote monitor's visible content rectangle.
 * The receiver must submit the complete active contact set on every frame, including the
 * pointer which is transitioning UP; it then removes that contact after InjectTouchInput.
 */
object TouchFrameProtocol {
    private const val TYPE = "touch_frame"

    data class NormalizedPoint(val x: Float, val y: Float)

    fun fromMotionEvent(
        event: MotionEvent,
        displayId: Int,
        sequence: Long,
        primaryPointerId: Int,
        mapToRemote: (Float, Float) -> NormalizedPoint?,
        lastKnownPoint: (Int) -> NormalizedPoint? = { null }
    ): JSONObject? {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            return JSONObject()
                .put("type", "touch_cancel")
                .put("display", displayId)
                .put("seq", sequence)
                .put("event_time_ms", event.eventTime)
        }

        if (action !in setOf(
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_MOVE,
                MotionEvent.ACTION_POINTER_UP,
                MotionEvent.ACTION_UP
            )) return null

        val changedIndex = event.actionIndex
        val changedPointerId = if (action == MotionEvent.ACTION_MOVE) -1
            else event.getPointerId(changedIndex)
        val changedPhase = when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> "down"
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> "up"
            else -> "move"
        }

        val contacts = JSONArray()
        for (index in 0 until event.pointerCount) {
            val pointerId = event.getPointerId(index)
            val phase = if (pointerId == changedPointerId) changedPhase else "move"
            val mapped = mapToRemote(event.getX(index), event.getY(index))
            val point = mapped ?: if (phase == "down") null else lastKnownPoint(pointerId)
            if (point == null && phase != "down") {
                // Never silently drop an active contact: if FIT letterboxing or a layout
                // transition removes its coordinates, cancel the complete gesture so
                // Windows cannot retain a stuck finger/button state.
                return JSONObject().put("type", "touch_cancel").put("display", displayId)
                    .put("seq", sequence).put("event_time_ms", event.eventTime)
            }
            if (point == null) continue // A fresh DOWN outside the remote image is ignored.
            contacts.put(
                JSONObject()
                    .put("id", pointerId)
                    .put("phase", phase)
                    .put("x", point.x.coerceIn(0f, 1f).toDouble())
                    .put("y", point.y.coerceIn(0f, 1f).toDouble())
                    .put("pressure", event.getPressure(index).coerceIn(0f, 1f).toDouble())
                    .put("orientation_deg", Math.toDegrees(event.getOrientation(index).toDouble()).toInt().mod(360))
                    .put("primary", pointerId == primaryPointerId)
            )
        }
        if (contacts.length() == 0) return null

        // Protocol frames require exactly one primary contact. Preserve the requested
        // primary when present; if it has just left, promote the first remaining contact.
        var primaryFound = false
        for (i in 0 until contacts.length()) {
            val item = contacts.getJSONObject(i)
            val isRequestedPrimary = item.optInt("id", -1) == primaryPointerId
            item.put("primary", isRequestedPrimary && !primaryFound)
            if (isRequestedPrimary && !primaryFound) primaryFound = true
        }
        if (!primaryFound) contacts.getJSONObject(0).put("primary", true)

        return JSONObject()
            .put("type", TYPE)
            .put("display", displayId)
            .put("seq", sequence)
            .put("event_time_ms", event.eventTime)
            .put("contacts", contacts)
    }
}
