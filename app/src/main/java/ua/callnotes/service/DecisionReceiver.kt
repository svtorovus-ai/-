package ua.callnotes.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ua.callnotes.core.Notifier
import ua.callnotes.core.Prefs
import ua.callnotes.core.Records
import ua.callnotes.core.Transcriber

/** Кнопки «Зберегти» / «Видалити» в повідомленні після дзвінка. */
class DecisionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        Records.init(ctx)
        Notifier.cancel(ctx, id)
        when (intent.action) {
            ACTION_SAVE -> decideSave(ctx, id)
            ACTION_DELETE -> Records.discard(id)
        }
    }

    companion object {
        const val EXTRA_ID = "id"
        const val ACTION_SAVE = "ua.callnotes.SAVE"
        const val ACTION_DELETE = "ua.callnotes.DELETE"

        fun decideSave(ctx: Context, id: String) {
            val prefs = Prefs(ctx)
            val rec = Records.keep(id, prefs.deleteSamsungOriginal) ?: return
            if (prefs.autoTranscribe && rec.audio != null) {
                Transcriber.enqueue(rec)
                // Розшифровку крутить вартовий; якщо його нема — піднімаємо (тап по повідомленню це дозволяє)
                CallGuardService.ensureRunning(ctx)
            }
        }
    }
}
