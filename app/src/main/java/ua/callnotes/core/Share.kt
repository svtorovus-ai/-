package ua.callnotes.core

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent

object Share {
    const val SIGNAL = "org.thoughtcrime.securesms"
    /** Signal ріже текст >~64 КБ у вкладення; лишаємо запас. */
    private const val MAX = 60_000

    fun text(rec: CallRecord, full: Boolean): String {
        val segs = TranscriptFormat.readSegments(rec.segmentsFile)
        val doc = TranscriptFormat.document(rec, segs, full)
        return if (doc.length <= MAX) doc else doc.take(MAX) + "\n… (обрізано, повний текст у додатку)"
    }

    /** Відкриває Signal з готовим текстом — лишається вибрати «Нотатки для себе» і тиснути «Надіслати». */
    fun toSignal(ctx: Context, rec: CallRecord, full: Boolean): Boolean {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text(rec, full))
            .setPackage(SIGNAL)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(i); true } catch (e: ActivityNotFoundException) { anywhere(ctx, rec, full); false }
    }

    fun anywhere(ctx: Context, rec: CallRecord, full: Boolean) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text(rec, full))
        ctx.startActivity(Intent.createChooser(i, "Куди скинути").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
