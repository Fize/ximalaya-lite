package com.shixi.client

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

/** Feeds a broadband signal through every bundled pack and reports whether the engine changed it. */
class EffectPacksVerification : Instrumentation() {
    private var args: Bundle? = null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); args = arguments; start() }

    override fun onStart() {
        val out = Bundle()
        fun say(l: String) { Log.i("EFFECTS", l); out.putString("line_${out.size()}", l) }
        fun rms(b: ByteArray): Double {
            var sum = 0.0; var n = 0; var k = 0
            while (k + 1 < b.size) {
                val v = ((b[k + 1].toInt() shl 8) or (b[k].toInt() and 0xFF)).toShort().toInt()
                sum += v.toDouble() * v; n++; k += 2
            }
            return if (n == 0) 0.0 else Math.sqrt(sum / n)
        }
        fun meanDiff(a: ByteArray, b: ByteArray): Double {
            val n = minOf(a.size, b.size); var diff = 0L; var k = 0; var pairs = 0
            while (k + 1 < n) {
                val x = ((a[k + 1].toInt() shl 8) or (a[k].toInt() and 0xFF)).toShort().toInt()
                val y = ((b[k + 1].toInt() shl 8) or (b[k].toInt() and 0xFF)).toShort().toInt()
                diff += abs(x - y); k += 2; pairs++
            }
            return if (pairs == 0) 0.0 else diff.toDouble() / pairs
        }
        fun signal(rate: Int, channels: Int, seconds: Double): ByteArray {
            val bpf = channels * 2
            val frames = (rate * seconds).toInt()
            val pcm = ByteArray(frames * bpf)
            for (i in 0 until frames) {
                val noise = (((i.toLong() * 1103515245 + 12345) ushr 16).toInt() and 0x1FFF) - 4096
                val v = (sin(2.0 * Math.PI * 440.0 * i / rate) * 6000 +
                    sin(2.0 * Math.PI * 3000.0 * i / rate) * 3000 + noise).toInt().coerceIn(-32768, 32767)
                for (c in 0 until channels) {
                    val o = i * bpf + c * 2
                    pcm[o] = (v and 0xFF).toByte(); pcm[o + 1] = ((v shr 8) and 0xFF).toByte()
                }
            }
            return pcm
        }
        fun measurePcm(id: Int, tone: ByteArray, rate: Int, channels: Int): String {
            val app = targetContext.applicationContext
            val dir = EffectPackStore.workDir(app, id) ?: return "MISSING dir"
            val json = EffectPackStore.configJson(app, id) ?: return "MISSING json"
            val processor = SoundEffectProcessor()
            processor.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
            processor.setEffect(dir, json)
            val produced = ByteArrayOutputStream()
            var chunk = 0
            while (chunk < tone.size) {
                val size = minOf(4096, tone.size - chunk)
                val input = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
                input.put(tone, chunk, size); input.flip()
                processor.queueInput(input)
                val o = processor.getOutput()
                val bytes = ByteArray(o.remaining()); o.get(bytes)
                produced.write(bytes)
                chunk += size
            }
            val fallback = processor.lastFallback
            processor.queueEndOfStream(); processor.reset()
            val p = produced.toByteArray()
            val d = meanDiff(tone, p)
            val verdict = when {
                p.isEmpty() -> "EMPTY"
                d > 1.0 -> "APPLIED"
                else -> "PASSTHROUGH"
            }
            return "out=${p.size}/${tone.size}B rms ${"%.0f".format(rms(tone))}->${"%.0f".format(rms(p))} diff=${"%.0f".format(d)} $verdict fallback=$fallback"
        }
        fun measure(id: Int, rate: Int, channels: Int): String = measurePcm(id, signal(rate, channels, 1.0), rate, channels)
        try {
            val app = targetContext.applicationContext
            EffectPackStore.ensureUnpacked(app)
            say("engineSupported=" + EffectPackStore.engineSupported() + " version=" + SoundEffectProcessor.engineVersion())
            for (id in EffectPackStore.bundledIds()) {
                val name = EffectPackStore.name(app, id)
                say("#$id $name 44k stereo: " + measure(id, 44100, 2))
                say("#$id $name 48k mono: " + measure(id, 48000, 1))
            }

            // Real speech is the representative input: some packs gate on voice activity.
            val speech = context.assets.open("speech.pcm").readBytes()
            for (id in EffectPackStore.bundledIds()) {
                val name = EffectPackStore.name(app, id)
                say("#$id $name speech: " + measurePcm(id, speech, 44100, 2))
            }

            // Switching packs on one processor must rebuild the engine each time.
            val switching = SoundEffectProcessor()
            switching.configure(AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_16BIT))
            val tone = signal(44100, 2, 0.2)
            for (id in listOf(2, 4, 7, 2, 15)) {
                val dir = EffectPackStore.workDir(app, id); val json = EffectPackStore.configJson(app, id)
                if (dir == null || json == null) { say("switch #$id MISSING"); continue }
                switching.setEffect(dir, json)
                val input = ByteBuffer.allocateDirect(tone.size).order(ByteOrder.nativeOrder())
                input.put(tone); input.flip()
                switching.queueInput(input)
                val o = switching.getOutput()
                val bytes = ByteArray(o.remaining()); o.get(bytes)
                say("switch #$id out=${bytes.size} diff=${"%.0f".format(meanDiff(tone, bytes))}")
            }
            switching.clearEffect()
            val input = ByteBuffer.allocateDirect(tone.size).order(ByteOrder.nativeOrder())
            input.put(tone); input.flip()
            switching.queueInput(input)
            val o = switching.getOutput()
            val bytes = ByteArray(o.remaining()); o.get(bytes)
            say("clear -> out=${bytes.size} identical=${bytes.contentEquals(tone)}")
        } catch (t: Throwable) {
            say("ERROR ${t.javaClass.simpleName}: ${t.message}")
        }
        finish(Activity.RESULT_OK, out)
    }
}
