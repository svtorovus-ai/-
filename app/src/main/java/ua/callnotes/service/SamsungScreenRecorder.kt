package ua.callnotes.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.delay
import ua.callnotes.core.Prefs

/**
 * Автозапуск вбудованого «Запису екрана» Samsung. Офіційного API нема, а назви внутрішніх
 * активностей Samsung міняє між версіями One UI. Тому не вгадуємо: скануємо телефон на
 * компоненти з "screenrecord" у назві, пробуємо кожен і запам'ятовуємо той, що реально
 * запустив запис (перевіряємо по появі файлу).
 * Запуск з фону Android дозволяє лише з дозволом «Поверх інших програм».
 */
object SamsungScreenRecorder {
    private const val TAG = "SamsungScreenRec"
    private const val ACT_START = "com.samsung.android.app.screenrecorder.ACTION_START"
    private const val ACT_STOP = "com.samsung.android.app.screenrecorder.ACTION_STOP"

    data class Comp(val pkg: String, val cls: String, val kind: String, val exported: Boolean, val perm: String? = null) {
        val short get() = "$kind ${cls.substringAfterLast('.')}${if (exported) "" else " (закрита)"}" +
            (perm?.let { " [дозвіл ${it.substringAfterLast('.')}]" } ?: "")
        val flat get() = "$pkg/$cls"
    }

    @Volatile var lastResult: String = ""; private set

    fun canStartFromBackground(ctx: Context) = Settings.canDrawOverlays(ctx)

    /** Усі компоненти, пов'язані з записом екрана, на цьому телефоні. */
    fun scan(ctx: Context): List<Comp> {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
            PackageManager.MATCH_DISABLED_COMPONENTS
        val pkgs = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
            else @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
        }.getOrDefault(emptyList())
        val re = Regex("screen.?record", RegexOption.IGNORE_CASE)
        return pkgs.flatMap { p ->
            (p.activities.orEmpty().map { Comp(p.packageName, it.name, "A", it.exported, it.permission) } +
                p.services.orEmpty().map { Comp(p.packageName, it.name, "S", it.exported, it.permission) } +
                p.receivers.orEmpty().map { Comp(p.packageName, it.name, "R", it.exported, it.permission) })
                .filter { re.containsMatchIn(it.cls) || (re.containsMatchIn(p.packageName)) }
        }
    }

    /** Порядок спроб: збережений робочий, потім відкриті активності з «start/trampoline/launch» у назві, потім решта відкритих. */
    fun startCandidates(ctx: Context): List<Comp> {
        // Плитки (TileService) системою захищені — їх пропускаємо; решту відкритих активностей і сервісів пробуємо
        val acts = scan(ctx).filter { (it.kind == "A" || it.kind == "S") && it.exported && !it.cls.endsWith("Tile") }
        fun rank(c: Comp): Int {
            val n = c.cls.lowercase()
            return when {
                "starter" in n || "trampoline" in n -> 0
                "start" in n || "launch" in n || "shortcut" in n -> 1
                "setting" in n || "preference" in n -> 9
                else -> 5
            }
        }
        val saved = Prefs(ctx).screenStarter?.let { s -> acts.firstOrNull { it.flat == s } }
        return listOfNotNull(saved) + acts.filter { it != saved }.sortedBy(::rank)
    }

    fun diagnose(ctx: Context): String {
        val all = scan(ctx)
        if (all.isEmpty()) return "На телефоні не знайшов жодного компонента запису екрана"
        val saved = Prefs(ctx).screenStarter
        return buildString {
            saved?.let { append("Робочий: ${it.substringAfterLast('.')}\n") }
            all.groupBy { it.pkg }.forEach { (pkg, list) ->
                append(pkg).append(":\n")
                list.forEach { append("  ").append(it.short).append('\n'); if (it.exported) append("    ").append(it.cls).append('\n') }
            }
        }.trim()
    }

    private fun launch(ctx: Context, c: Comp, action: String): Boolean = try {
        val i = Intent(action).setComponent(ComponentName(c.pkg, c.cls))
        if (c.kind == "S") {
            // спершу звичайний старт; Android може не пустити фоновий старт чужого сервісу — тоді foreground-варіант
            runCatching { ctx.startService(i) }.getOrElse { ctx.startForegroundService(i) }
        } else ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        true
    } catch (e: Exception) {
        Log.w(TAG, "$action -> ${c.flat}: ${e.message}")
        lastResult = "${c.cls.substringAfterLast('.')}: ${e.javaClass.simpleName} ${e.message?.take(140) ?: ""}"
        false
    }

    /** Швидкий старт під час дзвінка: лише збережений робочий компонент. */
    fun start(ctx: Context): Boolean {
        val c = startCandidates(ctx).firstOrNull { it.flat == Prefs(ctx).screenStarter } ?: run {
            lastResult = "Робочий компонент ще не знайдено — натисни «Перевірити зараз»"
            return false
        }
        return launch(ctx, c, ACT_START)
    }

    fun stop(ctx: Context): Boolean {
        val c = startCandidates(ctx).firstOrNull { it.flat == Prefs(ctx).screenStarter } ?: return false
        return launch(ctx, c, ACT_STOP)
    }

    /**
     * Перебір кандидатів (з видимого екрана): запускаємо кожен і дивимось, чи з'явився файл запису.
     * Перший, що спрацював, запам'ятовуємо. onStep — для показу прогресу.
     */
    suspend fun probe(ctx: Context, onStep: (String) -> Unit): Comp? {
        val cands = startCandidates(ctx)
        if (cands.isEmpty()) { onStep("Відкритих активностей запису екрана нема"); return null }
        for ((i, c) in cands.withIndex()) {
            val t0 = System.currentTimeMillis()
            onStep("Пробую ${i + 1}/${cands.size}: ${c.cls.substringAfterLast('.')}")
            if (!launch(ctx, c, ACT_START)) { onStep("${c.cls.substringAfterLast('.')}: ${lastResult.substringAfter(": ")}"); delay(600); continue }
            var started = false
            repeat(8) { if (!started) { delay(1000); started = ScreenRecordings.recordingNow(t0) } }
            if (started) {
                Prefs(ctx).screenStarter = c.flat
                return c
            }
            // відкрилось щось не те — повертаємось у CallNotes і пробуємо далі
            ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            delay(800)
        }
        return null
    }
}
