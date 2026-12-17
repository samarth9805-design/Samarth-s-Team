package com.example

import com.example.data.model.ScheduleConfig
import com.example.location.ArrivalProcessor
import com.example.schedule.JourneyAlarmScheduler
import com.example.ui.child.defaultRegionFallbackLatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ScheduleAndArrivalMathTest {

    @Test
    fun computeCurrentOrNextWindow_returnsActiveWhenInsideScheduledWindow() {
        // Monday 2026-11-30 at 17:30 local time
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 17, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val schedule = ScheduleConfig(
            enabled = true,
            daysOfWeek = listOf(1), // Monday
            startMinutes = 17 * 60,
            endMinutes = 20 * 60,
        )

        val window = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule, cal.timeInMillis)
        assertNotNull(window)
        assertTrue(window!!.isCurrentlyActive)
        assertTrue(window.startMillis <= cal.timeInMillis)
        assertTrue(cal.timeInMillis < window.endMillis)
    }

    @Test
    fun computeCurrentOrNextWindow_returnsNextFutureWindowWhenBeforeStart() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val schedule = ScheduleConfig(
            enabled = true,
            daysOfWeek = listOf(1, 2, 3, 4, 5),
            startMinutes = 17 * 60,
            endMinutes = 20 * 60,
        )

        val window = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule, cal.timeInMillis)
        assertNotNull(window)
        assertFalse(window!!.isCurrentlyActive)
        assertTrue(window.startMillis > cal.timeInMillis)
    }

    @Test
    fun computeCurrentOrNextWindow_handlesOvernightWindowFromYesterday() {
        // Tuesday 2026-12-01 at 01:15 local time, window started Monday 23:00 -> Tuesday 02:00
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, 1, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val schedule = ScheduleConfig(
            enabled = true,
            daysOfWeek = listOf(1), // Monday only
            startMinutes = 23 * 60,
            endMinutes = 2 * 60,
        )

        val window = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule, cal.timeInMillis)
        assertNotNull(window)
        assertTrue(window!!.isCurrentlyActive)
    }

    @Test
    fun computeCurrentOrNextWindow_returnsNullWhenDaysEmptyOrSameTimes() {
        assertNull(
            JourneyAlarmScheduler.computeCurrentOrNextWindow(
                ScheduleConfig(enabled = true, daysOfWeek = emptyList(), startMinutes = 60, endMinutes = 120),
            )
        )
        assertNull(
            JourneyAlarmScheduler.computeCurrentOrNextWindow(
                ScheduleConfig(enabled = true, daysOfWeek = listOf(1), startMinutes = 60, endMinutes = 60),
            )
        )
    }

    @Test
    fun formatMinutes_formats12HourTimeCorrectly() {
        assertEquals("12:00 AM", JourneyAlarmScheduler.formatMinutes(0))
        assertEquals("6:56 AM", JourneyAlarmScheduler.formatMinutes(6 * 60 + 56))
        assertEquals("12:30 PM", JourneyAlarmScheduler.formatMinutes(12 * 60 + 30))
        assertEquals("5:05 PM", JourneyAlarmScheduler.formatMinutes(17 * 60 + 5))
    }

    @Test
    fun distanceMeters_computesAccurateHaversineDistance() {
        assertEquals(0.0, ArrivalProcessor.distanceMeters(12.9716, 77.5946, 12.9716, 77.5946), 0.01)
        // ~0.001 deg latitude is ~111.19 m
        val approx111m = ArrivalProcessor.distanceMeters(12.9716, 77.5946, 12.9726, 77.5946)
        assertTrue("Expected ~111m, got $approx111m", approx111m in 108.0..115.0)
    }

    @Test
    fun defaultRegionFallbackLatLng_mapsMajorTimeZonesSensibly() {
        val (inLat, inLng) = defaultRegionFallbackLatLng("Asia/Kolkata")
        assertTrue(inLat in 8.0..35.0 && inLng in 68.0..97.0)

        val (ukLat, _) = defaultRegionFallbackLatLng("Europe/London")
        assertTrue(ukLat in 50.0..55.0)

        val (usLat, usLng) = defaultRegionFallbackLatLng("America/Los_Angeles")
        assertTrue(usLat in 30.0..48.0 && usLng < -100.0)
    }

    @Test
    fun computeCurrentOrNextWindow_treatsStartInclusiveAndEndExclusive() {
        val startCal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 17, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 20, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val schedule = ScheduleConfig(
            enabled = true,
            daysOfWeek = listOf(1), // Monday
            startMinutes = 17 * 60,
            endMinutes = 20 * 60,
        )

        val atStart = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule, startCal.timeInMillis)
        assertNotNull(atStart)
        assertTrue(atStart!!.isCurrentlyActive)
        assertEquals("j_20261130_1020_1200", atStart.journeyId)

        val atEnd = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule, endCal.timeInMillis)
        assertNotNull(atEnd)
        assertFalse(atEnd!!.isCurrentlyActive)
        assertEquals("j_20261207_1020_1200", atEnd.journeyId)
    }

    @Test
    fun computeCurrentOrNextWindow_skipsInvalidDaysAndFindsMultiDayNextWindow() {
        assertNull(
            JourneyAlarmScheduler.computeCurrentOrNextWindow(
                ScheduleConfig(enabled = true, daysOfWeek = listOf(0, 8, -1), startMinutes = 60, endMinutes = 120),
            )
        )

        // Monday 21:00 -> next scheduled window is Friday 17:00
        val monNight = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 21, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val schedule = ScheduleConfig(
            enabled = true,
            daysOfWeek = listOf(5), // Friday
            startMinutes = 17 * 60,
            endMinutes = 19 * 60,
        )
        val next = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule, monNight.timeInMillis)
        assertNotNull(next)
        assertFalse(next!!.isCurrentlyActive)
        assertEquals("j_20261204_1020_1140", next.journeyId)
    }

    @Test
    fun distanceMeters_isSymmetricAndHandlesLongCityDistances() {
        val d1 = ArrivalProcessor.distanceMeters(12.9716, 77.5946, 13.1986, 77.7066)
        val d2 = ArrivalProcessor.distanceMeters(13.1986, 77.7066, 12.9716, 77.5946)
        assertEquals(d1, d2, 0.001)
        // Bengaluru city center to Kempegowda Airport is ~28 km straight-line
        assertTrue("Expected ~28 km, got $d1 m", d1 in 26_000.0..30_000.0)
    }

    @Test
    fun distancePointToSegmentMeters_detectsFastCrossingStraddlingStop() {
        // Segment goes North-South along 77.5946 from 12.9700 to 12.9750 (~556 m); stop is right in the middle
        val dHit = ArrivalProcessor.distancePointToSegmentMeters(
            pointLat = 12.9725,
            pointLng = 77.5946,
            segLatA = 12.9700,
            segLngA = 77.5946,
            segLatB = 12.9750,
            segLngB = 77.5946,
        )
        assertTrue("Expected segment crossing near 0m, got $dHit m", dHit < 2.0)

        // Offset ~500m East of segment should remain ~500m away
        val dMiss = ArrivalProcessor.distancePointToSegmentMeters(
            pointLat = 12.9725,
            pointLng = 77.5992,
            segLatA = 12.9700,
            segLngA = 77.5946,
            segLatB = 12.9750,
            segLngB = 77.5946,
        )
        assertTrue("Expected ~500m offset, got $dMiss m", dMiss in 450.0..550.0)

        // Zero-length segment degrades cleanly to point-to-point distance
        val dZero = ArrivalProcessor.distancePointToSegmentMeters(
            pointLat = 12.9716,
            pointLng = 77.5946,
            segLatA = 12.9716,
            segLngA = 77.5946,
            segLatB = 12.9716,
            segLngB = 77.5946,
        )
        assertEquals(0.0, dZero, 0.01)
    }
}
