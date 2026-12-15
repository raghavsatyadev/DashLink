package io.github.raghavsatyadev.dashlink.link

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** The one approved crypto test: handshakes, SAS, replay/tamper rejection, ADMIN signatures, DL1. */
class LinkCryptoTest {
  private val client = DeviceIdentity.generate()
  private val dashcam = DeviceIdentity.generate()

  private fun pairKXpsk2(): Pair<HandshakeResult, HandshakeResult> {
    val invite = PairingInvite.create(PairingInvite.Kind.Pair, client, listOf("192.168.1.5:47000"), 1_000L)
    val scanned = PairingInvite.parse(invite.toUri(), 2_000L)
    assertContentEquals(client.dh.publicKey, scanned.dhPub)
    // Client = initiator (its static key is in the QR); Dashcam = responder.
    val ini = NoiseHandshake(NoisePattern.KXpsk2, true, client.dh, null, invite.psk, invite.prologue())
    val res = NoiseHandshake(NoisePattern.KXpsk2, false, dashcam.dh, scanned.dhPub, scanned.psk, scanned.prologue())
    assertContentEquals("hi".encodeToByteArray(), res.readMessage(ini.writeMessage("hi".encodeToByteArray())))
    assertContentEquals("cam".encodeToByteArray(), ini.readMessage(res.writeMessage("cam".encodeToByteArray())))
    assertContentEquals(dashcam.dh.publicKey, ini.remoteStatic)
    return ini.result() to res.result()
  }

  @Test
  fun kxpsk2PairingGivesMatchingSasAndKeys() {
    val (ini, res) = pairKXpsk2()
    assertEquals(ini.sas, res.sas)
    assertTrue(Regex("\\d{3} \\d{3}").matches(ini.sas))
    assertContentEquals(ini.sendKey, res.receiveKey)
    assertContentEquals(ini.exporterSecret, res.exporterSecret)

    // A wrong PSK (someone who never saw the QR) must fail at msg2.
    val invite = PairingInvite.create(PairingInvite.Kind.Pair, client, emptyList(), 0L)
    val ini2 = NoiseHandshake(NoisePattern.KXpsk2, true, client.dh, null, invite.psk, invite.prologue())
    val bad = NoiseHandshake(NoisePattern.KXpsk2, false, dashcam.dh, client.dh.publicKey, LinkCrypto.random(32), invite.prologue())
    bad.readMessage(ini2.writeMessage()) // psk is only mixed in at msg2
    assertFailsWith<LinkException> { ini2.readMessage(bad.writeMessage()) }
  }

  @Test
  fun kkReconnectIsOneRoundTrip() {
    val ini = NoiseHandshake(NoisePattern.KK, true, client.dh, dashcam.dh.publicKey, null, "kk".encodeToByteArray())
    val res = NoiseHandshake(NoisePattern.KK, false, dashcam.dh, client.dh.publicKey, null, "kk".encodeToByteArray())
    res.readMessage(ini.writeMessage())
    ini.readMessage(res.writeMessage())
    assertTrue(ini.isComplete && res.isComplete)
    assertContentEquals(ini.result().handshakeHash, res.result().handshakeHash)

    // A stranger's static key is rejected by the responder.
    val stranger = DeviceIdentity.generate()
    val evil = NoiseHandshake(NoisePattern.KK, true, stranger.dh, dashcam.dh.publicKey, null, "kk".encodeToByteArray())
    val res2 = NoiseHandshake(NoisePattern.KK, false, dashcam.dh, client.dh.publicKey, null, "kk".encodeToByteArray())
    assertFailsWith<LinkException> { res2.readMessage(evil.writeMessage()) }
  }

