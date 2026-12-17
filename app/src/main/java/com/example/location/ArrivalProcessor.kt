package com.example.location

import android.content.Context
import android.util.Log
import com.example.data.model.JourneyEventDocument
import com.example.data.repository.JourneyRepository
import com.example.data.repository.PendingArrivalEvent
import com.example.data.repository.UserPreferencesRepository
import com.example.service.IncomingCallController
import com.example.service.JourneyTrackingService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object ArrivalProcessor {

    private const val TAG = "ArrivalProcessor"
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val HOME_EXIT_MULTIPLIER = 1.25
    private const val STARTUP_HOME_GRACE_MILLIS = 45_000L
    private const val MAX_SEGMENT_INTERPOLATION_METERS = 2_500.0

    private val evaluationMutex = Mutex()

    fun distanceMeters(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double,
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2.0) * sin(dLat / 2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2.0) * sin(dLng / 2.0)
        val c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
        return EARTH_RADIUS_METERS * c
    }

    /**
     * Computes minimum distance in meters from [pointLat, pointLng] to the line segment [A -> B].
     * Catches fast-moving vehicle crossings where consecutive GPS fixes straddle a stop circle.
     */
    fun distancePointToSegmentMeters(
        pointLat: Double,
        pointLng: Double,
        segLatA: Double,
        segLngA: Double,
        segLatB: Double,
        segLngB: Double,
    ): Double {
        val refLatRad = Math.toRadians(pointLat)
        val cosLat = cos(refLatRad).coerceAtLeast(0.01)
        val ax = Math.toRadians(segLngA - pointLng) * cosLat * EARTH_RADIUS_METERS
        val ay = Math.toRadians(segLatA - pointLat) * EARTH_RADIUS_METERS
        val bx = Math.toRadians(segLngB - pointLng) * cosLat * EARTH_RADIUS_METERS
        val by = Math.toRadians(segLatB - pointLat) * EARTH_RADIUS_METERS

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-6) {
            return distanceMeters(pointLat, pointLng, segLatA, segLngA)
        }
        val t = (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
        val closestLat = segLatA + t * (segLatB - segLatA)
        val closestLng = segLngA + t * (segLngB - segLngA)
        return distanceMeters(pointLat, pointLng, closestLat, closestLng)
    }

    suspend fun processLocationOrGeofences(
        context: Context,
        latitude: Double? = null,
        longitude: Double? = null,
        previousLatitude: Double? = null,
        previousLongitude: Double? = null,
        triggeringIds: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis(),
        allowImmediateHomeCompletion: Boolean = false,
    ): List<String> {
        val appContext = context.applicationContext
        return evaluationMutex.withLock {
            val prefsRepo = UserPreferencesRepository(appContext)
            var prefs = prefsRepo.preferences.first()
            if (!prefs.trackingActive || prefs.activeJourneyId.isBlank()) {
                return@withLock emptyList()
            }

            val triggeredStopNames = mutableListOf<String>()
            val pairCode = prefs.activePairCode
            val parentUserId = prefs.parentUserId

            val canInterpolateSegment = latitude != null &&
                longitude != null &&
                previousLatitude != null &&
                previousLongitude != null &&
                distanceMeters(previousLatitude, previousLongitude, latitude, longitude) <= MAX_SEGMENT_INTERPOLATION_METERS

            // 1. Always process all entered stops BEFORE checking Home arrival so overlapping Stop/Home still notifies Parent.
            if (!pairCode.isNullOrBlank() && parentUserId.isNotBlank()) {
                val journeyRepo = JourneyRepository(appContext)
                val matchingStopIds = buildSet {
                    addAll(triggeringIds.filterNot { it == JourneyTrackingService.HOME_GEOFENCE_ID })
                    if (latitude != null && longitude != null) {
                        prefs.cachedStops.forEach { stop ->
                            val radius = stop.radiusMeters.coerceIn(50.0, 5000.0)
                            val dist = if (canInterpolateSegment) {
                                distancePointToSegmentMeters(
                                    pointLat = stop.latitude,
                                    pointLng = stop.longitude,
                                    segLatA = previousLatitude!!,
                                    segLngA = previousLongitude!!,
                                    segLatB = latitude,
                                    segLngB = longitude,
                                )
                            } else {
                                distanceMeters(latitude, longitude, stop.latitude, stop.longitude)
                            }
                            if (dist <= radius) {
                                add(stop.id)
                            }
                        }
                    }
                }

                for (stopId in matchingStopIds) {
                    if (stopId in prefs.triggeredStopIds) continue
                    val stop = prefs.cachedStops.firstOrNull { it.id == stopId } ?: continue
                    val childDisplayName = prefs.childName.ifBlank { "Your child" }
                    val pendingEvent = PendingArrivalEvent(
                        pairCode = pairCode,
                        parentUserId = parentUserId,
                        childName = childDisplayName,
                        journeyId = prefs.activeJourneyId,
                        stopId = stop.id,
                        stopName = stop.name,
                        endMillis = prefs.activeJourneyEndMillis,
                    )

                    prefsRepo.enqueuePendingArrivalEvent(pendingEvent)
                    prefsRepo.markStopTriggered(stopId)
                    prefs = prefs.copy(triggeredStopIds = prefs.triggeredStopIds + stopId)

                    val result = journeyRepo.createArrivalEventOnce(
                        context = appContext,
                        pairCode = pairCode,
                        parentUserId = parentUserId,
                        childName = childDisplayName,
                        journeyId = prefs.activeJourneyId,
                        stopId = stop.id,
                        stopName = stop.name,
                    )
                    if (result.isSuccess) {
                        prefsRepo.removePendingArrivalEvent(pairCode, pendingEvent.eventId)
                        Log.i(TAG, "Sent stop arrival alert for '${stop.name}' (${pendingEvent.eventId}).")
                    } else {
                        Log.w(TAG, "Arrival write deferred for ${pendingEvent.eventId}; queued for recovery.")
                    }

                    val currentUid = Firebase.auth.currentUser?.uid
                    if (!currentUid.isNullOrBlank() && parentUserId == currentUid) {
                        IncomingCallController.startIncomingCall(
                            context = appContext,
                            pairCode = pairCode,
                            event = JourneyEventDocument(
                                id = pendingEvent.eventId,
                                parentUserId = parentUserId,
                                childUserId = currentUid,
                                journeyId = prefs.activeJourneyId,
                                stopId = stop.id,
                                stopName = stop.name,
                                childName = childDisplayName,
                                handled = false,
                            ),
                        )
                    }
                    triggeredStopNames.add(stop.name)
                }
            }

            // 2. Evaluate Home state: if journey started inside Home (e.g. user testing at Home), wait until they leave & return.
            val homeLat = prefs.homeLatitude
            val homeLng = prefs.homeLongitude
            val homeRadius = prefs.homeRadiusMeters.coerceIn(50.0, 5000.0)
            val hasHome = homeLat != null && homeLng != null

            val homeDistance = if (hasHome && latitude != null && longitude != null) {
                distanceMeters(latitude, longitude, homeLat, homeLng)
            } else {
                null
            }

            if (prefs.startedInsideHome && !allowImmediateHomeCompletion) {
                if (homeDistance != null && homeDistance > homeRadius * HOME_EXIT_MULTIPLIER) {
                    prefsRepo.setStartedInsideHome(false)
                    Log.i(TAG, "Left Home radius (${homeDistance.toInt()} m); Home auto-completion armed.")
                }
                return@withLock triggeredStopNames
            }

            val homeTriggeredByGeofence = triggeringIds.contains(JourneyTrackingService.HOME_GEOFENCE_ID)
            val homeTriggeredByGps = homeDistance != null && homeDistance <= homeRadius
            if (homeTriggeredByGeofence || homeTriggeredByGps) {
                val ageMillis = if (prefs.trackingStartedAtMillis > 0L) {
                    nowMillis - prefs.trackingStartedAtMillis
                } else {
                    Long.MAX_VALUE
                }
                if (!allowImmediateHomeCompletion && ageMillis < STARTUP_HOME_GRACE_MILLIS) {
                    prefsRepo.setStartedInsideHome(true)
                    Log.i(TAG, "Journey started inside Home; keeping tracking active until leaving Home.")
                    return@withLock triggeredStopNames
                }
                Log.i(TAG, "Home arrival detected; completing journey ${prefs.activeJourneyId}.")
                prefsRepo.markJourneyCompleted(prefs.activeJourneyId)
                JourneyTrackingService.stop(appContext)
                triggeredStopNames.add("HOME")
            }

            triggeredStopNames
        }
    }
}
