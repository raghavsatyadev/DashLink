package io.github.raghavsatyadev.dashlink.auto

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Parked-gated list of recent locked events. If the vehicle begins moving (`!isParked`), swaps to a
 * parked-only [MessageTemplate] so clips cannot be browsed while driving.
 */
class EventsScreen(
  carContext: CarContext,
  private val state: AutoStateProvider,
  private val parkedDetector: ParkedDetector,
) : Screen(carContext) {
  private val dateFormat = SimpleDateFormat("MMM d · HH:mm:ss", Locale.getDefault())
  private var loading = true
  private var items: List<AutoEventItem> = emptyList()
  private var isParked = parkedDetector.isParked.value
  private var parkedJob: Job? = null
  private var loadJob: Job? = null

  init {
    lifecycle.addObserver(
      object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
          parkedJob =
            lifecycleScope.launch {
              parkedDetector.isParked.collect { parked ->
                val changed = isParked != parked
                isParked = parked
                if (parked && items.isEmpty()) refreshEvents()
                if (changed) invalidate()
              }
            }
        }

        override fun onStop(owner: LifecycleOwner) {
          parkedJob?.cancel()
          parkedJob = null
          loadJob?.cancel()
          loadJob = null
        }
      }
    )
  }

  private fun refreshEvents() {
    loadJob?.cancel()
    val wasLoading = loading
    loading = true
    if (!wasLoading) invalidate()
    loadJob =
      lifecycleScope.launch {
        items = state.loadLockedEvents(MAX_ITEMS)
        loading = false
        invalidate()
      }
  }

  override fun onGetTemplate(): Template {
    val header =
      Header.Builder()
        .setTitle("Locked Events")
        .setStartHeaderAction(Action.BACK)
        .build()

    if (!isParked) {
      return MessageTemplate.Builder("Park the vehicle to browse locked events.")
        .setHeader(header)
        .build()
    }

    if (loading) {
      return ListTemplate.Builder()
        .setHeader(header)
        .setLoading(true)
        .build()
    }

    val listBuilder = ItemList.Builder().setNoItemsMessage("No locked events saved yet")
    items.take(MAX_ITEMS).forEach { event ->
      val title = dateFormat.format(Date(event.startEpochMs))
      val duration = if (event.durationMs > 0L) "${(event.durationMs / 1_000L).coerceAtLeast(1)}s" else "Event"
      val sizeMb = (event.sizeBytes / (1024L * 1024L)).coerceAtLeast(1)
      listBuilder.addItem(
        Row.Builder()
          .setTitle(title)
          .addText("$duration · ${sizeMb} MB · ${event.category}")
          .setOnClickListener {
            CarToast.makeText(carContext, "Open DashLink on your phone to play or export", CarToast.LENGTH_SHORT).show()
          }
          .build()
      )
    }

    return ListTemplate.Builder()
      .setHeader(header)
      .setSingleList(listBuilder.build())
      .build()
  }

  private companion object {
    const val MAX_ITEMS = 6
  }
}
