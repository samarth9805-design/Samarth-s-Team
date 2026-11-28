package com.example.ui.child

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.location.LocationHelper
import kotlinx.coroutines.launch
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OsmLocationPickerDialog(
    title: String,
    initialLatitude: Double?,
    initialLongitude: Double?,
    radiusMeters: Double,
    onRequestLocationPermission: () -> Unit,
    onConfirm: (latitude: Double, longitude: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var selectedLat by remember { mutableDoubleStateOf(initialLatitude ?: 12.9716) }
    var selectedLng by remember { mutableDoubleStateOf(initialLongitude ?: 77.5946) }
    var isFetchingGps by remember { mutableStateOf(false) }
    var mapMessage by remember { mutableStateOf<String?>(null) }

    val mapView = remember {
        Configuration.getInstance().userAgentValue = context.packageName
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(16.0)
            controller.setCenter(GeoPoint(selectedLat, selectedLng))
        }
    }

    LaunchedEffect(Unit) {
        if ((initialLatitude == null || initialLongitude == null) &&
            LocationHelper.hasForegroundLocationPermission(context)
        ) {
            isFetchingGps = true
            LocationHelper.fetchCurrentCoordinates(context).onSuccess { (lat, lng) ->
                selectedLat = lat
                selectedLng = lng
                mapView.controller.animateTo(GeoPoint(lat, lng))
                mapView.controller.setZoom(17.0)
            }
            isFetchingGps = false
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = { Text(text = title, style = MaterialTheme.typography.titleLarge) },
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.Close, contentDescription = "Close map")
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
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Tap anywhere on OpenStreetMap to drop the pin (${radiusMeters.toInt()} m radius)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = String.format(Locale.US, "Lat %.5f, Lng %.5f", selectedLat, selectedLng),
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
                        Button(
                            onClick = { onConfirm(selectedLat, selectedLng) },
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
                    factory = { mapView },
                    update = { view ->
                        val point = GeoPoint(selectedLat, selectedLng)
                        view.overlays.clear()

                        val tapOverlay = MapEventsOverlay(object : MapEventsReceiver {
                            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                                selectedLat = p.latitude
                                selectedLng = p.longitude
                                mapMessage = null
                                return true
                            }

                            override fun longPressHelper(p: GeoPoint): Boolean = false
                        })
                        view.overlays.add(tapOverlay)

                        val circle = Polygon(view).apply {
                            points = Polygon.pointsAsCircle(point, radiusMeters)
                            fillPaint.color = AndroidColor.argb(48, 15, 118, 110)
                            outlinePaint.color = AndroidColor.rgb(15, 118, 110)
                            outlinePaint.strokeWidth = 4f
                        }
                        view.overlays.add(circle)

                        val marker = Marker(view).apply {
                            position = point
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            this.title = title
                        }
                        view.overlays.add(marker)
                        view.invalidate()
                    },
                    modifier = Modifier.fillMaxSize(),
                )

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
                                    mapView.controller.animateTo(GeoPoint(lat, lng))
                                    mapView.controller.setZoom(17.0)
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
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                        .testTag("map_center_gps_fab"),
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
