package alpine.flight

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process

/** Streams procedural audio to an AudioTrack and follows the app/audio mute state. */
class Sound(context: Context) {
    private val prefs = context.getSharedPreferences("alpine_flight_audio", Context.MODE_PRIVATE)
    @Volatile var muted: Boolean = prefs.getBoolean("muted", false)
        private set
    private val synth = AudioSynth()
    private var track: AudioTrack? = null
    @Volatile private var running = true
    @Volatile private var playing = false
    private val thread: Thread

    init {
        synth.muted = muted
        track = try {
            val rate = 44100
            val min = AudioTrack.getMinBufferSize(
                rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(min, 2048))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (_: Throwable) {
            null
        }
        thread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ShortArray(512)
            while (running) {
                val tr = track
                if (tr == null || !playing) {
                    try {
                        Thread.sleep(15)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }
                synth.fill(buffer)
                try {
                    tr.write(buffer, 0, buffer.size)
                } catch (_: Throwable) {
                    try {
                        Thread.sleep(15)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    fun update(speedMps: Float, power: Float, stalled: Boolean, flying: Boolean) {
        synth.targetSpeed = speedMps
        synth.targetPower = power
        synth.targetStalled = stalled
        synth.targetActive = flying
    }

    fun impact(water: Boolean) = synth.impact(water)

    fun checkpoint(complete: Boolean) = synth.checkpoint(complete)

    fun setMuted(value: Boolean) {
        muted = value
        synth.muted = value
        prefs.edit().putBoolean("muted", value).apply()
    }

    fun toggleMute(): Boolean {
        setMuted(!muted)
        return muted
    }

    fun resume() {
        val tr = track ?: return
        try {
            if (!playing) {
                tr.play()
                playing = true
            }
        } catch (_: Throwable) {
        }
    }

    fun pause() {
        playing = false
        val tr = track ?: return
        try {
            tr.pause()
            tr.flush()
        } catch (_: Throwable) {
        }
    }

    fun release() {
        running = false
        playing = false
        try {
            thread.join(400)
        } catch (_: InterruptedException) {
        }
        val tr = track
        track = null
        try {
            tr?.stop()
            tr?.release()
        } catch (_: Throwable) {
        }
    }
}
