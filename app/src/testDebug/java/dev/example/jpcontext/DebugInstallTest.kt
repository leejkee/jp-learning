package dev.example.jpcontext

import org.junit.Assert.assertEquals
import org.junit.Test

class DebugInstallTest {
    @Test fun debugApkUsesIsolatedPackage() {
        assertEquals("dev.example.jpcontext.debug", BuildConfig.APPLICATION_ID)
    }
}
