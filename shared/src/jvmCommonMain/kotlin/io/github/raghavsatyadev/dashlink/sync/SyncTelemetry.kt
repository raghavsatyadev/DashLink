package io.github.raghavsatyadev.dashlink.sync

import io.ktor.http.ContentType
import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Small non-secret key-value store for sync settings (credentials never go here). */
interface SyncPrefsStore {
  fun getString(key: String, default: String): String
  fun putString(key: String, value: String)
  fun getBoolean(key: String, default: Boolean): Boolean
  fun putBoolean(key: String, value: Boolean)
}

internal data class SidecarFile(val kind: String, val file: File)

internal data class TelemetrySummary(
  val latitude: Double?,
  val longitude: Double?,
  val description: String,
)

/** Sidecar discovery, GPS/speed telemetry summary parsing, and Immich JSON helpers for sync. */
internal object SyncTelemetry {
  val SIDECAR_KINDS = listOf("srt", "jsonl")
  private val json = Json {
    ignoreUnknownKeys = true
    isLenient = true
  }
  private val srtCoords = Regex("""(-?\d{1,2}\.\d{3,}),\s*(-?\d{1,3}\.\d{3,})""")
  private val srtSpeed = Regex("""(\d+)\s*(km/h|mph)""", RegexOption.IGNORE_CASE)

  fun findSidecars(videoFile: File): List<SidecarFile> {
    val parent = videoFile.parentFile ?: return emptyList()
    val stem = videoFile.nameWithoutExtension
    return SIDECAR_KINDS.mapNotNull { kind ->
      val f = File(parent, "$stem.$kind")
      if (f.isFile && f.length() > 0L) SidecarFile(kind, f) else null
    }
  }

  fun contentTypeFor(kind: String): ContentType =
    when (kind) {
      "srt" -> ContentType("application", "x-subrip")
      "jsonl" -> ContentType("application", "x-ndjson")
      else -> ContentType.Application.OctetStream
    }

  fun parseSummary(sidecars: List<SidecarFile>): TelemetrySummary? {
    val jsonl = sidecars.firstOrNull { it.kind == "jsonl" && it.file.isFile && it.file.length() > 0L }
    if (jsonl != null) parseJsonl(jsonl.file)?.let { return it }
    val srt = sidecars.firstOrNull { it.kind == "srt" && it.file.isFile && it.file.length() > 0L }
    if (srt != null) parseSrt(srt.file)?.let { return it }
    return null
  }

  fun sha1Base64(file: File): String {
    val digest = MessageDigest.getInstance("SHA-1")
    FileInputStream(file).use { input ->
      val buf = ByteArray(64 * 1024)
      while (true) {
        val n = input.read(buf)
        if (n < 0) break
        digest.update(buf, 0, n)
      }
    }
    return Base64.encode(digest.digest())
  }

