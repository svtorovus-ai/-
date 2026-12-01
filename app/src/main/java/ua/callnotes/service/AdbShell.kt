package ua.callnotes.service

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import ua.callnotes.core.Diag
import ua.callnotes.shell.ShellClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateExtensions
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.KeyIdentifier
import android.sun.security.x509.PrivateKeyUsageExtension
import android.sun.security.x509.SubjectKeyIdentifierExtension
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.Random
import kotlin.coroutines.resume

/**
 * ADB-клієнт усередині CallNotes: підключається до «Бездротового налагодження» цього ж телефону
 * і виконує одну команду оболонки — натиснути плитку «Запис екрана» Samsung. Нічого не висить
 * у фоні: підключились, натиснули, відключились.
 *
 * Разове налаштування: спарювання кодом + `pm grant WRITE_SECURE_SETTINGS`, щоб далі CallNotes
 * сам вмикав бездротове налагодження (Android вимикає його після перезавантаження/зміни Wi-Fi).
 */
object AdbShell {
    private const val TAG = "AdbShell"
    const val TILE = "com.samsung.android.app.smartcapture/com.samsung.android.app.screenrecorder.view.RecordScreenTile"
    private const val SECURE_PERM = "android.permission.WRITE_SECURE_SETTINGS"
    private val lock = Mutex()

    @Volatile var lastLog: String = ""
        private set(v) { field = v; Diag.i("AdbShell", v) }

    private class Manager(ctx: Context) : AbsAdbConnectionManager() {
        private val dir = File(ctx.filesDir, "adb").apply { mkdirs() }
        private val keyFile = File(dir, "key.pk8")
        private val certFile = File(dir, "cert.der")
        private val key: PrivateKey
        private val cert: Certificate

        init {
            setApi(Build.VERSION.SDK_INT)
            setHostAddress("127.0.0.1")
            if (keyFile.exists() && certFile.exists()) {
                key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                cert = CertificateFactory.getInstance("X.509").generateCertificate(certFile.inputStream())
            } else {
                val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }
                val kp = kpg.generateKeyPair()
                key = kp.private
                val alg = "SHA512withRSA"
                val from = Date()
                val to = Date(System.currentTimeMillis() + 30L * 365 * 86_400_000) // 30 років, щоб не перепаровувати
                val ext = CertificateExtensions().apply {
                    set("SubjectKeyIdentifier", SubjectKeyIdentifierExtension(KeyIdentifier(kp.public).identifier))
                    set("PrivateKeyUsage", PrivateKeyUsageExtension(from, to))
                }
                val name = X500Name("CN=CallNotes")
                val info = X509CertInfo().apply {
                    set("version", CertificateVersion(2))
                    set("serialNumber", CertificateSerialNumber(Random().nextInt() and Int.MAX_VALUE))
                    set("algorithmID", CertificateAlgorithmId(AlgorithmId.get(alg)))
                    set("subject", CertificateSubjectName(name))
                    set("key", CertificateX509Key(kp.public))
                    set("validity", CertificateValidity(from, to))
                    set("issuer", CertificateIssuerName(name))
                    set("extensions", ext)
                }
                cert = X509CertImpl(info).apply { sign(key, alg) }
                keyFile.writeBytes(key.encoded)
                certFile.writeBytes(cert.encoded)
            }
        }

