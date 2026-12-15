package io.github.raghavsatyadev.dashlink.auto

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.raghavsatyadev.dashlink.BuildConfig

/**
 * Android Auto entry point (`NAVIGATION` category + `SurfaceCallback` live preview).
 *
 * `DevDebug` allows all hosts for smooth DHU / emulator testing. Release builds (`GitRelease` and
 * `ProdRelease`) validate against AndroidX's official `hosts_allowlist_sample`, which covers all
 * Google Android Auto (`com.google.android.projection.gearhead` — real cars & DHU) and AAOS
 * template hosts.
 */
class DashLinkCarAppService : CarAppService() {
  override fun createHostValidator(): HostValidator =
    if (BuildConfig.DEBUG) {
      HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    } else {
      HostValidator.Builder(applicationContext)
        .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
        .build()
    }

  override fun onCreateSession(): Session = DashLinkCarSession()
}

class DashLinkCarSession : Session() {
  private val parkedDetector by lazy { ParkedDetector(carContext) }
  private val stateProvider by lazy { AutoStateProvider(carContext, parkedDetector) }

  init {
    lifecycle.addObserver(
      object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
          parkedDetector.start(lifecycleScope)
          stateProvider.start(lifecycleScope)
        }

        override fun onStop(owner: LifecycleOwner) {
          stateProvider.stop()
          parkedDetector.stop()
        }

        override fun onDestroy(owner: LifecycleOwner) {
          stateProvider.stop()
          parkedDetector.stop()
        }
      }
    )
  }

  override fun onCreateScreen(intent: Intent): Screen = LiveScreen(carContext, stateProvider, parkedDetector)
}
