package ua.callnotes.service

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.delay
import ua.callnotes.core.Diag
import java.io.File

/**
 * Пошук файлу вбудованого запису дзвінків Samsung (Телефон → Налаштування → Запис викликів →
 * Автоматично записувати). Шлях різниться між версіями One UI і регіонами, тому шукаємо широко.
 */
object SamsungRecordings {
    private const val TAG = "SamsungRec"
    private val exts = setOf("m4a", "amr", "3gp", "mp3", "aac", "wav", "ogg", "awb")
    /** Файли, вже прив'язані до якогось дзвінка — щоб не підсунути один файл двом розмовам. */
    private val claimed = mutableSetOf<String>()
    fun claim(f: File) { claimed += f.absolutePath }

    /** Теки, де різні прошивки тримають запис дзвінків. */
    private fun dirs(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val names = listOf(
            "Recordings/Call", "Recordings/Call recordings", "Recordings/Calls",
            "Call", "Calls", "Sounds/Call", "Recordings/Voice Recorder/Call",
            "Android/data/com.samsung.android.dialer/files", "CallRecordings", "Record/Call",
        )
        return names.map { File(root, it) }.filter { it.isDirectory }
    }

    /** Усі теки Recordings/Sounds на один рівень углиб — раптом запис в іншій підтеці. */
    private fun broadDirs(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        return listOf("Recordings", "Sounds").map { File(root, it) }
            .flatMap { (it.listFiles()?.filter(File::isDirectory) ?: emptyArray<File>().toList()) + it }
    }

    /** Чекаємо до [timeoutMs], поки Samsung допише файл після кінця дзвінка. */
    suspend fun await(ctx: Context, callStart: Long, timeoutMs: Long = 40_000): File? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var candidate: File? = null
        var lastSize = -1L
        while (System.currentTimeMillis() < deadline) {
            val f = find(ctx, callStart)
            if (f != null) {
                if (f == candidate && f.length() == lastSize && f.length() > 0) {
                    Diag.i(TAG, "знайшов запис дзвінка: ${f.absolutePath} (${f.length() / 1024}КБ)")
                    return f
                }
                candidate = f; lastSize = f.length()
            }
            delay(1500)
        }
        if (candidate == null) Diag.w(TAG, "запис дзвінка не знайдено. ${diagnose()}")
        return candidate
    }

    fun find(ctx: Context, callStart: Long): File? {
        val since = callStart - 3_000
        fun fresh(f: File) = f.isFile && f.extension.lowercase() in exts &&
            f.lastModified() >= since && f.length() > 0 && f.absolutePath !in claimed

        // 1) Відомі теки + Recordings/Sounds на рівень углиб
        (dirs() + broadDirs()).flatMap { d -> d.listFiles()?.toList() ?: emptyList() }
            .filter(::fresh).maxByOrNull { it.lastModified() }?.let { return it }

        // 2) MediaStore: будь-яке свіже аудіо (без фільтра теки — назва теки різна)
        return try {
            val proj = arrayOf(MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.DATE_ADDED)
            ctx.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
                "${MediaStore.Audio.Media.DATE_ADDED} >= ?", arrayOf((since / 1000).toString()),
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { c ->
                val path = MediaStore.Audio.Media.DATA.let { c.getColumnIndex(it) }
                val rel = MediaStore.Audio.Media.RELATIVE_PATH.let { c.getColumnIndex(it) }
                while (c.moveToNext()) {
                    val relPath = c.getString(rel)?.lowercase() ?: ""
                    // беремо лише те, що схоже на запис дзвінка, а не будь-яке аудіо
                    if (!relPath.contains("call") && !relPath.contains("record")) continue
                    val f = c.getString(path)?.let(::File) ?: continue
                    if (f.exists() && f.absolutePath !in claimed) return f
                }
                null
            }
        } catch (e: Exception) {
            Diag.w(TAG, "MediaStore query failed: ${e.message}"); null
        }
    }

    /** Для лога: які теки існують і що в них найсвіжіше. */
    fun diagnose(): String {
        val all = (dirs() + broadDirs()).distinct()
        if (all.isEmpty()) return "теки запису дзвінків не знайдено (Доступ до всіх файлів?)"
        return all.joinToString("; ") { d ->
            val newest = d.listFiles()?.filter { it.isFile }?.maxByOrNull { it.lastModified() }
            "${d.name}: " + (newest?.let { "${it.name} (${(System.currentTimeMillis() - it.lastModified()) / 1000}с тому)" } ?: "порожньо")
        }.take(500)
    }
}
