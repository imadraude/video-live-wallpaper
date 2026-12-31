package io.github.codeg0blin.videowallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperConfigTest {
    private val base = WallpaperConfig(
        videoUri = "content://media/video/1",
        isGif = false,
        speed = 1.0f,
        scalingMode = 2,
        cropOffsetX = 0.5f,
        cropOffsetY = 0.5f,
        renderMode = RenderModePolicy.COMPATIBLE,
        playbackEngine = PlaybackEnginePolicy.MEDIA3
    )

    @Test fun identicalConfigsHaveNoChanges() {
        assertFalse(base.hasChangesComparedTo(base.copy()))
        assertFalse(base.hasChangesComparedTo(base.copy(cropOffsetX = 0.5002f, speed = 1.00005f)))
    }

    @Test fun emptyDraftUriNeverCountsAsApplicableChange() {
        assertFalse(base.copy(videoUri = null).hasChangesComparedTo(base))
        assertFalse(base.copy(videoUri = "").hasChangesComparedTo(base))
    }

    @Test fun detectsChangesInAnyEditableField() {
        assertTrue(base.copy(videoUri = "content://media/video/2").hasChangesComparedTo(base))
        assertTrue(base.copy(isGif = true).hasChangesComparedTo(base))
        assertTrue(base.copy(speed = 1.25f).hasChangesComparedTo(base))
        assertTrue(base.copy(scalingMode = 1).hasChangesComparedTo(base))
        assertTrue(base.copy(cropOffsetX = 0.2f).hasChangesComparedTo(base))
        assertTrue(base.copy(cropOffsetY = 0.8f).hasChangesComparedTo(base))
        assertTrue(base.copy(renderMode = RenderModePolicy.EFFICIENT).hasChangesComparedTo(base))
        assertTrue(base.copy(playbackEngine = PlaybackEnginePolicy.MEDIA_PLAYER).hasChangesComparedTo(base))
    }

    @Test fun resolveApplyActionUpdatesActiveWallpaperOnlyWhenDirty() {
        assertEquals(
            WallpaperConfig.Companion.ApplyAction.UPDATE_ACTIVE_WALLPAPER,
            WallpaperConfig.resolveApplyAction(isOurWallpaperActive = true, hasUnappliedChanges = true)
        )
        assertEquals(
            WallpaperConfig.Companion.ApplyAction.OPEN_PICKER,
            WallpaperConfig.resolveApplyAction(isOurWallpaperActive = true, hasUnappliedChanges = false)
        )
        assertEquals(
            WallpaperConfig.Companion.ApplyAction.OPEN_PICKER,
            WallpaperConfig.resolveApplyAction(isOurWallpaperActive = false, hasUnappliedChanges = true)
        )
        assertEquals(
            WallpaperConfig.Companion.ApplyAction.OPEN_PICKER,
            WallpaperConfig.resolveApplyAction(isOurWallpaperActive = false, hasUnappliedChanges = false)
        )
    }
}
