package io.github.codeg0blin.videowallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CropPositionTest {
    @Test fun clampOffsetHandlesBoundsAndNonFiniteValues() {
        assertEquals(0f, CropPosition.clampOffset(-0.4f), 0.0001f)
        assertEquals(1f, CropPosition.clampOffset(1.8f), 0.0001f)
        assertEquals(0.25f, CropPosition.clampOffset(0.25f), 0.0001f)
        assertEquals(0.5f, CropPosition.clampOffset(Float.NaN), 0.0001f)
        assertEquals(0.5f, CropPosition.clampOffset(Float.POSITIVE_INFINITY), 0.0001f)
        assertEquals(0.5f, CropPosition.clampOffset(Float.NEGATIVE_INFINITY), 0.0001f)
    }

    @Test fun isCenteredUsesTolerance() {
        assertTrue(CropPosition.isCentered(0.5f, 0.5f))
        assertTrue(CropPosition.isCentered(0.5005f, 0.4995f))
        assertFalse(CropPosition.isCentered(0.49f, 0.5f))
        assertFalse(CropPosition.isCentered(0.5f, 0.52f))
    }

    @Test fun widerMediaCropsHorizontallyAcrossFullRange() {
        val center = CropPosition.computeFillTextureRect(500, 1000, 1000, 1000, 0.5f, 0.1f)
        assertEquals(0.25f, center.u0, 0.0001f)
        assertEquals(0.75f, center.u1, 0.0001f)
        assertEquals(0f, center.v0, 0.0001f)
        assertEquals(1f, center.v1, 0.0001f)

        val left = CropPosition.computeFillTextureRect(500, 1000, 1000, 1000, 0f, 0.9f)
        assertEquals(0f, left.u0, 0.0001f)
        assertEquals(0.5f, left.u1, 0.0001f)

        val right = CropPosition.computeFillTextureRect(500, 1000, 1000, 1000, 1f, 0.5f)
        assertEquals(0.5f, right.u0, 0.0001f)
        assertEquals(1f, right.u1, 0.0001f)
    }

    @Test fun tallerMediaCropsVerticallyAcrossFullRange() {
        val center = CropPosition.computeFillTextureRect(1000, 500, 1000, 1000, 0.9f, 0.5f)
        assertEquals(0f, center.u0, 0.0001f)
        assertEquals(1f, center.u1, 0.0001f)
        assertEquals(0.25f, center.v0, 0.0001f)
        assertEquals(0.75f, center.v1, 0.0001f)

        val top = CropPosition.computeFillTextureRect(1000, 500, 1000, 1000, 0.5f, 0f)
        assertEquals(0f, top.v0, 0.0001f)
        assertEquals(0.5f, top.v1, 0.0001f)

        val bottom = CropPosition.computeFillTextureRect(1000, 500, 1000, 1000, 0.5f, 1f)
        assertEquals(0.5f, bottom.v0, 0.0001f)
        assertEquals(1f, bottom.v1, 0.0001f)
    }

    @Test fun invalidDimensionsFallBackToFullRect() {
        val rect = CropPosition.computeFillTextureRect(1080, 2400, 0, 1920, 0.2f, 0.8f)
        assertEquals(0f, rect.u0, 0.0001f)
        assertEquals(0f, rect.v0, 0.0001f)
        assertEquals(1f, rect.u1, 0.0001f)
        assertEquals(1f, rect.v1, 0.0001f)
    }

    @Test fun previewLayoutMatchesHorizontalPanBoundaries() {
        val left = CropPosition.computePreviewLayout(300, 600, 1200, 600, 0f, 0.5f)
        assertEquals(1200, left.contentWidth)
        assertEquals(600, left.contentHeight)
        assertTrue(left.canPanX)
        assertFalse(left.canPanY)
        assertEquals(900f, left.maxPanX, 0.0001f)
        assertEquals(450f, left.translationX, 0.0001f)
        assertEquals(0f, left.translationY, 0.0001f)

        val right = CropPosition.computePreviewLayout(300, 600, 1200, 600, 1f, 0.5f)
        assertEquals(-450f, right.translationX, 0.0001f)
    }

    @Test fun previewLayoutMatchesVerticalPanBoundaries() {
        val top = CropPosition.computePreviewLayout(300, 300, 300, 900, 0.5f, 0f)
        assertEquals(300, top.contentWidth)
        assertEquals(900, top.contentHeight)
        assertFalse(top.canPanX)
        assertTrue(top.canPanY)
        assertEquals(600f, top.maxPanY, 0.0001f)
        assertEquals(0f, top.translationX, 0.0001f)
        assertEquals(300f, top.translationY, 0.0001f)

        val bottom = CropPosition.computePreviewLayout(300, 300, 300, 900, 0.5f, 1f)
        assertEquals(-300f, bottom.translationY, 0.0001f)
    }

    @Test fun previewLayoutDisablesPanForMatchingAspect() {
        val matched = CropPosition.computePreviewLayout(300, 600, 1080, 2160, 0.1f, 0.9f)
        assertFalse(matched.canPan)
        assertEquals(0f, matched.translationX, 0.0001f)
        assertEquals(0f, matched.translationY, 0.0001f)
    }

    @Test fun dragOffsetMovesOppositeToContentAndClamps() {
        assertEquals(0.25f, CropPosition.dragOffset(0.5f, 100f, 400f), 0.0001f)
        assertEquals(0.75f, CropPosition.dragOffset(0.5f, -100f, 400f), 0.0001f)
        assertEquals(0f, CropPosition.dragOffset(0.1f, 200f, 400f), 0.0001f)
        assertEquals(1f, CropPosition.dragOffset(0.9f, -200f, 400f), 0.0001f)
        assertEquals(0.5f, CropPosition.dragOffset(0.5f, 100f, 2f), 0.0001f)
    }
}
