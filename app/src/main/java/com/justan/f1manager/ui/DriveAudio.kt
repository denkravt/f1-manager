package com.justan.f1manager.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/**
 * Tiny procedural sound engine so speed, gear changes, lock-ups, kerbs and off-track
 * moments are audible. All parameters are pushed from the frame loop; a worker thread
 * synthesises a mono 22 kHz stream. Any audio failure simply leaves the game silent.
 */
class DriveAudio {
    @Volatile var enabled = true
    @Volatile var running = false
    @Volatile var speedFrac = 0f
    @Volatile var rpm = 0f
    @Volatile var gear = 1
    @Volatile var throttle = 0f
    @Volatile var brake = 0f
    @Volatile var locked = false
    @Volatile var offTrack = false
    @Volatile var kerb = false
    @Volatile var slide = 0f
    @Volatile private var stopFlag = false
    private var worker: Thread? = null

    fun start() {
        if (worker != null) return
        stopFlag = false
        worker = thread(name = "drive-audio", isDaemon = true) {
            val sampleRate = 22050
            val samples = 1024
            val minBuf = (AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(samples * 2))
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Throwable) {
                null
            } ?: return@thread
            try { track.play() } catch (e: Throwable) { return@thread }
            val out = ShortArray(samples)
            var ph1 = 0.0
            var ph2 = 0.0
            var noiseSeed = 0x1234567
            var alive = true
            while (!stopFlag && alive) {
                val sf = speedFrac.coerceIn(0f, 1f)
                val rp = rpm.coerceIn(0f, 1f)
                val g = gear.coerceIn(1, 8)
                // engine note: wide rpm sweep per gear so every upshift is heard as a pitch drop
                val freq = 64.0 + 225.0 * rp + 4.0 * (g - 1)
                val engAmp = if (!running) 0.0 else (0.11 + 0.24 * throttle).toDouble()
                // wind / road noise rises with speed -> you can hear 100 vs 300 kph
                val wind = if (!running) 0.0 else (0.16 * sf * sf + 0.02 * sf).toDouble()
                val squeal = if (running) when {
                    locked || offTrack -> 0.20 + 0.12 * brake
                    slide > 0.05f -> 0.05 + 0.16 * slide
                    else -> 0.0
                } else 0.0
                val buzz = if (running && kerb) 0.08 else 0.0
                for (i in 0 until samples) {
                    ph1 += 2 * PI * freq / sampleRate
                    if (ph1 > 2 * PI) ph1 -= 2 * PI
                    ph2 += 2 * PI * (freq * 0.5) / sampleRate
                    if (ph2 > 2 * PI) ph2 -= 2 * PI
                    var s = sin(ph1) * 0.55 + sin(2 * ph1) * 0.28 + sin(3 * ph1 + 0.4) * 0.18 + sin(ph2) * 0.22
                    s *= engAmp
                    noiseSeed = noiseSeed * 1103515245 + 12345
                    val noise = (((noiseSeed shr 16) and 0x7FFF) / 32767.0) - 0.5
                    s += noise * wind
                    if (squeal > 0.0) s += noise * squeal * (0.65 + 0.35 * sin(2 * PI * 34.0 * i / sampleRate))
                    if (buzz > 0.0) s += noise * buzz * (0.55 + 0.45 * sin(2 * PI * 78.0 * i / sampleRate))
                    out[i] = (s.coerceIn(-1.0, 1.0) * 0.65 * Short.MAX_VALUE).toInt().toShort()
                }
                if (!enabled) java.util.Arrays.fill(out, 0)
                try {
                    track.write(out, 0, samples)
                } catch (e: Throwable) {
                    alive = false
                }
            }
            try { track.stop(); track.release() } catch (e: Throwable) {}
        }
    }

    fun stop() {
        stopFlag = true
        try { worker?.join(400) } catch (e: Throwable) {}
        worker = null
    }
}
