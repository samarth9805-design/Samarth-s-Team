package com.example

import com.example.data.model.PairDocument
import com.example.data.model.ScheduleConfig
import com.example.data.model.UserRole
import com.example.data.repository.PairingRepository
import com.example.data.repository.PendingArrivalEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachCallModelsAndValidationTest {

    @Test
    fun userRoleFromStored_handlesValidNullAndInvalidInputs() {
        assertEquals(UserRole.PARENT, UserRole.fromStored("PARENT"))
        assertEquals(UserRole.CHILD, UserRole.fromStored("CHILD"))
        assertEquals(UserRole.UNSELECTED, UserRole.fromStored("UNSELECTED"))
        assertEquals(UserRole.UNSELECTED, UserRole.fromStored(null))
        assertEquals(UserRole.UNSELECTED, UserRole.fromStored(""))
        assertEquals(UserRole.UNSELECTED, UserRole.fromStored("parent"))
        assertEquals(UserRole.UNSELECTED, UserRole.fromStored("ADMIN"))
    }

    @Test
    fun pairDocument_hasChildPairedAndHomeConfigured_validateRequiredFields() {
        val empty = PairDocument(id = "123456", parentUserId = "p1")
        assertFalse(empty.hasChildPaired)
        assertFalse(empty.hasHomeConfigured)

        val partialHome = empty.copy(
            childUserId = "c1",
            homeName = "   ",
            homeLatitude = 12.9716,
            homeLongitude = 77.5946,
        )
        assertTrue(partialHome.hasChildPaired)
        assertFalse(partialHome.hasHomeConfigured)

        val missingLng = partialHome.copy(homeName = "Home", homeLongitude = null)
        assertFalse(missingLng.hasHomeConfigured)

        val valid = partialHome.copy(homeName = "Home")
        assertTrue(valid.hasHomeConfigured)
    }

    @Test
    fun pairDocument_activeDaysOfWeek_filtersDeduplicatesAndSorts() {
        val doc = PairDocument(scheduleDays = listOf(5L, 0L, 1L, 7L, 5L, 8L, -2L, 3L))
        assertEquals(listOf(1, 3, 5, 7), doc.activeDaysOfWeek)
    }

    @Test
    fun pairingCodeRegex_acceptsExactlySixDigits() {
        assertTrue(PairingRepository.PAIR_CODE_REGEX.matches("000001"))
        assertTrue(PairingRepository.PAIR_CODE_REGEX.matches("987654"))

        assertFalse(PairingRepository.PAIR_CODE_REGEX.matches(""))
        assertFalse(PairingRepository.PAIR_CODE_REGEX.matches("12345"))
        assertFalse(PairingRepository.PAIR_CODE_REGEX.matches("1234567"))
        assertFalse(PairingRepository.PAIR_CODE_REGEX.matches("12345a"))
        assertFalse(PairingRepository.PAIR_CODE_REGEX.matches("123 456"))
    }

    @Test
    fun pendingArrivalEvent_generatesDeterministicEventId() {
        val event = PendingArrivalEvent(
            pairCode = "123456",
            parentUserId = "p1",
            childName = "Aarav",
            journeyId = "j_20261201_1020_1200",
            stopId = "stop_main_gate",
            stopName = "Main Gate",
            endMillis = 1_800_000_000_000L,
        )
        assertEquals("j_20261201_1020_1200_stop_main_gate", event.eventId)
    }

    @Test
    fun scheduleConfig_defaultsToWeekdaysEveningDisabled() {
        val defaults = ScheduleConfig()
        assertFalse(defaults.enabled)
        assertEquals(listOf(1, 2, 3, 4, 5), defaults.daysOfWeek)
        assertEquals(17 * 60, defaults.startMinutes)
        assertEquals(20 * 60, defaults.endMinutes)
    }
}
