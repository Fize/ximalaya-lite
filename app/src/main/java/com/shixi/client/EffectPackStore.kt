package com.shixi.client

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File

/**
 * Owns the bundled sound-effect packs. They ship as assets and are unpacked once into the same
 * layout the original client uses: `files/sound_effect/un_zip_se_{id}__{version}/{pack}/effect.json`.
 */
object EffectPackStore {
    /** effectId -> version, mirroring the server's `effectVersion` for the bundled packs. */
    private val BUNDLED = linkedMapOf(
        2 to 5, 4 to 5, 5 to 5, 7 to 5, 10 to 5, 12 to 5, 15 to 5,
    )

    private const val PREFS = "effect-packs"
    private const val KEY_UNPACKED = "unpacked-version"
    private const val UNPACK_MARK = "1"

    /**
     * The engine's native libraries are 4KB-page aligned, so 16KB-page devices (Android 15+ hardware)
     * refuse to load them. Detect it and keep the feature hidden rather than crashing.
     */
    fun engineSupported(): Boolean = runCatching {
        Os.sysconf(OsConstants._SC_PAGESIZE) == 4096L
    }.getOrDefault(true)

    fun bundledIds(): List<Int> = BUNDLED.keys.toList()

    fun name(context: Context, id: Int): String? = runCatching {
        context.assets.list("effects/$id")?.firstOrNull()
    }.getOrNull()

    /** Unpacks every bundled pack once; a version bump re-runs it. */
    fun ensureUnpacked(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_UNPACKED, null) == UNPACK_MARK) return
        for ((id, version) in BUNDLED) {
            val target = packRoot(context, id, version)
            target.deleteRecursively()
            target.mkdirs()
            val names = context.assets.list("effects/$id").orEmpty()
            for (name in names) copyAssetTree(context, "effects/$id/$name", File(target, name))
        }
        prefs.edit().putString(KEY_UNPACKED, UNPACK_MARK).apply()
    }

    private fun copyAssetTree(context: Context, assetPath: String, target: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input -> target.outputStream().use { input.copyTo(it) } }
            return
        }
        target.mkdirs()
        for (child in children) copyAssetTree(context, "$assetPath/$child", File(target, child))
    }

    private fun packRoot(context: Context, id: Int, version: Int) =
        File(File(context.filesDir, "sound_effect"), "un_zip_se_${id}__$version")

    /** Directory handed to the engine: the one that directly contains `effect.json`. */
    fun workDir(context: Context, id: Int): File? {
        val version = BUNDLED[id] ?: return null
        val root = packRoot(context, id, version)
        val pack = root.listFiles()?.firstOrNull { it.isDirectory } ?: return null
        return if (File(pack, "effect.json").isFile) pack else null
    }

    fun configJson(context: Context, id: Int): String? =
        workDir(context, id)?.let { File(it, "effect.json").takeIf(File::isFile)?.readText() }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_UNPACKED).apply()
        File(context.filesDir, "sound_effect").deleteRecursively()
    }

}
