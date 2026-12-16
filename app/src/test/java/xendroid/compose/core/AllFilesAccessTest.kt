package xendroid.compose.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllFilesAccessTest {

    @Test fun isSupportedForSdk_requires_api_29_or_newer() {
        assertFalse(AllFilesAccess.isSupportedForSdk(28))
        assertTrue(AllFilesAccess.isSupportedForSdk(29))
        assertTrue(AllFilesAccess.isSupportedForSdk(30))
    }

    @Test fun usesLegacyStoragePermissions_only_below_api_30() {
        assertTrue(AllFilesAccess.usesLegacyStoragePermissions(29))
        assertFalse(AllFilesAccess.usesLegacyStoragePermissions(30))
    }
}
