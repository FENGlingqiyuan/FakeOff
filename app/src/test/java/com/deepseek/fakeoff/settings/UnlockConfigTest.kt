package com.deepseek.fakeoff.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockConfigTest {
    @Test
    fun defaultsProvideTwoIndependentWaysOut() {
        val config = UnlockConfig()
        assertTrue(config.volumeBoth)
        assertTrue(config.taps)
        assertEquals(5, config.tapCount)
        assertTrue(config.hasAnyMethod)
    }

    @Test
    fun disablingEveryRuleLeavesNoMethod() {
        val config = UnlockConfig(
            volumeUp = false,
            volumeDown = false,
            volumeBoth = false,
            charging = false,
            taps = false,
            tapCount = 5,
        )
        assertFalse(config.hasAnyMethod)
        assertTrue(config.parts().isEmpty())
    }

    @Test
    fun chargingAloneIsAValidWayOut() {
        val config = UnlockConfig(volumeBoth = false, taps = false, charging = true)
        assertTrue(config.hasAnyMethod)
        assertEquals(listOf(UnlockPart.CHARGING), config.parts())
    }

    @Test
    fun sanitizeClampsTapCount() {
        val config = UnlockConfig(tapCount = 99).sanitized()
        assertEquals(UnlockConfig.MAX_TAPS, config.tapCount)
        assertEquals(
            UnlockConfig.MIN_TAPS,
            UnlockConfig(tapCount = 0).sanitized().tapCount,
        )
    }

    @Test
    fun partsListsEveryEnabledRuleInDisplayOrder() {
        val config = UnlockConfig(
            volumeUp = true,
            volumeDown = false,
            volumeBoth = true,
            charging = true,
            taps = true,
            tapCount = 3,
        )
        assertEquals(
            listOf(
                UnlockPart.VOLUME_UP,
                UnlockPart.VOLUME_BOTH,
                UnlockPart.CHARGING,
                UnlockPart.TAPS,
            ),
            config.parts(),
        )
    }
}
