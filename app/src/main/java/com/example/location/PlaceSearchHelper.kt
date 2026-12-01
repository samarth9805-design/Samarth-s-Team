package com.example.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.resume

data class PlaceSearchResult(
    val shortTitle: String,
    val displayName: String,
    val latitude: Double,
    val longitude: Double,
)

object PlaceSearchHelper {

    suspend fun searchPlacesFree(
        context: Context,
        query: String,
        userAgent: String,
        biasLatitude: Double? = null,
        biasLongitude: Double? = null,
    ): List<PlaceSearchResult> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val photonResults = searchViaPhoton(
            query = trimmed,
            userAgent = userAgent,
            biasLatitude = biasLatitude,
            biasLongitude = biasLongitude,
        )
        if (photonResults.isNotEmpty()) {
            return photonResults
        }

        val geocoderResults = searchViaAndroidGeocoder(context, trimmed)
        if (geocoderResults.isNotEmpty()) {
            return geocoderResults
        }

        return searchViaNominatim(trimmed, userAgent)
    }

    suspend fun reverseGeocodeFree(
        context: Context,
        latitude: Double,
        longitude: Double,
        userAgent: String,
    ): PlaceSearchResult? {
        reverseViaPhoton(latitude, longitude, userAgent)?.let { return it }
        reverseViaAndroidGeocoder(context, latitude, longitude)?.let { return it }
        return null
    }

    private suspend fun searchViaPhoton(
        query: String,
        userAgent: String,
        biasLatitude: Double?,
        biasLongitude: Double?,
    ): List<PlaceSearchResult> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val biasPart = if (biasLatitude != null && biasLongitude != null) {
                String.format(Locale.US, "&lat=%.5f&lon=%.5f", biasLatitude, biasLongitude)
            } else {
                ""
            }
            val url = URL("https://photon.komoot.io/api/?q=$encoded&limit=6&lang=en$biasPart")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return@withContext emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parsePhotonGeoJson(body)
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun reverseViaPhoton(
        latitude: Double,
        longitude: Double,
        userAgent: String,
    ): PlaceSearchResult? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val url = URL(
                String.format(Locale.US, "https://photon.komoot.io/reverse?lat=%.6f&lon=%.6f&lang=en", latitude, longitude)
            )
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parsePhotonGeoJson(body).firstOrNull()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private suspend fun searchViaAndroidGeocoder(
        context: Context,
        query: String,
    ): List<PlaceSearchResult> {
        if (!Geocoder.isPresent()) return emptyList()
        val geocoder = Geocoder(context, Locale.getDefault())
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    try {
                        geocoder.getFromLocationName(query, 5) { addresses ->
                            if (cont.isActive) cont.resume(addresses.mapNotNull(::addressToResult))
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(query, 5).orEmpty().mapNotNull(::addressToResult)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private suspend fun reverseViaAndroidGeocoder(
        context: Context,
        latitude: Double,
        longitude: Double,
    ): PlaceSearchResult? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.getDefault())
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    try {
                        geocoder.getFromLocation(latitude, longitude, 1) { addresses ->
                            if (cont.isActive) cont.resume(addresses.firstOrNull()?.let(::addressToResult))
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1).orEmpty().firstOrNull()?.let(::addressToResult)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun addressToResult(addr: Address): PlaceSearchResult? {
        val parts = listOfNotNull(
            addr.featureName?.takeIf { it.isNotBlank() },
            addr.thoroughfare?.takeIf { it.isNotBlank() },
            addr.subLocality?.takeIf { it.isNotBlank() },
            addr.locality?.takeIf { it.isNotBlank() },
            addr.adminArea?.takeIf { it.isNotBlank() },
        ).distinct()
        val label = parts.joinToString(", ").ifBlank { addr.getAddressLine(0).orEmpty() }
        if (label.isBlank()) return null
        val shortTitle = parts.firstOrNull() ?: label.substringBefore(',').trim()
        return PlaceSearchResult(
            shortTitle = shortTitle,
            displayName = label,
            latitude = addr.latitude,
            longitude = addr.longitude,
        )
    }

    private suspend fun searchViaNominatim(
        query: String,
        userAgent: String,
    ): List<PlaceSearchResult> = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&q=$encoded")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return@withContext emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseNominatimJson(body)
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parsePhotonGeoJson(rawJson: String): List<PlaceSearchResult> {
        return try {
            val root = JSONObject(rawJson)
            val features = root.optJSONArray("features") ?: return emptyList()
            buildList {
                for (i in 0 until features.length()) {
                    val feature = features.optJSONObject(i) ?: continue
                    val geometry = feature.optJSONObject("geometry") ?: continue
                    val coords = geometry.optJSONArray("coordinates") ?: continue
                    if (coords.length() < 2) continue
                    val lng = coords.optDouble(0, Double.NaN)
                    val lat = coords.optDouble(1, Double.NaN)
                    if (lat.isNaN() || lng.isNaN()) continue

                    val props = feature.optJSONObject("properties") ?: continue
                    val name = props.optString("name").takeIf { it.isNotBlank() }
                    val street = listOfNotNull(
                        props.optString("housenumber").takeIf { it.isNotBlank() },
                        props.optString("street").takeIf { it.isNotBlank() },
                    ).joinToString(" ").takeIf { it.isNotBlank() }
                    val area = props.optString("district").takeIf { it.isNotBlank() }
                        ?: props.optString("suburb").takeIf { it.isNotBlank() }
                        ?: props.optString("locality").takeIf { it.isNotBlank() }
                    val city = props.optString("city").takeIf { it.isNotBlank() }
                        ?: props.optString("town").takeIf { it.isNotBlank() }
                        ?: props.optString("village").takeIf { it.isNotBlank() }
                        ?: props.optString("county").takeIf { it.isNotBlank() }
                    val state = props.optString("state").takeIf { it.isNotBlank() }
                    val country = props.optString("country").takeIf { it.isNotBlank() }

                    val parts = listOfNotNull(name, street, area, city, state, country).distinct()
                    if (parts.isEmpty()) continue
                    val shortTitle = name ?: street ?: area ?: city ?: parts.first()
                    add(
                        PlaceSearchResult(
                            shortTitle = shortTitle,
                            displayName = parts.joinToString(", "),
                            latitude = lat,
                            longitude = lng,
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    internal fun parseNominatimJson(rawJson: String): List<PlaceSearchResult> {
        return try {
            val jsonArray = JSONArray(rawJson)
            buildList {
                for (i in 0 until jsonArray.length()) {
                    val obj = jsonArray.optJSONObject(i) ?: continue
                    val name = obj.optString("display_name")
                    val shortName = obj.optString("name").takeIf { it.isNotBlank() }
                        ?: name.substringBefore(',').trim()
                    val lat = obj.optString("lat").toDoubleOrNull()
                    val lng = obj.optString("lon").toDoubleOrNull()
                    if (name.isNotBlank() && lat != null && lng != null) {
                        add(
                            PlaceSearchResult(
                                shortTitle = shortName.ifBlank { name },
                                displayName = name,
                                latitude = lat,
                                longitude = lng,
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
