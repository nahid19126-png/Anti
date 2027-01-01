package com.example.shortcut

import android.os.Build

/**
 * Infinix-only OEM gate for Action/One-Tap Button shortcut testing.
 * Allows execution only when Build.MANUFACTURER or Build.BRAND matches "infinix"
 * (case-insensitive, including Infinix Mobility Limited); blocks all other OEMs safely.
 */
object InfinixOnlyGate {
    private const val OEM_TOKEN = "infinix"

    fun isInfinixDevice(
        manufacturer: String? = Build.MANUFACTURER,
        brand: String? = Build.BRAND
    ): Boolean {
        val m = manufacturer?.trim().orEmpty()
        val b = brand?.trim().orEmpty()
        return m.contains(OEM_TOKEN, ignoreCase = true) ||
            b.contains(OEM_TOKEN, ignoreCase = true)
    }

    fun allowOrBlock(onBlocked: () -> Unit = {}): Boolean {
        return try {
            if (isInfinixDevice()) {
                true
            } else {
                onBlocked()
                false
            }
        } catch (_: Exception) {
            onBlocked()
            false
        }
    }
}
