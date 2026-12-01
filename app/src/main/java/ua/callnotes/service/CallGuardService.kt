package ua.callnotes.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.IBinder
import android.provider.CallLog
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.callnotes.core.CallRecord
import ua.callnotes.core.Diag
import ua.callnotes.core.Notifier
import ua.callnotes.core.Prefs
import ua.callnotes.core.RecState
import ua.callnotes.core.Records
import ua.callnotes.core.Transcriber
import java.io.File

/**
 * Вартовий: постійний foreground-сервіс (тип microphone), який
 *  - ловить GSM-дзвінки через TelephonyCallback,
 *  - ловить VoIP-дзвінки (WhatsApp/Signal/Telegram…) через перехід аудіо в MODE_IN_COMMUNICATION,
 *  - пише розмову (або підхоплює файл Samsung), а після кінця питає «зберегти/видалити»,
 *  - крутить чергу розшифровки.
 * Мікрофон з фону Android дає тільки сервісу, запущеному, поки додаток був на екрані, —
 * тому вартового стартуємо з MainActivity і тримаємо постійно.
 */
class CallGuardService : Service() {

    private enum class Kind { GSM, VOIP }

    private class Session(val rec: CallRecord, val kind: Kind, val recorder: CallRecorder?) {
        var sawCallNotification = false
        /** Запис екрана йшов під час цього дзвінка — значить після дзвінка його зупиняємо ми. */
        var screenDuringCall = false
        var poller: Job? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs
    private lateinit var audio: AudioManager
    private var telephony: TelephonyManager? = null
    private var session: Session? = null

    private var gsmIncoming = false
    private var gsmState = TelephonyManager.CALL_STATE_IDLE
    private var ringSeenAt = 0L
    private var pendingVoipEnd: Job? = null
    private var lastSamsungWarn = 0L

