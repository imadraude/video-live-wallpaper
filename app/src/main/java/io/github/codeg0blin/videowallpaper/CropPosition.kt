package io.github.codeg0blin.videowallpaper

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure math for positioning cropped video and GIF frames in Fill mode.
 *
 * Offsets are normalized in [0f, 1f] along the displayed (post-rotation) axes:
 * - 0.5f centers the frame (default, matching existing behavior)
 * - 0f aligns the left / top edge of the media with the viewport
 * - 1f aligns the right / bottom edge of the media with the viewport
 */
object CropPosition {
    const val DEFAULT_OFFSET = 0.5f
    private const val CENTER_EPSILON = 0.001f
    private const val MIN_PAN_PX = 4f

    data class TextureRect(
        val u0: Float,
        val v0: Float,
        val u1: Float,
        val v1: Float
    )

    data class PreviewLayout(
        val contentWidth: Int,
        val contentHeight: Int,
        val maxPanX: Float,
        val maxPanY: Float,
        val translationX: Float,
        val translationY: Float
    ) {
        val canPanX: Boolean get() = maxPanX >= MIN_PAN_PX
        val canPanY: Boolean get() = maxPanY >= MIN_PAN_PX
        val canPan: Boolean get() = canPanX || canPanY
    }

    fun clampOffset(offset: Float): Float =
        if (offset.isFinite()) offset.coerceIn(0f, 1f) else DEFAULT_OFFSET

    fun isCentered(offsetX: Float, offsetY: Float): Boolean =
        abs(clampOffset(offsetX) - DEFAULT_OFFSET) <= CENTER_EPSILON &&
            abs(clampOffset(offsetY) - DEFAULT_OFFSET) <= CENTER_EPSILON

    /**
     * Computes the sampled texture rectangle in displayed space for Fill mode.
     * Falls back to the full texture (0..1) when dimensions are invalid.
     */
    fun computeFillTextureRect(
        viewportWidth: Int,
        viewportHeight: Int,
        mediaWidth: Int,
        mediaHeight: Int,
        offsetX: Float,
        offsetY: Float
    ): TextureRect {
        if (viewportWidth <= 0 || viewportHeight <= 0 || mediaWidth <= 0 || mediaHeight <= 0) {
            return TextureRect(0f, 0f, 1f, 1f)
        }
        val viewportAspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val mediaAspect = mediaWidth.toFloat() / mediaHeight.toFloat()

        return if (mediaAspect > viewportAspect) {
            val visibleFraction = (viewportAspect / mediaAspect).coerceIn(0f, 1f)
            val maxOffset = 1f - visibleFraction
            val u0 = maxOffset * clampOffset(offsetX)
            TextureRect(u0 = u0, v0 = 0f, u1 = u0 + visibleFraction, v1 = 1f)
        } else {
            val visibleFraction = (mediaAspect / viewportAspect).coerceIn(0f, 1f)
            val maxOffset = 1f - visibleFraction
            val v0 = maxOffset * clampOffset(offsetY)
            TextureRect(u0 = 0f, v0 = v0, u1 = 1f, v1 = v0 + visibleFraction)
        }
    }

    /**
     * Computes the oversized child view dimensions and translation needed to
     * mirror [computeFillTextureRect] inside an Android preview container.
     */
    fun computePreviewLayout(
        viewportWidth: Int,
        viewportHeight: Int,
        mediaWidth: Int,
        mediaHeight: Int,
        offsetX: Float,
        offsetY: Float
    ): PreviewLayout {
        if (viewportWidth <= 0 || viewportHeight <= 0 || mediaWidth <= 0 || mediaHeight <= 0) {
            return PreviewLayout(
                contentWidth = viewportWidth.coerceAtLeast(0),
                contentHeight = viewportHeight.coerceAtLeast(0),
                maxPanX = 0f,
                maxPanY = 0f,
                translationX = 0f,
                translationY = 0f
            )
        }
        val viewportAspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val mediaAspect = mediaWidth.toFloat() / mediaHeight.toFloat()

        val contentWidth: Int
        val contentHeight: Int
        if (mediaAspect > viewportAspect) {
            contentHeight = viewportHeight
            contentWidth = (viewportHeight * mediaAspect).roundToInt().coerceAtLeast(viewportWidth)
        } else {
            contentWidth = viewportWidth
            contentHeight = (viewportWidth / mediaAspect).roundToInt().coerceAtLeast(viewportHeight)
        }

        val maxPanX = (contentWidth - viewportWidth).toFloat().coerceAtLeast(0f)
        val maxPanY = (contentHeight - viewportHeight).toFloat().coerceAtLeast(0f)
        val tx = if (maxPanX > 0f) (DEFAULT_OFFSET - clampOffset(offsetX)) * maxPanX else 0f
        val ty = if (maxPanY > 0f) (DEFAULT_OFFSET - clampOffset(offsetY)) * maxPanY else 0f

        return PreviewLayout(
            contentWidth = contentWidth,
            contentHeight = contentHeight,
            maxPanX = maxPanX,
            maxPanY = maxPanY,
            translationX = tx,
            translationY = ty
        )
    }

    /**
     * Applies a finger drag delta in pixels to a normalized offset.
     * Dragging right (dx > 0) reveals content further left (smaller offset).
     */
    fun dragOffset(currentOffset: Float, deltaPx: Float, maxPanPx: Float): Float {
        val clamped = clampOffset(currentOffset)
        if (!deltaPx.isFinite() || !maxPanPx.isFinite() || maxPanPx < MIN_PAN_PX) return clamped
        return (clamped - deltaPx / maxPanPx).coerceIn(0f, 1f)
    }
}
