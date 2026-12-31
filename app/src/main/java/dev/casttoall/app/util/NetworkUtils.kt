package dev.casttoall.app.util

import android.content.Context
import android.net.wifi.WifiManager
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

object NetworkUtils {
    private val IGNORED_INTERFACE_PREFIXES = listOf("rmnet", "ccmni", "tun", "ppp", "dummy", "sit", "ip6tnl")
    private val PREFERRED_INTERFACE_PREFIXES = listOf("wlan", "eth", "ap", "swlan", "wifi")

    /**
     * The device's site-local IPv4 address on Wi-Fi/Ethernet, or null when there is none.
     * Cellular, VPN (tun) and loopback interfaces are ignored so receivers can reach the proxy.
     */
    fun localIpv4Address(): String? {
        var fallback: String? = null
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()
        } catch (_: Exception) {
            null
        } ?: return null
        for (nif in interfaces) {
            try {
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase(Locale.US)
                if (IGNORED_INTERFACE_PREFIXES.any { name.startsWith(it) }) continue
                val preferred = PREFERRED_INTERFACE_PREFIXES.any { name.startsWith(it) }
                for (address in nif.inetAddresses) {
                    if (address !is Inet4Address) continue
                    if (address.isLoopbackAddress || address.isLinkLocalAddress || !address.isSiteLocalAddress) continue
                    val ip = address.hostAddress ?: continue
                    if (preferred) return ip
                    if (fallback == null) fallback = ip
                }
            } catch (_: Exception) {
                // Keep scanning other interfaces.
            }
        }
        return fallback
    }

    /**
     * The current Wi-Fi network name (SSID) when it can be read, else null. Android 8.1+ needs
     * location permission for the SSID, so callers fall back to a generic network phrase.
     */
    @Suppress("DEPRECATION")
    fun wifiSsid(context: Context): String? {
        if (localIpv4Address() == null) return null
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        val raw = runCatching { wifi.connectionInfo?.ssid }.getOrNull() ?: return null
        val ssid = raw.trim().removeSurrounding("\"")
        if (ssid.isEmpty() || ssid.startsWith("<") || ssid.equals("0x", ignoreCase = true)) return null
        return ssid
    }
}
