package com.example

import com.example.location.ArrivalProcessor
import com.example.service.synthesizeReachCallRingtonePcm
import com.example.ui.child.computeGeodesicCirclePoints
import com.example.ui.child.formatMiniDistance
import com.example.ui.child.isCaliforniaDebugGps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class RouteGeometryAndAudioTest {

    @Test
    fun computeGeodesicCirclePoints_returnsClosedRingAtExpectedRadius() {
        val centerLat = 12.9716
        val centerLng = 77.5946
        val radiusMeters = 250.0
        val steps = 64

        val points = computeGeodesicCirclePoints(centerLat, centerLng, radiusMeters, steps)
        assertEquals(steps + 1, points.size)
        assertEquals(points.first().first, points.last().first, 1e-9)
        assertEquals(points.first().second, points.last().second, 1e-9)

        // Check cardinal/intermediate vertices sit ~250m from center
        listOf(0, steps / 4, steps / 2, (steps * 3) / 4).forEach { idx ->
            val (lat, lng) = points[idx]
            val dist = ArrivalProcessor.distanceMeters(centerLat, centerLng, lat, lng)
            assertTrue(
                "Vertex $idx distance $dist m should be within 5m of $radiusMeters m",
                abs(dist - radiusMeters) <= 5.0,
            )
        }
    }

    @Test
    fun computeGeodesicCirclePoints_clampsExtremeInputsSafely() {
        val polarPoints = computeGeodesicCirclePoints(
            centerLat = 90.0,
            centerLng = 10.0,
            radiusMeters = 2.0,
            steps = 4,
        )
        // Minimum 12 steps -> 13 vertices
        assertEquals(13, polarPoints.size)
        assertTrue(polarPoints.all { (lat, lng) -> lat in -90.0..90.0 && lng.isFinite() })
    }

    @Test
    fun formatMiniDistance_formatsMetersKilometersAndInvalidValues() {
        assertEquals("0 m", formatMiniDistance(-42.0))
        assertEquals("0 m", formatMiniDistance(Double.NaN))
        assertEquals("145 m", formatMiniDistance(145.4))
        assertEquals("999 m", formatMiniDistance(999.4))
        assertEquals("1.00 km", formatMiniDistance(1000.0))
        assertEquals("28.45 km", formatMiniDistance(28_452.0))
    }

    @Test
    fun isCaliforniaDebugGps_matchesEmulatorWindowOnly() {
        assertTrue(isCaliforniaDebugGps(37.4220, -122.0841))
        assertFalse(isCaliforniaDebugGps(12.9716, 77.5946))
        assertFalse(isCaliforniaDebugGps(28.6139, 77.2090))
    }

    @Test
    fun buildRingtonePcmLoop_generatesNormalizedFiniteAudibleWaveform() {
        val sampleRate = 22_050
        val samples = synthesizeReachCallRingtonePcm(sampleRate)

        assertEquals((sampleRate * 3.2).toInt(), samples.size)

        var maxAbs = 0
        var sumSquares = 0.0
        for (sample in samples) {
            val absVal = abs(sample.toInt())
            if (absVal > maxAbs) maxAbs = absVal
            val norm = sample.toDouble() / Short.MAX_VALUE
            sumSquares += norm * norm
        }
        val rms = sqrt(sumSquares / samples.size)

        assertTrue("Ringtone peak $maxAbs should be strongly audible", maxAbs > 15_000)
        assertTrue("Ringtone peak $maxAbs must avoid hard clipping", maxAbs <= (Short.MAX_VALUE * 0.96).toInt())
        assertTrue("Ringtone RMS $rms should be clearly non-silent", rms > 0.10)
    }
}
