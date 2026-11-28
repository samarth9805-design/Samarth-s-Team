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
    val triggeredStopIds: Set<String> = emptySet(),
    val homeName: String = "",
    val homeLatitude: Double? = null,
    val homeLongitude: Double? = null,
    val homeRadiusMeters: Double = 150.0,
    val schedule: ScheduleConfig = ScheduleConfig(),
    val cachedStops: List<CachedStop> = emptyList(),
    val parentListeningEnabled: Boolean = true,
    val parentListeningActive: Boolean = false,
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
        val TRIGGERED_STOP_IDS = stringSetPreferencesKey("triggered_stop_ids")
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
                triggeredStopIds = prefs[Keys.TRIGGERED_STOP_IDS] ?: emptySet(),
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

    suspend fun setTrackingStarted(journeyId: String, endMillis: Long) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val previousJourney = prefs[Keys.ACTIVE_JOURNEY_ID]
            prefs[Keys.TRACKING_ACTIVE] = true
            prefs[Keys.ACTIVE_JOURNEY_ID] = journeyId
            prefs[Keys.ACTIVE_JOURNEY_END_MILLIS] = endMillis
            if (previousJourney != journeyId) {
                prefs[Keys.TRIGGERED_STOP_IDS] = emptySet()
            }
        }
    }

    suspend fun markStopTriggered(stopId: String) {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            val existing = prefs[Keys.TRIGGERED_STOP_IDS] ?: emptySet()
            prefs[Keys.TRIGGERED_STOP_IDS] = existing + stopId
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
            prefs.remove(Keys.TRIGGERED_STOP_IDS)
        }
    }

    suspend fun clearTrackingState() {
        context.applicationContext.reachCallDataStore.edit { prefs ->
            prefs[Keys.TRACKING_ACTIVE] = false
            prefs.remove(Keys.ACTIVE_JOURNEY_ID)
            prefs.remove(Keys.ACTIVE_JOURNEY_END_MILLIS)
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
            prefs.remove(Keys.TRIGGERED_STOP_IDS)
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
}
