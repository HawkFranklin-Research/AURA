package com.hawkfranklin.aura.hotspot

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.*

data class NetworkBinding(val device: String, val address: Inet4Address, val prefix: Int) {
  val label
    get() = "$device · ${address.hostAddress}/$prefix"

  fun accepts(peer: InetAddress): Boolean {
    if (peer !is Inet4Address || !peer.isSiteLocalAddress || peer == address) return false
    return (0 until prefix).all { bit ->
      val mask = 128 shr (bit % 8)
      (peer.address[bit / 8].toInt() xor address.address[bit / 8].toInt()) and mask == 0
    }
  }

  companion object {
    @Suppress("DEPRECATION") // Enumerate non-default Wi-Fi networks too.
    fun available(context: Context): List<NetworkBinding> =
      runCatching {
          val cm = context.getSystemService(ConnectivityManager::class.java)
          val wifi =
            cm.allNetworks.mapNotNull { network ->
              if (
                cm.getNetworkCapabilities(network)?.let {
                  it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                } == true
              )
                cm.getLinkProperties(network)?.interfaceName
              else null
            }
          NetworkInterface.getNetworkInterfaces()
            .toList()
            .filter {
              it.isUp &&
                !it.isLoopback &&
                !it.isPointToPoint &&
                (it.name in wifi ||
                  Regex("(wlan|swlan|ap|softap|wifi|rndis|usb|eth)[0-9_]+").matches(it.name))
            }
            .flatMap { iface ->
              iface.interfaceAddresses.mapNotNull {
                val ip = it.address as? Inet4Address ?: return@mapNotNull null
                val bits = it.networkPrefixLength.toInt()
                if (ip.isSiteLocalAddress && bits in 8..30) NetworkBinding(iface.name, ip, bits)
                else null
              }
            }
        }
        .getOrDefault(emptyList())
  }
}
