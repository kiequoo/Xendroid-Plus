package xendroid.compose.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xendroid.compose.data.KnownTitle
import xendroid.compose.data.MissingTitle
import xendroid.compose.data.MissingTitles
import xendroid.compose.data.TitleRegistry
import java.io.File

/** Regression tests for large missing-games lists and safe LazyColumn keys. */
class MissingGamesScreenTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun missingItemKeyRemainsUniqueForLargeAndDuplicateLists() {
        val titles = (0 until 240).map { i ->
            MissingTitle(
                titleId = if (i % 40 == 0) "4D5309C9" else "%08X".format(0x4D530000 + i),
                name = if (i % 50 == 0) "" else "Game $i",
                lastPath = if (i % 30 == 0) "" else "/games/Game_$i.zar",
                reason = MissingTitles.Reason.entries[i % MissingTitles.Reason.entries.size],
            )
        }
        val keys = titles.mapIndexed { index, title -> missingItemKey(index, title) }
        assertEquals(240, keys.size)
        assertEquals(240, keys.toSet().size)
    }

    @Test
    fun largeMissingLibraryPreservesAllReasonsAndHideState() {
        val known = (0 until 210).map { i ->
            val id = "%08X".format(0x4D531000 + i)
            val path = when (i % 3) {
                0 -> "/games/gone_$i.iso"
                1 -> "/sd/away_$i.zar"
                else -> "/outside/extra_$i.xex"
            }
            KnownTitle(id, "Title $i", path, lastSeenAt = i.toLong())
        }
        val present = setOf("4D531000", "4D531001", "4D531002")
        val missing = MissingTitles.find(
            known = known,
            played = mapOf("4D539999" to "/games/Legacy Game.iso"),
            present = present,
            roots = listOf("/games", "/sd"),
            unavailableRoots = listOf("/sd"),
            exists = { it.startsWith("/outside/") },
        )

        assertEquals(208, missing.size)
        assertTrue(missing.any { it.reason == MissingTitles.Reason.FILE_GONE })
        assertTrue(missing.any { it.reason == MissingTitles.Reason.FOLDER_AWAY })
        assertTrue(missing.any { it.reason == MissingTitles.Reason.OUTSIDE_FOLDERS })

        val registry = TitleRegistry(File(temp.root, "library"))
        registry.hide(missing.first())
        val mergedKnown = (known.associateBy { it.titleId } + registry.all().associateBy { it.titleId }).values.toList()
        val afterHide = MissingTitles.find(
            known = mergedKnown,
            played = mapOf("4D539999" to "/games/Legacy Game.iso"),
            present = present,
            roots = listOf("/games", "/sd"),
            unavailableRoots = listOf("/sd"),
            exists = { it.startsWith("/outside/") },
        )
        assertEquals(207, afterHide.size)
    }

    @Test
    fun missingGamesScreenUsesLazyColumnAndXdBlocksAvoidsFoundationGenericBorderBitmap() {
        val screenFile = locateProjectFile("app/src/main/java/xendroid/compose/ui/library/MissingGamesScreen.kt")
        val screenSource = screenFile.readText()
        assertTrue(screenSource.contains("scroll = false"))
        assertTrue(screenSource.contains("LazyColumn"))
        assertTrue(screenSource.contains("itemsIndexed(missing, key = ::missingItemKey)"))

        val blocksFile = locateProjectFile("app/src/main/java/xendroid/compose/ui/design/XdBlocks.kt")
        val blocksSource = blocksFile.readText()
        assertFalse(blocksSource.contains(".border("))
        assertTrue(blocksSource.contains("outlineBorder("))
    }

    private fun locateProjectFile(relative: String): File {
        var dir: File? = File(".").canonicalFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        error("Could not locate $relative from ${File(".").canonicalPath}")
    }
}
