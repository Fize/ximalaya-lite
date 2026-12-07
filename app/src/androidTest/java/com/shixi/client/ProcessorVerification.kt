package com.shixi.client

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin

/** Drives SoundEffectProcessor through the media3 AudioProcessor contract with a bundled pack. */
class ProcessorVerification : Instrumentation() {
    private var args: Bundle? = null
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); args = arguments; start() }

    override fun onStart() {
        val out = Bundle()
        fun say(l: String) { Log.i("PROC", l); out.putString("line_${out.size()}", l) }
        try {
            val app = targetContext.applicationContext
            say("engineSupported=" + EffectPackStore.engineSupported())
            say("bundled=" + EffectPackStore.bundledIds())
            EffectPackStore.ensureUnpacked(app)
            val id = 2
            val dir = EffectPackStore.workDir(app, id)
            val json = EffectPackStore.configJson(app, id)
            say("pack#$id dir=${dir?.absolutePath} json=${json?.length}B")

            val processor = SoundEffectProcessor()
            val format = AudioProcessor.AudioFormat(44100, 2, C.ENCODING_PCM_16BIT)
            val configured = processor.configure(format)
            say("configure -> sr=${configured.sampleRate} ch=${configured.channelCount} enc=${configured.encoding} bpf=${configured.bytesPerFrame}")
            say("active(after configure, no effect)=" + processor.isActive())

            val rate = 44100; val channels = 2; val frames = rate / 2
            val pcm = ByteArray(frames * channels * 2)
            var i = 0
            while (i < frames) {
                val v = (sin(2.0 * Math.PI * 440.0 * i / rate) * 12000).toInt().toShort()
                repeat(channels) { pcm[i * channels * 2 + it * 2] = (v.toInt() and 0xFF).toByte(); pcm[i * channels * 2 + it * 2 + 1] = ((v.toInt() shr 8) and 0xFF).toByte() }
                i++
            }
            val input = ByteBuffer.allocateDirect(pcm.size).order(ByteOrder.nativeOrder())
            input.put(pcm); input.flip()

            processor.setEffect(dir, json)
            say("effect set, hasEffect=" + processor.hasEffect() + ", active=" + processor.isActive())

            processor.queueInput(input)
            val produced = processor.getOutput()
            val bytes = ByteArray(produced.remaining())
            produced.get(bytes)
            say("output=${bytes.size}B")

            fun rms(b: ByteArray): Double {
                var sum = 0.0; var n = 0; var k = 0
                while (k + 1 < b.size) { val v = ((b[k + 1].toInt() shl 8) or (b[k].toInt() and 0xFF)).toShort().toInt(); sum += v.toDouble() * v; n++; k += 2 }
                return if (n == 0) 0.0 else Math.sqrt(sum / n)
            }
            say("rms in=${"%.1f".format(rms(pcm))} out=${"%.1f".format(rms(bytes))}")
            if (bytes.isNotEmpty()) {
                val n = minOf(pcm.size, bytes.size); var diff = 0L; var k = 0
                while (k + 1 < n) {
                    val a = ((pcm[k + 1].toInt() shl 8) or (pcm[k].toInt() and 0xFF)).toShort().toInt()
                    val b = ((bytes[k + 1].toInt() shl 8) or (bytes[k].toInt() and 0xFF)).toShort().toInt()
                    diff += abs(a - b); k += 2
                }
                val mean = diff.toDouble() / (n / 2)
                say("mean|in-out|=${"%.1f".format(mean)} -> " + if (mean > 1.0) "EFFECT APPLIED" else "identical")
            }
            processor.queueEndOfStream()
            processor.reset()
            say("reset ok")

            // Regression: an empty input must produce an empty output. replaceOutputBuffer()
            // only clears, so a missing flip used to hand a full stale buffer to the sink.
            val empty = SoundEffectProcessor()
            empty.configure(format)
            empty.queueInput(ByteBuffer.allocateDirect(0))
            say("empty input output=" + empty.getOutput().remaining())
            empty.queueEndOfStream(); empty.reset()

            // With no pack selected the chain must be a byte-identical passthrough.
            val plain = SoundEffectProcessor()
            plain.configure(format)
            val dry = ByteBuffer.allocateDirect(pcm.size).order(ByteOrder.nativeOrder())
            dry.put(pcm); dry.flip()
            plain.queueInput(dry)
            val plainOut = plain.getOutput()
            val plainBytes = ByteArray(plainOut.remaining())
            plainOut.get(plainBytes)
            say("passthrough identical=" + plainBytes.contentEquals(pcm) + " bytes=" + plainBytes.size)
            plain.queueEndOfStream(); plain.reset()

            // AGC (id 4) gates on non-speech input and yields no frames; the processor must
            // emit the dry PCM and flag the effect as not applied.
            run {
                val agcDir = EffectPackStore.workDir(app, 4)
                val agcJson = EffectPackStore.configJson(app, 4)
                if (agcDir != null && agcJson != null) {
                    val agc = SoundEffectProcessor()
                    agc.configure(format)
                    agc.setEffect(agcDir, agcJson)
                    val agcBytes = java.io.ByteArrayOutputStream()
                    var offset = 0
                    while (offset < pcm.size) {
                        val n = minOf(4096, pcm.size - offset)
                        val agcIn = ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
                        agcIn.put(pcm, offset, n); agcIn.flip()
                        agc.queueInput(agcIn)
                        val agcOut = agc.getOutput()
                        val chunk = ByteArray(agcOut.remaining()); agcOut.get(chunk)
                        agcBytes.write(chunk)
                        offset += n
                    }
                    val agcPcm = agcBytes.toByteArray()
                    SoundEffects.syncNotApplied()
                    say("agc tone lastFallback=" + agc.lastFallback + " identical=" + agcPcm.contentEquals(pcm) + " notApplied=" + SoundEffects.notApplied)
                }
            }

            // Glue check: the same path the player service uses (attach + select).
            val wired = SoundEffectProcessor()
            SoundEffects.attach(app, wired)
            say("select(2)=" + SoundEffects.select(app, 2) + " hasEffect=" + wired.hasEffect())
            say("select(null)=" + SoundEffects.select(app, null) + " hasEffect=" + wired.hasEffect())
            say("currentId=" + SoundEffects.currentId)
            SoundEffects.select(app, 2)
            say("persisted selection=" + SoundEffects.currentId)
            Thread.sleep(800)   // let apply() flush before the process exits
        } catch (t: Throwable) {
            say("ERROR ${t.javaClass.simpleName}: ${t.message}")
        }
        finish(Activity.RESULT_OK, out)
    }
}
