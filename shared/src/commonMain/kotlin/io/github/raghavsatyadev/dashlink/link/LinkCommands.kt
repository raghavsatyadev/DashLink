@file:OptIn(ExperimentalSerializationApi::class)

package io.github.raghavsatyadev.dashlink.link

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.ByteString
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlin.jvm.Synchronized

/** The CBOR codec for every link message. Unknown keys are ignored so peers can add fields. */
val LinkCbor: Cbor = Cbor { ignoreUnknownKeys = true }

inline fun <reified T> T.toCbor(): ByteArray = LinkCbor.encodeToByteArray(this)

inline fun <reified T> ByteArray.fromCbor(): T = LinkCbor.decodeFromByteArray(this)

enum class CommandType(val code: Byte, val destructive: Boolean) {
  ListSegments(1, false),
  GetStatus(2, false),
  SetConfig(3, true),
  LockEvent(4, false),
  DeleteSegments(5, true),
  EnrollPeer(6, true),
  RevokePeer(7, true),
  PushUpdate(8, true),
  FactoryReset(9, true),
  RequestHotspot(10, false),
  StartPreview(11, false),
  StopPreview(12, false),

  /** Only send to a Dashcam that reports [StatusResult.parked]; older ones can't decode it. */
  SetParked(13, true),
}

/**
 * A command. Destructive types must carry an ECDSA (P-256, raw r||s) [signature] by the sender's
 * `idSig` over [signedBytes], and the sender must be an ADMIN peer.
 */
@Serializable
class CommandEnvelope(
  val type: CommandType,
  @ByteString val payload: ByteArray,
  val timestampMs: Long,
  @ByteString val nonce: ByteArray,
  @ByteString val signature: ByteArray? = null,
) {
  fun signedBytes(): ByteArray = signedBytesOf(type, payload, timestampMs, nonce)

  companion object {
    private val DOMAIN = "dashlink-cmd-v1".encodeToByteArray()
    const val NONCE_LEN = 16

    /** `domain || cmdType || len(payload) || payload || timestampMs || nonce` (lengths fixed). */
    fun signedBytesOf(type: CommandType, payload: ByteArray, timestampMs: Long, nonce: ByteArray): ByteArray =
      concat(DOMAIN, byteArrayOf(type.code), payload.size.toBytesBE(), payload, timestampMs.toBytesBE(), nonce)

    fun create(type: CommandType, payload: ByteArray, nowMs: Long, signer: SigKeyPair?): CommandEnvelope {
      val nonce = LinkCrypto.random(NONCE_LEN)
      val sig = signer?.let { LinkCrypto.sign(it, signedBytesOf(type, payload, nowMs, nonce)) }
      require(!type.destructive || sig != null) { "${type.name} must be signed" }
      return CommandEnvelope(type, payload, nowMs, nonce, sig)
    }
  }
}

/** Everything sent over a [SecureChannel]. */
@Serializable
sealed interface LinkMessage

@Serializable
@SerialName("cmd")
class CommandMsg(val reqId: Long, val env: CommandEnvelope) : LinkMessage

@Serializable
@SerialName("res")
class ResponseMsg(
  val reqId: Long,
  val ok: Boolean,
  val error: String? = null,
  @ByteString val payload: ByteArray = ByteArray(0),
) : LinkMessage

@Serializable
@SerialName("evt")
class EventMsg(val kind: String, @ByteString val payload: ByteArray = ByteArray(0)) : LinkMessage

@Serializable
@SerialName("pv")
class PreviewFrameMsg(@ByteString val jpeg: ByteArray, val timestampMs: Long) : LinkMessage

@Serializable
class SegmentInfo(
  val id: String,
  val startMs: Long,
  val durationMs: Long,
  val sizeBytes: Long,
  val locked: Boolean = false,
  val hasThumb: Boolean = false,
  /** SHA-256 of the closed `.mp4` (lowercase hex), recorded by the Dashcam when the segment closed. */
  val sha256Hex: String = "",
  /** `LOOP`, `EVENT` or `PARKING`. */
  val category: String = "LOOP",
  /** Available telemetry sidecars (`srt`, `jsonl`) and their byte sizes; empty on older Dashcams. */
  val sidecars: Map<String, Long> = emptyMap(),
)

@Serializable
class ListSegmentsPayload(val offset: Int = 0, val limit: Int = DEFAULT_LIMIT) {
  companion object {
    const val DEFAULT_LIMIT = 200
  }
}

