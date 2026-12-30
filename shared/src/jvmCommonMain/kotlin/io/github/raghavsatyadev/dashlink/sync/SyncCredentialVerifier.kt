package io.github.raghavsatyadev.dashlink.sync

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CancellationException

/**
 * Lightweight test calls to verify Immich API keys and WebDAV credentials before persisting them.
 */
internal object SyncCredentialVerifier {
  suspend fun verify(
    http: HttpClient,
    provider: SyncProvider,
    serverUrl: String,
    username: String,
    secret: String,
  ): String? {
    if (secret.isBlank()) {
      return when (provider) {
        SyncProvider.IMMICH -> "Enter an Immich API key."
        SyncProvider.WEBDAV -> "Enter a WebDAV password or Bearer token."
        SyncProvider.OFF -> null
      }
    }
    return try {
      when (provider) {
        SyncProvider.OFF -> null
        SyncProvider.IMMICH -> verifyImmich(http, serverUrl, secret)
        SyncProvider.WEBDAV -> verifyWebDav(http, serverUrl, username, secret)
      }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      "Could not reach ${provider.label} server to verify credentials."
    }
  }

  private suspend fun verifyImmich(http: HttpClient, serverUrl: String, apiKey: String): String? {
    val resp =
      http.get("$serverUrl/api/users/me") {
        header("x-api-key", apiKey)
        header(HttpHeaders.Accept, "application/json")
      }
    val code = resp.status.value
    return when {
      code in 200..299 -> null
      code == 401 || code == 403 -> "Immich rejected this API key. Check that it is valid and active."
      else -> "Immich returned HTTP $code while verifying the API key."
    }
  }

  private suspend fun verifyWebDav(
    http: HttpClient,
    serverUrl: String,
    username: String,
    secret: String,
  ): String? {
    val auth = SyncTelemetry.webDavAuthHeader(username, secret)
    val resp =
      http.request("$serverUrl/") {
        method = HttpMethod("PROPFIND")
        header(HttpHeaders.Authorization, auth)
        header("Depth", "0")
      }
    val code = resp.status.value
    return when {
      code in 200..299 -> null
      code == 401 || code == 403 -> "WebDAV server rejected these credentials."
      else -> "WebDAV server returned HTTP $code while verifying credentials."
    }
  }
}
