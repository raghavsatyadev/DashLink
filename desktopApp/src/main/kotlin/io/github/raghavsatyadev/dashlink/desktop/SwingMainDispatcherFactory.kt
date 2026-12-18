package io.github.raghavsatyadev.dashlink.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.MainCoroutineDispatcher
import kotlinx.coroutines.internal.MainDispatcherFactory
import kotlinx.coroutines.swing.Swing

/**
 * Keeps `Dispatchers.Main` on the AWT thread that draws our windows. The media player pulls in
 * Nucleus's window runtime, whose own factory (priority 100) would take Main over for an event loop
 * we never start: the first window then fails with "must be called on the main thread".
 *
 * Registered in `META-INF/services/kotlinx.coroutines.internal.MainDispatcherFactory`.
 */
@OptIn(InternalCoroutinesApi::class)
class SwingMainDispatcherFactory : MainDispatcherFactory {
  override val loadPriority: Int = Int.MAX_VALUE

  override fun createDispatcher(allFactories: List<MainDispatcherFactory>): MainCoroutineDispatcher = Dispatchers.Swing
}
