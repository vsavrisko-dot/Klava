package com.example.aikeyboard

import java.io.File

/** Обгортка над whisper.cpp (JNI). Модель тримається в пам'яті між диктуваннями. */
class WhisperEngine {
    private var handle = 0L
    private var loadedKey: String? = null

    @Synchronized
    fun ensureLoaded(model: File) {
        val key = "${model.path}:${model.lastModified()}"
        if (handle != 0L && loadedKey == key) return
        release()
        handle = nativeInit(model.absolutePath)
        if (handle == 0L) throw IllegalStateException("Не вдалося завантажити модель")
        loadedKey = key
    }

    @Synchronized
    fun transcribe(audio: FloatArray, lang: String, prompt: String): String =
        String(nativeTranscribe(handle, audio, lang, prompt, 4), Charsets.UTF_8).trim()

    @Synchronized
    fun release() {
        if (handle != 0L) nativeFree(handle)
        handle = 0L
        loadedKey = null
    }

    private external fun nativeInit(path: String): Long
    private external fun nativeFree(handle: Long)
    private external fun nativeTranscribe(
        handle: Long, audio: FloatArray, lang: String, prompt: String, threads: Int
    ): ByteArray

    companion object {
        init { System.loadLibrary("whisperjni") }
    }
}