@Serializable class ListSegmentsResult(val segments: List<SegmentInfo>)

@Serializable
class StatusResult(
  val name: String,
  val recording: Boolean,
  val freeBytes: Long = -1,
  val batteryPct: Int = -1,
  /** Current BLE beacon key, so Clients follow rotation after a revoke. Only sent inside the channel. */
  @ByteString val advKey: ByteArray = ByteArray(0),
  val lan: List<String> = emptyList(),
  /** Clients paired with this Dashcam, for the Client's "Paired devices" screen. */
  val peers: List<PeerSummary> = emptyList(),
  /** The Dashcam's recording settings as `ConfigCodec` entries, so a Client can show and edit them. */
  val config: Map<String, String> = emptyMap(),
  val stateLabel: String = "",
  val thermalLabel: String = "",
  val speedMps: Float = 0f,
  val gpsFix: Boolean = false,
  val eventsCount: Int = 0,
  val micMuted: Boolean = false,
  val charging: Boolean = false,
  /** Whether the running session is in parking mode; null when nothing records or on older Dashcams. */
  val parked: Boolean? = null,
)

@Serializable
class PeerSummary(val id: String, val name: String, val kind: PeerKind, val role: PeerRole, val addedAtMs: Long)

@Serializable class SetConfigPayload(val entries: Map<String, String>)

@Serializable class SetParkedPayload(val parked: Boolean)

@Serializable class LockEventPayload(val segmentId: String? = null)

/** One clip the Client has verified and committed locally; the Dashcam re-checks size + SHA-256. */
@Serializable class DeleteEntry(val id: String, val sizeBytes: Long, val sha256Hex: String)

/**
 * Verify-then-delete batch (at most [MAX] entries). Locked clips are only deleted with [allowLocked]
 * ("Also move & clear locked clips").
 */
@Serializable
class DeleteSegmentsPayload(val entries: List<DeleteEntry>, val allowLocked: Boolean = false) {
  companion object {
    const val MAX = 20
  }
}

/** Per-id outcome of [DeleteSegmentsPayload]; ids not listed in [deleted] were refused or missing. */
@Serializable class DeleteSegmentsResult(val deleted: List<String>, val freedBytes: Long)

@Serializable
class EnrollPeerPayload(
  @ByteString val psk: ByteArray,
  val role: PeerRole,
  val expiresAtMs: Long,
  @ByteString val nonce: ByteArray,
  val name: String,
)

@Serializable class RevokePeerPayload(val peerId: String)

@Serializable class PushUpdatePayload(val versionCode: Long, val sizeBytes: Long, @ByteString val sha256: ByteArray)

@Serializable class FactoryResetPayload(val confirm: String = "FACTORY-RESET")

@Serializable class RequestHotspotPayload(val clientWifiIdle: Boolean, val staConcurrency: Boolean)

@Serializable class HotspotResult(val ssid: String, val passphrase: String, val host: String = "", val port: Int = 0)

@Serializable class StartPreviewPayload(val maxFps: Int = 5, val maxWidth: Int = 640)

/**
 * Decides whether a peer may run a command. Checks role, signature, a ±[freshnessMs] clock window
 * and a nonce cache covering that window, so a captured command can't be replayed.
 */
class CommandAuthorizer(private val clock: () -> Long, private val freshnessMs: Long = FRESHNESS_MS) {
  private val seen = LinkedHashMap<String, Long>()

  @Synchronized
  fun authorize(peer: PeerRecord, env: CommandEnvelope): String? {
    val now = clock()
    seen.entries.removeAll { now - it.value > 2 * freshnessMs }
    if (env.nonce.size != CommandEnvelope.NONCE_LEN) return "bad nonce"
    if (kotlin.math.abs(now - env.timestampMs) > freshnessMs) return "stale"
    val key = env.nonce.toHex()
    if (key in seen) return "replay"
    if (env.type.destructive) {
      if (peer.role != PeerRole.Admin) return "forbidden"
      val sig = env.signature ?: return "unsigned"
      if (!LinkCrypto.verify(peer.sigPub, env.signedBytes(), sig)) return "bad signature"
    }
    seen[key] = now
    if (seen.size > MAX_NONCES) seen.remove(seen.keys.first())
    return null
  }

  companion object {
    const val FRESHNESS_MS = 2 * 60 * 1000L
    private const val MAX_NONCES = 4096
  }
}
