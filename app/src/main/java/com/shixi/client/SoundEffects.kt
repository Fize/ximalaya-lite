package com.shixi.client

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Shared handle between the player service (which owns the processor) and the UI (which selects an
 * effect). Selection is applied lazily: the processor picks it up on its next audio buffer.
 */
object SoundEffects {
    private var processor: SoundEffectProcessor? = null
    private var appContext: Context? = null

    /** Compose-observable so the player's entry point re-renders when the selection changes. */
    private var selected by mutableStateOf<Int?>(null)

    private const val PREFS = "sound-effects"
    private const val KEY_ID = "selected-id"

    /** The engine's natives are 4KB-aligned; 16KB-page devices cannot load them at all. */
    fun supported(): Boolean = EffectPackStore.engineSupported()

    val currentId: Int? get() = selected

    fun attach(context: Context, engine: SoundEffectProcessor) {
        appContext = context.applicationContext
        processor = engine
        // Restore the last selection so a restart keeps the user's effect.
        if (selected == null) {
            val stored = prefs(context).getInt(KEY_ID, 0)
            if (stored > 0 && supported()) selected = stored
        }
        selected?.let { id -> engine.takeIf { supported() }?.let { applyTo(it, id) } }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Selects a bundled effect, or clears it with null. */
    fun select(context: Context, id: Int?): Boolean {
        appContext = context.applicationContext
        if (id != null) {
            if (!supported()) return false
            EffectPackStore.ensureUnpacked(context)
        }
        selected = id
        prefs(context).edit().putInt(KEY_ID, id ?: 0).apply()
        processor?.let { applyTo(it, id) }
        return true
    }

    private fun applyTo(target: SoundEffectProcessor, id: Int?) {
        val context = appContext
        if (id == null || context == null) {
            target.clearEffect()
            return
        }
        val dir = EffectPackStore.workDir(context, id)
        val json = EffectPackStore.configJson(context, id)
        if (dir == null || json == null) target.clearEffect() else target.setEffect(dir, json)
    }
}
