package io.github.raghavsatyadev.dashlink.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import io.github.raghavsatyadev.dashlink.link.LinkState
import io.github.raghavsatyadev.dashlink.pairing.ClientPairStatus
import io.github.raghavsatyadev.dashlink.pairing.LinkUiMapping
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.MissingResourceScreen
import io.github.raghavsatyadev.dashlink.ui.common.decodeJpegImageBitmap
import io.github.raghavsatyadev.dashlink.ui.companion.CompanionWelcomeScreen
import io.github.raghavsatyadev.dashlink.ui.companion.MountAlignmentScreen
import io.github.raghavsatyadev.dashlink.ui.companion.PairConfirmCodeScreen
import io.github.raghavsatyadev.dashlink.ui.companion.PairWaitingScreen
import io.github.raghavsatyadev.dashlink.ui.companion.ShowPairQrScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Client side of first pairing: show QR → Dashcam dials in → compare the spoken code → Dashcam
 * stores us → Home. The QR screen restarts a fresh one-time listener every time it is entered.
 */
internal fun EntryProviderScope<NavKey>.clientPairingEntries(nav: AppNav, env: AppEnv) {
  entry<CompanionWelcome> {
    val scope = rememberCoroutineScope()
    CompanionWelcomeScreen(
      onAddDashcam = { nav.open(ShowPairQr) },
      onTrySample = {
        scope.launch {
          env.sample.start()
          nav.resetTo(Home)
        }
      },
      onBack =
        when {
          nav.backStack.size > 1 -> nav::back
          env.platform.canBeDashcam -> {
            { nav.resetTo(RoleSelect) }
          }
          else -> null
        },
      onSettings = { nav.open(Settings) },
    )
  }
  entry<ShowPairQr> {
    val status by env.link.clientPairing.collectAsState()
    LaunchedEffect(Unit) {
      // No permission popup here: it would cover the QR (Nearby has its own onboarding card).
      val cur = env.link.clientPairing.value
      // Anything but a live code (Done, ConfirmSas, Failed, ...) is left over: start a clean session.
      val needsStart = cur !is ClientPairStatus.ShowingCode && cur !is ClientPairStatus.Starting
      if (needsStart) env.link.startClientPairing()
      // Ignore a stale ConfirmSas/Done left from an earlier attempt until this run has begun.
      var fresh = !needsStart
      env.link.clientPairing.collect { s ->
        when (s) {
          ClientPairStatus.Starting, is ClientPairStatus.ShowingCode -> fresh = true
          is ClientPairStatus.ConfirmSas -> if (fresh && nav.current is ShowPairQr) nav.open(PairConfirmCode(s.sas))
          is ClientPairStatus.Done ->
            if (fresh && nav.current is ShowPairQr) {
              // Joined with an owner's invite: no code to compare. Stop the unused QR listener.
              env.link.cancelClientPairing()
              if (nav.backStack.any { it is Onboarding }) {
                while (nav.current !is Onboarding && nav.backStack.size > 1) nav.back()
              } else {
                finishPairing(nav, env, s.dashcam.id)
              }
            }
          else -> {}
        }
      }
    }
    DisposableEffect(Unit) {
      onDispose {
        val next = nav.current
        if (next !is ShowPairQr && next !is PairConfirmCode && next !is PairWaiting) {
          env.link.cancelClientPairing()
        }
      }
    }
    ShowPairQrScreen(
      status,
      onRetry = env.link::startClientPairing,
      onRefresh = env.link::startClientPairing,
      onBack = {
        env.link.cancelClientPairing()
        nav.back()
      },
      onRedeemInvite = env.link::redeemEnroll,
    )
  }
  entry<PairConfirmCode> { key ->
    var answered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
      env.link.clientPairing.collect { s ->
        if (s is ClientPairStatus.Failed && nav.current is PairConfirmCode) {
          answered = true
          nav.replace(PairWaiting)
        }
      }
    }
    DisposableEffect(Unit) {
      onDispose {
        if (!answered && nav.current !is PairConfirmCode && nav.current !is PairWaiting) {
          env.link.confirmSas(false)
        }
      }
    }
    PairConfirmCodeScreen(
      key.sas,
      onMatch = {
        answered = true
        env.link.confirmSas(true)
        nav.replace(PairWaiting)
      },
      onMismatch = {
        answered = true
        env.link.confirmSas(false)
        backToQr(nav)
      },
      onBack = {
        answered = true
        env.link.confirmSas(false)
        backToQr(nav)
      },
    )
  }
  entry<PairWaiting> {
    val status by env.link.clientPairing.collectAsState()
    LaunchedEffect(status) {
      val done = status as? ClientPairStatus.Done
      if (done != null && nav.current is PairWaiting) {
        if (nav.backStack.any { it is Onboarding }) {
          while (nav.current !is Onboarding && nav.backStack.size > 1) nav.back()
        } else {
          finishPairing(nav, env, done.dashcam.id)
        }
      }
    }
    val failure =
      when (val s = status) {
        is ClientPairStatus.Failed -> s.reason
        ClientPairStatus.Expired -> "The code expired before the dashcam confirmed."
        ClientPairStatus.Idle -> "Pairing was cancelled."
        else -> null
      }
    PairWaitingScreen(
      failure,
      onRetry = { backToQr(nav) },
      onCancel = {
        env.link.cancelClientPairing()
        backToQr(nav)
        nav.back()
      },
    )
  }
  entry<MountAlignment> { key ->
    val dashcam = dashcamForOrNull(env, key.dashcamId)
    if (dashcam == null) {
      MissingResourceScreen("Dashcam not found", "This dashcam is no longer paired.", onBack = nav::back)
      return@entry
    }
    val peers by env.link.peers.collectAsState()
    val isReal = peers.any { it.id == key.dashcamId }
    var frame by remember(key.dashcamId) { mutableStateOf<ImageBitmap?>(null) }
    val connected = isConnectedTo(env, key.dashcamId)
    LaunchedEffect(key.dashcamId, isReal, connected) {
      if (!isReal || !connected) {
        frame = null
        return@LaunchedEffect
      }
      env.link.previewFrames(key.dashcamId).collect { preview ->
        val decoded = withContext(Dispatchers.Default) { decodeJpegImageBitmap(preview.jpeg) }
        if (decoded != null) frame = decoded
      }
    }
    MountAlignmentScreen(
      dashcamName = dashcam.name,
      onDone = nav::back,
      onBack = nav::back,
      liveFrame = frame,
    )
  }
}

