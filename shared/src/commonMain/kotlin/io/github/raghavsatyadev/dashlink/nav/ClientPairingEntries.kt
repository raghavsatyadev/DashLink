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
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.pairing.ClientPairStatus
import io.github.raghavsatyadev.dashlink.pairing.LinkUiMapping
import io.github.raghavsatyadev.dashlink.sample.Dashcam
import io.github.raghavsatyadev.dashlink.sample.SampleData
import io.github.raghavsatyadev.dashlink.ui.common.decodeJpegImageBitmap
import io.github.raghavsatyadev.dashlink.ui.companion.CompanionWelcomeScreen
import io.github.raghavsatyadev.dashlink.ui.companion.MountAlignmentScreen
import io.github.raghavsatyadev.dashlink.ui.companion.PairConfirmCodeScreen
import io.github.raghavsatyadev.dashlink.ui.companion.PairWaitingScreen
import io.github.raghavsatyadev.dashlink.ui.companion.SendNetworksScreen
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
      env.requestLinkPermissions()
      val cur = env.link.clientPairing.value
      val needsStart = cur is ClientPairStatus.Idle || cur is ClientPairStatus.Expired || cur is ClientPairStatus.Failed
      if (needsStart) env.link.startClientPairing()
      // Ignore a stale ConfirmSas/Done left from an earlier attempt until this run has begun.
      var fresh = !needsStart
      env.link.clientPairing.collect { s ->
        when (s) {
          ClientPairStatus.Starting, is ClientPairStatus.ShowingCode, ClientPairStatus.Handshaking -> fresh = true
          is ClientPairStatus.ConfirmSas -> if (fresh && nav.current is ShowPairQr) nav.open(PairConfirmCode(s.sas))
          is ClientPairStatus.Done ->
            if (fresh && nav.current is ShowPairQr) {
              // Joined with an owner's invite: no code to compare. Stop the unused QR listener.
              env.link.cancelClientPairing()
              if (nav.backStack.any { it is Onboarding }) {
                while (nav.current !is Onboarding && nav.backStack.size > 1) nav.back()
              } else {
                nav.open(SendNetworks)
              }
            }
          else -> {}
        }
      }
    }
    DisposableEffect(Unit) {
      onDispose {
        val next = nav.current
        if (next !is ShowPairQr && next !is PairConfirmCode && next !is PairWaiting && next !is SendNetworks) {
          env.link.cancelClientPairing()
        }
      }
    }
    ShowPairQrScreen(
      status,
      onRetry = env.link::startClientPairing,
      onBack = {
        env.link.cancelClientPairing()
        nav.back()
      },
      onRedeemInvite = env.link::redeemEnroll,
    )
  }
  entry<PairConfirmCode> { key ->
    LaunchedEffect(Unit) {
      env.link.clientPairing.collect { s ->
        if (s is ClientPairStatus.Failed && nav.current is PairConfirmCode) nav.open(PairWaiting)
      }
    }
    PairConfirmCodeScreen(
      key.sas,
      onMatch = {
        env.link.confirmSas(true)
        nav.open(PairWaiting)
      },
      onMismatch = {
        env.link.confirmSas(false)
        backToQr(nav)
      },
      onBack = {
        env.link.confirmSas(false)
        nav.back()
      },
    )
  }
  entry<PairWaiting> {
    val status by env.link.clientPairing.collectAsState()
    LaunchedEffect(status) {
      if (status is ClientPairStatus.Done && nav.current is PairWaiting) {
        if (nav.backStack.any { it is Onboarding }) {
          while (nav.current !is Onboarding && nav.backStack.size > 1) nav.back()
        } else {
          nav.open(SendNetworks)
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
  entry<SendNetworks> {
    var chosen by rememberSaveable { mutableStateOf(SampleData.networks) }
    // Pairing is done: Home becomes the root, then framing opens on top of it.
    val done = {
      val id = env.link.peers.value.lastOrNull { it.kind == PeerKind.Dashcam }?.id ?: SampleData.dashcams.first().id
      env.link.startClient()
      nav.resetTo(Home)
      nav.open(MountAlignment(id))
    }
    SendNetworksScreen(
      networks = SampleData.networks,
      chosen = chosen.toSet(),
      onToggle = { name -> chosen = if (name in chosen) chosen - name else chosen + name },
      onSend = done,
      onSkip = done,
      onBack = nav::back,
    )
  }
  entry<MountAlignment> { key ->
    val peers by env.link.peers.collectAsState()
    val isReal = peers.any { it.id == key.dashcamId }
    var frame by remember(key.dashcamId) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(key.dashcamId, isReal) {
      if (!isReal) {
        frame = null
        return@LaunchedEffect
      }
      env.link.previewFrames.collect { preview ->
        val decoded = withContext(Dispatchers.Default) { decodeJpegImageBitmap(preview.jpeg) }
        if (decoded != null) frame = decoded
      }
    }
    MountAlignmentScreen(
      dashcamName = dashcamFor(env, key.dashcamId).name,
      onDone = nav::back,
      onBack = nav::back,
      liveFrame = frame,
    )
  }
}

/** Pops back to the QR screen, which then shows a fresh code. */
private fun backToQr(nav: AppNav) {
  while (nav.current !is ShowPairQr && nav.backStack.size > 1) nav.back()
}

/** A paired Dashcam from the real link, or the sample one with that id (sample mode, previews). */
@Composable
internal fun dashcamFor(env: AppEnv, id: String): Dashcam {
  val peers by env.link.peers.collectAsState()
  val state by env.link.linkState.collectAsState()
  val status by env.link.dashcamStatus.collectAsState()
  return peers.firstOrNull { it.id == id }?.let { LinkUiMapping.dashcam(it, state, status) } ?: SampleData.dashcam(id)
}
