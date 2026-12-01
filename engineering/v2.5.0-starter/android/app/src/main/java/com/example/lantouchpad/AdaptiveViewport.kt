package com.example.lantouchpad

import kotlin.math.max
import kotlin.math.min

/** Width breakpoints follow Android's compact / medium / expanded window guidance. */
enum class WindowWidthClass { COMPACT, MEDIUM, EXPANDED }
enum class RemoteFitMode { FIT, FILL, STRETCH }

data class RemotePoint(val x: Float, val y: Float)
data class RemoteRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

object AdaptiveViewport {
    fun widthClass(widthDp: Int): WindowWidthClass = when {
        widthDp < 600 -> WindowWidthClass.COMPACT
        widthDp < 840 -> WindowWidthClass.MEDIUM
        else -> WindowWidthClass.EXPANDED
    }

    /**
     * Returns the remote image's rendered bounds inside a view. For FIT, blank bars are
     * excluded from touch input. For FILL, the image is cropped but the view is fully active.
     */
    fun contentRect(
        viewWidth: Float,
        viewHeight: Float,
        sourceWidth: Float,
        sourceHeight: Float,
        mode: RemoteFitMode
    ): RemoteRect? {
        if (viewWidth <= 0f || viewHeight <= 0f || sourceWidth <= 0f || sourceHeight <= 0f) return null
        if (mode == RemoteFitMode.STRETCH) return RemoteRect(0f, 0f, viewWidth, viewHeight)
        val sx = viewWidth / sourceWidth
        val sy = viewHeight / sourceHeight
        val scale = if (mode == RemoteFitMode.FIT) min(sx, sy) else max(sx, sy)
        val width = sourceWidth * scale
        val height = sourceHeight * scale
        val left = (viewWidth - width) / 2f
        val top = (viewHeight - height) / 2f
        return RemoteRect(left, top, left + width, top + height)
    }

    /** Maps Android view-local coordinates into monitor-relative normalized coordinates. */
    fun mapToNormalized(
        x: Float,
        y: Float,
        rect: RemoteRect,
        mode: RemoteFitMode
    ): RemotePoint? {
        if (rect.width <= 0f || rect.height <= 0f) return null
        if (mode == RemoteFitMode.FIT && (x < rect.left || x > rect.right || y < rect.top || y > rect.bottom)) {
            return null
        }
        return RemotePoint(
            ((x - rect.left) / rect.width).coerceIn(0f, 1f),
            ((y - rect.top) / rect.height).coerceIn(0f, 1f)
        )
    }
}
