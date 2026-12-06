package dev.godetect.tf2demo

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log

/**
 * Pulls the player's mixed stereo output from Rust and feeds an AudioTrack.
 * The GL thread keeps a ring buffer filled, so this thread only needs to move
 * samples; when playback is paused the track is paused and the ring is
 * flushed so old sounds do not ring on.
 */
class PlayerAudio {

    private var track: AudioTrack? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var paused = true

    fun start() {
        if (running) return
        val rate = SAMPLE_RATE
        val minimum = AudioTrack.getMinBufferSize(
            rate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT,
        )
        val size = maxOf(minimum, 4096 * 2 * 4)
        val audioTrack = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        audioTrack.play()
        track = audioTrack
        running = true
        thread = Thread {
            val buffer = FloatArray(2048)
            while (running) {
                if (paused) {
                    Thread.sleep(10)
                    continue
                }
                val count = PlayerBridge.nativeAudioRead(buffer)
                if (count > 0) {
                    runCatching { audioTrack.write(buffer, 0, count, AudioTrack.WRITE_BLOCKING) }
                } else {
                    Thread.sleep(4)
                }
            }
        }.also {
            it.isDaemon = true
            it.start()
        }
    }

    fun setPlaying(playing: Boolean) {
        if (paused == !playing) return
        paused = !playing
        if (playing) {
            runCatching { track?.flush() }
            runCatching { track?.play() }
        } else {
            runCatching { track?.pause() }
            runCatching { track?.flush() }
        }
    }

    fun stop() {
        running = false
        thread?.join(400)
        thread = null
        track?.let { audioTrack ->
            runCatching { audioTrack.pause() }
            runCatching { audioTrack.flush() }
            runCatching { audioTrack.release() }
        }
        track = null
    }

    private companion object {
        const val SAMPLE_RATE = 48_000
    }
}
