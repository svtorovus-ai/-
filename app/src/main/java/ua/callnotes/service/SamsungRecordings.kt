package ua.callnotes.service

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.delay
import java.io.File

/**
 * Пошук файлу вбудованого запису дзвінків Samsung (Телефон → Налаштування → Запис викликів →
 * Автоматично записувати). One UI 6–8 кладе їх у /Recordings/Call, старіші — у /Call.
 */
object SamsungRecordings {
    private const val TAG = "SamsungRec"
    private val exts = setOf("m4a", "amr", "3gp", "mp3", "aac", "wav", "ogg")
    /** Файли, вже прив'язані до якогось дзвінка — щоб не підсунути один файл двом розмовам. */
    private val claimed = mutableSetOf<String>()
    fun claim(f: File) { claimed += f.absolutePath }

    private fun dirs(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        return listOf("Recordings/Call", "Recordings/Call recordings", "Call", "Recordings/Voice Recorder/Call")
            .map { File(root, it) }
    }

    /** Чекаємо до [timeoutMs], поки Samsung допише файл після кінця дзвінка. */
    suspend fun await(ctx: Context, callStart: Long, timeoutMs: Long = 30_000): File? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var candidate: File? = null
        var lastSize = -1L
        while (System.currentTimeMillis() < deadline) {
            val f = find(ctx, callStart)
            if (f != null) {
                // файл має перестати рости — тоді Samsung його закрив
                if (f == candidate && f.length() == lastSize && f.length() > 0) return f
                candidate = f; lastSize = f.length()
            }
            delay(1500)
        }
        return candidate
    }

    fun find(ctx: Context, callStart: Long): File? {
        // Файл попереднього дзвінка дописаний ДО початку цього, тому межа — старт дзвінка (з запасом 2 с)
        val since = callStart - 2_000
        // 1) Прямий перегляд тек (потрібен «Доступ до всіх файлів»)
        val direct = dirs().flatMap { d -> d.listFiles()?.toList() ?: emptyList() }
            .filter { it.isFile && it.extension.lowercase() in exts && it.lastModified() >= since && it.absolutePath !in claimed }
            .maxByOrNull { it.lastModified() }
        if (direct != null) return direct

        // 2) MediaStore (працює і з READ_MEDIA_AUDIO)
        return try {
            val proj = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.RELATIVE_PATH)
            val sel = "${MediaStore.Audio.Media.DATE_ADDED} >= ? AND (${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?)"
            val args = arrayOf((since / 1000).toString(), "%Recordings/Call%", "Call/%")
            ctx.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj, sel, args,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { c ->
                if (c.moveToFirst()) c.getString(1)?.let(::File)?.takeIf { it.exists() && it.absolutePath !in claimed } else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore query failed", e); null
        }
    }
}
