package com.arnold.radarwifi

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.sin

/**
 * Plays a radar-like sonar beep whose cadence & pitch track the latest known RSSI.
 * Never triggers Wi-Fi scans. Stops cleanly when paused or disabled.
 */
class RadarTonePlayer(
    private val rssiProvider: () -> Int
) {
    private val handler = Handler(Looper.getMainLooper())
    private val audioExec: ExecutorService = Executors.newSingleThreadExecutor()

    @Volatile
    var enabled: Boolean = false
        private set

    private var running = false

    private val tick = object : Runnable {
        override fun run() {
            if (!running || !enabled) return
            val rssi = rssiProvider()
            val spec = WifiMath.radarToneForRssi(rssi)
            if (rssi > WifiMath.INVALID_RSSI && rssi <= 0) {
                audioExec.execute { playSineTone(spec.freqHz, spec.durationMs) }
            }
            handler.postDelayed(this, spec.intervalMs)
        }
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        if (on) {
            startLoop()
        } else {
            stopLoop()
        }
    }

    fun onResume() {
        if (enabled) startLoop()
    }

    fun onPause() {
        stopLoop()
    }

    fun release() {
        stopLoop()
        audioExec.shutdownNow()
    }

    private fun startLoop() {
        if (running) return
        running = true
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun stopLoop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun playSineTone(freqHz: Int, durationMs: Int) {
        var track: AudioTrack? = null
        try {
            val sampleRate = 22050
            val numSamples = ((sampleRate * durationMs) / 1000).coerceAtLeast(256)
            val pcm = ShortArray(numSamples)
            val fadeSamples = (numSamples / 6).coerceAtLeast(1)
            val twoPiF = 2.0 * PI * freqHz / sampleRate
            for (i in 0 until numSamples) {
                val env = when {
                    i < fadeSamples -> i.toDouble() / fadeSamples
                    i > numSamples - fadeSamples -> (numSamples - i).toDouble() / fadeSamples
                    else -> 1.0
                }
                pcm[i] = (sin(twoPiF * i) * Short.MAX_VALUE * 0.35 * env).toInt().toShort()
            }

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep((durationMs + 35).toLong())
        } catch (_: Exception) {
            // Audio output unavailable or interrupted
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {
            }
        }
    }
}
