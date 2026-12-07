package com.wifiprofilecontroller.app.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

data class WifiNetworkFingerprint(
    val networkHandle: Long,
    /** 免開 GPS 唯一硬體級指紋：路由器 IPv6 Link-Local 預設閘道 (例如 fe80::xxxx:xxff:fexx:xxxx，已去除 %wlan0 scope) */
    val ipv6Gateway: String?,
    /** 免開 GPS 前置過濾：IPv4 預設閘道 (例如 192.168.1.1) */
    val ipv4Gateway: String?,
    /** 免開 GPS 前置過濾：IPv4 網段 CIDR (例如 192.168.1.0/24) */
    val ipv4Subnet: String?,
    /** 本機目前獲配的 IPv4 位址 (例如 192.168.1.105) */
    val localIpv4: String?
) {
    val isReadyForEvaluation: Boolean
        get() = !ipv6Gateway.isNullOrBlank() || !ipv4Gateway.isNullOrBlank()
}

object NetworkFingerprintHelper {

    fun getActiveWifiNetwork(context: Context): Network? {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return active
            }
        }
        @Suppress("DEPRECATION")
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net)
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return net
            }
        }
        return null
    }

    fun captureCurrentWifiFingerprint(context: Context, specificNetwork: Network? = null): WifiNetworkFingerprint? {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wifiNet = specificNetwork ?: getActiveWifiNetwork(appContext) ?: return null
        val caps = cm.getNetworkCapabilities(wifiNet) ?: return null
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null

        val lp = cm.getLinkProperties(wifiNet) ?: return WifiNetworkFingerprint(
            networkHandle = wifiNet.networkHandle,
            ipv6Gateway = null,
            ipv4Gateway = null,
            ipv4Subnet = null,
            localIpv4 = null
        )
        return extractFromLinkProperties(wifiNet.networkHandle, lp)
    }

    fun extractFromLinkProperties(networkHandle: Long, lp: LinkProperties): WifiNetworkFingerprint {
        var ipv6Gw: String? = null
        var ipv4Gw: String? = null

        for (route in lp.routes) {
            val gw = route.gateway ?: continue
            when (gw) {
                is Inet6Address -> {
                    // 優先取 Link-Local 預設閘道 (fe80::...)，其通常由小黑龜硬體 MAC (EUI-64) 衍生且跨重開機固定不變
                    if (gw.isLinkLocalAddress && (route.isDefaultRoute || ipv6Gw == null)) {
                        val canonical = canonicalizeIpv6(gw)
                        if (canonical != null && canonical != "::") {
                            ipv6Gw = canonical
                        }
                    }
                }
                is Inet4Address -> {
                    val host = gw.hostAddress
                    if (!host.isNullOrBlank() && host != "0.0.0.0" && (route.isDefaultRoute || ipv4Gw == null)) {
                        ipv4Gw = host
                    }
                }
            }
        }

        var localIpv4: String? = null
        var ipv4Subnet: String? = null
        for (linkAddr in lp.linkAddresses) {
            val addr = linkAddr.address
            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                localIpv4 = addr.hostAddress
                ipv4Subnet = computeIpv4SubnetCidr(addr.address, linkAddr.prefixLength)
                break
            }
        }

        return WifiNetworkFingerprint(
            networkHandle = networkHandle,
            ipv6Gateway = ipv6Gw,
            ipv4Gateway = ipv4Gw,
            ipv4Subnet = ipv4Subnet,
            localIpv4 = localIpv4
        )
    }

    /**
     * 去除 %wlan0 等介面 scope 後轉為標準小寫 IPv6 字串，確保跨連線/重開機比對一致。
     */
    fun canonicalizeIpv6(addr: Inet6Address): String? {
        return try {
            val pure = InetAddress.getByAddress(addr.address)
            pure.hostAddress?.substringBefore('%')?.trim()?.lowercase()
        } catch (_: Exception) {
            addr.hostAddress?.substringBefore('%')?.trim()?.lowercase()
        }
    }

    fun computeIpv4SubnetCidr(rawBytes: ByteArray, prefixLength: Int): String? {
        if (rawBytes.size != 4 || prefixLength !in 1..32) return null
        val mask = if (prefixLength == 32) -1 else (-1 shl (32 - prefixLength))
        val ipInt = ((rawBytes[0].toInt() and 0xFF) shl 24) or
            ((rawBytes[1].toInt() and 0xFF) shl 16) or
            ((rawBytes[2].toInt() and 0xFF) shl 8) or
            (rawBytes[3].toInt() and 0xFF)
        val netInt = ipInt and mask
        val b0 = (netInt ushr 24) and 0xFF
        val b1 = (netInt ushr 16) and 0xFF
        val b2 = (netInt ushr 8) and 0xFF
        val b3 = netInt and 0xFF
        return "$b0.$b1.$b2.$b3/$prefixLength"
    }

    /**
     * 免開 GPS 的 IPv4 網段與閘道前置過濾：用於在無 IPv6 時擋掉 90% 外部不同網段 Wi-Fi，避免觸發借開定位。
     */
    fun passesIpv4PreFilter(
        currentIpv4Gateway: String?,
        currentIpv4Subnet: String?,
        targetIpv4Gateway: String,
        targetIpv4Subnet: String
    ): Boolean {
        if (targetIpv4Gateway.isNotBlank()) {
            if (currentIpv4Gateway.isNullOrBlank()) return false
            if (currentIpv4Gateway != targetIpv4Gateway) return false
        }
        if (targetIpv4Subnet.isNotBlank()) {
            if (currentIpv4Subnet.isNullOrBlank()) return false
            if (currentIpv4Subnet != targetIpv4Subnet) return false
        }
        return true
    }
}
