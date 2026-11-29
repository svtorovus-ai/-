package ua.callnotes.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import ua.callnotes.whisper.AudioDecoder
import ua.callnotes.whisper.WhisperNative
import java.io.File

/** Черга розшифровки. Живе в процесі, споживач запускається з CallGuardService. */
object Transcriber {
    private const val TAG = "Transcriber"
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val queued = mutableSetOf<String>()
    private var worker: Job? = null

    private val _busy = MutableStateFlow<String?>(null)
    /** id запису, що зараз розшифровується. */
    val busy: StateFlow<String?> = _busy

    fun enqueue(rec: CallRecord) {
        synchronized(queued) { if (!queued.add(rec.id)) return }
        rec.state = RecState.QUEUED
        rec.progress = 0
        Records.write(rec)
        queue.trySend(rec.id)
    }

    fun cancelCurrent() = WhisperNative.cancel()

    fun start(ctx: Context, scope: CoroutineScope) {
        if (worker?.isActive == true) return
        val app = ctx.applicationContext
        // Підхоплюємо те, що лишилось у черзі до перезапуску
        Records.all().filter { it.state == RecState.QUEUED }.forEach {
            synchronized(queued) { queued.remove(it.id) }
            enqueue(it)
        }
        worker = scope.launch(Dispatchers.Default) {
            var ctxPtr = 0L
            var loadedModel: String? = null
            try {
                while (true) {
                    // Тримаємо модель у пам'яті, поки є робота; 2 хв простою — вивантажуємо
                    val id = withTimeoutOrNull(120_000) { queue.receive() }
                    if (id == null) {
                        if (ctxPtr != 0L) { WhisperNative.freeContext(ctxPtr); ctxPtr = 0; loadedModel = null }
                        continue
                    }
                    synchronized(queued) { queued.remove(id) }
                    val rec = Records.find(id) ?: continue
                    val prefs = Prefs(app)
                    val model = Models.byId(prefs.model)
                    if (!ModelManager.isReady(app, model)) {
                        fail(app, rec, "Модель ${model.title} не завантажена — Налаштування → Модель")
                        continue
                    }
                    if (loadedModel != model.id) {
                        if (ctxPtr != 0L) WhisperNative.freeContext(ctxPtr)
                        ctxPtr = WhisperNative.initContext(ModelManager.file(app, model).absolutePath)
                        loadedModel = if (ctxPtr != 0L) model.id else null
                    }
                    if (ctxPtr == 0L) { fail(app, rec, "Не вдалося завантажити модель (битий файл? перекачай)"); continue }
                    _busy.value = id
                    try {
                        run(app, rec, ctxPtr, prefs)
                    } catch (e: Throwable) {
                        Log.e(TAG, "transcribe failed", e)
                        if (!isActive) {
                            // вартового зупинили — повернемо в чергу, догонимо при наступному старті
                            rec.state = RecState.QUEUED; Records.write(rec)
                        } else fail(app, rec, "Розшифровка зупинена або впала: ${e.message}")
                    } finally {
                        _busy.value = null
                    }
                }
            } finally {
                if (ctxPtr != 0L) WhisperNative.freeContext(ctxPtr)
            }
        }
    }

    private fun fail(ctx: Context, rec: CallRecord, why: String) {
        Diag.e("Transcriber", "провал ${rec.id}: $why")
        rec.state = RecState.FAILED
        rec.warning = why
        Records.write(rec)
        Notifier.info(ctx, rec.id.hashCode(), "Не розшифрував: ${rec.who}", why)
    }

    private fun run(ctx: Context, rec: CallRecord, ptr: Long, prefs: Prefs) {
        val audio = rec.audio ?: return fail(ctx, rec, "Аудіофайл зник")
        rec.state = RecState.TRANSCRIBING
        rec.progress = 0
        Records.write(rec)

        val decoder = AudioDecoder(audio)
        val totalMs = decoder.durationMs().coerceAtLeast(1)
        Diag.i("Transcriber", "старт ${rec.id}: ${audio.name} ${audio.length()/1024}КБ ~${totalMs/1000}с модель=${Models.byId(prefs.model).title}")
        val lang = prefs.language
        val prompt = when (lang) {
            "uk" -> "Телефонна розмова. Говоримо українською."
            "ru" -> "Телефонный разговор."
            else -> null
        }
        val vad = if (prefs.useVad && ModelManager.vadReady(ctx)) ModelManager.vadFile(ctx).absolutePath else null
        val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(2, 6)

        val tmp = File(rec.dir, "segments.tsv.part")
        tmp.delete()
        val all = mutableListOf<KeyPoints.Seg>()
        var lastWrite = 0L

        decoder.decode { samples, offsetMs ->
            val chunkMs = samples.size * 1000L / AudioDecoder.TARGET_RATE
            val out = WhisperNative.transcribe(ptr, samples, lang, threads, prompt, vad) { p ->
                val overall = ((offsetMs + chunkMs * p / 100) * 100 / totalMs).toInt().coerceIn(0, 99)
                val now = System.currentTimeMillis()
                if (overall != rec.progress && now - lastWrite > 1500) {
                    rec.progress = overall; lastWrite = now; Records.write(rec)
                }
            } ?: throw IllegalStateException("whisper повернув помилку або скасовано")
            val segs = out.lineSequence().mapNotNull { line ->
                val p = line.split('\t', limit = 3)
                if (p.size < 3 || p[2].isBlank()) null
                else KeyPoints.Seg(p[0].toLong() + offsetMs, p[1].toLong() + offsetMs, p[2].trim())
            }.filterNot { isHallucination(it.text) }.toList()
            all += segs
            tmp.appendText(segs.joinToString("") { "${it.t0Ms}\t${it.t1Ms}\t${it.text}\n" })
        }

        tmp.renameTo(rec.segmentsFile)
        rec.keyPoints = TranscriptFormat.keyPointsText(KeyPoints.extract(all))
        rec.language = lang
        Diag.i("Transcriber", "готово ${rec.id}: сегментів=${all.size}")
        rec.state = RecState.DONE
        rec.progress = 100
        rec.transcriptFile.writeText(TranscriptFormat.document(rec, all, true))
        Records.write(rec)
        Notifier.transcribed(ctx, rec)
    }

    /** Типові фантомні фрази whisper на тиші/музиці. */
    private val junk = Regex(
        "^(\\[.*]|\\(.*\\)|продовження слідує|.*субтитр.*|дякую за перегляд|спасибо за просмотр|подпишитесь|підписуйтесь|thank you\\.?|you)[.!… ]*$",
        RegexOption.IGNORE_CASE,
    )
    private fun isHallucination(t: String) = junk.containsMatchIn(t.trim()) || t.trim().length < 2
}