/** Pairing is done: select the new dashcam, make Home the root, then open framing on top of it. */
private fun finishPairing(nav: AppNav, env: AppEnv, dashcamId: String) {
  env.link.startClient()
  env.link.selectDashcam(dashcamId)
  nav.resetTo(Home)
  if (env.link.peers.value.any { it.id == dashcamId }) nav.open(MountAlignment(dashcamId))
}

/** Pops back to the QR screen, which then shows a fresh code. */
private fun backToQr(nav: AppNav) {
  while (nav.current !is ShowPairQr && nav.backStack.size > 1) nav.back()
}

/** True while the live link is to this Dashcam, so another one's data is never shown as its own. */
@Composable
internal fun isConnectedTo(env: AppEnv, dashcamId: String): Boolean {
  val state by env.link.linkState(dashcamId).collectAsState()
  return (state as? LinkState.Connected)?.peerId == dashcamId
}

/** A paired Dashcam from the real link, or the sample one when [id] is a sample id; null otherwise. */
@Composable
internal fun dashcamForOrNull(env: AppEnv, id: String): Dashcam? {
  if (isSample(id)) return SampleData.dashcam(id)
  val peers by env.link.peers.collectAsState()
  val peer = peers.firstOrNull { it.id == id } ?: return null
  val state by env.link.linkState(id).collectAsState()
  val status by env.link.status(id).collectAsState()
  val lastSeen by env.link.lastSeenMs(id).collectAsState()
  return LinkUiMapping.dashcam(peer, state, status, lastSeen)
}
