package com.wifiprofilecontroller.app

import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.util.NetworkFingerprintHelper
import com.wifiprofilecontroller.app.util.PhoneNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet6Address
import java.net.InetAddress

class PhoneAndTimeLogicTest {

    @Test
    fun taiwanPhoneNormalizationMatchesAllFormats() {
        val whitelist = listOf("0912-345-678", "(02) 2345-6789")

        assertEquals("912345678", PhoneNormalizer.normalizeKey("0912-345-678"))
        assertEquals("912345678", PhoneNormalizer.normalizeKey("+886 912 345 678"))
        assertEquals("912345678", PhoneNormalizer.normalizeKey("+886-912-345-678"))
        assertEquals("912345678", PhoneNormalizer.normalizeKey("886912345678"))

        assertTrue(PhoneNormalizer.isVipMatch("+886912345678", whitelist))
        assertTrue(PhoneNormalizer.isVipMatch("0912 345 678", whitelist))
        assertTrue(PhoneNormalizer.isVipMatch("+886-2-2345-6789", whitelist))
        assertFalse(PhoneNormalizer.isVipMatch("0988-111-222", whitelist))
    }

    @Test
    fun crossMidnightAndSameDayWindowsEvaluateAccurately() {
        val dayStart = 7 * 60 + 20    // 07:20
        val nightStart = 22 * 60 + 30 // 22:30

        // 22:30 ~ 隔日 07:19 為夜間震動
        assertTrue(ProfileController.isInTimeWindow(22 * 60 + 30, nightStart, dayStart))
        assertTrue(ProfileController.isInTimeWindow(23 * 60 + 59, nightStart, dayStart))
        assertTrue(ProfileController.isInTimeWindow(0, nightStart, dayStart))
        assertTrue(ProfileController.isInTimeWindow(7 * 60 + 19, nightStart, dayStart))

        // 07:20 ~ 22:29 為日間響鈴
        assertFalse(ProfileController.isInTimeWindow(7 * 60 + 20, nightStart, dayStart))
        assertFalse(ProfileController.isInTimeWindow(15 * 60, nightStart, dayStart))
        assertFalse(ProfileController.isInTimeWindow(22 * 60 + 29, nightStart, dayStart))

        // 凌晨省電 02:00 ~ 06:59
        val saverStart = 2 * 60
        val saverEnd = 7 * 60
        assertFalse(ProfileController.isInTimeWindow(1 * 60 + 59, saverStart, saverEnd))
        assertTrue(ProfileController.isInTimeWindow(2 * 60, saverStart, saverEnd))
        assertTrue(ProfileController.isInTimeWindow(6 * 60 + 59, saverStart, saverEnd))
        assertFalse(ProfileController.isInTimeWindow(7 * 60, saverStart, saverEnd))
    }

    @Test
    fun ipv4SubnetAndIpv6FingerprintHelpersAreConsistent() {
        val ipBytes = InetAddress.getByName("192.168.1.137").address
        assertEquals("192.168.1.0/24", NetworkFingerprintHelper.computeIpv4SubnetCidr(ipBytes, 24))

        val corpBytes = InetAddress.getByName("10.24.88.19").address
        assertEquals("10.24.0.0/16", NetworkFingerprintHelper.computeIpv4SubnetCidr(corpBytes, 16))

        // IPv6 Link-Local gateway canonicalization across different interface scope IDs
        val rawV6 = InetAddress.getByName("FE80::1234:56FF:FE78:9ABC").address
        val scoped1 = Inet6Address.getByAddress(null, rawV6, 25)
        val scoped2 = Inet6Address.getByAddress(null, rawV6, 41)
        assertEquals(
            NetworkFingerprintHelper.canonicalizeIpv6(scoped1),
            NetworkFingerprintHelper.canonicalizeIpv6(scoped2)
        )

        // IPv4 Pre-Filter blocks non-home subnets without touching GPS
        assertTrue(
            NetworkFingerprintHelper.passesIpv4PreFilter(
                currentIpv4Gateway = "192.168.1.1",
                currentIpv4Subnet = "192.168.1.0/24",
                targetIpv4Gateway = "192.168.1.1",
                targetIpv4Subnet = "192.168.1.0/24"
            )
        )
        assertFalse(
            NetworkFingerprintHelper.passesIpv4PreFilter(
                currentIpv4Gateway = "10.0.0.1",
                currentIpv4Subnet = "10.0.0.0/24",
                targetIpv4Gateway = "192.168.1.1",
                targetIpv4Subnet = "192.168.1.0/24"
            )
        )
    }
}
