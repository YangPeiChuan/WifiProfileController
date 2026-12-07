package com.wifiprofilecontroller.app.util

object PhoneNormalizer {

    /**
     * 移除空白、'-'、'('、')'，並將台灣門號 +886 / 886 / 09 統一正規化後取末 9 碼。
     * 若為市話或短碼（不足 9 碼但 >= 6 碼），則移除開頭 0 後比對完整數字。
     */
    fun normalizeKey(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var cleaned = raw.trim().replace(Regex("[\\s\\-()]"), "")

        cleaned = when {
            cleaned.startsWith("+886") -> cleaned.removePrefix("+886")
            cleaned.startsWith("886") && cleaned.count { it.isDigit() } >= 11 -> cleaned.removePrefix("886")
            cleaned.startsWith("0") -> cleaned.removePrefix("0")
            else -> cleaned
        }

        val digitsOnly = cleaned.filter { it.isDigit() }
        if (digitsOnly.length < 6) return ""
        return if (digitsOnly.length >= 9) {
            digitsOnly.takeLast(9)
        } else {
            digitsOnly
        }
    }

    fun isVipMatch(incomingNumber: String?, whitelist: Collection<String>): Boolean {
        val incomingKey = normalizeKey(incomingNumber)
        if (incomingKey.isEmpty()) return false
        return whitelist.any { entry ->
            val entryKey = normalizeKey(entry)
            entryKey.isNotEmpty() && entryKey == incomingKey
        }
    }
}
