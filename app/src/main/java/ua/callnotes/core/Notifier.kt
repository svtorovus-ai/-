package ua.callnotes.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import ua.callnotes.R
import ua.callnotes.service.DecisionReceiver
import ua.callnotes.ui.MainActivity
import ua.callnotes.ui.ShareActivity

object Notifier {
    const val CH_GUARD = "guard"
    const val CH_ASK = "ask"
    const val CH_DONE = "done"
    const val ID_GUARD = 1

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_GUARD, "Вартовий дзвінків", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Постійне повідомлення, без нього Android вб'є запис"
            setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(CH_ASK, "Зберегти чи видалити", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Питання після кожної розмови"
        })
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Розшифровка готова", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun openApp(ctx: Context, recId: String? = null): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        recId?.let { i.putExtra(MainActivity.EXTRA_REC, it) }
        return PendingIntent.getActivity(ctx, recId?.hashCode() ?: 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun guard(ctx: Context, text: String): Notification =
        NotificationCompat.Builder(ctx, CH_GUARD)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("CallNotes на чатах")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openApp(ctx))
            .build()

    fun updateGuard(ctx: Context, text: String) {
        ctx.getSystemService(NotificationManager::class.java).notify(ID_GUARD, guard(ctx, text))
    }

    private fun action(ctx: Context, rec: CallRecord, action: String, title: String): NotificationCompat.Action {
        val i = Intent(ctx, DecisionReceiver::class.java).setAction(action).putExtra(DecisionReceiver.EXTRA_ID, rec.id)
        val pi = PendingIntent.getBroadcast(ctx, (rec.id + action).hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Action.Builder(0, title, pi).build()
    }

    fun ask(ctx: Context, rec: CallRecord) {
        val text = buildString {
            append("${rec.appLabel} · ${rec.who} · ${TranscriptFormat.ts(rec.durationSec * 1000)}")
            rec.warning?.let { append("\n⚠️ ").append(it) }
        }
        val n = NotificationCompat.Builder(ctx, CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Зберегти розмову?")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openApp(ctx, rec.id))
            .addAction(action(ctx, rec, DecisionReceiver.ACTION_SAVE, "💾 Зберегти"))
            .addAction(action(ctx, rec, DecisionReceiver.ACTION_DELETE, "🗑 Видалити"))
            .setAutoCancel(false)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(rec.id.hashCode(), n)
    }

    const val ID_SCREEN_REMINDER = 7

    /** На початку дзвінка в месенджері: «увімкни запис екрана». */
    fun remindScreen(ctx: Context, app: String) {
        val n = NotificationCompat.Builder(ctx, CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("🔴 $app: увімкни «Запис екрана»")
            .setContentText("Шторка → Запис екрана (звук: мультимедіа та мікрофон). Зупини після дзвінка.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setTimeoutAfter(120_000)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(ID_SCREEN_REMINDER, n)
    }

    fun remindStopScreen(ctx: Context) {
        val n = NotificationCompat.Builder(ctx, CH_ASK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("⏹ Зупини «Запис екрана»")
            .setContentText("Дзвінок закінчився, а Samsung не дав зупинити запис автоматично.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setTimeoutAfter(300_000)
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(ID_SCREEN_REMINDER, n)
    }

    fun cancelScreenReminder(ctx: Context) =
        ctx.getSystemService(NotificationManager::class.java).cancel(ID_SCREEN_REMINDER)

    fun cancel(ctx: Context, rec: String) =
        ctx.getSystemService(NotificationManager::class.java).cancel(rec.hashCode())

    fun transcribed(ctx: Context, rec: CallRecord) {
        val signal = PendingIntent.getActivity(
            ctx, (rec.id + "sig").hashCode(),
            Intent(ctx, ShareActivity::class.java).putExtra(ShareActivity.EXTRA_ID, rec.id).putExtra(ShareActivity.EXTRA_SIGNAL, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val body = rec.keyPoints ?: "Текст готовий"
        val n = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("📝 ${rec.appLabel} · ${rec.who}")
            .setContentText(body.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openApp(ctx, rec.id))
            .addAction(NotificationCompat.Action.Builder(0, "📨 В Signal", signal).build())
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(rec.id.hashCode(), n)
    }

    fun info(ctx: Context, id: Int, title: String, text: String) {
        val n = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }
}
