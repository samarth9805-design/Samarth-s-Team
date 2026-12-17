package com.example.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.R
import com.example.data.model.JourneyEventDocument
import com.example.data.model.ScheduleConfig
import com.example.data.model.StopDocument
import com.example.data.remote.OperationType
import com.example.data.remote.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.UUID

class JourneyRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        return auth.currentUser?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("User must be signed in before accessing Firestore.")
    }

    fun observeStops(pairCode: String, isChild: Boolean = true): Flow<List<StopDocument>> = flow {
        val uid = requireUserId()
        require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid 6-digit pair code." }
        val path = "pairs/$pairCode/stops"
        val filterField = if (isChild) "childUserId" else "parentUserId"
        emitAll(
            db.collection("pairs")
                .document(pairCode)
                .collection("stops")
                .whereEqualTo(filterField, uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StopDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedBy { it.orderIndex }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun saveStop(
        pairCode: String,
        parentUserId: String,
        existingStopId: String?,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        orderIndex: Int,
    ): Result<String> {
        val trimmedName = name.trim()
        var docPath = "pairs/$pairCode/stops"
        return try {
            val uid = requireUserId()
            require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid pair code." }
            require(parentUserId.isNotBlank()) { "Parent ID missing from pairing." }
            require(trimmedName.length in 1..80) { "Stop name must be 1 to 80 characters." }
            require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Invalid GPS coordinates." }
            val clampedRadius = radiusMeters.coerceIn(50.0, 5000.0)

            val stopsCollection = db.collection("pairs").document(pairCode).collection("stops")
            if (existingStopId.isNullOrBlank()) {
                val stopId = "stop_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val docRef = stopsCollection.document(stopId)
                docPath = docRef.path
                docRef.set(
                    mapOf(
                        "parentUserId" to parentUserId,
                        "childUserId" to uid,
                        "name" to trimmedName,
                        "latitude" to latitude,
                        "longitude" to longitude,
                        "radiusMeters" to clampedRadius,
                        "orderIndex" to orderIndex.coerceIn(0, 500),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                Result.success(stopId)
            } else {
                val docRef = stopsCollection.document(existingStopId)
                docPath = docRef.path
                docRef.update(
                    mapOf(
                        "name" to trimmedName,
                        "latitude" to latitude,
                        "longitude" to longitude,
                        "radiusMeters" to clampedRadius,
                        "orderIndex" to orderIndex.coerceIn(0, 500),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                Result.success(existingStopId)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteStop(pairCode: String, stopId: String): Result<Unit> {
        val docPath = "pairs/$pairCode/stops/$stopId"
        return try {
            requireUserId()
            require(stopId.isNotBlank()) { "Stop ID must not be blank." }
            db.collection("pairs").document(pairCode).collection("stops").document(stopId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveHomeLocation(
        pairCode: String,
        homeName: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ): Result<Unit> {
        val trimmedName = homeName.trim().ifBlank { "Home" }.take(80)
        val docPath = "pairs/$pairCode"
        return try {
            requireUserId()
            require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid pair code." }
            require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "Invalid home coordinates." }
            val clampedRadius = radiusMeters.coerceIn(50.0, 5000.0)
            db.collection("pairs").document(pairCode).update(
                mapOf(
                    "homeName" to trimmedName,
                    "homeLatitude" to latitude,
                    "homeLongitude" to longitude,
                    "homeRadiusMeters" to clampedRadius,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun saveSchedule(pairCode: String, schedule: ScheduleConfig): Result<Unit> {
        val docPath = "pairs/$pairCode"
        return try {
            requireUserId()
            require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid pair code." }
            val validDays = schedule.daysOfWeek.filter { it in 1..7 }.distinct().sorted()
            val startMin = schedule.startMinutes.coerceIn(0, 1439)
            val endMin = schedule.endMinutes.coerceIn(0, 1439)
            if (schedule.enabled) {
                require(validDays.isNotEmpty()) { "Select at least one day of the week." }
            }
            require(startMin != endMin) { "Start time and end time must be different." }

            db.collection("pairs").document(pairCode).update(
                mapOf(
                    "scheduleEnabled" to schedule.enabled,
                    "scheduleDays" to validDays,
                    "scheduleStartMinutes" to startMin,
                    "scheduleEndMinutes" to endMin,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Writes an arrival event with deterministic document ID `{journeyId}_{stopId}` and `handled = false`.
     * Treats already-existing documents (from an interrupted ACK) as delivered to protect against duplicates.
     */
    suspend fun createArrivalEventOnce(
        context: Context,
        pairCode: String,
        parentUserId: String,
        childName: String,
        journeyId: String,
        stopId: String,
        stopName: String,
    ): Result<Unit> {
        val eventId = "${journeyId}_${stopId}"
        val docPath = "pairs/$pairCode/events/$eventId"
        return try {
            if (!isNetworkConnected(context)) {
                return Result.failure(IllegalStateException("Device is offline; event queued for connectivity recovery."))
            }
            val uid = requireUserId()
            require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid pair code." }
            require(parentUserId.isNotBlank()) { "Parent UID missing." }
            require(journeyId.length in 1..64 && stopId.length in 1..64) { "Invalid event identifiers." }

            val docRef = db.collection("pairs")
                .document(pairCode)
                .collection("events")
                .document(eventId)

            val payload = mapOf(
                "parentUserId" to parentUserId,
                "childUserId" to uid,
                "journeyId" to journeyId,
                "stopId" to stopId,
                "stopName" to stopName.trim().take(80).ifBlank { "Stop" },
                "childName" to childName.trim().take(40).ifBlank { "Child" },
                "handled" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            try {
                docRef.set(payload).await()
                Result.success(Unit)
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    // Child cannot update an existing event doc; verify if this event was already recorded
                    val alreadyExists = runCatching { docRef.get().await().exists() }.getOrDefault(false)
                    if (alreadyExists) {
                        return Result.success(Unit)
                    }
                }
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun flushPendingArrivalEvents(
        context: Context,
        prefsRepository: UserPreferencesRepository,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (!isNetworkConnected(context)) return
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: return
        val prefs = prefsRepository.preferences.first()
        if (prefs.pendingArrivalEvents.isEmpty()) return

        for (pending in prefs.pendingArrivalEvents) {
            // Discard stale events after the journey window + 10 min grace period
            if (pending.endMillis > 0L && nowMillis > pending.endMillis + STALE_EVENT_GRACE_MILLIS) {
                prefsRepository.removePendingArrivalEvent(pending.pairCode, pending.eventId)
                continue
            }
            if (prefs.activePairCode != null && prefs.activePairCode != pending.pairCode) {
                prefsRepository.removePendingArrivalEvent(pending.pairCode, pending.eventId)
                continue
            }
            if (auth.currentUser?.uid != uid) break
            val result = createArrivalEventOnce(
                context = context,
                pairCode = pending.pairCode,
                parentUserId = pending.parentUserId,
                childName = pending.childName,
                journeyId = pending.journeyId,
                stopId = pending.stopId,
                stopName = pending.stopName,
            )
            if (result.isSuccess) {
                prefsRepository.removePendingArrivalEvent(pending.pairCode, pending.eventId)
            }
        }
    }

    fun observeUnhandledParentEvents(pairCode: String): Flow<List<JourneyEventDocument>> = flow {
        val uid = requireUserId()
        require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid 6-digit pair code." }
        val path = "pairs/$pairCode/events"
        emitAll(
            db.collection("pairs")
                .document(pairCode)
                .collection("events")
                .whereEqualTo("parentUserId", uid)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        JourneyEventDocument::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                        .filter { !it.handled }
                        .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun fetchUnhandledParentEventsOnce(pairCode: String): List<JourneyEventDocument> {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: return emptyList()
        if (!PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) return emptyList()
        return runCatching {
            val snapshot = db.collection("pairs")
                .document(pairCode)
                .collection("events")
                .whereEqualTo("parentUserId", uid)
                .get()
                .await()
            snapshot.toObjects(
                JourneyEventDocument::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            )
                .filter { !it.handled }
                .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Failed fetching unhandled parent events for $pairCode: ${error.message}", error)
        }.getOrElse { emptyList() }
    }

    fun observeChildEvents(pairCode: String): Flow<List<JourneyEventDocument>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || !PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) {
            return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        return db.collection("pairs")
            .document(pairCode)
            .collection("events")
            .whereEqualTo("childUserId", uid)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    JourneyEventDocument::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                ).sortedByDescending {
                    maxOf(
                        it.updatedAt?.toDate()?.time ?: 0L,
                        it.createdAt?.toDate()?.time ?: 0L,
                    )
                }
            }
    }

    suspend fun fetchChildEventsOnce(pairCode: String): List<JourneyEventDocument> {
        val uid = auth.currentUser?.uid?.takeIf { it.isNotBlank() } ?: return emptyList()
        if (!PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) return emptyList()
        return runCatching {
            val snapshot = db.collection("pairs")
                .document(pairCode)
                .collection("events")
                .whereEqualTo("childUserId", uid)
                .get()
                .await()
            snapshot.toObjects(
                JourneyEventDocument::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ).sortedByDescending {
                maxOf(
                    it.updatedAt?.toDate()?.time ?: 0L,
                    it.createdAt?.toDate()?.time ?: 0L,
                )
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Failed fetching child events for $pairCode: ${error.message}", error)
        }.getOrElse { emptyList() }
    }

    fun observeParentEventsForMap(pairCode: String): Flow<List<JourneyEventDocument>> {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || !PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) {
            return kotlinx.coroutines.flow.flowOf(emptyList())
        }
        return db.collection("pairs")
            .document(pairCode)
            .collection("events")
            .whereEqualTo("parentUserId", uid)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    JourneyEventDocument::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                ).sortedByDescending { it.createdAt?.toDate()?.time ?: 0L }
            }
    }

    suspend fun publishChildLiveLocation(
        context: Context,
        pairCode: String,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float?,
    ) {
        if (!isNetworkConnected(context)) return
        if (auth.currentUser?.uid.isNullOrBlank()) return
        if (!PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) return
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return

        val now = System.currentTimeMillis()
        if (now - lastPublishedLocationAtMillis < LIVE_LOCATION_PUBLISH_INTERVAL_MILLIS) return
        lastPublishedLocationAtMillis = now

        val payload = mutableMapOf<String, Any>(
            "lastLatitude" to latitude,
            "lastLongitude" to longitude,
            "lastLocationAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        if (accuracyMeters != null && accuracyMeters >= 0f && accuracyMeters <= 10_000f) {
            payload["lastLocationAccuracy"] = accuracyMeters.toDouble()
        }
        runCatching {
            db.collection("pairs")
                .document(pairCode)
                .update(payload)
                .await()
        }
    }

    /**
     * Marks an event as handled = true once with its call outcome, treating already-handled documents as success.
     */
    suspend fun markEventHandledOnce(
        context: Context,
        pairCode: String,
        eventId: String,
        callStatus: String = "HANDLED",
    ): Result<Unit> {
        val docPath = "pairs/$pairCode/events/$eventId"
        val normalizedStatus = when (callStatus.uppercase()) {
            "ANSWERED", "DECLINED", "MISSED", "HANDLED" -> callStatus.uppercase()
            else -> "HANDLED"
        }
        return try {
            if (!isNetworkConnected(context)) {
                return Result.failure(IllegalStateException("Device is offline; handled update queued."))
            }
            requireUserId()
            require(PairingRepository.PAIR_CODE_REGEX.matches(pairCode)) { "Invalid pair code." }
            require(eventId.isNotBlank()) { "Event ID must not be blank." }
            val docRef = db.collection("pairs")
                .document(pairCode)
                .collection("events")
                .document(eventId)
            try {
                docRef.update(
                    mapOf(
                        "handled" to true,
                        "callStatus" to normalizedStatus,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                ).await()
                Result.success(Unit)
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                    val alreadyHandled = runCatching {
                        docRef.get().await().getBoolean("handled") == true
                    }.getOrDefault(false)
                    if (alreadyHandled) {
                        return Result.success(Unit)
                    }
                    // Backward-compatible fallback if remote rules haven't been updated yet
                    val fallbackSuccess = runCatching {
                        docRef.update(
                            mapOf(
                                "handled" to true,
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                        ).await()
                    }.isSuccess
                    if (fallbackSuccess) {
                        return Result.success(Unit)
                    }
                }
                throw e
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun flushPendingHandledEvents(
        context: Context,
        prefsRepository: UserPreferencesRepository,
    ) {
        if (!isNetworkConnected(context)) return
        if (auth.currentUser?.uid.isNullOrBlank()) return
        val prefs = prefsRepository.preferences.first()
        if (prefs.pendingHandledEvents.isEmpty()) return

        for (pending in prefs.pendingHandledEvents) {
            val result = markEventHandledOnce(context, pending.pairCode, pending.eventId, pending.callStatus)
            if (result.isSuccess) {
                prefsRepository.removePendingHandledEvent(pending.pairCode, pending.eventId)
            }
        }
    }

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private companion object {
        const val TAG = "JourneyRepository"
        const val STALE_EVENT_GRACE_MILLIS = 10 * 60_000L
        const val LIVE_LOCATION_PUBLISH_INTERVAL_MILLIS = 20_000L

        @Volatile
        var lastPublishedLocationAtMillis: Long = 0L
    }
}
