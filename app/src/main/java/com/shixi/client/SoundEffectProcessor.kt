@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.shixi.client

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.ximalaya.audalgs.hisound.Pipeline
import com.ximalaya.audalgs.hisound.Version
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * media3 port of the original's sound-effect processor (`exoplayer/h.java`, an ExoPlayer2
 * BaseAudioProcessor). Frame data is pushed into the hiSound engine and pulled back out:
 *
 *   onConfigure          -> remember the output format
 *   first queueInput     -> Pipeline.init(workPath, template+format) + reinitModule(packJson) + play()
 *   queueInput           -> pushPcm chunks, pullPcm into the output buffer
 *   flush/reset          -> stop + release the pipeline
 */
class SoundEffectProcessor : BaseAudioProcessor() {

    @Volatile private var workPath: String? = null
    @Volatile private var packJson: String? = null
    @Volatile private var revision = 0

    enum class Failure { INIT, NO_OUTPUT, NO_CHANGE }

    /** True when the last buffer had to fall back to the dry PCM (or the pack changed nothing). */
    @Volatile var lastFallback = false
        private set

    @Volatile var lastFailure: Failure? = null
        private set
    private var appliedBuffers = 0
    private var fallbackBuffers = 0

    /** True once the engine has produced any non-zero frame for this pack/format. */
    private var everProduced = false

    private var pipeline: Pipeline? = null
    private var appliedRevision = -1
    private var sampleRate = 0
    private var channels = 0
    private var bytesPerFrame = 0
    private var presentationSeconds = 0.0
    private var push = arrayOf(ByteArray(PUSH_BYTES))
    private var pull = arrayOf(ByteArray(PULL_BYTES))
    private var passthrough = ByteArray(0)

    /** Called from the UI thread; the audio thread picks it up on the next buffer. */
    fun setEffect(dir: File?, json: String?) {
        workPath = dir?.absolutePath
        packJson = json
        revision++
        appliedBuffers = 0
        fallbackBuffers = 0
        everProduced = false
        lastFallback = false
        lastFailure = null
    }

    fun clearEffect() = setEffect(null, null)

