package xendroid.compose.patches

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parseAndSerializeRoundTripPreservesCommentsAndExtraFields() {
        val rawToml = """
            # Title header comment
            title_name = "Halo 3"
            title_id = "4D5307E6"

            [[plugin]]
            name = "FOV Mod"
            file = "fov_mod.xex"
            hash = "19EB90F06A070ED6" # default.xex
            desc = "Widens field of view"
            is_enabled = false
        """.trimIndent()

        val tomlFile = File(tempFolder.root, "plugins/4D5307E6/plugins.toml")
        val parsed = PluginManager.parseToml(rawToml, "4D5307E6", tomlFile)

        assertEquals("4D5307E6", parsed.titleId)
        assertEquals("Halo 3", parsed.titleName)
        assertEquals(1, parsed.entries.size)
        assertEquals("FOV Mod", parsed.entries[0].name)
        assertEquals("fov_mod.xex", parsed.entries[0].file)
        assertEquals("19EB90F06A070ED6", parsed.entries[0].hash)
        assertFalse(parsed.entries[0].isEnabled)

        val serialized = PluginManager.serializeToml(parsed, rawToml)
        assertTrue(serialized.contains("# Title header comment"))
        assertTrue(serialized.contains("desc = \"Widens field of view\""))
        assertTrue(serialized.contains("# default.xex"))

        val reparsed = PluginManager.parseToml(serialized, "4D5307E6", tomlFile)
        assertEquals(parsed.entries, reparsed.entries)
    }

    @Test
    fun normalizesBackslashesToForwardSlashes() {
        val rawToml = """
            title_name = "Test Game"
            title_id = "12345678"

            [[plugin]]
            name = "Trainer"
            file = "sub\\dir\\trainer.xex"
            is_enabled = true
        """.trimIndent()

        val tomlFile = File(tempFolder.root, "plugins.toml")
        val parsed = PluginManager.parseToml(rawToml, "12345678", tomlFile)
        assertEquals("sub/dir/trainer.xex", parsed.entries[0].file)

        val serialized = PluginManager.serializeToml(parsed, rawToml)
        assertTrue(serialized.contains("file = \"sub/dir/trainer.xex\""))
        assertFalse(serialized.contains("\\\\"))
    }

    @Test
    fun toggleUpdatesEnabledStateOnDisk() {
        val storageRoot = tempFolder.root
        val titleDir = File(storageRoot, "plugins/4D5307E6").apply { mkdirs() }
        File(titleDir, "trainer.xex").writeBytes(byteArrayOf(1, 2, 3))
        File(titleDir, "plugins.toml").writeText(
            """
            title_name = "Halo 3"
            title_id = "4D5307E6"

            [[plugin]]
            name = "Trainer"
            file = "trainer.xex"
            is_enabled = false
            """.trimIndent(),
        )

        val loaded = PluginManager.load(storageRoot, "4d5307e6")
        assertEquals(1, loaded.entries.size)
        assertTrue(loaded.entries[0].fileExists)
        assertFalse(loaded.entries[0].isEnabled)

        val toggled = PluginManager.toggle(storageRoot, "4D5307E6", loaded.entries[0], true)
        assertTrue(toggled.entries[0].isEnabled)

        val reloaded = PluginManager.load(storageRoot, "4D5307E6")
        assertTrue(reloaded.entries[0].isEnabled)
    }

    @Test
    fun importXexAutoCreatesEntryAndFile() {
        val storageRoot = tempFolder.root
        val payload = byteArrayOf(0x58, 0x45, 0x58, 0x32) // "XEX2"

        val state = PluginManager.importXex(
            storageRoot = storageRoot,
            titleId = "4d5307e6",
            gameName = "Halo 3",
            fileName = "my_trainer.xex",
            inputStream = ByteArrayInputStream(payload),
        )

        assertEquals(1, state.entries.size)
        val entry = state.entries[0]
        assertEquals("my_trainer", entry.name)
        assertEquals("my_trainer.xex", entry.file)
        assertTrue(entry.isEnabled)
        assertTrue(entry.fileExists)

        val xexFile = File(storageRoot, "plugins/4D5307E6/my_trainer.xex")
        assertTrue(xexFile.isFile)
        assertEquals(4, xexFile.readBytes().size)
    }

    @Test
    fun importZipExtractsValidBundleAndMergesEntries() {
        val storageRoot = tempFolder.root
        val zipBytes = buildZip(
            "plugins.toml" to """
                title_name = "Halo 3"
                title_id = "4D5307E6"

                [[plugin]]
                name = "HUD Toggle"
                file = "hud\\toggle.xex"
                is_enabled = true
            """.trimIndent().toByteArray(),
            "hud/toggle.xex" to byteArrayOf(1, 2, 3, 4),
            "extra_trainer.xex" to byteArrayOf(5, 6, 7, 8),
        )

        val state = PluginManager.importZip(
            storageRoot = storageRoot,
            titleId = "4D5307E6",
            gameName = "Halo 3",
            inputStream = ByteArrayInputStream(zipBytes),
        )

        assertEquals(2, state.entries.size)
        assertEquals("HUD Toggle", state.entries[0].name)
        assertEquals("hud/toggle.xex", state.entries[0].file)
        assertTrue(state.entries[0].fileExists)
        assertEquals("extra_trainer", state.entries[1].name)
        assertEquals("extra_trainer.xex", state.entries[1].file)
        assertTrue(state.entries[1].fileExists)
    }

    @Test
    fun importZipRejectsZipSlipWithoutWritingOutsideTargetDir() {
        val storageRoot = tempFolder.root
        val evilOutsideFile = File(storageRoot, "plugins/evil.xex")
        assertFalse(evilOutsideFile.exists())

        val zipBytes = buildZip(
            "../evil.xex" to byteArrayOf(0xDE.toByte(), 0xAD.toByte()),
        )

        try {
            PluginManager.importZip(
                storageRoot = storageRoot,
                titleId = "4D5307E6",
                gameName = "Halo 3",
                inputStream = ByteArrayInputStream(zipBytes),
            )
            fail("Expected SecurityException for Zip Slip entry")
        } catch (_: SecurityException) {
            // Expected
        }

        assertFalse(evilOutsideFile.exists())
        assertFalse(File(storageRoot, "evil.xex").exists())
    }

    @Test
    fun deleteRemovesEntryAndXexFile() {
        val storageRoot = tempFolder.root
        val state = PluginManager.importXex(
            storageRoot = storageRoot,
            titleId = "4D5307E6",
            gameName = "Halo 3",
            fileName = "temp.xex",
            inputStream = ByteArrayInputStream(byteArrayOf(1, 2, 3)),
        )
        val xexFile = File(storageRoot, "plugins/4D5307E6/temp.xex")
        assertTrue(xexFile.isFile)

        val afterDelete = PluginManager.delete(storageRoot, "4D5307E6", state.entries[0])
        assertTrue(afterDelete.entries.isEmpty())
        assertFalse(xexFile.exists())
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
