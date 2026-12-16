package xendroid.compose.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrontendLaunchShortcutTest {

    @Test
    fun parseShortcut_parsesValidKeyValues() {
        val parsed = FrontendLaunch.parseShortcut(
            """
            path=/storage/emulated/0/XenDroid/content/0000000000000000/584108CF/000D0000/F9E1D2C3
            title_id=584108CF
            name=Castle Crashers
            """.trimIndent(),
        )
        assertEquals(
            FrontendLaunch.ShortcutTarget(
                path = "/storage/emulated/0/XenDroid/content/0000000000000000/584108CF/000D0000/F9E1D2C3",
                titleId = "584108CF",
                name = "Castle Crashers",
            ),
            parsed,
        )
    }

    @Test
    fun parseShortcut_handlesCommentsWhitespaceQuotesAndBom() {
        val text = "\uFEFF# Frontend launcher for XBLA\r\n" +
            "   \r\n" +
            "  # Another comment line  \r\n" +
            "  NAME = \"Scott Pilgrim vs. The World: The Game\" \r\n" +
            "  Title_Id = '58410A2C'  \r\n" +
            "  path = \"  /storage/emulated/0/Xbox 360/Scott Pilgrim #1/default.xex  \" \r\n"

        val parsed = FrontendLaunch.parseShortcut(text)
        assertNotNull(parsed)
        assertEquals("/storage/emulated/0/Xbox 360/Scott Pilgrim #1/default.xex", parsed!!.path)
        assertEquals("58410A2C", parsed.titleId)
        assertEquals("Scott Pilgrim vs. The World: The Game", parsed.name)
    }

    @Test
    fun parseShortcut_rejectsMissingOrBlankPath() {
        assertNull(FrontendLaunch.parseShortcut(""))
        assertNull(FrontendLaunch.parseShortcut("   \n# comment only\n"))
        assertNull(FrontendLaunch.parseShortcut("title_id=584108CF\nname=Castle Crashers\n"))
        assertNull(FrontendLaunch.parseShortcut("path=\ntitle_id=584108CF"))
        assertNull(FrontendLaunch.parseShortcut("path=   \ntitle_id=584108CF"))
        assertNull(FrontendLaunch.parseShortcut("path=\"   \""))
        assertNull(FrontendLaunch.parseShortcut("path=''\n"))
        assertNull(FrontendLaunch.parseShortcut("path=/sdcard/game.xex\u0000"))
    }

    @Test
    fun parseShortcut_rejectsNestedXendroidSelfReferences() {
        assertNull(FrontendLaunch.parseShortcut("path=/storage/emulated/0/ROMs/Other.xendroid"))
        assertNull(FrontendLaunch.parseShortcut("path=\"/storage/emulated/0/ROMs/Other.XENDROID\""))
        assertNull(FrontendLaunch.parseShortcut("path=file:///storage/emulated/0/ROMs/Other.xendroid"))
        assertNull(
            FrontendLaunch.parseShortcut(
                "path=content://com.android.externalstorage.documents/document/primary%3AROMs%2FOther.xendroid",
            ),
        )
        assertNull(
            FrontendLaunch.parseShortcut(
                "path=content://com.android.externalstorage.documents/document/primary%3AROMs%2FOther%2Exendroid",
            ),
        )
    }

    @Test
    fun formatShortcut_roundTripsCleanly() {
        val formatted = FrontendLaunch.formatShortcut(
            path = "/storage/emulated/0/XenDroid/content/0000000000000000/584111F7/000D0000/1234ABCD",
            titleId = "584111F7",
            name = "Minecraft: Xbox 360 Edition",
        )
        assertTrue(formatted.startsWith("#"))
        val parsed = FrontendLaunch.parseShortcut(formatted)
        assertEquals(
            FrontendLaunch.ShortcutTarget(
                path = "/storage/emulated/0/XenDroid/content/0000000000000000/584111F7/000D0000/1234ABCD",
                titleId = "584111F7",
                name = "Minecraft: Xbox 360 Edition",
            ),
            parsed,
        )

        val minimal = FrontendLaunch.formatShortcut(path = "/storage/emulated/0/Games/Halo3/default.xex")
        assertEquals(
            FrontendLaunch.ShortcutTarget(
                path = "/storage/emulated/0/Games/Halo3/default.xex",
                titleId = null,
                name = null,
            ),
            FrontendLaunch.parseShortcut(minimal),
        )

        assertEquals(
            "Halo 3 ODST.xendroid",
            FrontendLaunch.suggestShortcutFileName("Halo 3: ODST", "4D530877"),
        )
        assertEquals(
            "4D530877.xendroid",
            FrontendLaunch.suggestShortcutFileName(" / : * ? \" < > | ", "4D530877"),
        )
    }

    @Test
    fun resolveGamePath_resolvesTempShortcutPointingToTempXexAndRejectsLoops() {
        val dir = Files.createTempDirectory("xendroid-shortcut-test").toFile()
        try {
            val xex = File(dir, "default.xex").apply { writeText("XEX2") }
            val shortcut = File(dir, "Geometry Wars.xendroid").apply {
                writeText(
                    FrontendLaunch.formatShortcut(
                        path = xex.absolutePath,
                        titleId = "584107ED",
                        name = "Geometry Wars Evolved",
                    ),
                    Charsets.UTF_8,
                )
            }
            assertEquals(xex.absolutePath, FrontendLaunch.resolveGamePath(shortcut.absolutePath))
            assertEquals(xex.absolutePath, FrontendLaunch.resolveForHandOff(shortcut.absolutePath))

            // Case-insensitive .XENDROID extension and relative target path inside the same folder.
            val upperShortcut = File(dir, "Relative.XENDROID").apply {
                writeText("path=default.xex\ntitle_id=584107ED\n", Charsets.UTF_8)
            }
            assertEquals(xex.absolutePath, FrontendLaunch.resolveGamePath(upperShortcut.absolutePath))

            // Nested .xendroid chain on disk must fail safely with null (no recursion / loop).
            val nested = File(dir, "Nested.xendroid").apply {
                writeText("path=${shortcut.absolutePath}\n", Charsets.UTF_8)
            }
            assertNull(FrontendLaunch.resolveGamePath(nested.absolutePath))
            assertNull(FrontendLaunch.resolveForHandOff(nested.absolutePath))

            // Missing or malformed .xendroid returns null rather than passing the .xendroid path to the core.
            assertNull(FrontendLaunch.resolveGamePath(File(dir, "Missing.xendroid").absolutePath))
            val invalid = File(dir, "Broken.xendroid").apply { writeText("# empty shortcut\n", Charsets.UTF_8) }
            assertNull(FrontendLaunch.resolveGamePath(invalid.absolutePath))
        } finally {
            dir.deleteRecursively()
        }
    }
}
