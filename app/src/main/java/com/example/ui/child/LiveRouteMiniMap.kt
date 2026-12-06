package com.example.ui.child

import android.annotation.SuppressLint
import android.view.MotionEvent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.location.ArrivalProcessor
import com.example.location.LocationHelper
import com.example.service.TrackingTelemetry
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MINI_STYLE_LIBERTY = "https://tiles.openfreemap.org/styles/liberty"

private const val SRC_MINI_GEOFENCES = "reachcall-mini-geofences"
private const val SRC_MINI_ROUTE = "reachcall-mini-route"
private const val SRC_MINI_PINS = "reachcall-mini-pins"
private const val SRC_MINI_USER = "reachcall-mini-user"

private const val LYR_MINI_HOME_FILL = "reachcall-mini-home-fill"
private const val LYR_MINI_HOME_LINE = "reachcall-mini-home-line"
private const val LYR_MINI_STOP_PENDING_FILL = "reachcall-mini-stop-pending-fill"
private const val LYR_MINI_STOP_PENDING_LINE = "reachcall-mini-stop-pending-line"
private const val LYR_MINI_STOP_DONE_FILL = "reachcall-mini-stop-done-fill"
private const val LYR_MINI_STOP_DONE_LINE = "reachcall-mini-stop-done-line"
private const val LYR_MINI_ROUTE_LINE = "reachcall-mini-route-line"
private const val LYR_MINI_PIN_STOP_PENDING = "reachcall-mini-pin-stop-pending"
private const val LYR_MINI_PIN_STOP_DONE = "reachcall-mini-pin-stop-done"
private const val LYR_MINI_PIN_HOME = "reachcall-mini-pin-home"
private const val LYR_MINI_USER_HALO = "reachcall-mini-user-halo"
private const val LYR_MINI_USER_RIM = "reachcall-mini-user-rim"
private const val LYR_MINI_USER_CORE = "reachcall-mini-user-core"

