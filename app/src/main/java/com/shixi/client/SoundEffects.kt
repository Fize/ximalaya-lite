package com.shixi.client

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared handle between the player service (which owns the processor) and the UI (which selects an
 * effect). Selection is applied lazily: the processor picks it up on its next audio buffer.
 */
object SoundEffects {
    private var processor: SoundEffectProcessor? = null
    private var appContext: Context? = null

    /** Compose-observable so the player's entry point re-renders when the selection changes. */
    private var selected by mutableStateOf<Int?>(null)

    /** Written from the audio thread; copied into [notApplied] by [syncNotApplied] on the UI thread. */
    private val fallback = AtomicBoolean(false)
    private val fallbackReason = AtomicReference<String?>(null)

    /** True when the selected pack produced no audible change and the dry PCM was used instead. */
    var notApplied by mutableStateOf(false)
        private set

    /** init / no_output / no_change, mirrored from the audio thread for the panel message. */
    var notAppliedReason by mutableStateOf<String?>(null)
        private set

    private const val PREFS = "sound-effects"
    private const val KEY_ID = "selected-id"

    /** The engine's natives are 4KB-aligned; 16KB-page devices cannot load them at all. */
    fun supported(): Boolean = EffectPackStore.engineSupported()

    val currentId: Int? get() = selected

    internal fun markFallback(reason: String) {
        fallback.set(true)
        fallbackReason.set(reason)
    }

    internal fun markApplied() {
        fallback.set(false)
        fallbackReason.set(null)
    }

    /** Called from the player's 500 ms tick so Compose observes the audio thread's verdict. */
    fun syncNotApplied() {
        val value = fallback.get()
        if (notApplied != value) notApplied = value
        val reason = fallbackReason.get()
        if (notAppliedReason != reason) notAppliedReason = reason
    }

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
        fallback.set(false)
        fallbackReason.set(null)
        notApplied = false
        notAppliedReason = null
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
