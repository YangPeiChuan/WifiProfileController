package com.wifiprofilecontroller.app

import com.wifiprofilecontroller.app.core.ProfileController
import com.wifiprofilecontroller.app.util.PhoneNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
