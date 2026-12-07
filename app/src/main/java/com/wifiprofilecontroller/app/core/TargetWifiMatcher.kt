package com.wifiprofilecontroller.app.core

import android.content.Context
import com.wifiprofilecontroller.app.data.PrefsManager
import com.wifiprofilecontroller.app.util.LocationPeekHelper
import com.wifiprofilecontroller.app.util.NetworkFingerprintHelper
import com.wifiprofilecontroller.app.util.SsidHelper
import com.wifiprofilecontroller.app.util.WifiNetworkFingerprint

enum class WifiMatchSource {
    DISCONNECTED,
    NOT_CONFIGURED,
    MATCHED_IPV6_FINGERPRINT,
    MATCHED_SSID,
    PENDING_HANDSHAKE_OR_PEEK,
    REJECTED_IPV6_MISMATCH,
    REJECTED_IPV4_PREFILTER,
    REJECTED_SSID_MISMATCH,
    UNIDENTIFIED_LOCATION_OFF
}

data class WifiEvaluationSnapshot(
    val source: WifiMatchSource,
    val currentSsid: String?,
    val fingerprint: WifiNetworkFingerprint?
) {
    val isConnectedToTarget: Boolean
        get() = source == WifiMatchSource.MATCHED_IPV6_FINGERPRINT ||
            source == WifiMatchSource.MATCHED_SSID

    val isPendingAsyncResolution: Boolean
        get() = source == WifiMatchSource.PENDING_HANDSHAKE_OR_PEEK
}

object TargetWifiMatcher {

    /**
     * 多層免開 GPS 目標 Wi-Fi 辨識流程：
     * 1. 若已綁定 IPv6 閘道指紋 (fe80::...) -> 直接比對指紋，命中或排除皆 100% 零開 GPS。
     * 2. 若目前已有 SSID（同一連線快取或系統定位剛好開啟）-> 直接比對 SSID，零開 GPS。
     * 3. 若無 IPv6 指紋且無快取 SSID -> 先執行免開 GPS 的 IPv4 閘道/網段前置過濾：
     *    - 不符者直接排除（零開 GPS，擋掉外部 90% Wi-Fi）。
     *    - 吻合者且使用者開啟 allowTempLocationPeek 開關時，單次連線非同步借開定位 ~0.5 秒讀完 SSID 即關並快取。
     */
    fun evaluate(context: Context, allowTriggerAsyncPeek: Boolean): WifiEvaluationSnapshot {
        val appContext = context.applicationContext
        val prefs = PrefsManager(appContext)
        val wifiNet = NetworkFingerprintHelper.getActiveWifiNetwork(appContext)
            ?: return WifiEvaluationSnapshot(WifiMatchSource.DISCONNECTED, null, null)

        val fingerprint = NetworkFingerprintHelper.captureCurrentWifiFingerprint(appContext, wifiNet)
        val currentSsid = SsidHelper.resolveCurrentSsid(appContext)

        if (!prefs.hasTargetConfigured()) {
            return WifiEvaluationSnapshot(WifiMatchSource.NOT_CONFIGURED, currentSsid, fingerprint)
        }

        val targetIpv6 = prefs.targetIpv6Gateway
        val targetSsid = prefs.targetSsid

        // 第一層：IPv6 唯一硬體級閘道指紋（100% 零開 GPS）
        if (targetIpv6.isNotBlank()) {
            val currentIpv6 = fingerprint?.ipv6Gateway
            if (!currentIpv6.isNullOrBlank() && currentIpv6 == targetIpv6) {
                return WifiEvaluationSnapshot(
                    source = WifiMatchSource.MATCHED_IPV6_FINGERPRINT,
                    currentSsid = currentSsid,
                    fingerprint = fingerprint
                )
            }
            // 若使用者剛好自己開著系統定位且 SSID 已讀到，也可直接輔助判定；否則絕不觸發借開定位
            if (targetSsid.isNotBlank() && currentSsid != null) {
                val src = if (currentSsid == targetSsid) {
                    WifiMatchSource.MATCHED_SSID
                } else {
                    WifiMatchSource.REJECTED_SSID_MISMATCH
                }
                return WifiEvaluationSnapshot(src, currentSsid, fingerprint)
            }
            return WifiEvaluationSnapshot(
                source = WifiMatchSource.REJECTED_IPV6_MISMATCH,
                currentSsid = currentSsid,
                fingerprint = fingerprint
            )
        }

        // 第二層：直接比對已快取或系統定位開啟下讀到的 SSID（零開 GPS）
        if (targetSsid.isNotBlank() && currentSsid != null) {
            val src = if (currentSsid == targetSsid) {
                WifiMatchSource.MATCHED_SSID
            } else {
                WifiMatchSource.REJECTED_SSID_MISMATCH
            }
            return WifiEvaluationSnapshot(src, currentSsid, fingerprint)
        }

        // 第三層：無 IPv6 指紋且系統定位關閉 -> 先跑免開 GPS 的 IPv4 網段與閘道前置過濾
        if (fingerprint == null || !fingerprint.isReadyForEvaluation) {
            return WifiEvaluationSnapshot(
                source = WifiMatchSource.PENDING_HANDSHAKE_OR_PEEK,
                currentSsid = null,
                fingerprint = fingerprint
            )
        }

        val passesIpv4 = NetworkFingerprintHelper.passesIpv4PreFilter(
            currentIpv4Gateway = fingerprint.ipv4Gateway,
            currentIpv4Subnet = fingerprint.ipv4Subnet,
            targetIpv4Gateway = prefs.targetIpv4Gateway,
            targetIpv4Subnet = prefs.targetIpv4Subnet
        )
        if (!passesIpv4) {
            return WifiEvaluationSnapshot(
                source = WifiMatchSource.REJECTED_IPV4_PREFILTER,
                currentSsid = null,
                fingerprint = fingerprint
            )
        }

        // 通過 IPv4 前置過濾：若使用者允許且該次連線尚未嘗試過，觸發單次 ~0.5 秒瞬開定位讀取 SSID
        if (allowTriggerAsyncPeek &&
            prefs.allowTempLocationPeek &&
            !SsidHelper.hasAttemptedPeekForNetwork(fingerprint.networkHandle) &&
            LocationPeekHelper.canToggleLocation(appContext)
        ) {
            LocationPeekHelper.peekSsidAsyncIfNeeded(appContext, wifiNet)
            return WifiEvaluationSnapshot(
                source = WifiMatchSource.PENDING_HANDSHAKE_OR_PEEK,
                currentSsid = null,
                fingerprint = fingerprint
            )
        }

        return WifiEvaluationSnapshot(
            source = WifiMatchSource.UNIDENTIFIED_LOCATION_OFF,
            currentSsid = null,
            fingerprint = fingerprint
        )
    }
}
