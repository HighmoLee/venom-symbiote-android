package com.highmolee.venomsymbiote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

/**
 * Continuous microphone reader. Feeds 128-sample blocks (8 kHz mono int16) into
 * the same DSP the upstream firmware used (decibel estimate + 5 Goertzel bands).
 * If 8 kHz capture is unavailable we fall back to 48 kHz and decimate x6.
 */
object AudioReader {
    private const val TAG = "VenomAudio"
    @Volatile private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "venom-mic").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try {
            thread?.join(600)
        } catch (_: InterruptedException) {
        }
        thread = null
    }

    private fun open(sampleRate: Int, blockSamples: Int): AudioRecord? {
        return try {
            val min = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (min <= 0) return null
            val bufBytes = maxOf(min, blockSamples * 2 * 4)
            @Suppress("DEPRECATION")
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                null
            } else rec
        } catch (t: Throwable) {
            Log.w(TAG, "AudioRecord open failed @$sampleRate: ${t.message}")
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        try {
            var rec = open(8000, 128)
            var rate = 8000
            if (rec == null) {
                rec = open(48000, 768)
                rate = 48000
            }
            if (rec == null) {
                Log.w(TAG, "no usable AudioRecord rate")
                running = false
                return
            }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(TAG, "AudioRecord did not enter recording state")
                rec.release()
                running = false
                return
            }
            Log.i(TAG, "microphone started @${rate}Hz")
            if (rate == 8000) {
                val buf = ShortArray(128)
                var filled = 0
                while (running) {
                    val n = rec.read(buf, filled, 128 - filled)
                    if (n < 0) break
                    filled += n
                    if (filled == 128) {
                        NativeBridge.nativePushAudio(buf, 128)
                        filled = 0
                    }
                }
            } else {
                val raw = ShortArray(768)
                var filled = 0
                val down = ShortArray(128)
                while (running) {
                    val n = rec.read(raw, filled, 768 - filled)
                    if (n < 0) break
                    filled += n
                    if (filled == 768) {
                        for (i in 0 until 128) {
                            var sum = 0
                            for (j in 0 until 6) sum += raw[i * 6 + j].toInt()
                            down[i] = (sum / 6).toShort()
                        }
                        NativeBridge.nativePushAudio(down, 128)
                        filled = 0
                    }
                }
            }
            try {
                rec.stop()
            } catch (_: Throwable) {
            }
            rec.release()
        } catch (t: Throwable) {
            Log.w(TAG, "microphone loop ended: ${t.message}")
        }
        running = false
        Log.i(TAG, "microphone stopped")
    }
}