  fun parseImmichAssetId(body: String): String? {
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    return root["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
  }

  fun buildImmichBulkCheckBody(clipId: String, sha1Base64: String): String =
    buildJsonObject {
      put(
        "assets",
        buildJsonArray {
          add(
            buildJsonObject {
              put("id", clipId)
              put("checksum", sha1Base64)
            }
          )
        },
      )
    }.toString()

  fun parseBulkCheckAssetId(body: String, clipId: String): String? {
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val results = root["results"]?.jsonArray ?: return null
    val entry =
      results.firstOrNull { el -> (el as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull == clipId } as? JsonObject
        ?: results.firstOrNull() as? JsonObject
        ?: return null
    return entry["assetId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
  }

  fun buildImmichUpdateBody(assetId: String, summary: TelemetrySummary): String =
    buildJsonObject {
      put("ids", buildJsonArray { add(JsonPrimitive(assetId)) })
      summary.latitude?.let { put("latitude", it) }
      summary.longitude?.let { put("longitude", it) }
      put("description", summary.description)
    }.toString()

  private fun parseJsonl(file: File): TelemetrySummary? {
    var firstLat: Double? = null
    var firstLon: Double? = null
    var maxSpeedMps: Double? = null
    var maxGPeak: Double? = null
    var rows = 0
    runCatching {
      file.forEachLine(Charsets.UTF_8) { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEachLine
        val obj = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return@forEachLine
        rows++
        val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull
        val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull
        if (firstLat == null && lat != null && lon != null && validCoord(lat, lon)) {
          firstLat = lat
          firstLon = lon
        }
        if (lat != null || lon != null) {
          val speed = obj["speedMps"]?.jsonPrimitive?.doubleOrNull
          if (speed != null && speed.isFinite() && speed >= 0.0) {
            maxSpeedMps = maxOf(maxSpeedMps ?: 0.0, speed)
          }
        }
        val gPeak = obj["gPeak"]?.jsonPrimitive?.doubleOrNull
        if (gPeak != null && gPeak.isFinite() && gPeak >= 0.0) {
          maxGPeak = maxOf(maxGPeak ?: 0.0, gPeak)
        }
      }
    }
    if (rows == 0) return null
    val hasCoords = firstLat != null && firstLon != null
    val hasGPeak = (maxGPeak ?: 0.0) > 0.0
    if (!hasCoords && maxSpeedMps == null && !hasGPeak) return null
    val parts = buildList {
      add("DashLink GPS/speed")
      maxSpeedMps?.let { add("max ${String.format(Locale.US, "%.0f", it * 3.6)} km/h") }
      if (hasGPeak) add("peak ${String.format(Locale.US, "%.2f", maxGPeak)} g")
      if (hasCoords) {
        add(String.format(Locale.US, "%.5f, %.5f", firstLat, firstLon))
      }
    }
    return TelemetrySummary(firstLat, firstLon, parts.joinToString(" · "))
  }

  private fun parseSrt(file: File): TelemetrySummary? {
    val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.trim().orEmpty()
    if (text.isEmpty()) return null
    var firstLat: Double? = null
    var firstLon: Double? = null
    for (m in srtCoords.findAll(text)) {
      val lat = m.groupValues[1].toDoubleOrNull()
      val lon = m.groupValues[2].toDoubleOrNull()
      if (lat != null && lon != null && validCoord(lat, lon)) {
        firstLat = lat
        firstLon = lon
        break
      }
    }
    var maxSpeed: Int? = null
    var speedUnit: String? = null
    for (m in srtSpeed.findAll(text)) {
      val value = m.groupValues[1].toIntOrNull() ?: continue
      if (maxSpeed == null || value > maxSpeed) {
        maxSpeed = value
        speedUnit = m.groupValues[2]
      }
    }
    val hasCoords = firstLat != null && firstLon != null
    val hasSpeed = maxSpeed != null && speedUnit != null
    if (!hasCoords && !hasSpeed) return null
    val parts = buildList {
      add("DashLink GPS/speed")
      if (hasSpeed) add("max $maxSpeed $speedUnit")
      if (hasCoords) {
        add(String.format(Locale.US, "%.5f, %.5f", firstLat, firstLon))
      }
    }
    return TelemetrySummary(firstLat, firstLon, parts.joinToString(" · "))
  }

  private fun validCoord(lat: Double, lon: Double): Boolean =
    lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

  fun encodeSegment(raw: String): String = URLEncoder.encode(raw, Charsets.UTF_8.name()).replace("+", "%20")

  fun webDavAuthHeader(username: String, secret: String): String? =
    when {
      username.isNotBlank() -> "Basic ${Base64.encode("$username:$secret".encodeToByteArray())}"
      secret.isNotBlank() -> "Bearer $secret"
      else -> null
    }

  /** Fast, non-blocking URI syntax and scheme check safe to call on the UI thread. */
  fun validateServerUrlSyntax(raw: String): String? {
    val uri = runCatching { URI(raw) }.getOrNull() ?: return "Invalid server URL"
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme !in setOf("http", "https")) return "Server URL must start with http:// or https://"
    val host = uri.host?.trim('[', ']')?.takeIf { it.isNotBlank() } ?: return "Server URL is missing a host"
    if (uri.rawUserInfo != null) return "Do not put credentials in the URL; use the key/token field"
    if (uri.rawQuery != null || uri.rawFragment != null) return "Server URL cannot contain query parameters or fragments"
    if (scheme == "http" && looksLikeDisallowedLiteral(host)) {
      return "Disallowed server host ($host)"
    }
    return null
  }

  /**
   * Resolves all A/AAAA records off the Main Thread (`Dispatchers.IO`), rejecting cloud-metadata /
   * link-local / unspecified / multicast hosts and requiring `https://` for any non-LAN,
   * non-loopback, non-Tailscale host so API keys and passwords never travel in cleartext over WAN.
   */
  suspend fun validateServerUrlResolved(raw: String): String? {
    validateServerUrlSyntax(raw)?.let { return it }
    val uri = URI(raw)
    val scheme = uri.scheme.lowercase(Locale.ROOT)
    val host = uri.host.trim('[', ']')
    val addrs =
      withContext(Dispatchers.IO) {
        try {
          InetAddress.getAllByName(host)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {
          emptyArray()
        }
      }
    if (addrs.isEmpty()) {
      if (scheme == "http" && !isLocalDomainSuffix(host)) {
        return "Use https:// for public servers (http:// is only allowed on private LAN, loopback, or Tailscale)"
      }
      return "Could not resolve server host ($host)"
    }
    for (addr in addrs) {
      if (addr.isLinkLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) {
        return "Disallowed server host ($host)"
      }
      if (scheme == "http" && !isAllowedCleartextAddress(addr)) {
        return "Use https:// for non-LAN servers (http:// is only allowed on private LAN, loopback, or Tailscale)"
      }
    }
    return null
  }

  private fun isAllowedCleartextAddress(addr: InetAddress): Boolean {
    if (addr.isLoopbackAddress || addr.isSiteLocalAddress) return true
    val b = addr.address
    // Tailscale / RFC 6598 CGNAT: 100.64.0.0/10
    if (b.size == 4 && (b[0].toInt() and 0xFF) == 100 && ((b[1].toInt() and 0xFF) in 64..127)) {
      return true
    }
    // IPv6 Unique Local Address (ULA): fc00::/7
    if (b.size == 16 && ((b[0].toInt() and 0xFE) == 0xFC)) {
      return true
    }
    return false
  }

  private fun isLocalDomainSuffix(host: String): Boolean =
    host.equals("localhost", ignoreCase = true) ||
      host.endsWith(".local", ignoreCase = true) ||
      host.endsWith(".home.arpa", ignoreCase = true) ||
      host.endsWith(".ts.net", ignoreCase = true)

  private fun looksLikeDisallowedLiteral(host: String): Boolean =
    host == "0.0.0.0" || host == "::" || host.startsWith("169.254.") || host.startsWith("fe80:", ignoreCase = true)
}