  @Test
  fun framesRejectReplayReorderAndTamper() = runTest {
    val (ini, res) = pairKXpsk2()
    var now = 0L
    val a = FrameCipher(ini, { now }, rekeyFrames = 3)
    val b = FrameCipher(res, { now })
    val f1 = a.seal("one".encodeToByteArray())
    val f2 = a.seal("two".encodeToByteArray())
    val f3 = a.seal("three".encodeToByteArray())
    assertEquals("one", b.open(f1).decodeToString())
    assertFailsWith<LinkException> { b.open(f1) } // duplicate
    assertEquals("three", b.open(f3).decodeToString())
    assertFailsWith<LinkException> { b.open(f2) } // out of order
    val f4 = a.seal("four".encodeToByteArray()) // epoch 1 after 3 frames
    val tampered = f4.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 1).toByte() }
    assertFailsWith<LinkException> { b.open(tampered) }
    assertEquals("four", b.open(f4).decodeToString())
    now += FrameCipher.REKEY_MS
    assertEquals("five", b.open(a.seal("five".encodeToByteArray())).decodeToString())
    // Reflection: a frame sent by A can't be opened by A as if B sent it.
    assertFailsWith<LinkException> { a.open(a.seal("x".encodeToByteArray())) }
  }

  @Test
  fun adminSignaturesVerifyAndTamperFails() {
    var now = 50_000L
    val admin = PeerRecord("a", "A", PeerKind.Client, PeerRole.Admin, client.dh.publicKey, client.sig.publicKey, 0)
    val viewer = admin.copy(role = PeerRole.Viewer)
    val auth = CommandAuthorizer({ now })
    val payload = DeleteSegmentsPayload(listOf(DeleteEntry("seg-1", 1, "00"))).toCbor()
    val env = CommandEnvelope.create(CommandType.DeleteSegments, payload, now, client.sig)
    val wire = CommandMsg(7, env).toCbor<LinkMessage>().fromCbor<LinkMessage>() as CommandMsg
    assertNull(auth.authorize(admin, wire.env))
    assertEquals("replay", auth.authorize(admin, wire.env))

    val env2 = CommandEnvelope.create(CommandType.DeleteSegments, payload, now, client.sig)
    assertEquals("forbidden", auth.authorize(viewer, env2))
    val forged = CommandEnvelope(env2.type, DeleteSegmentsPayload(listOf(DeleteEntry("seg-2", 1, "00"))).toCbor(), env2.timestampMs, env2.nonce, env2.signature)
    assertEquals("bad signature", auth.authorize(admin, forged))
    val wrongKey = CommandEnvelope.create(CommandType.FactoryReset, ByteArray(0), now, dashcam.sig)
    assertEquals("bad signature", auth.authorize(admin, wrongKey))
    assertFalse(LinkCrypto.verify(client.sig.publicKey, env2.signedBytes(), ByteArray(64)))
    now += CommandAuthorizer.FRESHNESS_MS + 1
    assertEquals("stale", auth.authorize(admin, env2))
  }

  @Test
  fun dl1RoundTrip150KiBAndRejectsTamper() {
    val (ini, res) = pairKXpsk2()
    val data = LinkCrypto.random(150 * 1024)
    val sender = Dl1Stream(res.exporterSecret, "seg-42", data.size.toLong())
    val receiver = Dl1Stream(ini.exporterSecret, "seg-42", data.size.toLong())
    assertEquals(3, sender.chunkCount)
    assertContentEquals(data, receiver.decode(sender.encode(data)))

    // Resume from chunk 1.
    val tail = receiver.decode(sender.encode(data, fromChunk = 1), fromChunk = 1)
    assertContentEquals(data.copyOfRange(Dl1Stream.CHUNK, data.size), tail)

    val stream = sender.encode(data)
    val flipped = stream.copyOf().also { it[100] = (it[100].toInt() xor 1).toByte() }
    assertFailsWith<LinkException> { receiver.decode(flipped) }
    val truncated = stream.copyOf(stream.size - 10)
    assertFailsWith<LinkException> { receiver.decode(truncated) }
    assertFailsWith<LinkException> { Dl1Stream(ini.exporterSecret, "seg-43", data.size.toLong()).decode(stream) }
    assertNotNull(BeaconTag.at(LinkCrypto.random(32), 0L))
  }
}
