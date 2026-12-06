package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.CachedStop
import com.example.data.model.CallStatus
import com.example.data.model.ChildCallHistoryEntry
import com.example.data.model.PairDocument
import com.example.data.model.ScheduleConfig
import com.example.data.model.StopDocument
import com.example.data.model.UserRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private val Context.reachCallDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "reachcall_preferences"
)

data class PendingArrivalEvent(
    val pairCode: String,
    val parentUserId: String,
    val childName: String,
    val journeyId: String,
    val stopId: String,
    val stopName: String,
    val endMillis: Long,
) {
    val eventId: String get() = "${journeyId}_${stopId}"
}

data class PendingHandledEvent(
    val pairCode: String,
    val eventId: String,
    val callStatus: String = "HANDLED",
)

data class UserPreferences(
    val role: UserRole = UserRole.UNSELECTED,
    val activePairCode: String? = null,
    val childName: String = "",
    val parentUserId: String = "",
    val childUserId: String = "",
    val trackingActive: Boolean = false,
    val activeJourneyId: String = "",
    val completedJourneyId: String = "",
    val activeJourneyEndMillis: Long = 0L,
    val trackingStartedAtMillis: Long = 0L,
    val startedInsideHome: Boolean = false,
    val triggeredStopIds: Set<String> = emptySet(),
    val pendingArrivalEvents: List<PendingArrivalEvent> = emptyList(),
    val homeName: String = "",
    val homeLatitude: Double? = null,
    val homeLongitude: Double? = null,
    val homeRadiusMeters: Double = 150.0,
    val schedule: ScheduleConfig = ScheduleConfig(),
    val cachedStops: List<CachedStop> = emptyList(),
    val parentListeningEnabled: Boolean = true,
    val parentListeningActive: Boolean = false,
    val locallyHandledEventIds: Set<String> = emptySet(),
    val pendingHandledEvents: List<PendingHandledEvent> = emptyList(),
    val childCallHistory: List<ChildCallHistoryEntry> = emptyList(),
    val deletedCallHistoryIds: Set<String> = emptySet(),
    val notifiedCallOutcomeIds: Set<String> = emptySet(),
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val USER_ROLE = stringPreferencesKey("user_role")
        val ACTIVE_PAIR_CODE = stringPreferencesKey("active_pair_code")
        val CHILD_NAME = stringPreferencesKey("child_name")
        val PARENT_USER_ID = stringPreferencesKey("parent_user_id")
        val CHILD_USER_ID = stringPreferencesKey("child_user_id")
        val TRACKING_ACTIVE = booleanPreferencesKey("tracking_active")
        val ACTIVE_JOURNEY_ID = stringPreferencesKey("active_journey_id")
        val COMPLETED_JOURNEY_ID = stringPreferencesKey("completed_journey_id")
        val ACTIVE_JOURNEY_END_MILLIS = longPreferencesKey("active_journey_end_millis")
        val TRACKING_STARTED_AT_MILLIS = longPreferencesKey("tracking_started_at_millis")
        val STARTED_INSIDE_HOME = booleanPreferencesKey("started_inside_home")
        val TRIGGERED_STOP_IDS = stringSetPreferencesKey("triggered_stop_ids")
        val PENDING_ARRIVAL_EVENTS_JSON = stringPreferencesKey("pending_arrival_events_json")
        val HOME_NAME = stringPreferencesKey("home_name")
        val HOME_LAT = doublePreferencesKey("home_lat")
        val HOME_LNG = doublePreferencesKey("home_lng")
        val HOME_RADIUS = doublePreferencesKey("home_radius")
        val SCHEDULE_ENABLED = booleanPreferencesKey("schedule_enabled")
        val SCHEDULE_DAYS = stringPreferencesKey("schedule_days")
        val SCHEDULE_START_MIN = intPreferencesKey("schedule_start_min")
        val SCHEDULE_END_MIN = intPreferencesKey("schedule_end_min")
        val CACHED_STOPS_JSON = stringPreferencesKey("cached_stops_json")
        val PARENT_LISTENING_ENABLED = booleanPreferencesKey("parent_listening_enabled")
        val PARENT_LISTENING_ACTIVE = booleanPreferencesKey("parent_listening_active")
        val LOCALLY_HANDLED_EVENT_IDS = stringSetPreferencesKey("locally_handled_event_ids")
        val PENDING_HANDLED_EVENTS_JSON = stringPreferencesKey("pending_handled_events_json")
        val CHILD_CALL_HISTORY_JSON = stringPreferencesKey("child_call_history_json")
        val DELETED_CALL_HISTORY_IDS = stringSetPreferencesKey("deleted_call_history_ids")
        val NOTIFIED_CALL_OUTCOME_IDS = stringSetPreferencesKey("notified_call_outcome_ids")
    }

    val preferences: Flow<UserPreferences> = context.applicationContext.reachCallDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val days = prefs[Keys.SCHEDULE_DAYS]
                ?.split(",")
                ?.mapNotNull { it.toIntOrNull() }
                ?.filter { it in 1..7 }
                ?: listOf(1, 2, 3, 4, 5)

            UserPreferences(
                role = UserRole.fromStored(prefs[Keys.USER_ROLE]),
                activePairCode = prefs[Keys.ACTIVE_PAIR_CODE]?.takeIf { it.isNotBlank() },
                childName = prefs[Keys.CHILD_NAME].orEmpty(),
                parentUserId = prefs[Keys.PARENT_USER_ID].orEmpty(),
                childUserId = prefs[Keys.CHILD_USER_ID].orEmpty(),
                trackingActive = prefs[Keys.TRACKING_ACTIVE] ?: false,
                activeJourneyId = prefs[Keys.ACTIVE_JOURNEY_ID].orEmpty(),
                completedJourneyId = prefs[Keys.COMPLETED_JOURNEY_ID].orEmpty(),
                activeJourneyEndMillis = prefs[Keys.ACTIVE_JOURNEY_END_MILLIS] ?: 0L,
                trackingStartedAtMillis = prefs[Keys.TRACKING_STARTED_AT_MILLIS] ?: 0L,
                startedInsideHome = prefs[Keys.STARTED_INSIDE_HOME] ?: false,
                triggeredStopIds = prefs[Keys.TRIGGERED_STOP_IDS] ?: emptySet(),
                pendingArrivalEvents = parsePendingArrivalEventsJson(prefs[Keys.PENDING_ARRIVAL_EVENTS_JSON]),
                homeName = prefs[Keys.HOME_NAME].orEmpty(),
                homeLatitude = prefs[Keys.HOME_LAT],
                homeLongitude = prefs[Keys.HOME_LNG],
                homeRadiusMeters = prefs[Keys.HOME_RADIUS] ?: 150.0,
                schedule = ScheduleConfig(
                    enabled = prefs[Keys.SCHEDULE_ENABLED] ?: false,
                    daysOfWeek = days,
                    startMinutes = prefs[Keys.SCHEDULE_START_MIN] ?: (17 * 60),
                    endMinutes = prefs[Keys.SCHEDULE_END_MIN] ?: (20 * 60),
                ),
                cachedStops = parseStopsJson(prefs[Keys.CACHED_STOPS_JSON]),
                parentListeningEnabled = prefs[Keys.PARENT_LISTENING_ENABLED] ?: true,
                parentListeningActive = prefs[Keys.PARENT_LISTENING_ACTIVE] ?: false,
                locallyHandledEventIds = prefs[Keys.LOCALLY_HANDLED_EVENT_IDS] ?: emptySet(),
                pendingHandledEvents = parsePendingHandledEventsJson(prefs[Keys.PENDING_HANDLED_EVENTS_JSON]),
                childCallHistory = parseChildCallHistoryJson(prefs[Keys.CHILD_CALL_HISTORY_JSON]),
                deletedCallHistoryIds = prefs[Keys.DELETED_CALL_HISTORY_IDS] ?: emptySet(),
                notifiedCallOutcomeIds = prefs[Keys.NOTIFIED_CALL_OUTCOME_IDS] ?: emptySet(),
            )
        }

    suspend fun setRole(role: UserRole) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.USER_ROLE] = role.name
        }
    }

    suspend fun setActivePairCode(pairCode: String?, childName: String? = null) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            if (pairCode.isNullOrBlank()) {
                prefs.remove(Keys.ACTIVE_PAIR_CODE)
            } else {
                prefs[Keys.ACTIVE_PAIR_CODE] = pairCode
            }
            if (childName != null) {
                prefs[Keys.CHILD_NAME] = childName
            }
        }
    }

    suspend fun syncPairRouteSnapshot(pair: PairDocument, stops: List<StopDocument>? = null) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.ACTIVE_PAIR_CODE] = pair.id
            prefs[Keys.CHILD_NAME] = pair.childName
            prefs[Keys.PARENT_USER_ID] = pair.parentUserId
            prefs[Keys.CHILD_USER_ID] = pair.childUserId
            if (pair.homeName != null && pair.homeLatitude != null && pair.homeLongitude != null) {
                prefs[Keys.HOME_NAME] = pair.homeName
                prefs[Keys.HOME_LAT] = pair.homeLatitude
                prefs[Keys.HOME_LNG] = pair.homeLongitude
                prefs[Keys.HOME_RADIUS] = pair.homeRadiusMeters ?: 150.0
            }
            prefs[Keys.SCHEDULE_ENABLED] = pair.scheduleEnabled
            if (pair.scheduleDays.isNotEmpty() || pair.scheduleStartMinutes != null) {
                prefs[Keys.SCHEDULE_DAYS] = pair.activeDaysOfWeek.joinToString(",")
            }
            pair.scheduleStartMinutes?.let { prefs[Keys.SCHEDULE_START_MIN] = it.toInt() }
            pair.scheduleEndMinutes?.let { prefs[Keys.SCHEDULE_END_MIN] = it.toInt() }
            if (stops != null) {
                prefs[Keys.CACHED_STOPS_JSON] = encodeStopsJson(
                    stops.map {
                        CachedStop(
                            id = it.id,
                            name = it.name,
                            latitude = it.latitude,
                            longitude = it.longitude,
                            radiusMeters = it.radiusMeters,
                        )
                    }
                )
            }
        }
    }

    suspend fun setCachedStops(stops: List<StopDocument>) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.CACHED_STOPS_JSON] = encodeStopsJson(
                stops.map {
                    CachedStop(
                        id = it.id,
                        name = it.name,
                        latitude = it.latitude,
                        longitude = it.longitude,
                        radiusMeters = it.radiusMeters,
                    )
                }
            )
        }
    }

    suspend fun setTrackingStarted(
        journeyId: String,
        endMillis: Long,
        startedInsideHome: Boolean = false,
    ) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val previousJourney = prefs[Keys.ACTIVE_JOURNEY_ID]
            prefs[Keys.TRACKING_ACTIVE] = true
            prefs[Keys.ACTIVE_JOURNEY_ID] = journeyId
            prefs[Keys.ACTIVE_JOURNEY_END_MILLIS] = endMillis
            prefs[Keys.TRACKING_STARTED_AT_MILLIS] = System.currentTimeMillis()
            if (previousJourney != journeyId) {
                prefs[Keys.TRIGGERED_STOP_IDS] = emptySet()
                prefs[Keys.STARTED_INSIDE_HOME] = startedInsideHome
            } else if (startedInsideHome) {
                prefs[Keys.STARTED_INSIDE_HOME] = true
            }
        }
    }

    suspend fun setStartedInsideHome(inside: Boolean) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.STARTED_INSIDE_HOME] = inside
        }
    }

    suspend fun clearCompletedJourneyId() {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs.remove(Keys.COMPLETED_JOURNEY_ID)
        }
    }

    suspend fun markStopTriggered(stopId: String) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = prefs[Keys.TRIGGERED_STOP_IDS] ?: emptySet()
            prefs[Keys.TRIGGERED_STOP_IDS] = existing + stopId
        }
    }

    suspend fun enqueuePendingArrivalEvent(event: PendingArrivalEvent) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = parsePendingArrivalEventsJson(prefs[Keys.PENDING_ARRIVAL_EVENTS_JSON])
                .filterNot { it.eventId == event.eventId && it.pairCode == event.pairCode }
            val updated = (existing + event).takeLast(30)
            prefs[Keys.PENDING_ARRIVAL_EVENTS_JSON] = encodePendingArrivalEventsJson(updated)
        }
    }

    suspend fun removePendingArrivalEvent(pairCode: String, eventId: String) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = parsePendingArrivalEventsJson(prefs[Keys.PENDING_ARRIVAL_EVENTS_JSON])
            val filtered = existing.filterNot { it.pairCode == pairCode && it.eventId == eventId }
            if (filtered.isEmpty()) {
                prefs.remove(Keys.PENDING_ARRIVAL_EVENTS_JSON)
            } else {
                prefs[Keys.PENDING_ARRIVAL_EVENTS_JSON] = encodePendingArrivalEventsJson(filtered)
            }
        }
    }

    suspend fun markJourneyCompleted(journeyId: String) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            if (journeyId.isNotBlank()) {
                prefs[Keys.COMPLETED_JOURNEY_ID] = journeyId
            }
            prefs[Keys.TRACKING_ACTIVE] = false
            prefs.remove(Keys.ACTIVE_JOURNEY_ID)
            prefs.remove(Keys.ACTIVE_JOURNEY_END_MILLIS)
            prefs.remove(Keys.TRACKING_STARTED_AT_MILLIS)
            prefs.remove(Keys.STARTED_INSIDE_HOME)
            prefs.remove(Keys.TRIGGERED_STOP_IDS)
        }
    }

    suspend fun clearTrackingState() {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.TRACKING_ACTIVE] = false
            prefs.remove(Keys.ACTIVE_JOURNEY_ID)
            prefs.remove(Keys.ACTIVE_JOURNEY_END_MILLIS)
            prefs.remove(Keys.TRACKING_STARTED_AT_MILLIS)
            prefs.remove(Keys.STARTED_INSIDE_HOME)
            prefs.remove(Keys.TRIGGERED_STOP_IDS)
        }
    }

    suspend fun setParentListeningEnabled(enabled: Boolean) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.PARENT_LISTENING_ENABLED] = enabled
        }
    }

    suspend fun setParentListeningActive(active: Boolean) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.PARENT_LISTENING_ACTIVE] = active
        }
    }

    suspend fun markEventLocallyHandled(eventId: String) {
        if (eventId.isBlank()) return
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = prefs[Keys.LOCALLY_HANDLED_EVENT_IDS] ?: emptySet()
            val bounded = (existing.toList() + eventId).distinct().takeLast(60).toSet()
            prefs[Keys.LOCALLY_HANDLED_EVENT_IDS] = bounded
        }
    }

    suspend fun enqueuePendingHandledEvent(
        pairCode: String,
        eventId: String,
        callStatus: String = "HANDLED",
    ) {
        if (pairCode.isBlank() || eventId.isBlank()) return
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = parsePendingHandledEventsJson(prefs[Keys.PENDING_HANDLED_EVENTS_JSON])
                .filterNot { it.pairCode == pairCode && it.eventId == eventId }
            val updated = (existing + PendingHandledEvent(pairCode, eventId, callStatus)).takeLast(40)
            prefs[Keys.PENDING_HANDLED_EVENTS_JSON] = encodePendingHandledEventsJson(updated)
        }
    }

    suspend fun removePendingHandledEvent(pairCode: String, eventId: String) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = parsePendingHandledEventsJson(prefs[Keys.PENDING_HANDLED_EVENTS_JSON])
            val filtered = existing.filterNot { it.pairCode == pairCode && it.eventId == eventId }
            if (filtered.isEmpty()) {
                prefs.remove(Keys.PENDING_HANDLED_EVENTS_JSON)
            } else {
                prefs[Keys.PENDING_HANDLED_EVENTS_JSON] = encodePendingHandledEventsJson(filtered)
            }
        }
    }

    /**
     * Merges incoming remote call events into the child's persistent history, skipping any entries
     * the child explicitly deleted. Entries stay saved indefinitely until deleted by the child.
     */
    suspend fun upsertChildCallHistory(entries: List<ChildCallHistoryEntry>) {
        if (entries.isEmpty()) return
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val deleted = prefs[Keys.DELETED_CALL_HISTORY_IDS] ?: emptySet()
            val currentMap = parseChildCallHistoryJson(prefs[Keys.CHILD_CALL_HISTORY_JSON])
                .associateBy { it.eventId }
                .toMutableMap()
            var changed = false
            for (incoming in entries) {
                if (incoming.eventId.isBlank() || incoming.eventId in deleted) continue
                val existing = currentMap[incoming.eventId]
                val merged = if (existing == null) {
                    changed = true
                    incoming
                } else {
                    val bestStatus = when {
                        existing.status == CallStatus.ANSWERED -> CallStatus.ANSWERED
                        incoming.status == CallStatus.ANSWERED -> CallStatus.ANSWERED
                        incoming.status != CallStatus.PENDING -> incoming.status
                        else -> existing.status
                    }
                    val bestUpdated = maxOf(existing.updatedTimestampMillis, incoming.updatedTimestampMillis)
                    val bestCreated = if (existing.eventTimestampMillis > 0L) {
                        minOf(existing.eventTimestampMillis, incoming.eventTimestampMillis.takeIf { it > 0L } ?: existing.eventTimestampMillis)
                    } else {
                        incoming.eventTimestampMillis
                    }
                    val candidate = existing.copy(
                        stopName = incoming.stopName.ifBlank { existing.stopName },
                        status = bestStatus,
                        eventTimestampMillis = bestCreated,
                        updatedTimestampMillis = bestUpdated,
                    )
                    if (candidate != existing) changed = true
                    candidate
                }
                currentMap[incoming.eventId] = merged
            }
            if (changed) {
                val sorted = currentMap.values
                    .sortedByDescending { maxOf(it.eventTimestampMillis, it.updatedTimestampMillis) }
                prefs[Keys.CHILD_CALL_HISTORY_JSON] = encodeChildCallHistoryJson(sorted)
            }
        }
    }

    suspend fun markCallOutcomeNotified(outcomeKey: String) {
        if (outcomeKey.isBlank()) return
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = prefs[Keys.NOTIFIED_CALL_OUTCOME_IDS] ?: emptySet()
            if (outcomeKey !in existing) {
                prefs[Keys.NOTIFIED_CALL_OUTCOME_IDS] = (existing.toList() + outcomeKey).takeLast(200).toSet()
            }
        }
    }

    suspend fun deleteChildCallHistoryEntry(eventId: String) {
        if (eventId.isBlank()) return
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val current = parseChildCallHistoryJson(prefs[Keys.CHILD_CALL_HISTORY_JSON])
                .filterNot { it.eventId == eventId }
            if (current.isEmpty()) {
                prefs.remove(Keys.CHILD_CALL_HISTORY_JSON)
            } else {
                prefs[Keys.CHILD_CALL_HISTORY_JSON] = encodeChildCallHistoryJson(current)
            }
            val deleted = prefs[Keys.DELETED_CALL_HISTORY_IDS] ?: emptySet()
            prefs[Keys.DELETED_CALL_HISTORY_IDS] = deleted + eventId
        }
    }

    suspend fun clearChildCallHistory() {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val currentIds = parseChildCallHistoryJson(prefs[Keys.CHILD_CALL_HISTORY_JSON])
                .map { it.eventId }
            val deleted = prefs[Keys.DELETED_CALL_HISTORY_IDS] ?: emptySet()
            prefs[Keys.DELETED_CALL_HISTORY_IDS] = deleted + currentIds
            prefs.remove(Keys.CHILD_CALL_HISTORY_JSON)
        }
    }

    suspend fun clearAllRoleAndPairing() {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.USER_ROLE] = UserRole.UNSELECTED.name
            prefs.remove(Keys.ACTIVE_PAIR_CODE)
            prefs.remove(Keys.CHILD_NAME)
            prefs.remove(Keys.PARENT_USER_ID)
            prefs.remove(Keys.CHILD_USER_ID)
            prefs[Keys.TRACKING_ACTIVE] = false
            prefs.remove(Keys.ACTIVE_JOURNEY_ID)
            prefs.remove(Keys.COMPLETED_JOURNEY_ID)
            prefs.remove(Keys.ACTIVE_JOURNEY_END_MILLIS)
            prefs.remove(Keys.TRACKING_STARTED_AT_MILLIS)
            prefs.remove(Keys.STARTED_INSIDE_HOME)
            prefs.remove(Keys.TRIGGERED_STOP_IDS)
            prefs.remove(Keys.PENDING_ARRIVAL_EVENTS_JSON)
            prefs.remove(Keys.HOME_NAME)
            prefs.remove(Keys.HOME_LAT)
            prefs.remove(Keys.HOME_LNG)
            prefs.remove(Keys.HOME_RADIUS)
            prefs.remove(Keys.SCHEDULE_ENABLED)
            prefs.remove(Keys.SCHEDULE_DAYS)
            prefs.remove(Keys.SCHEDULE_START_MIN)
            prefs.remove(Keys.SCHEDULE_END_MIN)
            prefs.remove(Keys.CACHED_STOPS_JSON)
            prefs[Keys.PARENT_LISTENING_ENABLED] = true
            prefs[Keys.PARENT_LISTENING_ACTIVE] = false
            prefs.remove(Keys.LOCALLY_HANDLED_EVENT_IDS)
            prefs.remove(Keys.PENDING_HANDLED_EVENTS_JSON)
        }
    }

    private fun encodeStopsJson(stops: List<CachedStop>): String {
        val array = JSONArray()
        stops.forEach { stop ->
            array.put(
                JSONObject().apply {
                    put("id", stop.id)
                    put("name", stop.name)
                    put("lat", stop.latitude)
                    put("lng", stop.longitude)
                    put("radius", stop.radiusMeters)
                }
            )
        }
        return array.toString()
    }

    private fun parseStopsJson(raw: String?): List<CachedStop> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    if (id.isNotBlank() && name.isNotBlank()) {
                        add(
                            CachedStop(
                                id = id,
                                name = name,
                                latitude = obj.optDouble("lat", 0.0),
                                longitude = obj.optDouble("lng", 0.0),
                                radiusMeters = obj.optDouble("radius", 150.0),
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodePendingArrivalEventsJson(events: List<PendingArrivalEvent>): String {
        val array = JSONArray()
        events.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("pairCode", item.pairCode)
                    put("parentUserId", item.parentUserId)
                    put("childName", item.childName)
                    put("journeyId", item.journeyId)
                    put("stopId", item.stopId)
                    put("stopName", item.stopName)
                    put("endMillis", item.endMillis)
                }
            )
        }
        return array.toString()
    }

    private fun parsePendingArrivalEventsJson(raw: String?): List<PendingArrivalEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val pairCode = obj.optString("pairCode")
                    val parentUserId = obj.optString("parentUserId")
                    val journeyId = obj.optString("journeyId")
                    val stopId = obj.optString("stopId")
                    val stopName = obj.optString("stopName")
                    if (pairCode.isNotBlank() && parentUserId.isNotBlank() && journeyId.isNotBlank() && stopId.isNotBlank()) {
                        add(
                            PendingArrivalEvent(
                                pairCode = pairCode,
                                parentUserId = parentUserId,
                                childName = obj.optString("childName", "Your child"),
                                journeyId = journeyId,
                                stopId = stopId,
                                stopName = stopName.ifBlank { "Stop" },
                                endMillis = obj.optLong("endMillis", 0L),
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodePendingHandledEventsJson(events: List<PendingHandledEvent>): String {
        val array = JSONArray()
        events.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("pairCode", item.pairCode)
                    put("eventId", item.eventId)
                    put("callStatus", item.callStatus)
                }
            )
        }
        return array.toString()
    }

    private fun parsePendingHandledEventsJson(raw: String?): List<PendingHandledEvent> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val pairCode = obj.optString("pairCode")
                    val eventId = obj.optString("eventId")
                    val callStatus = obj.optString("callStatus", "HANDLED").ifBlank { "HANDLED" }
                    if (pairCode.isNotBlank() && eventId.isNotBlank()) {
                        add(PendingHandledEvent(pairCode = pairCode, eventId = eventId, callStatus = callStatus))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeChildCallHistoryJson(entries: List<ChildCallHistoryEntry>): String {
        val array = JSONArray()
        entries.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("eventId", item.eventId)
                    put("stopName", item.stopName)
                    put("journeyId", item.journeyId)
                    put("status", item.status.name)
                    put("eventTs", item.eventTimestampMillis)
                    put("updatedTs", item.updatedTimestampMillis)
                }
            )
        }
        return array.toString()
    }

    private fun parseChildCallHistoryJson(raw: String?): List<ChildCallHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val eventId = obj.optString("eventId")
                    if (eventId.isNotBlank()) {
                        add(
                            ChildCallHistoryEntry(
                                eventId = eventId,
                                stopName = obj.optString("stopName", "Stop").ifBlank { "Stop" },
                                journeyId = obj.optString("journeyId", ""),
                                status = CallStatus.fromStored(obj.optString("status")),
                                eventTimestampMillis = obj.optLong("eventTs", 0L),
                                updatedTimestampMillis = obj.optLong("updatedTs", 0L),
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
