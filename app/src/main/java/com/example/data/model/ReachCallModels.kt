package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class UserRole {
    UNSELECTED,
    PARENT,
    CHILD;

    companion object {
        fun fromStored(raw: String?): UserRole {
            return entries.firstOrNull { it.name == raw } ?: UNSELECTED
        }
    }
}

enum class CallStatus(val label: String) {
    PENDING("Ringing parent…"),
    ANSWERED("Parent picked up"),
    DECLINED("Declined"),
    MISSED("Missed"),
    HANDLED("Acknowledged");

    companion object {
        fun fromStored(raw: String?, handled: Boolean = false): CallStatus {
            return when (raw?.uppercase()) {
                "ANSWERED" -> ANSWERED
                "DECLINED" -> DECLINED
                "MISSED" -> MISSED
                "HANDLED" -> HANDLED
                else -> if (handled) HANDLED else PENDING
            }
        }
    }
}

@Keep
@IgnoreExtraProperties
data class PairDocument(
    @DocumentId val id: String = "",
    val parentUserId: String = "",
    val childUserId: String = "",
    val childName: String = "",
    val homeName: String? = null,
    val homeLatitude: Double? = null,
    val homeLongitude: Double? = null,
    val homeRadiusMeters: Double? = null,
    val scheduleDays: List<Long> = emptyList(),
    val scheduleStartMinutes: Long? = null,
    val scheduleEndMinutes: Long? = null,
    val scheduleEnabled: Boolean = false,
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
    val lastLocationAccuracy: Double? = null,
    val lastLocationAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    @get:Exclude
    val hasChildPaired: Boolean
        get() = childUserId.isNotBlank()

    @get:Exclude
    val hasHomeConfigured: Boolean
        get() = homeLatitude != null && homeLongitude != null && !homeName.isNullOrBlank()

    @get:Exclude
    val activeDaysOfWeek: List<Int>
        get() = scheduleDays.map { it.toInt() }.filter { it in 1..7 }.distinct().sorted()
}

@Keep
@IgnoreExtraProperties
data class StopDocument(
    @DocumentId val id: String = "",
    val parentUserId: String = "",
    val childUserId: String = "",
    val name: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val radiusMeters: Double = 150.0,
    val orderIndex: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class JourneyEventDocument(
    @DocumentId val id: String = "",
    val parentUserId: String = "",
    val childUserId: String = "",
    val journeyId: String = "",
    val stopId: String = "",
    val stopName: String = "",
    val childName: String = "",
    val handled: Boolean = false,
    val callStatus: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

data class ChildCallHistoryEntry(
    val eventId: String,
    val stopName: String,
    val journeyId: String,
    val status: CallStatus,
    val eventTimestampMillis: Long,
    val updatedTimestampMillis: Long,
)

data class CachedStop(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
)

data class ScheduleConfig(
    val enabled: Boolean = false,
    val daysOfWeek: List<Int> = listOf(1, 2, 3, 4, 5), // 1=Mon..7=Sun
    val startMinutes: Int = 17 * 60, // 5:00 PM
    val endMinutes: Int = 20 * 60,   // 8:00 PM
)

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
