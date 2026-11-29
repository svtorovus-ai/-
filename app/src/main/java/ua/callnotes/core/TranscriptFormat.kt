package ua.callnotes.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TranscriptFormat {
    fun ts(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
    }

    fun readSegments(f: File): List<KeyPoints.Seg> =
        if (!f.exists()) emptyList() else f.readLines().mapNotNull { line ->
            val p = line.split('\t', limit = 3)
            if (p.size < 3) null else KeyPoints.Seg(p[0].toLongOrNull() ?: 0, p[1].toLongOrNull() ?: 0, p[2])
        }

    fun header(rec: CallRecord): String {
        val dir = when (rec.direction) { "in" -> "📥 Вхідний"; "out" -> "📤 Вихідний"; else -> "📞 Дзвінок" }
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("uk")).format(Date(rec.startedAt))
        val who = listOfNotNull(rec.contact, rec.number?.takeIf { it != rec.contact }).joinToString(" · ").ifEmpty { "Невідомий" }
        return "$dir · ${rec.appLabel} · $who\n🕐 $date · ⏱ ${ts(rec.durationSec * 1000)}"
    }

    fun keyPointsText(points: List<KeyPoints.Seg>): String =
        if (points.isEmpty()) "— нічого конкретного (ні дат, ні грошей, ні домовленостей)"
        else points.joinToString("\n") { "• [${ts(it.t0Ms)}] ${it.text}" }

    fun fullText(segs: List<KeyPoints.Seg>): String =
        segs.joinToString("\n") { "[${ts(it.t0Ms)}] ${it.text.trim()}" }

    fun document(rec: CallRecord, segs: List<KeyPoints.Seg>, withFull: Boolean = true): String = buildString {
        append(header(rec)).append("\n\n")
        append("🔑 ТЕЗИ\n").append(rec.keyPoints ?: keyPointsText(KeyPoints.extract(segs))).append('\n')
        if (withFull) {
            append("\n📝 ПОВНИЙ ТЕКСТ\n")
            append(if (segs.isEmpty()) "— тиша або нерозбірливо" else fullText(segs)).append('\n')
        }
        rec.warning?.let { append("\n⚠️ ").append(it).append('\n') }
    }
}
