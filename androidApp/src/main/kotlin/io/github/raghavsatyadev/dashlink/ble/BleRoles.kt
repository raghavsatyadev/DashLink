package io.github.raghavsatyadev.dashlink.ble

import android.content.Context
import io.github.raghavsatyadev.appkit.diagnostics.DiagnosticsManager
import io.github.raghavsatyadev.appkit.diagnostics.LogLevel
import io.github.raghavsatyadev.dashlink.link.ClientLink
import io.github.raghavsatyadev.dashlink.link.ClientSession
import io.github.raghavsatyadev.dashlink.link.FrameCipher
import io.github.raghavsatyadev.dashlink.link.LinkPeer
import io.github.raghavsatyadev.dashlink.link.LinkServerCore
import io.github.raghavsatyadev.dashlink.link.PeerRecord
import io.github.raghavsatyadev.dashlink.link.TransportAttempt
import io.github.raghavsatyadev.dashlink.link.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Reads messages until a handshake message arrives. */
private suspend fun BlePipe.receiveHandshake(): ByteArray {
  while (true) {
    val (kind, bytes) = receive()
    if (kind == BleKind.Handshake) return bytes
  }
}

/**
 * Dashcam side of BLE. Normally it advertises its beacon and hosts the GATT service; a phone that
 * can't advertise (`isMultipleAdvertisementSupported() == false`) instead scans for a Client's
 * beacon and connects to the Client's GATT service. Either way the Client then runs a KK handshake
 * over the HS characteristic and the session continues as encrypted frames over RX/TX.
 */
class DashcamBleHost(
  context: Context,
  private val core: LinkServerCore,
  private val advKey: () -> ByteArray,
) {
  private val app = context.applicationContext
  private var job: Job? = null
  private var gatt: GattPipeServer? = null
  private val peers = HashMap<String, LinkPeer>()

  /** Starts BLE if permissions allow; returns false when BLE can't run right now. */
  fun start(scope: CoroutineScope): Boolean {
    if (job?.isActive == true) return true
    if (!BlePermissions.granted(app) || app.bluetoothAdapter() == null) return false
    val advertiser = BleBeaconAdvertiser(app, BleUuids.ROLE_DASHCAM, advKey)
    job =
      if (advertiser.supported()) {
        val server = GattPipeServer(app, scope) { serve(it, scope) }.also { gatt = it }
        if (!server.start()) return false
        scope.launch { advertiser.run() }
      } else {
        scope.launch { reverseLoop(scope) }
      }
    return true
  }

  fun stop() {
    job?.cancel()
    job = null
    gatt?.stop()
    gatt = null
  }

  /** Closes the BLE session of a revoked peer. */
  fun drop(peerId: String, scope: CoroutineScope) {
    val peer = synchronized(peers) { peers.remove(peerId) } ?: return
    scope.launch { peer.channel.close() }
  }

  private suspend fun reverseLoop(scope: CoroutineScope) {
    while (coroutineScopeActive()) {
      val device =
        runCatching {
            BleBeaconScanner.find(app, BleUuids.ROLE_CLIENT, REVERSE_SCAN_MS, lowPower = true, BleBeaconScanner.matcher(advKey()))
          }
          .getOrNull()
      if (device != null) {
        runCatching { serve(GattPipeClient.connect(app, device), scope) }
      } else {
        delay(REVERSE_PAUSE_MS)
      }
    }
  }

  private suspend fun coroutineScopeActive() = kotlin.coroutines.coroutineContext.isActive

  private suspend fun serve(pipe: BlePipe, scope: CoroutineScope) {
    try {
      val body = withTimeout(HS_TIMEOUT_MS) { pipe.receiveHandshake() }
      // Only KK reconnects run over BLE; pairing and enrollment need the camera/LAN.
      if (body.firstOrNull() != LinkServerCore.KK) return
      val out = core.handshake("ble:${pipe.peerAddress}", body) as? LinkServerCore.HsOutcome.Ok ?: return
      pipe.send(BleKind.Handshake, out.body)
      val session = core.claimForSocket(out.body.copyOf(16).toHex()) ?: return
      val channel = GattSecureChannel(pipe, FrameCipher(session.result, System::currentTimeMillis), session.peerId)
      val peer = LinkPeer(channel) { core.onCommand(session, it) }
      synchronized(peers) { peers.put(session.peerId, peer) }?.let { old -> scope.launch { old.channel.close() } }
      peer.start(scope).join()
      synchronized(peers) { if (peers[session.peerId] === peer) peers.remove(session.peerId) }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // A failed or dropped BLE session just ends; the Client retries with a fresh handshake.
      DiagnosticsManager.log(LogLevel.DEBUG, "DashcamBleHost", "BLE session ended", e)
    } finally {
      runCatching { pipe.close() }
    }
  }

  private companion object {
    const val HS_TIMEOUT_MS = 10_000L
    const val REVERSE_SCAN_MS = 10_000L
    const val REVERSE_PAUSE_MS = 20_000L
  }
}

