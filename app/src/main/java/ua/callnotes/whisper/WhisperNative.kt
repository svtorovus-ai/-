package ua.callnotes.whisper

fun interface ProgressListener {
    fun onProgress(percent: Int)
}

object WhisperNative {
    init { System.loadLibrary("callnotes_whisper") }

    @JvmStatic external fun initContext(modelPath: String): Long
    @JvmStatic external fun freeContext(ptr: Long)
    @JvmStatic external fun cancel()
    @JvmStatic external fun systemInfo(): String

    /** Сегменти "t0Ms\tt1Ms\tтекст\n" або null. */
    @JvmStatic external fun transcribe(
        ptr: Long,
        samples: FloatArray,
        language: String,
        threads: Int,
        prompt: String?,
        vadModelPath: String?,
        listener: ProgressListener?,
    ): String?
}
