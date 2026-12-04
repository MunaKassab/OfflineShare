package com.offlineshare

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface

class NetworkManager(private val context: Context) {

    fun getLocalIp(): String? {
        return try {
            val candidates = mutableListOf<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces()
                ?: return null

            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()

                try {
                    if (!network.isUp || network.isLoopback) continue

                    val name = network.name.lowercase()

                    val priority = when {
                        name.startsWith("wlan") -> 0
                        name.startsWith("ap") -> 1
                        name.startsWith("swlan") -> 1
                        name.startsWith("wifi") -> 1
                        name.startsWith("rndis") -> 2
                        name.startsWith("usb") -> 2
                        name.startsWith("eth") -> 3
                        name.startsWith("p2p") -> 4
                        else -> 10
                    }

                    val addresses = network.inetAddresses

                    while (addresses.hasMoreElements()) {
                        val address = addresses.nextElement()

                        if (
                            address is Inet4Address &&
                            !address.isLoopbackAddress &&
                            !address.isLinkLocalAddress &&
                            address.isSiteLocalAddress
                        ) {
                            candidates.add(priority to address.hostAddress)
                        }
                    }
                } catch (_: Exception) {
                    continue
                }
            }

            candidates
                .distinctBy { it.second }
                .sortedBy { it.first }
                .firstOrNull()
                ?.second

        } catch (_: Exception) {
            null
        }
    }
}
