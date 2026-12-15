package io.github.raghavsatyadev.dashlink.link

/** This device's site-local IPv4 addresses (Wi-Fi, hotspot, Ethernet), best first. */
expect fun localLanAddresses(): List<String>
