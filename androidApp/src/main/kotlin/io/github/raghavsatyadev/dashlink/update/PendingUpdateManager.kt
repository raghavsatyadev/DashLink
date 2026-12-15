package io.github.raghavsatyadev.dashlink.update

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import io.github.raghavsatyadev.dashlink.link.Dl1Stream
import io.github.raghavsatyadev.dashlink.link.LinkCrypto
import io.github.raghavsatyadev.dashlink.link.LinkException
import io.github.raghavsatyadev.dashlink.link.LinkServerCore
import io.github.raghavsatyadev.dashlink.link.PushUpdatePayload
import io.github.raghavsatyadev.dashlink.link.toHex
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readFully
import io.ktor.utils.io.readInt
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Result of `POST /v1/update`. */
sealed interface UpdateUploadOutcome {
  /** Not authorized / no matching pending `PushUpdate` command (returns constant-floor 404). */
  data object Unauthorized : UpdateUploadOutcome

  /** Streamed, verified and handed to [DashcamUpdateInstaller] successfully. */
  data object Installed : UpdateUploadOutcome

  /** Checksum, size, stream, or installer failure. */
  data class Rejected(val reason: String) : UpdateUploadOutcome
}

/**
 * Coordinates the two-step Client-pushed silent update:
 * 1. Signed `ADMIN` `PushUpdate` command registers a short-lived expected APK ticket (`sha256Hex` + `sizeBytes`).
 * 2. Authenticated `POST /v1/update` streams the DL1-encrypted APK to `cacheDir/pending-update.apk`,
 *    verifies exact byte count and SHA-256, and invokes [DashcamUpdateInstaller.install].
 */
class PendingUpdateManager(
  private val installer: DashcamUpdateInstaller,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private data class Ticket(
    val peerId: String,
    val versionCode: Long,
    val sizeBytes: Long,
    val sha256Hex: String,
    val expiresAtMs: Long,
  )

  private val installLock = Mutex()
  @Volatile private var pending: Ticket? = null

  /** Authorizes the next `POST /v1/update` from [peerId] for [payload]. */
  fun authorize(peerId: String, payload: PushUpdatePayload) {
    if (!installer.supported) throw LinkException("Self-update is not enabled in Prod builds")
    if (payload.sizeBytes <= 0L || payload.sizeBytes > MAX_APK_BYTES) {
      throw LinkException("Invalid APK size")
    }
    if (payload.sha256.size != SHA256_BYTES) {
      throw LinkException("Invalid APK checksum")
    }
    synchronized(this) {
      pending =
        Ticket(
          peerId = peerId,
          versionCode = payload.versionCode,
          sizeBytes = payload.sizeBytes,
          sha256Hex = payload.sha256.toHex(),
          expiresAtMs = clock() + TICKET_TTL_MS,
        )
    }
  }

  private fun takeTicket(peerId: String): Ticket? =
    synchronized(this) {
      val t = pending ?: return null
      if (clock() > t.expiresAtMs) {
        pending = null
        return null
      }
      if (t.peerId != peerId) return null
      pending = null
      t
    }

  /** Receives the DL1-encrypted APK stream, verifies SHA-256 + size, and runs the installer. */
  suspend fun receiveAndInstall(
    context: Context,
    session: LinkServerCore.Session,
    channel: ByteReadChannel,
  ): UpdateUploadOutcome {
    val ticket = takeTicket(session.peerId) ?: return UpdateUploadOutcome.Unauthorized
    if (!installer.supported) return UpdateUploadOutcome.Rejected("Self-update is not enabled in Prod builds")
    return installLock.withLock {
      val app = context.applicationContext
      val apkFile = File(app.cacheDir, PENDING_APK_NAME)
      try {
        val writeError =
          withContext(Dispatchers.IO) {
            streamAndVerify(apkFile, session.result.exporterSecret, ticket, channel)
          }
        if (writeError != null) {
          return@withLock UpdateUploadOutcome.Rejected(writeError)
        }
        val pkgError = withContext(Dispatchers.IO) { verifyArchive(app, apkFile, ticket) }
        if (pkgError != null) {
          return@withLock UpdateUploadOutcome.Rejected(pkgError)
        }
        Log.i(TAG, "verified pending-update.apk (${ticket.sizeBytes} B, sha256=${ticket.sha256Hex.take(12)}…); installing")
        val installErr = installer.install(app, apkFile)
        if (installErr != null) {
          Log.w(TAG, "update install failed: $installErr")
          UpdateUploadOutcome.Rejected(installErr)
        } else {
          UpdateUploadOutcome.Installed
        }
      } finally {
        apkFile.delete()
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun verifyArchive(app: Context, apkFile: File, ticket: Ticket): String? {
    val pm = app.packageManager
    val archiveInfo =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0))
      } else {
        pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
      } ?: return "Invalid APK archive"
    if (archiveInfo.packageName != app.packageName) {
      return "APK package mismatch (${archiveInfo.packageName})"
    }
    val currentInfo =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
      } else {
        pm.getPackageInfo(app.packageName, 0)
      }
    if (archiveInfo.longVersionCode < currentInfo.longVersionCode) {
      return "APK version downgrade rejected (${archiveInfo.longVersionCode} < ${currentInfo.longVersionCode})"
    }
    if (ticket.versionCode > 1L && archiveInfo.longVersionCode != ticket.versionCode) {
      return "APK version code mismatch"
    }
    return null
  }

  private suspend fun streamAndVerify(
    target: File,
    exporterSecret: ByteArray,
    ticket: Ticket,
    channel: ByteReadChannel,
  ): String? {
    return try {
      val dl1 = Dl1Stream(exporterSecret, fileId(ticket.sha256Hex), ticket.sizeBytes)
      val header = ByteArray(Dl1Stream.HEADER_LEN)
      channel.readFully(header)
      dl1.verifyHeader(header, 0L)
      val md = MessageDigest.getInstance("SHA-256")
      var written = 0L
      target.parentFile?.mkdirs()
      BufferedOutputStream(FileOutputStream(target), 64 * 1024).use { out ->
        for (i in 0 until dl1.chunkCount) {
          val len = channel.readInt()
          if (len !in (LinkCrypto.IV_LEN + LinkCrypto.TAG_LEN)..Dl1Stream.MAX_SEALED) {
            return "Corrupted update stream"
          }
          val sealed = ByteArray(len)
          channel.readFully(sealed)
          val plain = dl1.openChunk(i, sealed)
          written += plain.size
          if (written > ticket.sizeBytes) return "APK exceeded declared size"
          md.update(plain)
          out.write(plain)
        }
        out.flush()
      }
      if (written != ticket.sizeBytes) return "APK size mismatch"
      val actualSha = md.digest().toHex()
      if (!actualSha.equals(ticket.sha256Hex, ignoreCase = true)) return "APK SHA-256 mismatch"
      null
    } catch (e: CancellationException) {
      throw e
    } catch (t: Throwable) {
      Log.w(TAG, "APK upload failed", t)
      t.message ?: "APK upload failed"
    }
  }

  companion object {
    const val PENDING_APK_NAME = "pending-update.apk"
    const val MAX_APK_BYTES = 256L * 1024 * 1024
    private const val SHA256_BYTES = 32
    private const val TICKET_TTL_MS = 10 * 60 * 1000L
    private const val TAG = "PendingUpdate"

    fun fileId(sha256Hex: String): String = "update:${sha256Hex.lowercase()}"
  }
}
