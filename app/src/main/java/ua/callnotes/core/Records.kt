package ua.callnotes.core

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RecState { RECORDING, PENDING, SAVED, QUEUED, TRANSCRIBING, DONE, FAILED }

class CallRecord(
    val id: String,
    val startedAt: Long,
    var endedAt: Long,
    /** "gsm" або пакет месенджера */
    val channel: String,
    val appLabel: String,
    var contact: String? = null,
    var number: String? = null,
    /** "in" / "out" / "?" */
    var direction: String = "?",
    var audioName: String? = null,
    var state: RecState = RecState.RECORDING,
    var warning: String? = null,
    /** Шлях до оригіналу від Samsung (щоб прибрати дубль). */
    var originalPath: String? = null,
    var progress: Int = 0,
    var keyPoints: String? = null,
    var language: String? = null,
) {
    @Transient lateinit var dir: File

    val audio: File? get() = audioName?.let { File(dir, it) }?.takeIf { it.exists() }
    val transcriptFile: File get() = File(dir, "transcript.txt")
    val segmentsFile: File get() = File(dir, "segments.tsv")
    val durationSec: Long get() = ((endedAt - startedAt) / 1000).coerceAtLeast(0)
    val isGsm get() = channel == "gsm"
    val who: String get() = contact ?: number ?: "Невідомий"

    fun toJson() = JSONObject().apply {
        put("id", id); put("startedAt", startedAt); put("endedAt", endedAt)
        put("channel", channel); put("appLabel", appLabel)
        put("contact", contact); put("number", number); put("direction", direction)
        put("audioName", audioName); put("state", state.name); put("warning", warning)
        put("originalPath", originalPath); put("progress", progress)
        put("keyPoints", keyPoints); put("language", language)
    }

    companion object {
        fun fromJson(j: JSONObject) = CallRecord(
            id = j.getString("id"),
            startedAt = j.getLong("startedAt"),
            endedAt = j.optLong("endedAt"),
            channel = j.getString("channel"),
            appLabel = j.optString("appLabel", "?"),
            contact = j.optStringOrNull("contact"),
            number = j.optStringOrNull("number"),
            direction = j.optString("direction", "?"),
            audioName = j.optStringOrNull("audioName"),
            state = runCatching { RecState.valueOf(j.getString("state")) }.getOrDefault(RecState.SAVED),
            warning = j.optStringOrNull("warning"),
            originalPath = j.optStringOrNull("originalPath"),
            progress = j.optInt("progress"),
            keyPoints = j.optStringOrNull("keyPoints"),
            language = j.optStringOrNull("language"),
        )

        private fun JSONObject.optStringOrNull(k: String): String? =
            if (isNull(k) || !has(k)) null else optString(k).takeIf { it.isNotEmpty() }
    }
}

/** Файлове сховище записів: кожна розмова — окрема тека з audio + meta.json + transcript.txt. */
object Records {
    private const val TAG = "Records"
    private const val META = "meta.json"
    private lateinit var app: Context

    private val _version = MutableStateFlow(0)
    /** Інкрементується на кожну зміну — UI на це підписаний. */
    val version: StateFlow<Int> = _version

    fun init(ctx: Context) { app = ctx.applicationContext }

    private val pendingRoot get() = File(app.filesDir, "pending").apply { mkdirs() }

