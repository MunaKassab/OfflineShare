package com.offlineshare

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface

class NetworkManager(private val context: Context) {

    fun getLocalIp(): String? {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
                ?: return null

            val addresses = mutableListOf<Pair<Int, String>>()

            while (interfaces.hasMoreElements()) {
                val network = interfaces.nextElement()

                if (!network.isUp || network.isLoopback) {
                    continue
                }

                val interfaceName = network.name.lowercase()

                val priority = when {
                    interfaceName.startsWith("wlan") -> 0
                    interfaceName.startsWith("ap") -> 1
                    interfaceName.startsWith("swlan") -> 1
                    interfaceName.startsWith("wifi") -> 1
                    interfaceName.startsWith("p2p") -> 2
                    else -> 10
                }

                val addressesList = network.inetAddresses

                while (addressesList.hasMoreElements()) {
                    val address = addressesList.nextElement()

                    if (
                        address is Inet4Address &&
                        !address.isLoopbackAddress &&
                        !address.isLinkLocalAddress &&
                        address.isSiteLocalAddress
                    ) {
                        addresses.add(priority to address.hostAddress)
                    }
                }
            }

            addresses
                .sortedBy { it.first }
                .firstOrNull()
                ?.second

        } catch (e: Exception) {
            null
        }
    }
}
