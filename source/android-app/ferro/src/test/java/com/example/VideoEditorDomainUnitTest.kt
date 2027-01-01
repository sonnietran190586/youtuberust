package com.example

import com.example.core.DecoupledAmbilightPolicy
import com.example.core.VideoAspectMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [DecoupledAmbilightPolicy.computeSurfaceBoxSize]: rotation in quarter turns and FORCE_16_9 on its side. */
class VideoEditorDomainUnitTest {

    @Test
    fun `computeSurfaceBoxSize normalizes arbitrary rotation angles and fits rotated FORCE_16_9 cleanly`() {
        // Angle-bucket normalization parity with ferrodl_kernel::video_geom::normalize_rotation_deg
        assertEquals(0, DecoupledAmbilightPolicy.normalizeRotationDeg(0))
        assertEquals(0, DecoupledAmbilightPolicy.normalizeRotationDeg(44))
        assertEquals(90, DecoupledAmbilightPolicy.normalizeRotationDeg(45))
        assertEquals(90, DecoupledAmbilightPolicy.normalizeRotationDeg(134))
        assertEquals(180, DecoupledAmbilightPolicy.normalizeRotationDeg(135))
        assertEquals(180, DecoupledAmbilightPolicy.normalizeRotationDeg(224))
        assertEquals(270, DecoupledAmbilightPolicy.normalizeRotationDeg(225))
        assertEquals(270, DecoupledAmbilightPolicy.normalizeRotationDeg(314))
        assertEquals(0, DecoupledAmbilightPolicy.normalizeRotationDeg(315))
        assertEquals(270, DecoupledAmbilightPolicy.normalizeRotationDeg(-90))
        assertEquals(90, DecoupledAmbilightPolicy.normalizeRotationDeg(450))
        assertEquals(180, DecoupledAmbilightPolicy.normalizeRotationDeg(-180))

        // FIT across 0 / 90 / 180 / 270 / -90 / 450 in 1080x2400 fullscreen container
        val fit0 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1920, videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 0
        )
        val fit180 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1920, videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 180
        )
        assertEquals(1048 to 589, fit0)
        assertEquals(fit0, fit180)

        val fit90 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1920, videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 90
        )
        val fit270 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1920, videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 270
        )
        val fitNeg90 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1920, videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = -90
        )
        val fit450 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1920, videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 450
        )
        assertEquals(1048 to 1862, fit90)
        assertEquals(fit90, fit270)
        assertEquals(fit90, fitNeg90)
        assertEquals(fit90, fit450)

        // FORCE_16_9 at 0° stays 16:9 (1048x589); at 90°/270°/-90°/450° swaps to 9:16 (1048x1862)
        val f16_0 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1080, videoH = 1920,
            aspectMode = VideoAspectMode.FORCE_16_9,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 0
        )
        assertEquals(1048 to 589, f16_0)

        val f16_90 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1080, videoH = 1920,
            aspectMode = VideoAspectMode.FORCE_16_9,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 90
        )
        val f16_270 = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080, containerH = 2400,
            videoW = 1080, videoH = 1920,
            aspectMode = VideoAspectMode.FORCE_16_9,
            ambilightEnabled = false, newUiPlayer = false, isFullscreen = true,
            rotationDeg = 270
        )
        assertEquals(1048 to 1862, f16_90)
        assertEquals(f16_90, f16_270)

        // FILL and ZOOM always fill the container regardless of rotation
        for (deg in listOf(0, 90, 180, 270, -90, 450)) {
            assertEquals(
                1080 to 2400,
                DecoupledAmbilightPolicy.computeSurfaceBoxSize(
                    1080, 2400, 1920, 1080, VideoAspectMode.FILL, false, false, true, deg
                )
            )
            assertEquals(
                1080 to 2400,
                DecoupledAmbilightPolicy.computeSurfaceBoxSize(
                    1080, 2400, 1920, 1080, VideoAspectMode.ZOOM, false, false, true, deg
                )
            )
        }
    }
}
