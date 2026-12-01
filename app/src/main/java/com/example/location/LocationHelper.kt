package com.example.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

object LocationHelper {

    fun hasForegroundLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasFineLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasBackgroundLocationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            true
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            true
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun isLocationServicesEnabled(context: Context): Boolean {
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    fun isProbablyEmulator(): Boolean {
        return (Build.BRAND.startsWith("generic") && Build.DEVICE.startsWith("generic")) ||
            Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.HARDWARE.contains("goldfish") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.HARDWARE.contains("cutf") ||
            Build.HARDWARE.contains("vsoc") ||
            Build.BOARD.contains("cutf") ||
            Build.DEVICE.contains("vsoc") ||
            Build.MODEL.contains("google_sdk") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MODEL.contains("Cuttlefish") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            Build.PRODUCT.contains("sdk_gphone") ||
            Build.PRODUCT.contains("emulator") ||
            Build.PRODUCT.contains("simulator") ||
            Build.PRODUCT.contains("cuttlefish") ||
            Build.PRODUCT.startsWith("cf_") ||
            Build.PRODUCT.startsWith("aosp_cf")
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentCoordinates(context: Context): Result<Pair<Double, Double>> {
        if (!hasForegroundLocationPermission(context)) {
            return Result.failure(SecurityException("Location permission is required to read your current coordinates."))
        }
        val appContext = context.applicationContext
        if (!isLocationServicesEnabled(appContext)) {
            return Result.failure(
                IllegalStateException("Device Location Services are turned OFF. Please enable Location in quick settings.")
            )
        }
        return try {
            val client = LocationServices.getFusedLocationProviderClient(appContext)
            val highAcc = fetchSingleFusedFix(client, Priority.PRIORITY_HIGH_ACCURACY, 4_500L)
            val balanced = highAcc ?: fetchSingleFusedFix(client, Priority.PRIORITY_BALANCED_POWER_ACCURACY, 4_000L)
            val fusedLast = balanced ?: withTimeoutOrNull(2_000L) { client.lastLocation.await() }
            val location = fusedLast ?: getBestLastKnownPlatformLocation(appContext)

            if (location != null) {
                Result.success(location.latitude to location.longitude)
            } else {
                Result.failure(
                    IllegalStateException(
                        "GPS signal unavailable right now. Turn on device Location or pick on the interactive map."
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchSingleFusedFix(
        client: com.google.android.gms.location.FusedLocationProviderClient,
        priority: Int,
        timeoutMillis: Long,
    ): Location? {
        val cts = CancellationTokenSource()
        val result = withTimeoutOrNull(timeoutMillis) {
            client.getCurrentLocation(priority, cts.token).await()
        }
        if (result == null) {
            cts.cancel()
        }
        return result
    }

    @SuppressLint("MissingPermission")
    fun foregroundLocationFlow(
        context: Context,
        intervalMillis: Long = 2_500L,
        minUpdateIntervalMillis: Long = 1_200L,
        minDistanceMeters: Float = 1f,
    ): Flow<Location> = callbackFlow {
        val appContext = context.applicationContext
        if (!hasForegroundLocationPermission(appContext) || !isLocationServicesEnabled(appContext)) {
            close()
            return@callbackFlow
        }
        val client = LocationServices.getFusedLocationProviderClient(appContext)
        client.lastLocation.addOnSuccessListener { loc ->
            if (loc != null) trySend(loc)
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMillis)
            .setMinUpdateIntervalMillis(minUpdateIntervalMillis)
            .setMinUpdateDistanceMeters(minDistanceMeters)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(it) }
            }
        }

        try {
            client.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (_: Exception) {
            close()
            return@callbackFlow
        }

        awaitClose {
            runCatching { client.removeLocationUpdates(callback) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun getBestLastKnownPlatformLocation(context: Context): Location? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        return providers.mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.maxByOrNull { it.time }
    }
}
