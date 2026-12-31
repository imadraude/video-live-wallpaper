package io.github.codeg0blin.videowallpaper

import kotlin.math.abs

/**
 * Immutable snapshot of the settings shared between [MainActivity] (draft)
 * and [VideoWallpaperService] (applied). Keeping the two separate ensures
 * browsing videos or tweaking crop/speed in the preview never mutates the
 * currently running live wallpaper until the user taps the apply button.
 */
data class WallpaperConfig(
    val videoUri: String?,
    val isGif: Boolean,
    val speed: Float,
    val scalingMode: Int,
    val cropOffsetX: Float,
    val cropOffsetY: Float,
    val renderMode: Int,
    val playbackEngine: Int
) {
    fun hasChangesComparedTo(applied: WallpaperConfig): Boolean {
        if (videoUri.isNullOrBlank()) return false
        return videoUri != applied.videoUri ||
            isGif != applied.isGif ||
            abs(speed - applied.speed) > SPEED_EPSILON ||
            scalingMode != applied.scalingMode ||
            abs(CropPosition.clampOffset(cropOffsetX) - CropPosition.clampOffset(applied.cropOffsetX)) > OFFSET_EPSILON ||
            abs(CropPosition.clampOffset(cropOffsetY) - CropPosition.clampOffset(applied.cropOffsetY)) > OFFSET_EPSILON ||
            renderMode != applied.renderMode ||
            playbackEngine != applied.playbackEngine
    }

    companion object {
        private const val SPEED_EPSILON = 0.0001f
        private const val OFFSET_EPSILON = 0.0005f

        enum class ApplyAction {
            OPEN_PICKER,
            UPDATE_ACTIVE_WALLPAPER
        }

        fun resolveApplyAction(
            isOurWallpaperActive: Boolean,
            hasUnappliedChanges: Boolean
        ): ApplyAction =
            if (isOurWallpaperActive && hasUnappliedChanges) {
                ApplyAction.UPDATE_ACTIVE_WALLPAPER
            } else {
                ApplyAction.OPEN_PICKER
            }
    }
}
