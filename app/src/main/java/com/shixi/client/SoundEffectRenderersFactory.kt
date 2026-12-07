@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.shixi.client

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/** Installs the sound-effect processor into the audio sink, the same slot the original uses. */
class SoundEffectRenderersFactory(
    context: Context,
    private val processor: SoundEffectProcessor,
) : DefaultRenderersFactory(context) {

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setAudioProcessors(arrayOf<AudioProcessor>(processor))
        // The hiSound engine consumes integer PCM. Float output made injectFormat label
        // 32-bit samples as "f16", so every pack failed to start and fell back to dry audio.
        .setEnableFloatOutput(false)
        .build()
}
