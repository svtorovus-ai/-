package ua.callnotes.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Автозапуск вбудованого «Запису екрана» Samsung. Офіційного API нема, тому пробуємо
 * внутрішні інтенти SmartCapture (підглянуті в logcat). Запуск активності з фону Android
 * дозволяє лише з дозволом «Поверх інших програм» — без нього навіть пробувати марно.
 */
object SamsungScreenRecorder {
    private const val TAG = "SamsungScreenRec"
    const val PKG = "com.samsung.android.app.smartcapture"
    private const val STARTER = "com.samsung.android.app.screenrecorder.ScreenRecorderStarterActivity"
    private const val ACT_START = "com.samsung.android.app.screenrecorder.ACTION_START"
    private const val ACT_STOP = "com.samsung.android.app.screenrecorder.ACTION_STOP"

    @Volatile var lastResult: String = "ще не пробували"; private set

    fun installed(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(PKG, 0); true }.getOrDefault(false)

    fun canStartFromBackground(ctx: Context) = Settings.canDrawOverlays(ctx)

    private fun candidates(action: String) = listOf(
        Intent(action).setComponent(ComponentName(PKG, STARTER)),
        Intent(action).setPackage(PKG),
    )

    /** Діагностика для екрана налаштувань: чи взагалі є куди стукати. */
    fun diagnose(ctx: Context): String {
        if (!installed(ctx)) return "Samsung Capture не знайдено"
        val pm = ctx.packageManager
        val resolved = candidates(ACT_START).mapNotNull { i ->
            pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.let { "${it.name.substringAfterLast('.')} exported=${it.exported}" }
        }.distinct()
        return if (resolved.isEmpty()) "Інтент запуску не резолвиться" else resolved.joinToString()
    }

    /** @return true, якщо Samsung прийняв інтент (не гарантія, що запис реально пішов — це перевіряємо по файлу). */
    fun start(ctx: Context): Boolean = send(ctx, ACT_START)

    fun stop(ctx: Context): Boolean = send(ctx, ACT_STOP)

    private fun send(ctx: Context, action: String): Boolean {
        val errors = mutableListOf<String>()
        for (i in candidates(action)) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                lastResult = "${action.substringAfterLast('.')}: інтент прийнято"
                Log.i(TAG, "$action -> ${i.component ?: i.`package`} ok")
                return true
            } catch (e: Exception) {
                errors += "${e.javaClass.simpleName}: ${e.message?.take(80)}"
                Log.w(TAG, "$action -> ${i.component ?: i.`package`} failed", e)
            }
        }
        lastResult = "${action.substringAfterLast('.')}: відмова — ${errors.joinToString(" | ")}"
        return false
    }
}
