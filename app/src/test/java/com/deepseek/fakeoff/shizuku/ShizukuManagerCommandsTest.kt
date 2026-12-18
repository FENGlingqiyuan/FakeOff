package com.deepseek.fakeoff.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuManagerCommandsTest {
    @Test
    fun dpmBinaryIsTriedBeforeCmdFallback() {
        val commands = ShizukuManager.deviceOwnerProvisionCommands(
            "com.deepseek.fakeoff/.admin.FakeOffAdminReceiver",
        )
        assertEquals(5, commands.size)
        assertTrue(commands[0].startsWith("dpm set-device-owner "))
        assertTrue(commands[1].startsWith("dpm set-device-owner --user 0 "))
        assertTrue(commands[2].startsWith("cmd device_policy set-device-owner --user 0 "))
        assertTrue(commands.all { it.endsWith("com.deepseek.fakeoff/.admin.FakeOffAdminReceiver") })
    }
}