    fun hasEffect(): Boolean = workPath != null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Only integer PCM can be handed to the engine; anything else stays untouched.
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_8BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) return AudioProcessor.AudioFormat.NOT_SET
        android.util.Log.i("SoundEffect", "configure ${inputAudioFormat.sampleRate}Hz/${inputAudioFormat.channelCount}ch/enc${inputAudioFormat.encoding}")
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        bytesPerFrame = inputAudioFormat.bytesPerFrame
        presentationSeconds = 0.0
        appliedRevision = -1
        resetVerdict()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val engine = ensurePipeline()
        if (engine == null) {
            // BaseAudioProcessor hands out a shared EMPTY_BUFFER while no output buffer exists
            // yet (first buffer, or after reset). Copying a buffer into itself is an
            // IllegalArgumentException, so drain calls stay empty and data is staged first.
            val size = inputBuffer.remaining()
            // An empty input must produce an empty output. replaceOutputBuffer() only clears an
            // existing buffer, leaving its limit at capacity, so it has to be flipped to zero.
            if (size == 0) { replaceOutputBuffer(0).flip(); return }
            if (passthrough.size < size) passthrough = ByteArray(size)
            inputBuffer.get(passthrough, 0, size)
            val out = replaceOutputBuffer(size)
            out.put(passthrough, 0, size)
            out.flip()
            // An effect that is selected but whose engine failed to start is a fallback case.
            if (workPath != null) markFallbackBuffer(Failure.INIT) else resetVerdict()
            return
        }
        val size = inputBuffer.remaining()
        val out = replaceOutputBuffer(maxOf(size * 2, PULL_BYTES))
        if (passthrough.size < size) passthrough = ByteArray(size)
        inputBuffer.duplicate().get(passthrough, 0, size)
        try {
            while (inputBuffer.hasRemaining()) {
                val take = minOf(PUSH_BYTES, inputBuffer.remaining())
                inputBuffer.get(push[0], 0, take)
                val frames = take / bytesPerFrame
                if (frames > 0) {
                    engine.pushPcm(push, 0, frames, (presentationSeconds * 1e9).toLong(), false)
                    presentationSeconds += frames.toDouble() / sampleRate
                }
            }
            drainInto(engine, out)
        } catch (_: Throwable) {
            // Engine failure must never break playback; the dry copy below keeps audio flowing.
        }
        // A pack that produces nothing for this buffer (or a failed engine) must not silence
        // the stream: emit the untouched input instead. An all-zero engine buffer while the
        // input carries signal is the same failure. Identical output means the pack is a no-op
        // on this content; the sample is already the dry one, so only the marker is needed.
        val hasSignal = size > 0 && hasSignal(passthrough, size)
        val produced = out.position()
        if (hasSignal && produced > 0 && !allZero(out, produced)) everProduced = true
        // Only a pack that has never produced a non-zero frame is considered broken. Voice
        // isolation legitimately outputs silence on non-vocal passages, so zero frames alone
        // are not a failure once the engine has shown it can work.
        val failed = hasSignal && !everProduced && (produced == 0 || allZero(out, produced))
        if (failed) {
            out.clear()
            out.put(passthrough, 0, size)
            markFallbackBuffer(Failure.NO_OUTPUT)
        } else if (hasSignal && produced == size && sameAsDry(out, passthrough, size)) {
            markFallbackBuffer(Failure.NO_CHANGE)
        } else if (hasSignal && produced > 0) {
            markAppliedBuffer()
        }
        out.flip()
    }

    private fun markFallbackBuffer(reason: Failure) {
        appliedBuffers = 0
        lastFailure = reason
        if (++fallbackBuffers < FALLBACK_BUFFERS) return
        lastFallback = true
        SoundEffects.markFallback(reason.name.lowercase())
    }

    private fun markAppliedBuffer() {
        fallbackBuffers = 0
        if (++appliedBuffers < APPLIED_BUFFERS) return
        lastFallback = false
        lastFailure = null
        SoundEffects.markApplied()
    }

    private fun hasSignal(bytes: ByteArray, size: Int): Boolean {
        var i = 0
        while (i < size) { if (bytes[i] != 0.toByte()) return true; i += 2 }
        return false
    }

    private fun allZero(buffer: ByteBuffer, size: Int): Boolean {
        var i = 0
        while (i < size) { if (buffer.get(i) != 0.toByte()) return false; i += 2 }
        return true
    }

    private fun sameAsDry(buffer: ByteBuffer, dry: ByteArray, size: Int): Boolean {
        var i = 0
        while (i < size) { if (buffer.get(i) != dry[i]) return false; i++ }
        return true
    }

    override fun onQueueEndOfStream() {
        val engine = pipeline ?: return
        runCatching {
            engine.pushPcm(push, 0, 0, (presentationSeconds * 1e9).toLong(), true)
        }
        releasePipeline()
    }

    override fun onFlush() {
        releasePipeline()
        presentationSeconds = 0.0
        appliedRevision = -1
        resetVerdict()
    }

    override fun onReset() {
        // The selection belongs to SoundEffects, not to this player instance. Clearing it here
        // silently dropped the effect after any reset (stop, error, item change) while the UI
        // kept showing it as enabled.
        releasePipeline()
        appliedRevision = -1
        presentationSeconds = 0.0
        resetVerdict()
    }

    private fun resetVerdict() {
        appliedBuffers = 0
        fallbackBuffers = 0
        everProduced = false
        lastFallback = false
        lastFailure = null
        SoundEffects.markApplied()
    }

    private fun drainInto(engine: Pipeline, out: ByteBuffer) {
        var guard = 0
        while (out.remaining() >= bytesPerFrame && guard < MAX_PULLS) {
            guard++
            val wantFrames = minOf(out.remaining() / bytesPerFrame, PULL_BYTES / bytesPerFrame)
            if (wantFrames <= 0) return
            val info = engine.pullPcm(pull, 0, wantFrames, 0L) ?: return
            if (info.isEos || info.numSamples <= 0) return
            out.put(pull[0], 0, info.numSamples * bytesPerFrame)
        }
    }

    private fun ensurePipeline(): Pipeline? {
        val dir = workPath ?: return null
        val json = packJson ?: return null
        val current = pipeline
        if (current != null && appliedRevision == revision) return current
        releasePipeline()
        return runCatching {
            val created = Pipeline()
            val template = created.createEffectsConfig(false)
            created.init(dir, injectFormat(template))
            created.reinitModule(dir, json)
            created.play()
            pipeline = created
            appliedRevision = revision
            created
        }.getOrElse {
            android.util.Log.w("SoundEffect", "pipeline init failed for " + dir, it)
            releasePipeline()
            null
        }
    }

    /** The engine template carries source/sink placeholders that must match the real output format. */
    private fun injectFormat(template: String): String = runCatching {
        val root = org.json.JSONObject(template)
        val modules = root.optJSONObject("modules") ?: return template
        val layout = when (channels) {
            1 -> "mono"
            2 -> "stereo"
            6, 7 -> "5.1 surround sound"
            8 -> "7.1 surround sound"
            else -> "surround sound"
        }
        val format = when {
            bytesPerFrame / channels == 1 -> "i8"
            bytesPerFrame / channels == 4 -> "f16"
            else -> "i16"
        }
        for (name in listOf("source", "sink")) {
            val params = modules.optJSONObject(name)?.optJSONObject("parameters") ?: continue
            params.put("channel_layout", layout)
            params.put("sample_format", format)
            params.put("sample_rate", sampleRate)
        }
        root.toString()
    }.getOrDefault(template)

    private fun releasePipeline() {
        val current = pipeline ?: return
        pipeline = null
        runCatching { current.stop() }
        runCatching { current.release() }
    }

    companion object {
        private const val PUSH_BYTES = 4096
        private const val PULL_BYTES = 8192
        private const val MAX_PULLS = 64

        /** Buffers of real processing needed before a "not applied" marker is cleared again. */
        private const val APPLIED_BUFFERS = 8

        /** Consecutive dry/zero buffers before the effect is reported as not applied. */
        private const val FALLBACK_BUFFERS = 8

        /** Engine version reported upstream; effect packs gate on min/max_sdk_version around 0.7.x. */
        fun engineVersion(): String? = runCatching { Version.getVersion() }.getOrNull()

        @Suppress("unused")
        private fun order() = ByteOrder.nativeOrder()
    }
}
