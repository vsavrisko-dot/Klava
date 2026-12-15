package com.example.aikeyboard

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** Запис мікрофона: 16 кГц, моно, 16 біт. Повертає float [-1; 1] для Whisper. */
class Recorder {
    private var rec: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false
    private var buf = ShortArray(16000 * 10)
    private var len = 0
    var onLimit: (() -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(
            16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (min <= 0) return false
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4
            )
        } catch (e: Exception) { return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }

        len = 0
        running = true
        rec = r
        r.startRecording()
        thread = Thread {
            val chunk = ShortArray(4096)
            while (running) {
                val n = r.read(chunk, 0, chunk.size)
                if (n < 0) break
                if (n == 0) continue
                if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
                System.arraycopy(chunk, 0, buf, len, n)
                len += n
                if (len >= MAX_SAMPLES) { running = false; onLimit?.invoke() }
            }
        }.also { it.start() }
        return true
    }

    fun stop(): FloatArray {
        running = false
        thread?.join()
        thread = null
        rec?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        rec = null
        val n = len
        return FloatArray(n) { buf[it] / 32768f }
    }

    companion object { const val MAX_SAMPLES = 16000 * 120 }
}