        override fun getPrivateKey() = key
        override fun getCertificate() = cert
        override fun getDeviceName() = "CallNotes"
    }

    @Volatile private var mgr: Manager? = null
    private fun manager(ctx: Context) = mgr ?: Manager(ctx.applicationContext).also { mgr = it }

    fun pairedFlag(ctx: Context) = File(ctx.filesDir, "adb/paired").exists()
    fun hasSecureSettings(ctx: Context) = ctx.checkSelfPermission(SECURE_PERM) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun wirelessOn(ctx: Context) = Settings.Global.getInt(ctx.contentResolver, "adb_wifi_enabled", 0) == 1

    /** Шукаємо порт сервісу через mDNS (_adb-tls-pairing._tcp — вікно «Підключення за кодом»). */
    suspend fun discoverPort(ctx: Context, type: String, timeoutMs: Long = 8_000): Int? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val nsd = ctx.getSystemService(NsdManager::class.java)
            var listener: NsdManager.DiscoveryListener? = null
            listener = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(r: NsdServiceInfo) {
                            if (cont.isActive) {
                                runCatching { nsd.stopServiceDiscovery(listener) }
                                cont.resume(r.port)
                            }
                        }
                        override fun onResolveFailed(i: NsdServiceInfo, e: Int) {}
                    })
                }
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onServiceLost(i: NsdServiceInfo) {}
                override fun onStartDiscoveryFailed(t: String, e: Int) { if (cont.isActive) cont.resume(null) }
                override fun onStopDiscoveryFailed(t: String, e: Int) {}
            }
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
            cont.invokeOnCancellation { runCatching { nsd.stopServiceDiscovery(listener) } }
        }
    }

    /** Разове спарювання. port=null — знайдемо сам через mDNS. */
    suspend fun pair(ctx: Context, code: String, port: Int?): String = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                val p = port ?: discoverPort(ctx, "_adb-tls-pairing._tcp")
                    ?: return@withLock "❌ Не бачу вікна «Підключення за кодом». Відкрий його і повтори."
                Diag.i("AdbShell", "pair: порт=$p")
                val ok = manager(ctx).pair("127.0.0.1", p, code.trim())
                if (!ok) return@withLock "❌ Код не підійшов"
                File(ctx.filesDir, "adb/paired").writeText(System.currentTimeMillis().toString())
                // Одразу видаємо собі WRITE_SECURE_SETTINGS, щоб надалі вмикати бездротове налагодження самому
                val grant = runShellLocked(ctx, "pm grant ${ctx.packageName} $SECURE_PERM")
                "✅ Спарено. ${if (hasSecureSettings(ctx)) "Дозвіл на автоувімкнення налагодження: є" else "Дозвіл не видався: $grant"}"
            } catch (e: Exception) {
                Log.w(TAG, "pair failed", e)
                "❌ ${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    /** Виконати команду оболонки. Повертає вивід або кидає виняток. */
    suspend fun shell(ctx: Context, cmd: String): String = withContext(Dispatchers.IO) { lock.withLock { runShellLocked(ctx, cmd) } }

    private suspend fun runShellLocked(ctx: Context, cmd: String): String {
        val m = manager(ctx)
        if (!m.isConnected) connect(ctx, m)
        val stream = m.openStream("shell:$cmd")
        val out = StringBuilder()
        stream.openInputStream().use { input ->
            val buf = ByteArray(4096)
            while (true) {
                val n = try { input.read(buf) } catch (e: java.io.IOException) { -1 }
                if (n < 0) break
                out.append(String(buf, 0, n))
            }
        }
        runCatching { stream.close() }
        Diag.i("AdbShell", "shell: $cmd → ${out.toString().trim().take(300).ifEmpty { "ok" }}")
        lastLog = "$cmd → ${out.toString().trim().ifEmpty { "ok" }}"
        return out.toString()
    }

    private suspend fun connect(ctx: Context, m: Manager) {
        Diag.i("AdbShell", "connect: wifiDbg=${wirelessOn(ctx)} secure=${hasSecureSettings(ctx)}")
        if (!wirelessOn(ctx)) {
            if (!hasSecureSettings(ctx)) throw IllegalStateException("Бездротове налагодження вимкнене, а вмикати його сам я ще не маю права")
            Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", 1)
            repeat(10) { if (!wirelessOn(ctx)) delay(300) }
            delay(1500) // adbd піднімає TLS-порт не миттєво
        }
        val port = discoverPort(ctx, "_adb-tls-connect._tcp", 6_000)
            ?: throw IllegalStateException("Не знайшов порт бездротового налагодження (Wi-Fi вимкнений?)")
        Diag.i("AdbShell", "connect: adbd порт=$port")
        if (!m.connect("127.0.0.1", port)) throw IllegalStateException("adbd не пустив (спарювання злетіло?)")
    }

    fun disconnectQuietly() { runCatching { mgr?.disconnect() } }

    private fun versionCode(ctx: Context): Long =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    private fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    suspend fun helperAlive(ctx: Context) = ShellClient.aliveVersion(ctx) == versionCode(ctx)

    /**
     * Переконатись, що помічник із правами оболонки запущений. Потребує Wi-Fi лише якщо
     * помічника нема (після перезавантаження/оновлення CallNotes). Бездротове налагодження,
     * якщо ми його вмикали, після старту вимикаємо назад.
     */
    /** Вимкнути бездротове налагодження (помічнику воно після старту не потрібне). */
    fun wirelessOff(ctx: Context): Boolean =
        hasSecureSettings(ctx) && runCatching { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", 0) }.isSuccess

    private val helperLock = Mutex()

    suspend fun ensureHelper(ctx: Context): Boolean = helperLock.withLock {
        val want = versionCode(ctx)
        if (ShellClient.aliveVersion(ctx) == want) return@withLock true
        if (!pairedFlag(ctx)) { lastLog = "помічник: не спарено"; return@withLock false }
        val running = ShellClient.aliveVersion(ctx)
        val wifi = onWifi(ctx)
        val wasOn = wirelessOn(ctx)
        try {
            if (running != null) ShellClient.call(ctx, "quit", 2_000) // старша версія після оновлення
            Diag.i("AdbShell", "ensureHelper: запускаю app_process want=$want")
            val ai = ctx.applicationInfo
            val token = ShellClient.token(ctx)
            val log = "/data/local/tmp/callnotes_shell.log"
            val app = "CLASSPATH=${ai.sourceDir} app_process /system/bin --nice-name=callnotes_shell " +
                "ua.callnotes.shell.ShellServer $token $want"
            // Одна команда: (1) вимкнути вбивцю фантомних процесів, (2) ЗАПУСТИТИ помічника У ФОНІ так,
            // щоб app_process одразу відчепився від ADB-сесії (& всередині setsid sh -c), і (3) echo —
            // тоді ADB-команда завершується миттєво, а не блокується на потоці JVM.
            val launch = buildString {
                append("settings put global settings_enable_monitor_phantom_procs false 2>/dev/null; ")
                append("device_config set_sync_disabled_for_tests persistent 2>/dev/null; ")
                append("device_config put activity_manager max_phantom_processes 2147483647 2>/dev/null; ")
                append("rm -f $log; ")
                append("setsid sh -c '$app </dev/null >$log 2>&1 &' </dev/null >/dev/null 2>&1; ")
                append("echo spawned")
            }
            // Дві спроби запуску, але обидві — всередині одного лока, без гонок
            var ok = false
            for (attempt in 1..2) {
                runCatching { shell(ctx, launch) }
                repeat(25) { if (!ok) { delay(400); ok = ShellClient.aliveVersion(ctx) == want } }
                if (ok) break
                Diag.w("AdbShell", "спроба $attempt: помічник не відповів")
            }
            if (!ok) {
                val diag = runCatching {
                    shell(ctx, "echo log:; cat $log 2>/dev/null; echo ps:; ps -A -o PID,USER,NAME | grep -i callnotes_shell")
                }.getOrElse { "діаг: ${it.message}" }
                lastLog = if (!wifi)
                    "помічник не запустився на мобільній мережі. Увімкни Wi-Fi на 10 с (підійде будь-який, навіть без інтернету чи роздача з іншого телефона) — і він підніметься сам."
                else "помічник не піднявся.\n" + diag.trim().take(600)
            } else lastLog = "помічник запущений"
            disconnectQuietly()
            ok
        } catch (e: Exception) {
            lastLog = "помічник: ${e.javaClass.simpleName}: ${e.message}"
            disconnectQuietly()
            false
        } finally {
            if (!wasOn && hasSecureSettings(ctx)) runCatching { Settings.Global.putInt(ctx.contentResolver, "adb_wifi_enabled", 0) }
        }
    }

    private suspend fun helperCmd(ctx: Context, cmd: String, timeoutMs: Int): String? =
        ShellClient.call(ctx, cmd, timeoutMs) ?: if (ensureHelper(ctx)) ShellClient.call(ctx, cmd, timeoutMs) else null

    /** Увімкнути запис екрана: плитка + підтвердити діалог Samsung «Розпочати запис». */
    suspend fun startScreenRecord(ctx: Context): Result<String> = runCatching {
        val r = helperCmd(ctx, "start-record", 35_000)
        lastLog = "start-record → ${r ?: lastLog}"
        r ?: throw IllegalStateException(lastLog)
    }

    /** Зупинити запис екрана через помічника (кнопка «Зупинити» в діалозі або плитка). */
    suspend fun stopScreenRecord(ctx: Context): Result<String> = runCatching {
        val r = helperCmd(ctx, "stop-record", 15_000)
        lastLog = "stop-record → ${r ?: lastLog}"
        r ?: throw IllegalStateException(lastLog)
    }

    /** Застаріле: просто клік плитки (лишаю для сумісності). */
    suspend fun clickScreenRecordTile(ctx: Context): Result<String> = startScreenRecord(ctx)
}
