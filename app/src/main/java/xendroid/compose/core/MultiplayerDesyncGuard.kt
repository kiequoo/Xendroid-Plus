package xendroid.compose.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xendroid.compose.data.Game
import xendroid.compose.patches.AssetPatchAssets
import xendroid.compose.patches.PatchFile
import xendroid.compose.patches.PatchPaths
import xendroid.compose.patches.PatchStore
import xendroid.compose.patches.PluginManager
import xendroid.compose.settings.ConfigStore
import java.io.File

/**
 * Analyzes a [Game] before multiplayer launch to flag common desync or anti-cheat triggers:
 * - Enabled 60 FPS / framerate / unlock / cheat / speed / fov patches
 * - Enabled XEX plugins when `General|allow_plugins` is true
 * - Title ID / Media ID and installed Title Update (TU) state
 */
object MultiplayerDesyncGuard {

    data class DesyncReport(
        val titleId: String,
        val mediaId: String?,
        val flaggedPatches: List<String>,
        val activePluginCount: Int,
        val allowPlugins: Boolean,
        val installedTuVersions: List<String>,
        val applyTitleUpdate: Boolean,
        val allowIncompatibleTu: Boolean,
    ) {
        val hasPatchWarning: Boolean get() = flaggedPatches.isNotEmpty()
        val hasPluginWarning: Boolean get() = allowPlugins && activePluginCount > 0
        val hasWarnings: Boolean get() = hasPatchWarning || hasPluginWarning
        val isReady: Boolean get() = !hasWarnings
    }

    private val DESYNC_KEYWORDS = listOf(
        "60 fps",
        "60fps",
        "fps",
        "framerate",
        "unlock",
        "cheat",
        "god",
        "infinite",
        "speed",
        "fov",
    )

    internal fun isDesyncPronePatchName(name: String, desc: String? = null): Boolean {
        val hay = buildString {
            append(name.lowercase())
            if (!desc.isNullOrBlank()) {
                append(' ')
                append(desc.lowercase())
            }
        }
        return DESYNC_KEYWORDS.any { kw -> hay.contains(kw) }
    }

    /** Pure evaluation suitable for JVM unit tests without Android Context. */
    fun evaluate(
        titleId: String,
        mediaId: String?,
        patchFiles: List<PatchFile>,
        activePluginCount: Int,
        allowPlugins: Boolean,
        installedTuVersions: List<String>,
        applyTitleUpdate: Boolean,
        allowIncompatibleTu: Boolean,
    ): DesyncReport {
        val flagged = patchFiles.flatMap { file ->
            file.entries
                .filter { it.isEnabled && isDesyncPronePatchName(it.name, it.desc) }
                .map { it.name }
        }.distinct()
        return DesyncReport(
            titleId = titleId.uppercase(),
            mediaId = mediaId?.uppercase()?.takeIf { it.isNotBlank() },
            flaggedPatches = flagged,
            activePluginCount = activePluginCount,
            allowPlugins = allowPlugins,
            installedTuVersions = installedTuVersions,
            applyTitleUpdate = applyTitleUpdate,
            allowIncompatibleTu = allowIncompatibleTu,
        )
    }

    suspend fun inspect(context: Context, game: Game): DesyncReport? = withContext(Dispatchers.IO) {
        val titleId = SystemLink.normalizeTitleId(game.titleId) ?: return@withContext null
        val appContext = context.applicationContext

        val patchFiles = runCatching {
            PatchStore(AssetPatchAssets(appContext), PatchPaths.patchesDir()).patchesForTitle(titleId)
        }.getOrDefault(emptyList())

        var allowPlugins = false
        var applyTu = true
        var allowIncompatibleTu = true
        runCatching {
            val handle = ConfigStore(appContext).openLiveSnapshot()
            try {
                allowPlugins = handle.getBool("General", "allow_plugins", false)
                applyTu = handle.getBool("Kernel", "apply_title_update", true)
                allowIncompatibleTu = handle.getBool("Kernel", "allow_incompatible_title_update", true)
            } finally {
                handle.closeDiscard()
            }
        }

        val activePlugins = runCatching {
            PluginManager.load(titleId = titleId).entries.count { it.isEnabled }
        }.getOrDefault(0)

        val tuVersions = runCatching {
            val root = ContentPaths.contentRoot().absolutePath
            val items = EmulatorRuntime.emulator?.list_content(root, titleId, ContentPaths.TU_CONTENT_TYPE).orEmpty()
            val tuDir = ContentPaths.contentDir(titleId, ContentPaths.TU_CONTENT_TYPE)
            items.mapNotNull { item ->
                ContentVersion.ofInstalled(File(tuDir, item.pkgDir))
                    ?: item.displayName?.takeIf { it.isNotBlank() }
                    ?: item.pkgDir
            }
        }.getOrDefault(emptyList())

        evaluate(
            titleId = titleId,
            mediaId = game.mediaId,
            patchFiles = patchFiles,
            activePluginCount = activePlugins,
            allowPlugins = allowPlugins,
            installedTuVersions = tuVersions,
            applyTitleUpdate = applyTu,
            allowIncompatibleTu = allowIncompatibleTu,
        )
    }
}
