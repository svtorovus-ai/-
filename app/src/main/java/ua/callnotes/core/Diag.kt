package ua.callnotes.core

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Наскрізний журнал. Пише і в logcat, і у файл у ПУБЛІЧНІЙ теці (Documents/CallNotes/logs),
 * щоб лог пережив перевстановлення додатка і його було видно у файловому менеджері.
 * Кільцевий: тримаємо останні ~0.5 МБ, старе прибираємо.
 */
object Diag {
    private const val TAG = "CallNotes"
    private const val MAX = 512 * 1024
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val mem = ConcurrentLinkedQueue<String>() // останнє для швидкого показу в UI
    @Volatile private var file: File? = null
    @Volatile private var app: Context? = null

    fun init(ctx: Context) {
        app = ctx.applicationContext
        file = runCatching {
            File(Records.savedRoot, "logs").apply { mkdirs() }.let { File(it, "callnotes.log") }
        }.getOrNull()
        i("Diag", "=== старт v${versionName()} (Android ${Build.VERSION.RELEASE}, ${Build.MODEL}) ===")
    }

    private fun versionName(): String = try {
        app?.packageManager?.getPackageInfo(app!!.packageName, 0)?.versionName ?: "?"
    } catch (_: Exception) { "?" }

    fun i(tag: String, msg: String) = write("I", tag, msg)
    fun w(tag: String, msg: String) = write("W", tag, msg)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        write("E", tag, msg + (t?.let { "\n" + Log.getStackTraceString(it) } ?: ""))

    private fun write(level: String, tag: String, msg: String) {
        val line = "${fmt.format(Date())} $level/$tag: $msg"
        when (level) { "E" -> Log.e(TAG, "$tag: $msg"); "W" -> Log.w(TAG, "$tag: $msg"); else -> Log.i(TAG, "$tag: $msg") }
        mem.add(line); while (mem.size > 400) mem.poll()
        val f = file ?: return
        try {
            synchronized(this) {
                f.appendText(line + "\n")
                if (f.length() > MAX + 128 * 1024) {
                    val keep = f.readText().takeLast(MAX)
                    f.writeText(keep.substringAfter('\n'))
                }
            }
        } catch (_: Exception) {}
    }

    /** Останні рядки з пам'яті (для екрана «Логи»). */
    fun recent(): String = mem.joinToString("\n")

    fun full(): String = file?.takeIf { it.exists() }?.runCatching { readText() }?.getOrNull() ?: recent()

    fun path(): String = file?.absolutePath ?: "(лог у пам'яті)"

    fun clear() {
        mem.clear()
        runCatching { file?.writeText("") }
        i("Diag", "лог очищено")
    }
}
