package ua.callnotes.service

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.delay
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Записи вбудованого «Запису екрана» Samsung. Це системний додаток, тож він бачить звук
 * VoIP-дзвінка, який стороннім додаткам Android не віддає. Ми лише забираємо готове відео
 * і витягуємо з нього аудіодоріжку.
 *
 * Samsung пише в DCIM/Screen recordings/Screen_Recording_yyyyMMdd_HHmmss_<Додаток>.mp4;
 * поки запис іде, файл лежить під прихованим іменем ".pending-…".
 */
object ScreenRecordings {
    private const val TAG = "ScreenRec"
    private val claimed = mutableSetOf<String>()
    private val nameTs = Regex("(\\d{8})_(\\d{6})")

    private fun dirs(): List<File> {
        val root = Environment.getExternalStorageDirectory()
        return listOf("DCIM/Screen recordings", "DCIM/Screenrecorder", "Movies/Screen recordings", "Movies/Screenrecorder", "DCIM/ScreenRecorder")
            .map { File(root, it) }.filter { it.isDirectory }
    }

    private fun all(): List<File> = dirs().flatMap { it.listFiles()?.toList() ?: emptyList() }.filter { it.isFile }

    /** Запис екрана йде саме зараз (є свіжий pending-файл або файл, що росте). */
    fun recordingNow(since: Long): Boolean =
        // Активний запис Samsung — це .pending-файл, що РОСТЕ (>100КБ), або свіжий готовий файл.
        // Порожній 0-байтний .pending (діалог/відлік) не рахуємо.
        all().any {
            it.length() > 100 * 1024 &&
                it.lastModified() >= System.currentTimeMillis() - 7_000 && it.lastModified() >= since
        }

    /** Надійний детектор: ongoing-сповіщення Samsung «йде запис» АБО свіжий файл. */
    fun isRecording(since: Long): Boolean =
        CallNotificationListener.screenRecordingNotification() != null || recordingNow(since)

    /** Для логів: що зараз у теках записів екрана. */
    fun snapshot(): String {
        val notif = CallNotificationListener.screenRecordingActions()
        val files = all().sortedByDescending { it.lastModified() }.take(3)
            .joinToString("; ") { "${it.name} (${(System.currentTimeMillis() - it.lastModified()) / 1000}с тому, ${it.length() / 1024}КБ)" }
        return "сповіщення-запису=${notif ?: "нема"}; файли=[${files.ifEmpty { "нема" }}]"
    }

    /** Час старту із назви файлу (якщо Samsung його туди поклав). */
    private fun startFromName(f: File): Long? = nameTs.find(f.name)?.let { m ->
        runCatching { SimpleDateFormat("yyyyMMddHHmmss", Locale.US).parse(m.groupValues[1] + m.groupValues[2])?.time }.getOrNull()
    }

    /** Готовий (не pending) запис, що перекривається з дзвінком [callStart; callEnd]. */
    private fun findFinished(callStart: Long, callEnd: Long): File? =
        all().filter { f ->
            !f.name.startsWith(".") &&
                f.extension.lowercase() in setOf("mp4", "m4a", "3gp", "webm") &&
                f.absolutePath !in claimed &&
                f.lastModified() >= callStart - 2_000 &&                       // закінчився після початку дзвінка
                (startFromName(f)?.let { it <= callEnd + 5_000 } ?: true)       // почався до кінця дзвінка
        }.maxByOrNull { it.lastModified() }

    /**
     * Чекаємо, поки користувач зупинить запис екрана (може зробити це вже після дзвінка).
     * Якщо за хвилину після дзвінка запис навіть не з'явився — не вмикали, повертаємо null.
     */
    suspend fun await(callStart: Long, callEnd: Long, timeoutMs: Long): File? {
        val deadline = System.currentTimeMillis() + timeoutMs
        var candidate: File? = null
        var lastSize = -1L
        var sawActivity = false
        while (System.currentTimeMillis() < deadline) {
            val f = findFinished(callStart, callEnd)
            if (f != null) {
                if (f == candidate && f.length() == lastSize && f.length() > 0) return f
                candidate = f; lastSize = f.length()
            } else {
                if (recordingNow(callStart)) sawActivity = true
                // Через хвилину після дзвінка нема ні готового файлу, ні активного запису — значить не вмикали
                if (!sawActivity && System.currentTimeMillis() - callEnd > 60_000) return null
            }
            delay(2_000)
        }
        return candidate
    }

    fun claim(f: File) { claimed += f.absolutePath }

    /** Копіює аудіодоріжку в m4a без перекодування. false — якщо доріжки нема або muxer не впорався. */
    fun extractAudio(src: File, dst: File): Boolean {
        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            ex.setDataSource(src.absolutePath)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            muxer = MediaMuxer(dst.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val out = muxer.addTrack(fmt)
            muxer.start()
            val buf = ByteBuffer.allocate(fmt.takeIf { it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) }?.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) ?: (1 shl 20))
            val info = MediaCodec.BufferInfo()
            var samples = 0
            while (true) {
                info.size = ex.readSampleData(buf, 0)
                if (info.size < 0) break
                info.offset = 0
                info.presentationTimeUs = ex.sampleTime
                info.flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                muxer.writeSampleData(out, buf, info)
                samples++
                ex.advance()
            }
            muxer.stop()
            samples > 0 && dst.length() > 1024
        } catch (e: Exception) {
            Log.w(TAG, "extract failed", e)
            dst.delete(); false
        } finally {
            runCatching { muxer?.release() }
            ex.release()
        }
    }
}
