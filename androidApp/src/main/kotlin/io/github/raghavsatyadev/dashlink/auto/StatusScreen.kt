package io.github.raghavsatyadev.dashlink.auto

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Android Auto status pane (<= 4 rows): dashcam state & transport, storage free & events, thermal
 * tier, battery, plus a parked-only button to open [EventsScreen].
 */
class StatusScreen(
  carContext: CarContext,
  private val state: AutoStateProvider,
  private val parkedDetector: ParkedDetector,
) : Screen(carContext) {
  private var observeJob: Job? = null

  init {
    lifecycle.addObserver(
      object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
          observeJob =
            lifecycleScope.launch {
              // Refresh freely while parked; while moving, only invalidate on major state transitions
              // so PaneTemplate updates never exhaust Android Auto's 5-template driving quota.
              combine(state.snapshot, parkedDetector.isParked) { s, parked ->
                  if (parked) {
                    listOf(s.stateLabel, s.transportLabel, s.storageFreeLabel, s.eventsCount, s.thermalLabel, s.batteryLabel)
                  } else {
                    listOf(s.recording, s.connected)
                  }
                }
                .distinctUntilChanged()
                .collect { invalidate() }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
          observeJob?.cancel()
          observeJob = null
        }
      }
    )
  }

  override fun onGetTemplate(): Template {
    val snap = state.snapshot.value
    val eventsAction =
      Action.Builder()
        .setTitle("Events")
        .setOnClickListener(
          ParkedOnlyOnClickListener.create {
            if (parkedDetector.isParked.value) {
              screenManager.push(EventsScreen(carContext, state, parkedDetector))
            } else {
              CarToast.makeText(carContext, "Park the vehicle to browse events", CarToast.LENGTH_SHORT).show()
            }
          }
        )
        .build()

    val pane =
      Pane.Builder()
        .addRow(
          Row.Builder()
            .setTitle("Dashcam")
            .addText("${snap.stateLabel} · ${snap.transportLabel}")
            .build()
        )
        .addRow(
          Row.Builder()
            .setTitle("Storage")
            .addText("${snap.storageFreeLabel} free · ${snap.eventsCount} events")
            .build()
        )
        .addRow(
          Row.Builder()
            .setTitle("Thermal")
            .addText(snap.thermalLabel)
            .build()
        )
        .addRow(
          Row.Builder()
            .setTitle("Battery")
            .addText(snap.batteryLabel)
            .build()
        )
        .addAction(eventsAction)
        .build()

    val header =
      Header.Builder()
        .setTitle("DashLink Status")
        .setStartHeaderAction(Action.BACK)
        .build()

    return PaneTemplate.Builder(pane).setHeader(header).build()
  }
}