    /** Публічна тека (переживе перевстановлення), якщо дали «Доступ до всіх файлів». */
    val publicRoot: File get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "CallNotes")
    private val privateRoot: File get() = File(app.getExternalFilesDir(null), "CallNotes")

    val savedRoot: File
        get() = (if (Environment.isExternalStorageManager()) publicRoot else privateRoot).apply { mkdirs() }

    fun newRecord(startedAt: Long, channel: String, appLabel: String, direction: String): CallRecord {
        val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt)) + "_" + (startedAt % 1000)
        val rec = CallRecord(id, startedAt, startedAt, channel, appLabel, direction = direction)
        rec.dir = File(pendingRoot, id).apply { mkdirs() }
        write(rec)
        return rec
    }

    fun write(rec: CallRecord) {
        try {
            File(rec.dir, META).writeText(rec.toJson().toString(2))
        } catch (e: Exception) {
            Log.e(TAG, "write meta failed", e)
        }
        _version.value++
    }

    private fun load(dir: File): CallRecord? = try {
        CallRecord.fromJson(JSONObject(File(dir, META).readText())).also { it.dir = dir }
    } catch (e: Exception) { null }

    fun all(): List<CallRecord> {
        val roots = listOf(pendingRoot, publicRoot, privateRoot).distinct()
        return roots.flatMap { r -> r.listFiles()?.filter { it.isDirectory }?.mapNotNull(::load) ?: emptyList() }
            .distinctBy { it.id }
            .sortedByDescending { it.startedAt }
    }

    fun find(id: String): CallRecord? = all().firstOrNull { it.id == id }

    /** «Зберегти»: переносимо з тимчасової теки в постійну з людською назвою. */
    fun keep(id: String, deleteOriginal: Boolean): CallRecord? {
        val rec = find(id) ?: return null
        if (rec.dir.parentFile == pendingRoot) {
            val target = uniqueDir(savedRoot, humanName(rec))
            if (!rec.dir.renameTo(target)) {
                rec.dir.copyRecursively(target, overwrite = true)
                rec.dir.deleteRecursively()
            }
            rec.dir = target
        }
        rec.state = RecState.SAVED
        if (deleteOriginal) deleteOriginal(rec)
        write(rec)
        rec.audio?.let { MediaScannerConnection.scanFile(app, arrayOf(it.absolutePath), null, null) }
        return rec
    }

    /** «Видалити»: зносимо все, включно з оригіналом Samsung, щоб нічого не лишилось. */
    fun discard(id: String) {
        val rec = find(id) ?: return
        deleteOriginal(rec)
        rec.dir.deleteRecursively()
        _version.value++
    }

    private fun deleteOriginal(rec: CallRecord) {
        val p = rec.originalPath ?: return
        val f = File(p)
        // Видаляємо оригінал тільки якщо копія точно на місці: той самий формат — той самий розмір;
        // звук, витягнутий з відео запису екрана, — просто непорожній
        val copy = rec.audio
        val sameFormat = copy != null && copy.extension.equals(f.extension, ignoreCase = true)
        val copyOk = copy != null && (if (sameFormat) copy.length() == f.length() else copy.length() > 1024)
        if (f.exists() && copyOk) {
            if (f.delete()) {
                MediaScannerConnection.scanFile(app, arrayOf(p), null, null)
                rec.originalPath = null
            } else Log.w(TAG, "can't delete original $p (немає доступу до всіх файлів?)")
        } else if (!f.exists()) {
            rec.originalPath = null
        }
    }

    /** Записи, що зависли «в процесі» (наприклад, телефон перезавантажився посеред розмови). */
    fun recoverStale() {
        all().forEach { r ->
            when (r.state) {
                RecState.RECORDING -> { r.state = RecState.PENDING; r.warning = "Запис обірвався (перезапуск?)"; write(r) }
                RecState.TRANSCRIBING -> { r.state = RecState.QUEUED; write(r) }
                else -> {}
            }
        }
    }

    fun humanName(rec: CallRecord): String {
        val ts = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date(rec.startedAt))
        val who = rec.who.replace(Regex("[^\\p{L}\\p{N}+ ._-]"), "").trim().take(40).ifEmpty { "unknown" }
        return "${ts}_${rec.appLabel}_${who}".replace(' ', '_')
    }

    private fun uniqueDir(root: File, name: String): File {
        var f = File(root, name); var i = 2
        while (f.exists()) f = File(root, "${name}_${i++}")
        return f
    }

    fun touch() { _version.value++ }
}
