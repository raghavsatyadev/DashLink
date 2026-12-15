package io.github.raghavsatyadev.dashlink.link

import java.net.Inet4Address
import java.net.NetworkInterface

actual fun localLanAddresses(): List<String> =
  runCatching {
      NetworkInterface.getNetworkInterfaces()
        .toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("ap")) 0 else 1 }
        .flatMap { nif -> nif.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
        .distinct()
    }
    .getOrDefault(emptyList())
