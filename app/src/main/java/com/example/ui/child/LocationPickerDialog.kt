package com.example.ui.child

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.StopDocument
import com.example.location.LocationHelper
import com.example.location.PlaceSearchHelper
import com.example.location.PlaceSearchResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private enum class FreeVectorMapStyle(
    val label: String,
    val styleUri: String?,
) {
    LIBERTY("Street", "https://tiles.openfreemap.org/styles/liberty"),
    BRIGHT("Clean", "https://tiles.openfreemap.org/styles/bright"),
    DARK("Dark", "https://tiles.openfreemap.org/styles/dark"),
    OSM_CLASSIC("Classic", null),
}

private const val SRC_REF_POINTS = "reachcall-ref-points-source"
private const val SRC_GEOFENCE = "reachcall-geofence-source"
private const val SRC_SELECTED_PIN = "reachcall-selected-pin-source"

private const val LYR_REF_HOME = "reachcall-ref-home-layer"
private const val LYR_REF_STOPS = "reachcall-ref-stops-layer"
private const val LYR_GEOFENCE_FILL = "reachcall-geofence-fill-layer"
private const val LYR_GEOFENCE_LINE = "reachcall-geofence-line-layer"
private const val LYR_SELECTED_HALO = "reachcall-selected-halo-layer"
private const val LYR_SELECTED_CORE = "reachcall-selected-core-layer"

