package ua.callnotes.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Дивимось на повідомлення месенджерів, щоб знати: (1) що це справді дзвінок, а не голосове,
 * (2) з яким додатком і (3) з ким розмова — назва контакту в заголовку повідомлення про дзвінок.
 */
class CallNotificationListener : NotificationListenerService() {

    data class VoipCall(val pkg: String, val label: String, val contact: String?, val seenAt: Long, val incoming: Boolean)

    override fun onListenerConnected() {
        instance = this
        try { activeNotifications?.forEach(::inspect) } catch (_: Exception) {}
    }

    override fun onListenerDisconnected() { instance = null }

    override fun onNotificationPosted(sbn: StatusBarNotification) = inspect(sbn)

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val c = current ?: return
        if (sbn.packageName == c.pkg && isCall(sbn)) lastEnded = System.currentTimeMillis()
    }

    private fun inspect(sbn: StatusBarNotification) {
        val label = MESSENGERS[sbn.packageName] ?: return
        if (!isCall(sbn)) return
        val n = sbn.notification
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val callPerson = if (android.os.Build.VERSION.SDK_INT >= 33)
            ex.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)?.name?.toString()
        else @Suppress("DEPRECATION") (ex.getParcelable<android.app.Person>(Notification.EXTRA_CALL_PERSON))?.name?.toString()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().lowercase()
        val incoming = n.fullScreenIntent != null || INCOMING_WORDS.any { it in text }
        val contact = (callPerson ?: title)?.takeUnless { t -> GENERIC_TITLES.any { t.lowercase().contains(it) } }
        val prev = current
        current = VoipCall(
            pkg = sbn.packageName,
            label = label,
            contact = contact ?: prev?.takeIf { it.pkg == sbn.packageName }?.contact,
            seenAt = System.currentTimeMillis(),
            // якщо бачили дзвінок як вхідний — лишаємо вхідним, навіть коли повідомлення змінилось на «триває»
            incoming = incoming || (prev?.pkg == sbn.packageName && prev.incoming && System.currentTimeMillis() - prev.seenAt < 120_000),
        )
    }

    private fun isCall(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification
        if (n.category == Notification.CATEGORY_CALL) return true
        if (n.extras.getString(Notification.EXTRA_TEMPLATE)?.contains("CallStyle") == true) return true
        // Деякі (Telegram, старі збірки) не ставлять категорію — ловимо по тексту
        val t = (n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "").lowercase()
        return (sbn.isOngoing || n.fullScreenIntent != null) && CALL_WORDS.any { it in t }
    }

    companion object {
        private const val SMARTCAPTURE = "com.samsung.android.app.smartcapture"
        private val STOP_WORDS = listOf("зупин", "стоп", "stop", "остан", "заверш", "finish", "end")

        /**
         * Повідомлення Samsung ПІД ЧАС реального запису — воно має кнопки (Пауза/Зупинити).
         * Діалог «Почати записування?» теж має ongoing-повідомлення, але БЕЗ кнопок — його не рахуємо.
         */
        fun screenRecordingNotification(): StatusBarNotification? = try {
            instance?.activeNotifications?.firstOrNull {
                it.packageName == SMARTCAPTURE && it.isOngoing && !it.notification.actions.isNullOrEmpty()
            }
        } catch (_: Exception) { null }

        /**
         * Тиснемо кнопку «Зупинити» в повідомленні запису екрана Samsung.
         * PendingIntent з чужого повідомлення може надіслати будь-хто з доступом до сповіщень — це і є лазівка.
         * @return опис, що натиснули, або null
         */
        fun stopScreenRecording(): String? {
            val sbn = screenRecordingNotification() ?: return null
            val actions = sbn.notification.actions.orEmpty()
            val stop = actions.firstOrNull { a -> STOP_WORDS.any { a.title?.toString()?.lowercase()?.contains(it) == true } }
                // нема підпису — у Samsung стоп зазвичай остання кнопка
                ?: actions.lastOrNull()
                ?: return null
            return try { stop.actionIntent.send(); "«${stop.title}»" } catch (e: Exception) { null }
        }

        /** Для діагностики: які кнопки є в повідомленні запису екрана. */
        fun screenRecordingActions(): String? =
            screenRecordingNotification()?.notification?.actions?.joinToString { "«${it.title}»" }

        @Volatile var instance: CallNotificationListener? = null
        @Volatile var current: VoipCall? = null
        @Volatile var lastEnded: Long = 0

        /** Свіже повідомлення про дзвінок (останні [maxAgeMs]). */
        fun recentCall(maxAgeMs: Long = 60_000): VoipCall? =
            current?.takeIf { System.currentTimeMillis() - it.seenAt < maxAgeMs }

        val connected get() = instance != null

        val MESSENGERS = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "org.thoughtcrime.securesms" to "Signal",
            "org.telegram.messenger" to "Telegram",
            "org.telegram.messenger.web" to "Telegram",
            "org.telegram.plus" to "Telegram",
            "org.thunderdog.challegram" to "Telegram X",
            "com.viber.voip" to "Viber",
            "com.facebook.orca" to "Messenger",
            "com.instagram.android" to "Instagram",
            "com.skype.raider" to "Skype",
            "com.microsoft.teams" to "Teams",
            "us.zoom.videomeetings" to "Zoom",
            "com.google.android.apps.tachyon" to "Google Meet",
            "com.discord" to "Discord",
            "jp.naver.line.android" to "LINE",
            "com.wire" to "Wire",
            "im.vector.app" to "Element",
            "ch.threema.app" to "Threema",
        )
        private val CALL_WORDS = listOf("дзвін", "дзвон", "виклик", "звон", "звонок", "вызов", "call", "calling", "розмова", "разговор", "voice", "video", "аудіо", "відео")
        private val INCOMING_WORDS = listOf("вхідн", "входящ", "incoming", "дзвонить", "звонит")
        private val GENERIC_TITLES = listOf("whatsapp", "signal", "telegram", "viber", "дзвінок", "звонок", "call", "виклик")
    }
}
