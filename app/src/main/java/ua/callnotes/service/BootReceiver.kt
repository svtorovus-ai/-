package ua.callnotes.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ua.callnotes.core.Notifier
import ua.callnotes.core.Prefs

/**
 * Android 14+ забороняє стартувати сервіс з мікрофоном прямо з BOOT_COMPLETED.
 * Тому після перезавантаження просто просимо тапнути — MainActivity підніме вартового.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED) return
        if (!Prefs(ctx).guardEnabled) return
        Notifier.createChannels(ctx)
        Notifier.info(ctx, BOOT_NOTIF, "⚠️ Запис дзвінків вимкнений", "Телефон перезавантажився. Тапни, щоб знову ввімкнути запис.")
    }
    companion object { const val BOOT_NOTIF = 42 }
}