internal val OSM_RASTER_FALLBACK_STYLE_JSON = """
{
  "version": 8,
  "name": "OSM Classic",
  "sources": {
    "osm-raster": {
      "type": "raster",
      "tiles": ["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],
      "tileSize": 256,
      "attribution": "© OpenStreetMap contributors"
    }
  },
  "layers": [
    {
      "id": "osm-raster-layer",
      "type": "raster",
      "source": "osm-raster",
      "minzoom": 0,
      "maxzoom": 19
    }
  ]
}
""".trimIndent()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationPickerDialog(
    title: String,
    initialLatitude: Double?,
    initialLongitude: Double?,
    radiusMeters: Double,
    existingStops: List<StopDocument> = emptyList(),
    homePin: Triple<String, Double, Double>? = null,
    onRequestLocationPermission: () -> Unit,
    onConfirm: (latitude: Double, longitude: Double, suggestedPlaceName: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val userAgent = remember { "ReachCall/1.0 (Android; ${context.packageName})" }

    val initialFallback = remember { defaultRegionFallbackLatLng() }
    var selectedLat by remember { mutableDoubleStateOf(initialLatitude ?: initialFallback.first) }
    var selectedLng by remember { mutableDoubleStateOf(initialLongitude ?: initialFallback.second) }
    var selectedPlaceLabel by remember { mutableStateOf<String?>(null) }
    var suggestedPlaceShortName by remember { mutableStateOf<String?>(null) }
    var isResolvingAddress by remember { mutableStateOf(false) }

    var isFetchingGps by remember { mutableStateOf(false) }
    var mapMessage by remember { mutableStateOf<String?>(null) }
    var hasTriedAutoGps by remember { mutableStateOf(false) }

    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchResults by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    var mapStyle by remember { mutableStateOf(FreeVectorMapStyle.LIBERTY) }
    var showStyleMenu by remember { mutableStateOf(false) }

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var activeStyle by remember { mutableStateOf<Style?>(null) }
    var pendingCameraMove by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var fallbackTriggered by remember { mutableStateOf(false) }
    var isMapStarted by remember { mutableStateOf(false) }
    var isMapResumed by remember { mutableStateOf(false) }
    var isMapDestroyed by remember { mutableStateOf(false) }
    var isHostAttached by remember { mutableStateOf(false) }

    val initialZoom = if (initialLatitude != null && initialLongitude != null) 16.0 else 12.5

    // Initialize MapLibre once before instantiating MapView
    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .camera(
                CameraPosition.Builder()
                    .target(LatLng(selectedLat, selectedLng))
                    .zoom(initialZoom)
                    .build()
            )
        MapView(context, options).apply {
            onCreate(null)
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
        pendingCameraMove = null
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

    suspend fun centerOnGpsOnce() {
        if (!LocationHelper.hasForegroundLocationPermission(context)) {
            if (initialLatitude == null && mapMessage == null) {
                mapMessage = "Search your city/stop above or tap the GPS button to center on your location."
            }
            return
        }
        hasTriedAutoGps = true
        isFetchingGps = true
        LocationHelper.fetchCurrentCoordinates(context).fold(
            onSuccess = { (lat, lng) ->
                selectedLat = lat
                selectedLng = lng
                suggestedPlaceShortName = null
                pendingCameraMove = lat to lng
                val isEmulatorCaliforniaGps = LocationHelper.isProbablyEmulator() &&
                    lat in 37.35..37.50 && lng in -122.20..-121.95
                mapMessage = if (isEmulatorCaliforniaGps) {
                    "Preview emulator GPS is set to California. Search your real city/stop above to move the pin."
                } else {
                    null
                }
            },
            onFailure = { err ->
                if (initialLatitude == null) {
                    mapMessage = err.message
                }
            },
        )
        isFetchingGps = false
    }

    // Center automatically on GPS if no initial coordinates were provided
    LaunchedEffect(Unit) {
        if (initialLatitude == null || initialLongitude == null) {
            centerOnGpsOnce()
        }
    }

    // Reverse geocode selected pin whenever coordinates stabilize
    LaunchedEffect(selectedLat, selectedLng) {
        delay(320L)
        isResolvingAddress = true
        val resolved = PlaceSearchHelper.reverseGeocodeFree(
            context = context.applicationContext,
            latitude = selectedLat,
            longitude = selectedLng,
            userAgent = userAgent,
        )
        isResolvingAddress = false
        if (resolved != null) {
            selectedPlaceLabel = resolved.displayName
            if (suggestedPlaceShortName == null) {
                suggestedPlaceShortName = resolved.shortTitle
            }
        }
    }

    // Debounced live autocomplete suggestions when user types 3+ chars
    LaunchedEffect(searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.length < 3) {
            if (trimmed.isEmpty()) searchResults = emptyList()
            return@LaunchedEffect
        }
        delay(450L)
        isSearching = true
        val results = PlaceSearchHelper.searchPlacesFree(
            context = context.applicationContext,
            query = trimmed,
            userAgent = userAgent,
            biasLatitude = selectedLat,
            biasLongitude = selectedLng,
        )
        isSearching = false
        searchResults = results
    }

    fun runImmediateSearch() {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) return
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        isSearching = true
        mapMessage = null
        scope.launch {
            val results = PlaceSearchHelper.searchPlacesFree(
                context = context.applicationContext,
                query = trimmed,
                userAgent = userAgent,
                biasLatitude = selectedLat,
                biasLongitude = selectedLng,
            )
            isSearching = false
            searchResults = results
            if (results.isEmpty()) {
                mapMessage = "No matching place found. Try adding a city or landmark."
            }
        }
    }

    fun applyStyle(map: MapLibreMap, targetStyle: FreeVectorMapStyle) {
        if (isMapDestroyed) return
        activeStyle = null
        val builder = if (targetStyle.styleUri != null) {
            Style.Builder().fromUri(targetStyle.styleUri)
        } else {
            Style.Builder().fromJson(OSM_RASTER_FALLBACK_STYLE_JSON)
        }
        map.setStyle(builder) { loadedStyle ->
            if (isMapDestroyed) return@setStyle
            ensureOverlayLayers(loadedStyle)
            updateOverlayData(
                style = loadedStyle,
                selectedLat = selectedLat,
                selectedLng = selectedLng,
                radiusMeters = radiusMeters,
                existingStops = existingStops,
                homePin = homePin,
            )
            // Keep camera pinned to the selected location so remote style JSON defaults never jump overseas
            val targetZoom = maxOf(map.cameraPosition.zoom, 15.0)
            map.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(selectedLat, selectedLng), targetZoom))
            activeStyle = loadedStyle
        }
    }

    // Wire MapView lifecycle & click/error listeners cleanly
    DisposableEffect(mapView) {
        val failListener = MapView.OnDidFailLoadingMapListener { _ ->
            val map = mapLibreMap
            if (map != null && mapStyle != FreeVectorMapStyle.OSM_CLASSIC && !fallbackTriggered && !isMapDestroyed) {
                fallbackTriggered = true
                mapStyle = FreeVectorMapStyle.OSM_CLASSIC
                applyStyle(map, FreeVectorMapStyle.OSM_CLASSIC)
            }
        }
        failListenerRef = failListener
        mapView.addOnDidFailLoadingMapListener(failListener)

        mapView.getMapAsync { map ->
            if (isMapDestroyed) return@getMapAsync
            mapLibreMap = map
            map.uiSettings.apply {
                isCompassEnabled = true
                isAttributionEnabled = true
                isLogoEnabled = false
                setAttributionMargins(16, 0, 0, 16)
            }
            map.addOnMapClickListener { latLng ->
                selectedLat = latLng.latitude
                selectedLng = latLng.longitude
                suggestedPlaceShortName = null
                searchResults = emptyList()
                mapMessage = null
                focusManager.clearFocus()
                true
            }
            applyStyle(map, mapStyle)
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
                if (!hasTriedAutoGps &&
                    (initialLatitude == null || initialLongitude == null) &&
                    LocationHelper.hasForegroundLocationPermission(context)
                ) {
                    scope.launch { centerOnGpsOnce() }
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
                    if (!hasTriedAutoGps &&
                        (initialLatitude == null || initialLongitude == null) &&
                        LocationHelper.hasForegroundLocationPermission(context)
                    ) {
                        scope.launch { centerOnGpsOnce() }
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

    // Switch style when user picks a style option
    LaunchedEffect(mapStyle, isMapDestroyed) {
        if (isMapDestroyed) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        applyStyle(map, mapStyle)
    }

    // Animate camera whenever GPS or search target updates
    LaunchedEffect(pendingCameraMove, mapLibreMap, isMapResumed, isMapDestroyed) {
        if (isMapDestroyed || !isMapResumed) return@LaunchedEffect
        val target = pendingCameraMove ?: return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val zoom = maxOf(map.cameraPosition.zoom, 16.0)
        map.animateCamera(
            CameraUpdateFactory.newLatLngZoom(LatLng(target.first, target.second), zoom),
            550,
        )
        pendingCameraMove = null
    }

    // Keep GeoJSON sources synced whenever pin, radius, or reference points change
    LaunchedEffect(activeStyle, selectedLat, selectedLng, radiusMeters, existingStops, homePin, isMapResumed, isMapDestroyed) {
        if (isMapDestroyed || !isMapResumed) return@LaunchedEffect
        val style = activeStyle ?: return@LaunchedEffect
        updateOverlayData(
            style = style,
            selectedLat = selectedLat,
            selectedLng = selectedLng,
            radiusMeters = radiusMeters,
            existingStops = existingStops,
            homePin = homePin,
        )
    }

    Dialog(
        onDismissRequest = {
            teardownMapSafely()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                teardownMapSafely()
                                onDismiss()
                            },
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.Close, contentDescription = "Close map")
                        }
                    },
                    actions = {
                        Box(modifier = Modifier.padding(end = 8.dp)) {
                            FilterChip(
                                selected = true,
                                onClick = { showStyleMenu = true },
                                label = { Text(mapStyle.label) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Filled.Layers,
                                        contentDescription = "Choose map style",
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                modifier = Modifier.testTag("map_style_chip"),
                            )
                            DropdownMenu(
                                expanded = showStyleMenu,
                                onDismissRequest = { showStyleMenu = false },
                            ) {
                                FreeVectorMapStyle.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        leadingIcon = {
                                            if (option == mapStyle) {
                                                Icon(
                                                    imageVector = Icons.Filled.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        },
                                        onClick = {
                                            fallbackTriggered = false
                                            mapStyle = option
                                            showStyleMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            },
            bottomBar = {
                Surface(
                    tonalElevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = when {
                                    isResolvingAddress -> "Looking up address…"
                                    !selectedPlaceLabel.isNullOrBlank() -> selectedPlaceLabel.orEmpty()
                                    else -> "Tap anywhere on the map or search above to move the pin"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "Lat %.5f, Lng %.5f • %d m trigger radius",
                                selectedLat,
                                selectedLng,
                                radiusMeters.toInt(),
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (mapMessage != null) {
                            Text(
                                text = mapMessage.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Button(
                            onClick = {
                                teardownMapSafely()
                                onConfirm(selectedLat, selectedLng, suggestedPlaceShortName)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("confirm_map_location_button"),
                        ) {
                            Icon(imageVector = Icons.Filled.Check, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Confirm Location")
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                AndroidView(
                    factory = { mapHost },
                    onRelease = { teardownMapSafely() },
                    modifier = Modifier.fillMaxSize(),
                )

                // Top floating search bar + autocomplete dropdown
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ElevatedCard(
                        shape = RoundedCornerShape(16.dp),
                        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                mapMessage = null
                            },
                            placeholder = { Text("Search college, bus stop, or street") },
                            singleLine = true,
                            leadingIcon = {
                                Icon(imageVector = Icons.Filled.Search, contentDescription = null)
                            },
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSearching) {
                                        CircularProgressIndicator(
                                            modifier = Modifier
                                                .padding(end = 8.dp)
                                                .size(18.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else if (searchQuery.isNotBlank()) {
                                        IconButton(onClick = {
                                            searchQuery = ""
                                            searchResults = emptyList()
                                            mapMessage = null
                                        }) {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Clear search",
                                            )
                                        }
                                        IconButton(
                                            onClick = { runImmediateSearch() },
                                            modifier = Modifier.testTag("map_search_button"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = "Search location",
                                            )
                                        }
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { runImmediateSearch() }),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("map_search_input"),
                        )
                    }

                    AnimatedVisibility(visible = searchResults.isNotEmpty()) {
                        ElevatedCard(
                            shape = RoundedCornerShape(14.dp),
                            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp),
                        ) {
                            LazyColumn {
                                items(searchResults) { item ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                selectedLat = item.latitude
                                                selectedLng = item.longitude
                                                selectedPlaceLabel = item.displayName
                                                suggestedPlaceShortName = item.shortTitle
                                                pendingCameraMove = item.latitude to item.longitude
                                                searchResults = emptyList()
                                                mapMessage = null
                                                focusManager.clearFocus()
                                                keyboardController?.hide()
                                            }
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.LocationOn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.shortTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = item.displayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }

                // Bottom-right Zoom +/- and GPS recenter controls
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalIconButton(
                        onClick = {
                            mapLibreMap?.let { map ->
                                map.animateCamera(
                                    CameraUpdateFactory.zoomTo((map.cameraPosition.zoom + 1.0).coerceAtMost(20.0)),
                                    250,
                                )
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("map_zoom_in_button"),
                    ) {
                        Icon(imageVector = Icons.Filled.Add, contentDescription = "Zoom in")
                    }
                    FilledTonalIconButton(
                        onClick = {
                            mapLibreMap?.let { map ->
                                map.animateCamera(
                                    CameraUpdateFactory.zoomTo((map.cameraPosition.zoom - 1.0).coerceAtLeast(2.0)),
                                    250,
                                )
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("map_zoom_out_button"),
                    ) {
                        Icon(imageVector = Icons.Filled.Remove, contentDescription = "Zoom out")
                    }
                    FloatingActionButton(
                        onClick = {
                            if (!LocationHelper.hasForegroundLocationPermission(context)) {
                                onRequestLocationPermission()
                                return@FloatingActionButton
                            }
                            isFetchingGps = true
                            mapMessage = null
                            scope.launch {
                                LocationHelper.fetchCurrentCoordinates(context).fold(
                                    onSuccess = { (lat, lng) ->
                                        selectedLat = lat
                                        selectedLng = lng
                                        suggestedPlaceShortName = null
                                        pendingCameraMove = lat to lng
                                        isFetchingGps = false
                                    },
                                    onFailure = { err ->
                                        isFetchingGps = false
                                        mapMessage = err.message
                                    }
                                )
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.testTag("map_center_gps_fab"),
                    ) {
                        if (isFetchingGps) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.MyLocation,
                                contentDescription = "Center on my current location",
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun ensureOverlayLayers(style: Style) {
    if (style.getSource(SRC_REF_POINTS) == null) {
        style.addSource(GeoJsonSource(SRC_REF_POINTS, EMPTY_FC_JSON))
    }
    if (style.getSource(SRC_GEOFENCE) == null) {
        style.addSource(GeoJsonSource(SRC_GEOFENCE, EMPTY_FC_JSON))
    }
    if (style.getSource(SRC_SELECTED_PIN) == null) {
        style.addSource(GeoJsonSource(SRC_SELECTED_PIN, EMPTY_FC_JSON))
    }

    if (style.getLayer(LYR_GEOFENCE_FILL) == null) {
        style.addLayer(
            FillLayer(LYR_GEOFENCE_FILL, SRC_GEOFENCE).withProperties(
                PropertyFactory.fillColor("#0F766E"),
                PropertyFactory.fillOpacity(0.18f),
            )
        )
    }
    if (style.getLayer(LYR_GEOFENCE_LINE) == null) {
        style.addLayer(
            LineLayer(LYR_GEOFENCE_LINE, SRC_GEOFENCE).withProperties(
                PropertyFactory.lineColor("#0F766E"),
                PropertyFactory.lineWidth(2.5f),
            )
        )
    }
    if (style.getLayer(LYR_REF_HOME) == null) {
        style.addLayer(
            CircleLayer(LYR_REF_HOME, SRC_REF_POINTS)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("home")))
                .withProperties(
                    PropertyFactory.circleColor("#1D4ED8"),
                    PropertyFactory.circleRadius(7f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_REF_STOPS) == null) {
        style.addLayer(
            CircleLayer(LYR_REF_STOPS, SRC_REF_POINTS)
                .withFilter(Expression.eq(Expression.get("kind"), Expression.literal("stop")))
                .withProperties(
                    PropertyFactory.circleColor("#D97706"),
                    PropertyFactory.circleRadius(6.5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(2f),
                )
        )
    }
    if (style.getLayer(LYR_SELECTED_HALO) == null) {
        style.addLayer(
            CircleLayer(LYR_SELECTED_HALO, SRC_SELECTED_PIN).withProperties(
                PropertyFactory.circleColor("#FFFFFF"),
                PropertyFactory.circleRadius(12f),
                PropertyFactory.circleOpacity(0.95f),
            )
        )
    }
    if (style.getLayer(LYR_SELECTED_CORE) == null) {
        style.addLayer(
            CircleLayer(LYR_SELECTED_CORE, SRC_SELECTED_PIN).withProperties(
                PropertyFactory.circleColor("#0F766E"),
                PropertyFactory.circleRadius(7.5f),
            )
        )
    }
}

private fun updateOverlayData(
    style: Style,
    selectedLat: Double,
    selectedLng: Double,
    radiusMeters: Double,
    existingStops: List<StopDocument>,
    homePin: Triple<String, Double, Double>?,
) {
    style.getSourceAs<GeoJsonSource>(SRC_GEOFENCE)?.setGeoJson(
        buildGeodesicCircleGeoJson(selectedLat, selectedLng, radiusMeters)
    )
    style.getSourceAs<GeoJsonSource>(SRC_SELECTED_PIN)?.setGeoJson(
        buildSelectedPinGeoJson(selectedLat, selectedLng)
    )
    style.getSourceAs<GeoJsonSource>(SRC_REF_POINTS)?.setGeoJson(
        buildReferencePointsGeoJson(existingStops, homePin)
    )
}

private const val EMPTY_FC_JSON = """{"type":"FeatureCollection","features":[]}"""

internal fun buildSelectedPinGeoJson(latitude: Double, longitude: Double): String {
    val coords = JSONArray().put(longitude).put(latitude)
    val geometry = JSONObject().put("type", "Point").put("coordinates", coords)
    val feature = JSONObject().put("type", "Feature").put("geometry", geometry).put("properties", JSONObject())
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", JSONArray().put(feature))
        .toString()
}

internal fun buildReferencePointsGeoJson(
    existingStops: List<StopDocument>,
    homePin: Triple<String, Double, Double>?,
): String {
    val features = JSONArray()
    homePin?.let { (name, lat, lng) ->
        features.put(
            JSONObject()
                .put("type", "Feature")
                .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(lng).put(lat)))
                .put("properties", JSONObject().put("kind", "home").put("label", name))
        )
    }
    existingStops.forEach { stop ->
        features.put(
            JSONObject()
                .put("type", "Feature")
                .put(
                    "geometry",
                    JSONObject().put("type", "Point").put("coordinates", JSONArray().put(stop.longitude).put(stop.latitude)),
                )
                .put("properties", JSONObject().put("kind", "stop").put("label", stop.name))
        )
    }
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", features)
        .toString()
}

internal fun computeGeodesicCirclePoints(
    centerLat: Double,
    centerLng: Double,
    radiusMeters: Double,
    steps: Int = 64,
): List<Pair<Double, Double>> {
    val safeSteps = steps.coerceAtLeast(12)
    val safeRadius = radiusMeters.coerceAtLeast(10.0)
    val earthRadiusMeters = 6_371_000.0
    val clampedCenterLat = centerLat.coerceIn(-89.9, 89.9)
    val latRad = clampedCenterLat * PI / 180.0
    val dLat = (safeRadius / earthRadiusMeters) * (180.0 / PI)
    val cosLat = cos(latRad).coerceAtLeast(1e-6)
    val dLng = dLat / cosLat

    return List(safeSteps + 1) { i ->
        val theta = (2.0 * PI * i) / safeSteps
        val ptLat = (clampedCenterLat + dLat * sin(theta)).coerceIn(-89.999, 89.999)
        val ptLng = centerLng + dLng * cos(theta)
        ptLat to ptLng
    }
}

internal fun buildGeodesicCircleFeature(
    centerLat: Double,
    centerLng: Double,
    radiusMeters: Double,
    properties: JSONObject = JSONObject(),
    steps: Int = 64,
): JSONObject {
    val ring = JSONArray()
    computeGeodesicCirclePoints(centerLat, centerLng, radiusMeters, steps).forEach { (ptLat, ptLng) ->
        ring.put(JSONArray().put(ptLng).put(ptLat))
    }
    val coordinates = JSONArray().put(ring)
    val geometry = JSONObject().put("type", "Polygon").put("coordinates", coordinates)
    return JSONObject()
        .put("type", "Feature")
        .put("geometry", geometry)
        .put("properties", properties)
}

internal fun buildGeodesicCircleGeoJson(
    centerLat: Double,
    centerLng: Double,
    radiusMeters: Double,
    steps: Int = 64,
): String {
    val feature = buildGeodesicCircleFeature(
        centerLat = centerLat,
        centerLng = centerLng,
        radiusMeters = radiusMeters,
        steps = steps,
    )
    return JSONObject()
        .put("type", "FeatureCollection")
        .put("features", JSONArray().put(feature))
        .toString()
}

internal fun defaultRegionFallbackLatLng(timeZoneId: String = TimeZone.getDefault().id): Pair<Double, Double> {
    return when {
        timeZoneId.contains("Kolkata", ignoreCase = true) ||
            timeZoneId.contains("Calcutta", ignoreCase = true) ||
            timeZoneId.startsWith("Asia/Colombo", ignoreCase = true) -> 12.9716 to 77.5946
        timeZoneId.startsWith("Europe/London", ignoreCase = true) -> 51.5074 to -0.1278
        timeZoneId.startsWith("Europe/", ignoreCase = true) -> 48.8566 to 2.3522
        timeZoneId.startsWith("America/New_York", ignoreCase = true) ||
            timeZoneId.startsWith("America/Toronto", ignoreCase = true) -> 40.7128 to -74.0060
        timeZoneId.startsWith("America/", ignoreCase = true) -> 37.7749 to -122.4194
        timeZoneId.startsWith("Australia/", ignoreCase = true) -> -33.8688 to 151.2093
        else -> 12.9716 to 77.5946
    }
}
