package com.example.ui.child

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import org.maplibre.android.maps.MapView

/**
 * Hosts a MapLibre [MapView] inside Jetpack Compose `AndroidView` and wraps the
 * underlying [TextureView.SurfaceTextureListener] so MapLibre's GL render thread is
 * paused, stopped, and destroyed BEFORE `TextureView` calls `SurfaceTexture.release()`.
 * This prevents `freeAllBuffers: 1 buffers were freed while being dequeued!` and
 * `getSlotFromBufferLocked: unknown buffer: 0x0` errors during navigation or dialog dismissal.
 */
@SuppressLint("ViewConstructor")
internal class SafeMapViewHost(
    context: Context,
    val mapView: MapView,
    private val onAttachChanged: (attached: Boolean) -> Unit,
    private val onBeforeDetach: () -> Unit,
) : FrameLayout(context) {

    private var hookedTextureView: TextureView? = null

    init {
        addView(
            mapView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        hookTextureViewIfPresent()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        hookTextureViewIfPresent()
        onAttachChanged(true)
    }

    override fun onDetachedFromWindow() {
        onAttachChanged(false)
        onBeforeDetach()
        super.onDetachedFromWindow()
    }

    private fun hookTextureViewIfPresent() {
        val tv = findTextureView(mapView) ?: return
        if (hookedTextureView === tv) return
        val existing = tv.surfaceTextureListener ?: return
        hookedTextureView = tv
        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                existing.onSurfaceTextureAvailable(surface, width, height)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                existing.onSurfaceTextureSizeChanged(surface, width, height)
            }

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                onAttachChanged(false)
                onBeforeDetach()
                return existing.onSurfaceTextureDestroyed(surface)
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                existing.onSurfaceTextureUpdated(surface)
            }
        }
    }

    private fun findTextureView(view: View): TextureView? {
        if (view is TextureView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findTextureView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
