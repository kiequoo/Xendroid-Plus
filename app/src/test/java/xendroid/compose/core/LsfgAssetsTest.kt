package xendroid.compose.core

import org.junit.Assert.assertTrue
import org.junit.Test

class LsfgAssetsTest {
    @Test
    fun formatBuildErrorMapsKnownDllStatusesToClearMessages() {
        assertTrue(LsfgAssets.formatBuildError(1).contains("not found"))
        assertTrue(LsfgAssets.formatBuildError(2).contains(">64 MB"))
        assertTrue(LsfgAssets.formatBuildError(3).contains("PE DLL"))
        assertTrue(LsfgAssets.formatBuildError(4).contains("Incompatible Lossless.dll"))
        assertTrue(LsfgAssets.formatBuildError(5).contains("translation"))
        assertTrue(LsfgAssets.formatBuildError(6).contains("cache"))
        assertTrue(LsfgAssets.formatBuildError(99).contains("status 99"))
    }
}
