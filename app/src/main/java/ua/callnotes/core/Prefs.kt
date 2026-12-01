package ua.callnotes.core

import android.content.Context
import android.content.SharedPreferences

class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("callnotes", Context.MODE_PRIVATE)

    /** Вартовий має бути увімкнений (щоб після перезавантаження нагадати запустити). */
    var guardEnabled: Boolean
        get() = sp.getBoolean("guard", false)
        set(v) = sp.edit().putBoolean("guard", v).apply()

    /** GSM: SAMSUNG — підхоплювати файл вбудованого запису Samsung; OWN — писати самим з мікрофона. */
    var gsmMode: String
        get() = sp.getString("gsm_mode", GSM_SAMSUNG)!!
        set(v) = sp.edit().putString("gsm_mode", v).apply()

    var recordVoip: Boolean
        get() = sp.getBoolean("rec_voip", true)
        set(v) = sp.edit().putBoolean("rec_voip", v).apply()

    /** Месенджери: SCREEN — брати звук із вбудованого «Запису екрана» Samsung (обидві сторони); MIC — свій мікрофон. */
    var voipMode: String
        get() = sp.getString("voip_mode", VOIP_SCREEN)!!
        set(v) = sp.edit().putString("voip_mode", v).apply()

    /** На початку дзвінка в месенджері розгортати шторку з плиткою «Запис екрана». */
    var autoScreen: Boolean
        get() = sp.getBoolean("auto_screen", true)
        set(v) = sp.edit().putBoolean("auto_screen", v).apply()

    /** Чи показували вже разове попередження, що GSM-запис Samsung не знайдено. */
    var samsungWarnShown: Boolean
        get() = sp.getBoolean("samsung_warn", false)
        set(v) = sp.edit().putBoolean("samsung_warn", v).apply()

    /** Вмикати запис екрана самому через бездротове налагодження (після разового спарювання). */
    var adbAuto: Boolean
        get() = sp.getBoolean("adb_auto", true)
        set(v) = sp.edit().putBoolean("adb_auto", v).apply()

    /** Після дзвінка самому зупиняти запис екрана (кнопкою з повідомлення Samsung). */
    var autoStopScreen: Boolean
        get() = sp.getBoolean("auto_stop_screen", true)
        set(v) = sp.edit().putBoolean("auto_stop_screen", v).apply()

    /** Нагадувати ввімкнути запис екрана на початку дзвінка в месенджері. */
    var remindScreen: Boolean
        get() = sp.getBoolean("remind_screen", true)
        set(v) = sp.edit().putBoolean("remind_screen", v).apply()

    /** Скільки хвилин після дзвінка чекати, поки зупиниш запис екрана. */
    var screenWaitMin: Int
        get() = sp.getInt("screen_wait", 15)
        set(v) = sp.edit().putInt("screen_wait", v).apply()

    /** android.media.MediaRecorder.AudioSource.* */
    var audioSource: Int
        get() = sp.getInt("audio_source", android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION)
        set(v) = sp.edit().putInt("audio_source", v).apply()

    var askAfterCall: Boolean
        get() = sp.getBoolean("ask", true)
        set(v) = sp.edit().putBoolean("ask", v).apply()

    var autoTranscribe: Boolean
        get() = sp.getBoolean("auto_tr", true)
        set(v) = sp.edit().putBoolean("auto_tr", v).apply()

    var deleteSamsungOriginal: Boolean
        get() = sp.getBoolean("del_orig", true)
        set(v) = sp.edit().putBoolean("del_orig", v).apply()

    var model: String
        get() = sp.getString("model", Models.DEFAULT.id)!!
        set(v) = sp.edit().putString("model", v).apply()

    /** uk / ru / en / auto. Автовизначення на телефонних розмовах промахується (видає фарсі/англійську) — тому uk. */
    var language: String
        get() = sp.getString("lang", "uk")!!
        set(v) = sp.edit().putString("lang", v).apply()

    var useVad: Boolean
        get() = sp.getBoolean("vad", true)
        set(v) = sp.edit().putBoolean("vad", v).apply()

    /** Що слати в Signal: true — тези + повний текст, false — тільки тези. */
    var signalFullText: Boolean
        get() = sp.getBoolean("sig_full", true)
        set(v) = sp.edit().putBoolean("sig_full", v).apply()

    /** Мінімальна тривалість розмови, коротші — викидаємо без питань. */
    var minSeconds: Int
        get() = sp.getInt("min_sec", 3)
        set(v) = sp.edit().putInt("min_sec", v).apply()

    companion object {
        const val GSM_SAMSUNG = "samsung"
        const val GSM_OWN = "own"
        const val VOIP_SCREEN = "screen"
        const val VOIP_MIC = "mic"
    }
}
