package com.deepseek.fakeoff.compat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiuiCompatTest {
    @Test
    fun xiaomiFamilyBrandsAreDetected() {
        assertTrue(MiuiCompat.isMiuiIdentity("Xiaomi", "Xiaomi", "HyperOS", "OS3.0"))
        assertTrue(MiuiCompat.isMiuiIdentity("Xiaomi", "Redmi", "Xiaomi", "V816"))
        assertTrue(MiuiCompat.isMiuiIdentity("Xiaomi", "POCO", "Xiaomi", "V816"))
        assertTrue(MiuiCompat.isMiuiIdentity("unknown", "unknown", "MIUI 14", "TKQ1"))
    }

    @Test
    fun stockAndroidAndOtherBrandsAreNotMisidentified() {
        assertFalse(MiuiCompat.isMiuiIdentity("Google", "google", "sdk_gphone", "eng.test"))
        assertFalse(MiuiCompat.isMiuiIdentity("samsung", "samsung", "UP1A", "TP1A"))
        assertFalse(MiuiCompat.isMiuiIdentity(null, null, null, null))
    }
}
