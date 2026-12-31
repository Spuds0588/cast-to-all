package dev.casttoall.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraGeometryTest {
    @Test
    fun backCameraRotationFollowsDisplayRotation() {
        assertEquals(90, CameraGeometry.rotationDegrees(90, 0, frontFacing = false))
        assertEquals(0, CameraGeometry.rotationDegrees(90, 90, frontFacing = false))
        assertEquals(180, CameraGeometry.rotationDegrees(90, 270, frontFacing = false))
        assertEquals(270, CameraGeometry.rotationDegrees(0, 90, frontFacing = false))
    }

    @Test
    fun frontCameraRotationAddsDisplayRotation() {
        assertEquals(270, CameraGeometry.rotationDegrees(270, 0, frontFacing = true))
        assertEquals(0, CameraGeometry.rotationDegrees(270, 90, frontFacing = true))
        assertEquals(90, CameraGeometry.rotationDegrees(270, 180, frontFacing = true))
    }

    @Test
    fun fitCentersPortraitCameraInLandscapeOutput() {
        val portrait = CameraGeometry.fit(1280, 720, rotationDegrees = 90, outputWidth = 1280, outputHeight = 720)
        assertEquals(720f / 1280f / (1280f / 720f), portrait.halfWidth, 0.0001f)
        assertEquals(1f, portrait.halfHeight, 0f)
        val landscape = CameraGeometry.fit(1280, 720, rotationDegrees = 0, outputWidth = 1280, outputHeight = 720)
        assertEquals(1f, landscape.halfWidth, 0f)
        assertEquals(1f, landscape.halfHeight, 0f)
        val fourThree = CameraGeometry.fit(640, 480, rotationDegrees = 180, outputWidth = 1280, outputHeight = 720)
        assertEquals(0.75f, fourThree.halfWidth, 0.0001f)
        assertEquals(1f, fourThree.halfHeight, 0f)
    }

    @Test
    fun verticalLayoutFillsPortraitOutputAndKeepsAspect() {
        assertEquals(1280, CameraLayout.HORIZONTAL.outputWidth)
        assertEquals(720, CameraLayout.HORIZONTAL.outputHeight)
        assertEquals(720, CameraLayout.VERTICAL.outputWidth)
        assertEquals(1280, CameraLayout.VERTICAL.outputHeight)
        assertEquals(CameraLayout.VERTICAL, CameraLayout.fromName("vertical"))
        assertEquals(CameraLayout.HORIZONTAL, CameraLayout.fromName("unknown"))

        val portrait = CameraGeometry.fit(1280, 720, rotationDegrees = 90, outputWidth = 720, outputHeight = 1280)
        assertEquals(1f, portrait.halfWidth, 0.0001f)
        assertEquals(1f, portrait.halfHeight, 0.0001f)

        val fourThree = CameraGeometry.fit(640, 480, rotationDegrees = 90, outputWidth = 720, outputHeight = 1280)
        assertEquals(1f, fourThree.halfWidth, 0.0001f)
        assertEquals((720f / 1280f) / (480f / 640f), fourThree.halfHeight, 0.0001f)
    }
}
