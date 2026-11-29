package ua.callnotes.core

data class WhisperModel(val id: String, val title: String, val file: String, val sizeMb: Int, val note: String) {
    val url get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"
}

object Models {
    val ALL = listOf(
        WhisperModel("base", "Base", "ggml-base-q5_1.bin", 60, "Швидка, але українську ріже як бензопилою"),
        WhisperModel("small", "Small", "ggml-small-q5_1.bin", 190, "Баланс: ~5–8 хв на годину розмови"),
        WhisperModel("medium", "Medium", "ggml-medium-q5_0.bin", 515, "Краще, але повільно"),
        WhisperModel("turbo", "Large-v3 Turbo", "ggml-large-v3-turbo-q5_0.bin", 575, "Найкраща якість, ~3× повільніше за Small"),
    )
    val DEFAULT = ALL[1]
    fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: DEFAULT

    const val VAD_FILE = "ggml-silero-v6.2.0.bin"
    const val VAD_URL = "https://huggingface.co/ggml-org/whisper-vad/resolve/main/$VAD_FILE"
}