    private val callCallback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) = onGsmState(state)
    }
    private val modeListener = AudioManager.OnModeChangedListener { onAudioMode(it) }
    private val wifiCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            if (!prefs.adbAuto || !AdbShell.pairedFlag(this@CallGuardService)) return
            scope.launch {
                delay(3_000) // хай Wi-Fi устаканиться
                if (session == null) AdbShell.ensureHelper(this@CallGuardService)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Records.init(this)
        Notifier.createChannels(this)
        prefs = Prefs(this)
        audio = getSystemService(AudioManager::class.java)

        startForeground(
            Notifier.ID_GUARD, Notifier.guard(this, idleText()),
            if (android.os.Build.VERSION.SDK_INT >= 34)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
        running = true

        if (granted(Manifest.permission.READ_PHONE_STATE)) {
            telephony = getSystemService(TelephonyManager::class.java).also {
                it.registerTelephonyCallback(mainExecutor, callCallback)
            }
        } else Log.w(TAG, "READ_PHONE_STATE не дали — звичайні дзвінки не ловлю")
        audio.addOnModeChangedListener(mainExecutor, modeListener)
        // Після перезавантаження помічник мертвий — піднімаємо його при першому ж Wi-Fi
        getSystemService(android.net.ConnectivityManager::class.java).registerNetworkCallback(
            android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(),
            wifiCallback,
        )
        scope.launch {
            if (prefs.adbAuto && AdbShell.pairedFlag(this@CallGuardService) && !AdbShell.helperAlive(this@CallGuardService)) {
                val ok = AdbShell.ensureHelper(this@CallGuardService)
                if (!ok) {
                    val onWifi = getSystemService(android.net.ConnectivityManager::class.java).let { cm ->
                        cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
                    }
                    if (!onWifi) Notifier.info(
                        this@CallGuardService, 55, "Автозапис на паузі",
                        "Після перезавантаження, щоб відновити автозапис дзвінків у месенджерах, увімкни Wi-Fi на 10 секунд — підійде будь-який, навіть без інтернету чи роздача з іншого телефона. Поки без нього — запис одним тапом.",
                    )
                }
            }
        }

        // Що обірвалось при минулому вбивстві процесу — допитуємо користувача
        Records.recoverStale()
        Records.all().filter { it.state == RecState.PENDING }.forEach { Notifier.ask(this, it) }
        Transcriber.start(this, scope)

        // Якщо сервіс підняли посеред VoIP-дзвінка
        if (audio.mode == AudioManager.MODE_IN_COMMUNICATION) onAudioMode(AudioManager.MODE_IN_COMMUNICATION)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.guardEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        telephony?.unregisterTelephonyCallback(callCallback)
        audio.removeOnModeChangedListener(modeListener)
        runCatching { getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(wifiCallback) }
        session?.let { s ->
            s.poller?.cancel()
            s.recorder?.stop()
            s.rec.endedAt = System.currentTimeMillis()
            s.rec.state = RecState.PENDING
            s.rec.warning = "Запис зупинено — вартового вимкнули посеред розмови"
            Records.write(s.rec)
        }
        session = null
        Transcriber.cancelCurrent() // нативний whisper корутиною не скасуєш
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- події

    private fun onGsmState(state: Int) {
        val prev = gsmState
        gsmState = state
        Diag.i(TAG, "GSM $prev -> $state")
        when (state) {
            TelephonyManager.CALL_STATE_RINGING -> if (prev == TelephonyManager.CALL_STATE_IDLE) gsmIncoming = true
            TelephonyManager.CALL_STATE_OFFHOOK -> {
                val s = session
                if (s?.kind == Kind.VOIP) endSession() // GSM перебив месенджер
                if (session == null) startSession(Kind.GSM)
            }
            TelephonyManager.CALL_STATE_IDLE -> {
                if (session?.kind == Kind.GSM) endSession()
                gsmIncoming = false
            }
        }
    }

    private fun onAudioMode(mode: Int) {
        Diag.i(TAG, "audio mode -> $mode")
        when (mode) {
            AudioManager.MODE_RINGTONE -> ringSeenAt = System.currentTimeMillis()
            AudioManager.MODE_IN_COMMUNICATION -> {
                pendingVoipEnd?.cancel(); pendingVoipEnd = null
                if (session == null && gsmState == TelephonyManager.CALL_STATE_IDLE && prefs.recordVoip) startSession(Kind.VOIP)
            }
            else -> if (session?.kind == Kind.VOIP && pendingVoipEnd == null) {
                // месенджери іноді на мить скидають режим (перемикання на навушники) — чекаємо
                pendingVoipEnd = scope.launch {
                    delay(2500)
                    pendingVoipEnd = null
                    if (audio.mode != AudioManager.MODE_IN_COMMUNICATION) endSession()
                }
            }
        }
    }

    // ---------------------------------------------------------------- сесія

    private fun startSession(kind: Kind) {
        val now = System.currentTimeMillis()
        val rec: CallRecord
        var sawNotif = false
        if (kind == Kind.GSM) {
            rec = Records.newRecord(now, "gsm", "Мобільний", if (gsmIncoming) "in" else "out")
        } else {
            val n = CallNotificationListener.recentCall()
            sawNotif = n != null
            val dir = when {
                n?.incoming == true -> "in"
                now - ringSeenAt < 90_000 -> "in"
                n != null -> "out"
                else -> "?"
            }
            rec = Records.newRecord(now, n?.pkg ?: "voip", n?.label ?: "Месенджер", dir)
            rec.contact = n?.contact
        }

        val viaScreen = kind == Kind.VOIP && prefs.voipMode == Prefs.VOIP_SCREEN
        val ownRecording = if (kind == Kind.VOIP) !viaScreen else prefs.gsmMode == Prefs.GSM_OWN
        val recorder = if (ownRecording) CallRecorder(this) else null
        if (recorder != null) {
            val f = File(rec.dir, "audio.m4a")
            if (recorder.start(f, prefs.audioSource)) rec.audioName = f.name
            else rec.warning = "Не вдалося ввімкнути мікрофон (його тримає інший додаток?)"
        }
        Records.write(rec)

        val s = Session(rec, kind, recorder).also { it.sawCallNotification = sawNotif }
        session = s
        Diag.i(TAG, "старт сесії: $kind ${rec.appLabel} ${rec.direction} id=${rec.id} viaScreen=$viaScreen")
        Notifier.updateGuard(this, "● Запис: ${rec.appLabel}${rec.contact?.let { " · $it" } ?: ""}")
        var screenSeen = false
        if (viaScreen && !ScreenRecordings.recordingNow(now - 60_000)) {
            fun manualFallback() {
                // розгортаємо шторку — лишається один тап по «Запис екрана»
                if (prefs.remindScreen) Notifier.remindScreen(this, rec.appLabel)
                if (prefs.autoScreen) QuickPanel.open(this)
            }
            if (prefs.adbAuto && AdbShell.pairedFlag(this)) {
                // Повна автоматика: через власне бездротове налагодження тиснемо плитку «Запис екрана»
                scope.launch {
                    Diag.i(TAG, "перед click-tile: ${ScreenRecordings.snapshot()}")
                    val r = AdbShell.startScreenRecord(this@CallGuardService)
                    Diag.i(TAG, "start-record результат: ${r.getOrNull() ?: r.exceptionOrNull()?.message}")
                    var started = false
                    repeat(14) {
                        if (!started && session === s) {
                            delay(1000)
                            started = ScreenRecordings.isRecording(now - 60_000)
                            if (it == 5 && !started) Diag.i(TAG, "через 5с: ${ScreenRecordings.snapshot()}")
                        }
                    }
                    if (!started && session === s) {
                        Diag.w(TAG, "ADB click-tile не запустив запис за 10с. ${ScreenRecordings.snapshot()}")
                        manualFallback()
                    } else if (started) Diag.i(TAG, "✓ запис екрана пішов через ADB")
                }
            } else manualFallback()
        }

        s.poller = scope.launch {
            while (isActive) {
                delay(1000)
                recorder?.poll()
                if (viaScreen && !screenSeen && ScreenRecordings.isRecording(now - 60_000)) {
                    screenSeen = true
                    s.screenDuringCall = true
                    Notifier.cancelScreenReminder(this@CallGuardService)
                    Notifier.updateGuard(this@CallGuardService, "● Запис екрана йде: ${rec.appLabel}${rec.contact?.let { " · $it" } ?: ""}")
                }
                if (kind == Kind.VOIP) {
                    CallNotificationListener.recentCall(10_000)?.let { n ->
                        s.sawCallNotification = true
                        if (rec.contact == null && n.contact != null) rec.contact = n.contact
                    }
                }
            }
        }
    }

    private fun endSession() {
        val s = session ?: return
        session = null
        Diag.i(TAG, "кінець сесії: ${s.kind} ${s.rec.appLabel} ${s.rec.durationSec}с screenDuringCall=${s.screenDuringCall}")
        s.poller?.cancel()
        val rec = s.rec
        rec.endedAt = System.currentTimeMillis()
        val ownFile = s.recorder?.stop()
        Notifier.cancelScreenReminder(this)
        // Зупиняємо запис екрана кнопкою «Зупинити» з повідомлення Samsung (тільки якщо це справді дзвінок)
        val stopScreen = s.screenDuringCall && prefs.autoStopScreen &&
            (!CallNotificationListener.connected || s.sawCallNotification)
        if (stopScreen) scope.launch {
            val viaNotif = CallNotificationListener.stopScreenRecording()
            Diag.i(TAG, "стоп запису: сповіщення=${viaNotif ?: "нема"}")
            if (viaNotif == null && prefs.adbAuto && AdbShell.pairedFlag(this@CallGuardService)) {
                val r = AdbShell.stopScreenRecord(this@CallGuardService)
                Diag.i(TAG, "стоп запису через помічника: ${r.getOrNull() ?: r.exceptionOrNull()?.message}")
            }
        }
        Notifier.updateGuard(this, idleText())

        scope.launch {
            // Голосове повідомлення / відео в месенджері теж вмикає MODE_IN_COMMUNICATION.
            // Якщо повідомлень про дзвінок ми не бачили (а доступ до них є) — це не дзвінок.
            if (s.kind == Kind.VOIP && CallNotificationListener.connected && !s.sawCallNotification) {
                Log.i(TAG, "VoIP session without call notification — discard")
                Records.discard(rec.id); return@launch
            }
            if (rec.durationSec < prefs.minSeconds) { Records.discard(rec.id); return@launch }

            if (s.kind == Kind.GSM) fillFromCallLog(rec)

            if (s.recorder == null && s.kind == Kind.VOIP) {
                if (stopScreen) {
                    delay(3_000)
                    // ще пишеться — пробуємо ще раз, потім просимо руками
                    if (ScreenRecordings.isRecording(rec.startedAt)) {
                        // кнопка в повідомленні не спрацювала — повторно тиснемо плитку (вона перемикач)
                        if (prefs.adbAuto && AdbShell.pairedFlag(this@CallGuardService)) AdbShell.stopScreenRecord(this@CallGuardService)
                        else CallNotificationListener.stopScreenRecording()
                        delay(3_000)
                        if (ScreenRecordings.isRecording(rec.startedAt)) { Diag.w(TAG, "запис екрана не зупинився"); Notifier.remindStopScreen(this@CallGuardService) }
                    }
                }
                Notifier.updateGuard(this@CallGuardService, "Чекаю, поки зупиниш запис екрана…")
                val video = ScreenRecordings.await(rec.startedAt, rec.endedAt, prefs.screenWaitMin * 60_000L)
                Notifier.updateGuard(this@CallGuardService, idleText())
                if (video != null) {
                    ScreenRecordings.claim(video)
                    val dst = File(rec.dir, "audio.m4a")
                    val ok = withContext(Dispatchers.IO) {
                        ScreenRecordings.extractAudio(video, dst) ||
                            // не вийшло витягти доріжку — беремо відео цілим, декодер розбереться
                            runCatching { video.copyTo(File(rec.dir, "audio." + video.extension.lowercase()), overwrite = true) }.isSuccess
                    }
                    if (ok) {
                        rec.audioName = if (dst.exists()) dst.name else "audio." + video.extension.lowercase()
                        rec.originalPath = video.absolutePath
                    }
                }
                if (rec.audio == null) {
                    Records.discard(rec.id)
                    Notifier.info(
                        this@CallGuardService, rec.id.hashCode(), "${rec.appLabel}: розмова не записана",
                        "Не знайшов запису екрана для ${rec.who}. На початку дзвінка: шторка → «Запис екрана» " +
                            "(звук: мультимедіа та мікрофон), після дзвінка — зупини.",
                    )
                    return@launch
                }
            } else if (s.recorder == null) {
                val sam = SamsungRecordings.await(this@CallGuardService, rec.startedAt)
                if (sam != null) {
                    SamsungRecordings.claim(sam)
                    val name = "audio." + sam.extension.lowercase()
                    val ok = withContext(Dispatchers.IO) { runCatching { sam.copyTo(File(rec.dir, name), overwrite = true) }.isSuccess }
                    if (ok) { rec.audioName = name; rec.originalPath = sam.absolutePath }
                }
                if (rec.audio == null) {
                    Records.discard(rec.id)
                    Diag.w(TAG, "GSM-запис не знайдено для ${rec.who}. ${SamsungRecordings.diagnose()}")
                    // Одне спільне (не на кожен дзвінок) сповіщення, щоб не спамити
                    if (System.currentTimeMillis() - lastSamsungWarn > 6 * 60 * 60 * 1000L) {
                        lastSamsungWarn = System.currentTimeMillis()
                        Notifier.info(
                            this@CallGuardService, 61, "Не бачу запис дзвінків Samsung",
                            "CallNotes не знаходить файл запису GSM-дзвінків. Якщо запис викликів у Телефоні ввімкнений, значить Samsung кладе файли в теку, яку я не бачу — відкрий «Логи» й надішли мені, там видно, де шукав. Або перемкни GSM на «власний запис». Деталі — у вкладці «Логи».",
                        )
                    }
                    return@launch
                }
            } else {
                val r = s.recorder
                when {
                    ownFile == null -> rec.warning = "Нічого не записалось"
                    r.silenced -> rec.warning = "Android глушив мікрофон під час дзвінка — увімкни CallNotes у «Спеціальних можливостях»"
                    r.maxAmplitude < 300 -> rec.warning = "Запис майже тихий (мікрофон заглушено?)"
                }
                if (ownFile == null) {
                    Records.discard(rec.id)
                    Notifier.info(this@CallGuardService, rec.id.hashCode(), "Дзвінок не записаний", "${rec.appLabel} · ${rec.who}: мікрофон нічого не віддав")
                    return@launch
                }
            }

            rec.state = RecState.PENDING
            Records.write(rec)
            if (prefs.askAfterCall) Notifier.ask(this@CallGuardService, rec)
            else DecisionReceiver.decideSave(this@CallGuardService, rec.id)
        }
    }

    private suspend fun fillFromCallLog(rec: CallRecord) {
        if (!granted(Manifest.permission.READ_CALL_LOG)) return
        repeat(5) {
            delay(1500) // журнал пишеться трохи після кінця дзвінка
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.query(
                        CallLog.Calls.CONTENT_URI,
                        arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE),
                        "${CallLog.Calls.DATE} >= ?", arrayOf((rec.startedAt - 120_000).toString()),
                        "${CallLog.Calls.DATE} DESC",
                    )?.use { c ->
                        if (!c.moveToFirst()) return@use false
                        rec.number = c.getString(0)?.takeIf { it.isNotBlank() }
                        rec.contact = c.getString(1)?.takeIf { it.isNotBlank() } ?: rec.contact
                        rec.direction = when (c.getInt(2)) {
                            CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> "in"
                            CallLog.Calls.OUTGOING_TYPE -> "out"
                            else -> rec.direction
                        }
                        true
                    } ?: false
                }.getOrDefault(false)
            }
            if (found) return
        }
    }

    private fun idleText(): String {
        val gsm = if (prefs.gsmMode == Prefs.GSM_SAMSUNG) "GSM: запис Samsung" else "GSM: свій запис"
        val voip = when {
            !prefs.recordVoip -> "месенджери: ні"
            prefs.voipMode == Prefs.VOIP_SCREEN -> "месенджери: запис екрана"
            else -> "месенджери: мікрофон"
        }
        return "Чекаю дзвінків · $gsm · $voip"
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "CallGuard"
        const val ACTION_STOP = "ua.callnotes.STOP"

        @Volatile var running = false; private set

        fun start(ctx: Context) {
            Prefs(ctx).guardEnabled = true
            ContextCompat.startForegroundService(ctx, Intent(ctx, CallGuardService::class.java))
        }

        fun ensureRunning(ctx: Context) {
            if (!running && Prefs(ctx).guardEnabled) runCatching { start(ctx) }
        }

        fun stop(ctx: Context) {
            Prefs(ctx).guardEnabled = false
            if (running) ctx.startService(Intent(ctx, CallGuardService::class.java).setAction(ACTION_STOP))
        }
    }
}