/**
 * Client side of BLE: scans for the paired Dashcam's beacon and connects, while also advertising
 * its own beacon and hosting the GATT service for a Dashcam that can't advertise. Whichever link
 * comes up first carries the KK handshake.
 */
class ClientBleAttempt(context: Context) : TransportAttempt {
  private val app = context.applicationContext

  @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
  override suspend fun attempt(dashcam: PeerRecord, link: ClientLink, scope: CoroutineScope): ClientSession? {
    if (dashcam.advKey.isEmpty() || !BlePermissions.granted(app) || app.bluetoothAdapter() == null) return null
    val reverse = CompletableDeferred<BlePipe>()
    val gatt =
      GattPipeServer(app, scope) { pipe -> if (!reverse.complete(pipe)) pipe.close() }
    val advertiser = BleBeaconAdvertiser(app, BleUuids.ROLE_CLIENT, { dashcam.advKey }, android.bluetooth.le.AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
    val reverseOn = advertiser.supported() && gatt.start()
    val advJob = if (reverseOn) scope.launch { advertiser.run() } else null
    var keepGatt = false
    val pipe =
      try {
        withTimeoutOrNull(ATTEMPT_MS) { race(dashcam, reverse, reverseOn) }.also { p ->
          keepGatt = p != null && reverse.isCompleted && reverse.getCompleted() === p
        }
      } finally {
        advJob?.cancel()
        if (!keepGatt) gatt.stop()
      }
    pipe ?: return null
    return try {
      val (hs, body) = link.startKk(dashcam)
      pipe.send(BleKind.Handshake, body)
      val reply = withTimeout(HS_TIMEOUT_MS) { pipe.receiveHandshake() }
      val (_, result, _) = link.finishKk(dashcam, hs, reply)
      val session = link.attach(GattSecureChannel(pipe, link.cipherFor(result), dashcam.id), result, scope)
      scope.launch {
        session.peer.closed.await()
        gatt.stop()
      }
      session
    } catch (e: CancellationException) {
      runCatching { pipe.close() }
      gatt.stop()
      throw e
    } catch (e: Exception) {
      DiagnosticsManager.log(LogLevel.DEBUG, "ClientBleAttempt", "BLE KK handshake failed", e)
      runCatching { pipe.close() }
      gatt.stop()
      null
    }
  }

  private suspend fun race(dashcam: PeerRecord, reverse: CompletableDeferred<BlePipe>, reverseOn: Boolean): BlePipe? =
    coroutineScope {
      val outbound =
        async {
          val device = BleBeaconScanner.find(app, BleUuids.ROLE_DASHCAM, ATTEMPT_MS, accept = BleBeaconScanner.matcher(dashcam.advKey))
          device?.let { runCatching { GattPipeClient.connect(app, it) }.getOrNull() }
        }
      val first = select<BlePipe?> {
        reverse.onAwait { it }
        outbound.onAwait { it }
      }
      when {
        first != null -> {
          outbound.cancel()
          first
        }
        reverseOn -> reverse.await()
        else -> null
      }
    }

  private companion object {
    const val ATTEMPT_MS = 12_000L
    const val HS_TIMEOUT_MS = 8_000L
  }
}