private const val EMPTY_MINI_FC = """{"type":"FeatureCollection","features":[]}"""

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("ClickableViewAccessibility")
@Composable
fun LiveRouteMiniMapCard(
    pair: PairDocument,
    stops: List<StopDocument>,
    triggeredStopIds: Set<String>,
    telemetry: TrackingTelemetry,
    isCheckingGps: Boolean,
    onRecenterGps: () -> Unit,
    modifier: Modifier = Modifier,
    isParentView: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasLocPerm = remember(telemetry.lastFixTimestampMillis, isParentView) {
        if (isParentView) true else LocationHelper.hasForegroundLocationPermission(context)
    }

    var isExpanded by remember { mutableStateOf(false) }
    var followUser by remember { mutableStateOf(true) }
    var useClassicStyle by remember { mutableStateOf(false) }
    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var activeStyle by remember { mutableStateOf<Style?>(null) }
    var hasInitializedCamera by remember { mutableStateOf(false) }
    var isMapStarted by remember { mutableStateOf(false) }
    var isMapResumed by remember { mutableStateOf(false) }
    var isMapDestroyed by remember { mutableStateOf(false) }
    var isHostAttached by remember { mutableStateOf(false) }

    val targetLat = telemetry.lastLatitude
    val targetLng = telemetry.lastLongitude
    var displayLat by remember { mutableStateOf(targetLat) }
    var displayLng by remember { mutableStateOf(targetLng) }

    // Smoothly interpolate live user marker in 64-bit Double precision between GPS updates
    LaunchedEffect(targetLat, targetLng, isMapResumed, isMapDestroyed) {
        if (isMapDestroyed || targetLat == null || targetLng == null) return@LaunchedEffect
        val startLat = displayLat
        val startLng = displayLng
        if (!isMapResumed || startLat == null || startLng == null) {
            displayLat = targetLat
            displayLng = targetLng
            return@LaunchedEffect
        }
        val jumpMeters = ArrivalProcessor.distanceMeters(startLat, startLng, targetLat, targetLng)
        if (jumpMeters < 0.4 || jumpMeters > 10_000.0) {
            displayLat = targetLat
            displayLng = targetLng
            return@LaunchedEffect
        }
        val progress = Animatable(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing),
        ) {
            val t = value.toDouble()
            displayLat = startLat + (targetLat - startLat) * t
            displayLng = startLng + (targetLng - startLng) * t
        }
    }

    val initialCenter = remember {
        when {
            targetLat != null && targetLng != null -> LatLng(targetLat, targetLng)
            pair.hasHomeConfigured && pair.homeLatitude != null && pair.homeLongitude != null ->
                LatLng(pair.homeLatitude, pair.homeLongitude)
            stops.isNotEmpty() -> LatLng(stops.first().latitude, stops.first().longitude)
            else -> {
                val fb = defaultRegionFallbackLatLng()
                LatLng(fb.first, fb.second)
            }
        }
    }

    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .camera(
                CameraPosition.Builder()
                    .target(initialCenter)
                    .zoom(14.5)
                    .build()
            )
        MapView(context, options).apply {
            onCreate(null)
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
    }

    var failListenerRef by remember { mutableStateOf<MapView.OnDidFailLoadingMapListener?>(null) }

    fun teardownMapSafely() {
        if (isMapDestroyed) return
        isMapDestroyed = true
        runCatching { mapLibreMap?.cancelTransitions() }
        failListenerRef?.let { runCatching { mapView.removeOnDidFailLoadingMapListener(it) } }
        failListenerRef = null
        activeStyle = null
        mapLibreMap = null
        if (isMapResumed) {
            runCatching { mapView.onPause() }
            isMapResumed = false
        }
        if (isMapStarted) {
            runCatching { mapView.onStop() }
            isMapStarted = false
        }
        runCatching { mapView.onDestroy() }
    }

    val mapHost = remember(mapView) {
        SafeMapViewHost(
            context = context,
            mapView = mapView,
            onAttachChanged = { attached -> isHostAttached = attached },
            onBeforeDetach = { teardownMapSafely() },
        )
    }

    fun applyMiniMapStyle(map: MapLibreMap, classic: Boolean) {
        if (isMapDestroyed) return
        activeStyle = null
        val builder = if (classic) {
            Style.Builder().fromJson(OSM_RASTER_FALLBACK_STYLE_JSON)
        } else {
            Style.Builder().fromUri(MINI_STYLE_LIBERTY)
        }
        map.setStyle(builder) { loaded ->
            if (isMapDestroyed) return@setStyle
            ensureMiniMapLayers(loaded)
            updateMiniStaticSources(
                style = loaded,
                pair = pair,
                stops = stops,
                triggeredStopIds = triggeredStopIds,
            )
            updateMiniDynamicSources(
                style = loaded,
                pair = pair,
                stops = stops,
                triggeredStopIds = triggeredStopIds,
                userLat = displayLat,
                userLng = displayLng,
            )
            activeStyle = loaded
        }
    }

    fun fitRouteBounds(map: MapLibreMap, animated: Boolean) {
        val points = buildList {
            if (pair.hasHomeConfigured && pair.homeLatitude != null && pair.homeLongitude != null) {
                add(LatLng(pair.homeLatitude, pair.homeLongitude))
            }
            stops.forEach { add(LatLng(it.latitude, it.longitude)) }
            val uLat = displayLat
            val uLng = displayLng
            if (uLat != null && uLng != null) {
                val farEmulatorFix = isEmulatorCaliforniaGps(uLat, uLng) &&
                    any { ArrivalProcessor.distanceMeters(uLat, uLng, it.latitude, it.longitude) > 250_000.0 }
                if (!farEmulatorFix) {
                    add(LatLng(uLat, uLng))
                }
            }
        }
        if (points.isEmpty()) return

        val hasSpread = points.size >= 2 && (
            points.maxOf { it.latitude } - points.minOf { it.latitude } > 0.0008 ||
                points.maxOf { it.longitude } - points.minOf { it.longitude } > 0.0008
            )
        val update = if (hasSpread) {
            val bounds = LatLngBounds.Builder().includes(points).build()
            CameraUpdateFactory.newLatLngBounds(bounds, 72)
        } else {
            CameraUpdateFactory.newLatLngZoom(points.first(), 15.2)
        }
        if (animated) {
            map.animateCamera(update, 550)
        } else {
            map.moveCamera(update)
        }
    }

    DisposableEffect(mapView) {
        val failListener = MapView.OnDidFailLoadingMapListener {
            val map = mapLibreMap
            if (map != null && !useClassicStyle && !isMapDestroyed) {
                useClassicStyle = true
                applyMiniMapStyle(map, classic = true)
            }
        }
        failListenerRef = failListener
        mapView.addOnDidFailLoadingMapListener(failListener)

        mapView.getMapAsync { map ->
            if (isMapDestroyed) return@getMapAsync
            mapLibreMap = map
            map.uiSettings.apply {
                isCompassEnabled = false
                isAttributionEnabled = true
                isLogoEnabled = false
                setAttributionMargins(12, 0, 0, 12)
            }
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    followUser = false
                }
            }
            applyMiniMapStyle(map, classic = useClassicStyle)
        }

        onDispose {
            teardownMapSafely()
        }
    }

    DisposableEffect(lifecycleOwner, mapView, isHostAttached) {
        fun syncLifecycle(state: Lifecycle.State) {
            if (isMapDestroyed || !isHostAttached) return
            if (state.isAtLeast(Lifecycle.State.STARTED)) {
                if (!isMapStarted) {
                    mapView.onStart()
                    isMapStarted = true
                }
            } else {
                runCatching { mapLibreMap?.cancelTransitions() }
                if (isMapResumed) {
                    mapView.onPause()
                    isMapResumed = false
                }
                if (isMapStarted) {
                    mapView.onStop()
                    isMapStarted = false
                }
            }
            if (state.isAtLeast(Lifecycle.State.RESUMED)) {
                if (!isMapResumed) {
                    mapView.onResume()
                    isMapResumed = true
                }
            } else if (isMapResumed) {
                runCatching { mapLibreMap?.cancelTransitions() }
                mapView.onPause()
                isMapResumed = false
            }
        }

        val observer = LifecycleEventObserver { _, event ->
            if (isMapDestroyed || !isHostAttached) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> {
                    if (!isMapStarted) {
                        mapView.onStart()
                        isMapStarted = true
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (!isMapStarted) {
                        mapView.onStart()
                        isMapStarted = true
                    }
                    if (!isMapResumed) {
                        mapView.onResume()
                        isMapResumed = true
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    runCatching { mapLibreMap?.cancelTransitions() }
                    if (isMapResumed) {
                        mapView.onPause()
                        isMapResumed = false
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    runCatching { mapLibreMap?.cancelTransitions() }
                    if (isMapResumed) {
                        mapView.onPause()
                        isMapResumed = false
                    }
                    if (isMapStarted) {
                        mapView.onStop()
                        isMapStarted = false
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        syncLifecycle(lifecycleOwner.lifecycle.currentState)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Sync static geofence polygons and pins only when route configuration or crossed stops change
    LaunchedEffect(activeStyle, pair, stops, triggeredStopIds, isMapResumed, isMapDestroyed) {
        if (isMapDestroyed || !isMapResumed) return@LaunchedEffect
        val style = activeStyle ?: return@LaunchedEffect
        updateMiniStaticSources(
            style = style,
            pair = pair,
            stops = stops,
            triggeredStopIds = triggeredStopIds,
        )
    }

    // Smoothly update only the live user dot and route dashed line during GPS marker interpolation
    LaunchedEffect(activeStyle, pair, stops, triggeredStopIds, displayLat, displayLng, isMapResumed, isMapDestroyed) {
        if (isMapDestroyed || !isMapResumed) return@LaunchedEffect
        val style = activeStyle ?: return@LaunchedEffect
        updateMiniDynamicSources(
            style = style,
            pair = pair,
            stops = stops,
            triggeredStopIds = triggeredStopIds,
            userLat = displayLat,
            userLng = displayLng,
        )
    }

    // Position camera initially or animate smoothly when new GPS fix arrives
    LaunchedEffect(mapLibreMap, activeStyle, targetLat, targetLng, followUser, isMapResumed, isMapDestroyed) {
        if (isMapDestroyed || !isMapResumed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        if (activeStyle == null) return@LaunchedEffect
        val uLat = targetLat
        val uLng = targetLng
        if (!hasInitializedCamera) {
            hasInitializedCamera = true
            if (uLat != null && uLng != null && (stops.isNotEmpty() || pair.hasHomeConfigured)) {
                fitRouteBounds(map, animated = false)
            } else if (uLat != null && uLng != null) {
                map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(uLat, uLng), 15.5))
            } else {
                fitRouteBounds(map, animated = false)
            }
            return@LaunchedEffect
        }
        if (followUser && uLat != null && uLng != null) {
            val camTarget = map.cameraPosition.target
            val distFromCamera = if (camTarget != null) {
                ArrivalProcessor.distanceMeters(camTarget.latitude, camTarget.longitude, uLat, uLng)
            } else {
                0.0
            }
            val targetZoom = map.cameraPosition.zoom.takeIf { it >= 12.0 } ?: 15.5
            if (distFromCamera > 2.5 || abs(map.cameraPosition.zoom - targetZoom) > 0.25) {
                map.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(LatLng(uLat, uLng), targetZoom),
                    750,
                )
            }
        }
    }

    ElevatedCard(
        shape = MaterialTheme.shapes.large,
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_location_telemetry_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (displayLat != null && telemetry.locationServicesEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            )
                    )
                    Column {
                        Text(
                            text = if (isParentView) {
                                "${pair.childName.ifBlank { "Child" }}'s Route Map"
                            } else {
                                "Live Route Map"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (isParentView) {
                                when {
                                    displayLat != null && telemetry.lastFixTimestampMillis > 0L -> {
                                        val timeStr = java.text.SimpleDateFormat("h:mm a", Locale.getDefault())
                                            .format(java.util.Date(telemetry.lastFixTimestampMillis))
                                        val acc = telemetry.accuracyMeters?.let { " • ±${it.roundToInt()} m" }.orEmpty()
                                        "Last seen $timeStr$acc"
                                    }
                                    displayLat != null -> "Showing last shared location"
                                    stops.isNotEmpty() || pair.hasHomeConfigured ->
                                        "Route ready • waiting for child's journey"
                                    else -> "Waiting for child to add stops & home"
                                }
                            } else {
                                when {
                                    !telemetry.locationServicesEnabled -> "Location Services OFF"
                                    !hasLocPerm -> "Grant Location permission to show live dot"
                                    displayLat != null -> {
                                        val acc = telemetry.accuracyMeters?.let { " • ±${it.roundToInt()} m" }.orEmpty()
                                        "Moving dot updates live$acc"
                                    }
                                    isCheckingGps -> "Finding your live GPS position…"
                                    else -> "Waiting for first GPS fix…"
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                FilledTonalIconButton(
                    onClick = { isExpanded = !isExpanded },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("toggle_minimap_size_button"),
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                        contentDescription = if (isExpanded) "Shrink live map" else "Expand live map",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (!isParentView && !telemetry.locationServicesEnabled) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "Device Location Services are OFF. Turn on Location in quick settings.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            // Embedded Interactive MapLibre View
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isExpanded) 360.dp else 220.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .testTag("live_route_minimap_box"),
            ) {
                AndroidView(
                    factory = { mapHost },
                    onRelease = { teardownMapSafely() },
                    modifier = Modifier.fillMaxSize(),
                )

                // Floating Map Controls: Fit Route + Follow Live Location
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End,
                ) {
                    if (stops.isNotEmpty() || pair.hasHomeConfigured) {
                        SmallFloatingActionButton(
                            onClick = {
                                followUser = false
                                mapLibreMap?.let { fitRouteBounds(it, animated = true) }
                            },
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("minimap_fit_route_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ZoomOutMap,
                                contentDescription = "Fit stops and home on map",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    SmallFloatingActionButton(
                        onClick = {
                            followUser = true
                            val uLat = displayLat
                            val uLng = displayLng
                            if (uLat != null && uLng != null) {
                                mapLibreMap?.animateCamera(
                                    CameraUpdateFactory.newLatLngZoom(LatLng(uLat, uLng), 16.0),
                                    450,
                                )
                            } else {
                                onRecenterGps()
                            }
                        },
                        containerColor = if (followUser) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                        contentColor = if (followUser) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.testTag("minimap_follow_gps_button"),
                    ) {
                        if (isCheckingGps && displayLat == null) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.MyLocation,
                                contentDescription = "Follow my live location",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // Compact Map Legend Overlay
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MapLegendDot(color = Color(0xFF2563EB), label = "You")
                        MapLegendDot(color = Color(0xFFD97706), label = "Stop")
                        MapLegendDot(color = Color(0xFF1D4ED8), label = "Home")
                    }
                }
            }

            if (displayLat != null && displayLng != null && isEmulatorCaliforniaGps(displayLat!!, displayLng!!)) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Preview emulator GPS stays fixed in California. Tap Fit Route above to inspect your configured stops, or install the APK on a phone to watch your dot move live.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            // Live Distance Rows to Stops & Home (keyed on targetLat/targetLng so chips stay steady during dot glide)
            val badgeItems = remember(targetLat, targetLng, stops, triggeredStopIds, pair) {
                val uLat = targetLat
                val uLng = targetLng
                if (uLat == null || uLng == null || (stops.isEmpty() && !pair.hasHomeConfigured)) {
                    emptyList()
                } else {
                    buildList {
                        stops.forEach { stop ->
                            val dist = ArrivalProcessor.distanceMeters(uLat, uLng, stop.latitude, stop.longitude)
                            val radius = stop.radiusMeters.coerceIn(50.0, 5000.0)
                            val triggered = stop.id in triggeredStopIds
                            val inside = dist <= radius
                            add(
                                MiniDistanceBadgeData(
                                    isHome = false,
                                    title = stop.name,
                                    distanceText = formatMiniDistance(dist),
                                    statusText = when {
                                        triggered -> "Crossed ✓"
                                        inside -> "Inside ${radius.roundToInt()} m"
                                        else -> "Ahead"
                                    },
                                    highlight = triggered || inside,
                                )
                            )
                        }
                        if (pair.hasHomeConfigured && pair.homeLatitude != null && pair.homeLongitude != null) {
                            val dist = ArrivalProcessor.distanceMeters(uLat, uLng, pair.homeLatitude, pair.homeLongitude)
                            val radius = (pair.homeRadiusMeters ?: 150.0).coerceIn(50.0, 5000.0)
                            val inside = dist <= radius
                            add(
                                MiniDistanceBadgeData(
                                    isHome = true,
                                    title = pair.homeName ?: "Home",
                                    distanceText = formatMiniDistance(dist),
                                    statusText = if (inside) "Inside ${radius.roundToInt()} m" else "Destination",
                                    highlight = inside,
                                )
                            )
                        }
                    }
                }
            }
            if (badgeItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Distances from your live location",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        badgeItems.forEach { badge ->
                            DistanceBadgeChip(
                                icon = if (badge.isHome) Icons.Filled.Home else Icons.Filled.Place,
                                title = badge.title,
                                distanceText = badge.distanceText,
                                statusText = badge.statusText,
                                highlight = badge.highlight,
                            )
                        }
                    }
                }
            } else if (stops.isEmpty() && !pair.hasHomeConfigured) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Route,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Add Stops and Home in Setup to see your route line and live distances here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MapLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun DistanceBadgeChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    distanceText: String,
    statusText: String,
    highlight: Boolean,
) {
    Surface(
        color = if (highlight) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
        },
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (highlight) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "$title: $distanceText ($statusText)",
                style = MaterialTheme.typography.labelMedium,
                color = if (highlight) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

private fun ensureMiniMapLayers(style: Style) {
    if (style.getSource(SRC_MINI_GEOFENCES) == null) {
        style.addSource(GeoJsonSource(SRC_MINI_GEOFENCES, EMPTY_MINI_FC))
    }
    if (style.getSource(SRC_MINI_ROUTE) == null) {
        style.addSource(GeoJsonSource(SRC_MINI_ROUTE, EMPTY_MINI_FC))
    }
    if (style.getSource(SRC_MINI_PINS) == null) {
        style.addSource(GeoJsonSource(SRC_MINI_PINS, EMPTY_MINI_FC))
    }
    if (style.getSource(SRC_MINI_USER) == null) {
        style.addSource(GeoJsonSource(SRC_MINI_USER, EMPTY_MINI_FC))
    }

    if (style.getLayer(LYR_MINI_HOME_FILL) == null) {
        style.addLayer(
            FillLayer(LYR_MINI_HOME_FILL, SRC_MINI_GEOFENCES)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("home")))
                .withProperties(
                    PropertyFactory.fillColor("#1D4ED8"),
                    PropertyFactory.fillOpacity(0.14f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_HOME_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_MINI_HOME_LINE, SRC_MINI_GEOFENCES)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("home")))
                .withProperties(
                    PropertyFactory.lineColor("#1D4ED8"),
                    PropertyFactory.lineWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_STOP_PENDING_FILL) == null) {
        style.addLayer(
            FillLayer(LYR_MINI_STOP_PENDING_FILL, SRC_MINI_GEOFENCES)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop_pending")))
                .withProperties(
                    PropertyFactory.fillColor("#D97706"),
                    PropertyFactory.fillOpacity(0.16f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_STOP_PENDING_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_MINI_STOP_PENDING_LINE, SRC_MINI_GEOFENCES)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop_pending")))
                .withProperties(
                    PropertyFactory.lineColor("#D97706"),
                    PropertyFactory.lineWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_STOP_DONE_FILL) == null) {
        style.addLayer(
            FillLayer(LYR_MINI_STOP_DONE_FILL, SRC_MINI_GEOFENCES)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop_done")))
                .withProperties(
                    PropertyFactory.fillColor("#16A34A"),
                    PropertyFactory.fillOpacity(0.16f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_STOP_DONE_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_MINI_STOP_DONE_LINE, SRC_MINI_GEOFENCES)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop_done")))
                .withProperties(
                    PropertyFactory.lineColor("#16A34A"),
                    PropertyFactory.lineWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_ROUTE_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_MINI_ROUTE_LINE, SRC_MINI_ROUTE)
                .withProperties(
                    PropertyFactory.lineColor("#0284C7"),
                    PropertyFactory.lineWidth(3.5f),
                    PropertyFactory.lineDasharray(arrayOf(2.2f, 1.6f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
        )
    }
    if (style.getLayer(LYR_MINI_PIN_STOP_PENDING) == null) {
        style.addLayer(
            CircleLayer(LYR_MINI_PIN_STOP_PENDING, SRC_MINI_PINS)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop_pending")))
                .withProperties(
                    PropertyFactory.circleColor("#D97706"),
                    PropertyFactory.circleRadius(6.5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_PIN_STOP_DONE) == null) {
        style.addLayer(
            CircleLayer(LYR_MINI_PIN_STOP_DONE, SRC_MINI_PINS)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop_done")))
                .withProperties(
                    PropertyFactory.circleColor("#16A34A"),
                    PropertyFactory.circleRadius(6.5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_PIN_HOME) == null) {
        style.addLayer(
            CircleLayer(LYR_MINI_PIN_HOME, SRC_MINI_PINS)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("home")))
                .withProperties(
                    PropertyFactory.circleColor("#1D4ED8"),
                    PropertyFactory.circleRadius(7.5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_USER_HALO) == null) {
        style.addLayer(
            CircleLayer(LYR_MINI_USER_HALO, SRC_MINI_USER)
                .withProperties(
                    PropertyFactory.circleColor("#38BDF8"),
                    PropertyFactory.circleRadius(15f),
                    PropertyFactory.circleOpacity(0.32f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_USER_RIM) == null) {
        style.addLayer(
            CircleLayer(LYR_MINI_USER_RIM, SRC_MINI_USER)
                .withProperties(
                    PropertyFactory.circleColor("#FFFFFF"),
                    PropertyFactory.circleRadius(9.5f),
                )
        )
    }
    if (style.getLayer(LYR_MINI_USER_CORE) == null) {
        style.addLayer(
            CircleLayer(LYR_MINI_USER_CORE, SRC_MINI_USER)
                .withProperties(
                    PropertyFactory.circleColor("#2563EB"),
                    PropertyFactory.circleRadius(6.5f),
                )
        )
    }
}

private data class MiniDistanceBadgeData(
    val isHome: Boolean,
    val title: String,
    val distanceText: String,
    val statusText: String,
    val highlight: Boolean,
)

private fun updateMiniStaticSources(
    style: Style,
    pair: PairDocument,
    stops: List<StopDocument>,
    triggeredStopIds: Set<String>,
) {
    style.getSourceAs<GeoJsonSource>(SRC_MINI_GEOFENCES)?.setGeoJson(
        buildMiniGeofencesGeoJson(pair, stops, triggeredStopIds)
    )
    style.getSourceAs<GeoJsonSource>(SRC_MINI_PINS)?.setGeoJson(
        buildMiniPinsGeoJson(pair, stops, triggeredStopIds)
    )
}

private fun updateMiniDynamicSources(
    style: Style,
    pair: PairDocument,
    stops: List<StopDocument>,
    triggeredStopIds: Set<String>,
    userLat: Double?,
    userLng: Double?,
) {
    style.getSourceAs<GeoJsonSource>(SRC_MINI_ROUTE)?.setGeoJson(
        buildMiniRouteGeoJson(pair, stops, triggeredStopIds, userLat, userLng)
    )
    style.getSourceAs<GeoJsonSource>(SRC_MINI_USER)?.setGeoJson(
        if (userLat != null && userLng != null) {
            buildSelectedPinGeoJson(userLat, userLng)
        } else {
            EMPTY_MINI_FC
        }
    )
}

private fun buildMiniGeofencesGeoJson(
    pair: PairDocument,
    stops: List<StopDocument>,
    triggeredStopIds: Set<String>,
): String {
    val features = JSONArray()
    stops.forEach { stop ->
        val kind = if (stop.id in triggeredStopIds) "stop_done" else "stop_pending"
        features.put(
            buildGeodesicCircleFeature(
                centerLat = stop.latitude,
                centerLng = stop.longitude,
                radiusMeters = stop.radiusMeters,
                properties = JSONObject().put("kind", kind),
            )
        )
    }
    if (pair.hasHomeConfigured && pair.homeLatitude != null && pair.homeLongitude != null) {
        val homeRadius = (pair.homeRadiusMeters ?: 150.0).coerceIn(50.0, 5000.0)
        features.put(
            buildGeodesicCircleFeature(
                centerLat = pair.homeLatitude,
                centerLng = pair.homeLongitude,
                radiusMeters = homeRadius,
                properties = JSONObject().put("kind", "home"),
            )
        )
    }
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", features)
        .toString()
}

private fun buildMiniPinsGeoJson(
    pair: PairDocument,
    stops: List<StopDocument>,
    triggeredStopIds: Set<String>,
): String {
    val features = JSONArray()
    stops.forEach { stop ->
        val kind = if (stop.id in triggeredStopIds) "stop_done" else "stop_pending"
        features.put(
            JSONObject()
                .put("type", "Feature")
                .put(
                    "geometry",
                    JSONObject().put("type", "Point").put("coordinates", JSONArray().put(stop.longitude).put(stop.latitude)),
                )
                .put("properties", JSONObject().put("kind", kind).put("label", stop.name))
        )
    }
    if (pair.hasHomeConfigured && pair.homeLatitude != null && pair.homeLongitude != null) {
        features.put(
            JSONObject()
                .put("type", "Feature")
                .put(
                    "geometry",
                    JSONObject().put("type", "Point").put("coordinates", JSONArray().put(pair.homeLongitude).put(pair.homeLatitude)),
                )
                .put("properties", JSONObject().put("kind", "home").put("label", pair.homeName ?: "Home"))
        )
    }
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", features)
        .toString()
}

private fun buildMiniRouteGeoJson(
    pair: PairDocument,
    stops: List<StopDocument>,
    triggeredStopIds: Set<String>,
    userLat: Double?,
    userLng: Double?,
): String {
    val linePoints = mutableListOf<Pair<Double, Double>>()
    val routeTargets = mutableListOf<Pair<Double, Double>>()
    stops.filter { it.id !in triggeredStopIds }.forEach {
        routeTargets.add(it.latitude to it.longitude)
    }
    if (routeTargets.isEmpty() && stops.isNotEmpty()) {
        stops.forEach { routeTargets.add(it.latitude to it.longitude) }
    }
    if (pair.hasHomeConfigured && pair.homeLatitude != null && pair.homeLongitude != null) {
        routeTargets.add(pair.homeLatitude to pair.homeLongitude)
    }

    if (userLat != null && userLng != null) {
        val farEmulatorFix = isEmulatorCaliforniaGps(userLat, userLng) &&
            routeTargets.any { (lat, lng) ->
                ArrivalProcessor.distanceMeters(userLat, userLng, lat, lng) > 250_000.0
            }
        if (!farEmulatorFix) {
            linePoints.add(userLat to userLng)
        }
    }
    linePoints.addAll(routeTargets)

    if (linePoints.size < 2) return EMPTY_MINI_FC

    val coords = JSONArray()
    linePoints.forEach { (lat, lng) ->
        coords.put(JSONArray().put(lng).put(lat))
    }
    val feature = JSONObject()
        .put("type", "Feature")
        .put("geometry", JSONObject().put("type", "LineString").put("coordinates", coords))
        .put("properties", JSONObject())
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", JSONArray().put(feature))
        .toString()
}

internal fun formatMiniDistance(meters: Double): String {
    val safeMeters = if (meters.isFinite()) meters.coerceAtLeast(0.0) else 0.0
    return if (safeMeters < 1000.0) {
        "${safeMeters.roundToInt()} m"
    } else {
        String.format(Locale.US, "%.2f km", safeMeters / 1000.0)
    }
}

internal fun isCaliforniaDebugGps(lat: Double, lng: Double): Boolean {
    return lat in 37.35..37.50 && lng in -122.20..-121.95
}

private fun isEmulatorCaliforniaGps(lat: Double, lng: Double): Boolean {
    return LocationHelper.isProbablyEmulator() && isCaliforniaDebugGps(lat, lng)
}
