package io.github.raghavsatyadev.dashlink.auto

import android.graphics.Rect
import android.util.Log
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Root Android Auto screen (`NavigationTemplate` + `SurfaceCallback`).
 * Draws live camera frames at `<= 10 fps` inside `stableArea` (ON by default while driving,
 * controlled by `AppPrefs.aaPreviewWhileDriving`), or a dark status-only HUD when disabled while moving.
 */
class LiveScreen(
  carContext: CarContext,
  private val state: AutoStateProvider,
  private val parkedDetector: ParkedDetector,
) : Screen(carContext), SurfaceCallback {
  private val renderer = LiveSurfaceRenderer()
  private val surfaceReady = MutableStateFlow(false)
  private var observeJob: Job? = null
  private var framesJob: Job? = null
  private var lastMicMuted: Boolean? = null
  private var lastLensLabel: String? = null

  init {
    lifecycle.addObserver(
      object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
          renderer.setPaused(false)
          startObserving()
        }

        override fun onStop(owner: LifecycleOwner) {
          renderer.setPaused(true)
          stopObserving()
        }

        override fun onDestroy(owner: LifecycleOwner) {
          stopObserving()
          runCatching { carContext.getCarService(AppManager::class.java).setSurfaceCallback(null) }
          renderer.release()
        }
      }
    )
    carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
  }

  override fun onGetTemplate(): Template {
    val snap = state.snapshot.value
    lastMicMuted = snap.micMuted
    lastLensLabel = snap.lensLabel

    val strip =
      ActionStrip.Builder()
        .addAction(
          Action.Builder()
            .setTitle("Save event")
            .setOnClickListener {
              lifecycleScope.launch {
                val msg =
                  state.saveEvent().fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: "Couldn't save event" },
                  )
                CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
              }
            }
            .build()
        )
        .addAction(
          Action.Builder()
            .setTitle(if (snap.micMuted) "Muted" else "Mic")
            .setOnClickListener {
              lifecycleScope.launch {
                val msg =
                  state.toggleMic().fold(
                    onSuccess = { muted -> if (muted) "Microphone muted" else "Microphone on" },
                    onFailure = { it.message ?: "Couldn't toggle mic" },
                  )
                CarToast.makeText(carContext, msg, CarToast.LENGTH_SHORT).show()
              }
            }
            .build()
        )
        .addAction(
          Action.Builder()
            .setTitle(snap.lensLabel)
            .setOnClickListener {
              CarToast.makeText(carContext, state.toggleLensMessage(), CarToast.LENGTH_SHORT).show()
            }
            .build()
        )
        .addAction(
          Action.Builder()
            .setTitle("Status")
            .setOnClickListener { screenManager.push(StatusScreen(carContext, state, parkedDetector)) }
            .build()
        )
        .build()

    return NavigationTemplate.Builder().setActionStrip(strip).build()
  }

  override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
    Log.i(TAG, "onSurfaceAvailable ${surfaceContainer.width}x${surfaceContainer.height} dpi=${surfaceContainer.dpi}")
    renderer.attach(surfaceContainer.surface, surfaceContainer.width, surfaceContainer.height)
    surfaceReady.value = surfaceContainer.surface != null
  }

  override fun onStableAreaChanged(stableArea: Rect) {
    renderer.updateStableArea(stableArea)
  }

  override fun onVisibleAreaChanged(visibleArea: Rect) {
    renderer.updateVisibleArea(visibleArea)
  }

  override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
    Log.i(TAG, "onSurfaceDestroyed")
    surfaceReady.value = false
    renderer.detach()
  }

  private fun startObserving() {
    if (observeJob?.isActive == true) return
    observeJob =
      lifecycleScope.launch {
        combine(state.snapshot, state.previewWhileDriving, parkedDetector.isParked) { snap, allowDriving, parked ->
            snap to (allowDriving || parked)
          }
          .collect { (snap, showVideo) ->
            renderer.updateState(snap, showVideo)
            if (snap.micMuted != lastMicMuted || snap.lensLabel != lastLensLabel) {
              invalidate()
            }
          }
      }
    // Subscribe to live frames ONLY while the surface is up AND video is enabled (zero CPU/link cost otherwise).
    framesJob =
      lifecycleScope.launch {
        combine(surfaceReady, state.previewWhileDriving, parkedDetector.isParked) { ready, allowDriving, parked ->
            ready && (allowDriving || parked)
          }
          .collectLatest { wantFrames ->
            if (!wantFrames) return@collectLatest
            state.liveFrames.collect { frame -> renderer.submitJpeg(frame.jpeg) }
          }
      }
  }

  private fun stopObserving() {
    observeJob?.cancel()
    observeJob = null
    framesJob?.cancel()
    framesJob = null
  }

  private companion object {
    const val TAG = "DashLinkAA"
  }
}
