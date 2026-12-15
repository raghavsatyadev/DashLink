package io.github.raghavsatyadev.dashlink.offload

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

actual fun localFileUri(path: String): String = File(path).toPath().toUri().toString()

private val CLIP_TIME = DateTimeFormatter.ofPattern("d MMM HH:mm")

actual fun formatLocalTime(epochMs: Long): String = CLIP_TIME.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
