package ua.callnotes.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import androidx.core.content.ContextCompat
import ua.callnotes.core.ModelManager
import ua.callnotes.core.Models
import ua.callnotes.core.Prefs
import ua.callnotes.service.CallNotificationListener
import ua.callnotes.service.KeepAliveAccessibilityService

/** Один пункт чекліста налаштування. */
data class SetupItem(
    val key: String,
    val title: String,
    val why: String,
    val ok: Boolean,
    val critical: Boolean,
)

object Setup {
    val runtimePerms = arrayOf(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.READ_MEDIA_AUDIO,
    )

    private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun notifListenerOn(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(ctx, CallNotificationListener::class.java)
        return flat.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun accessibilityOn(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(ctx, KeepAliveAccessibilityService::class.java)
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(flat) }
        return splitter.any { ComponentName.unflattenFromString(it) == me }
    }

    /** Є сторонній адміністратор пристрою (MaaS360, Intune, Knox Manage…) — він і блокує спецможливості. */
    fun managedByOrg(ctx: Context): Boolean =
        ctx.getSystemService(android.app.admin.DevicePolicyManager::class.java)
            .activeAdmins.orEmpty().any { it.packageName != ctx.packageName }

    fun batteryOk(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    fun items(ctx: Context): List<SetupItem> {
        val prefs = Prefs(ctx)
        val model = Models.byId(prefs.model)
        return listOf(
            SetupItem("mic", "Мікрофон", "Без нього писати нічим", has(ctx, Manifest.permission.RECORD_AUDIO), true),
            SetupItem("phone", "Телефон і журнал викликів", "Ловити звичайні дзвінки й брати номер/ім'я",
                has(ctx, Manifest.permission.READ_PHONE_STATE) && has(ctx, Manifest.permission.READ_CALL_LOG), true),
            SetupItem("notif", "Показ сповіщень", "Щоб спитати «зберегти чи видалити»", has(ctx, Manifest.permission.POST_NOTIFICATIONS), true),
            SetupItem("files", "Доступ до всіх файлів", "Забирати записи Samsung, прибирати дублі, зберігати в Documents/CallNotes",
                Environment.isExternalStorageManager(), true),
            SetupItem("listener", "Доступ до сповіщень", "Відрізнити дзвінок у WhatsApp/Signal/Telegram від голосового і взяти ім'я контакту",
                notifListenerOn(ctx), false),
            if (!accessibilityOn(ctx) && prefs.voipMode == Prefs.VOIP_SCREEN)
                SetupItem("a11y", "Спеціальні можливості — не потрібні",
                    "Месенджери пишуться через «Запис екрана» Samsung, мікрофон CallNotes не використовується. " +
                        (if (managedByOrg(ctx)) "Тому блокування від MaaS360 нам до одного місця." else ""),
                    true, false)
            else if (!accessibilityOn(ctx) && managedByOrg(ctx))
                SetupItem("a11y", "Спеціальні можливості — заблоковано адміністратором",
                    "Телефоном керує MDM (MaaS360/Knox), і він забороняє сторонні сервіси доступності для всього пристрою. " +
                        "Звичайні дзвінки це не зачіпає (їх пише Samsung). Месенджери: зроби тестовий дзвінок на гучному — " +
                        "якщо в записі буде «Android глушив мікрофон», без дозволу адміна месенджери не запишуться.",
                    false, false)
            else SetupItem("a11y", "Спеціальні можливості → CallNotes",
                "Без цього Android глушить мікрофон під час дзвінка в месенджері. Якщо перемикач сірий: Налаштування → Програми → CallNotes → ⋮ → «Дозволити обмежені налаштування»",
                accessibilityOn(ctx), true),
            *(if (prefs.recordVoip && prefs.voipMode == Prefs.VOIP_SCREEN && prefs.autoScreen) arrayOf(
                SetupItem("overlay", "Поверх інших програм",
                    "Тільки з цим дозволом Android дає CallNotes самому вмикати «Запис екрана» під час дзвінка",
                    Settings.canDrawOverlays(ctx), true)) else emptyArray()),
            SetupItem("battery", "Батарея: без обмежень", "Інакше Samsung приспить вартового і дзвінок не запишеться", batteryOk(ctx), true),
            SetupItem("model", "Модель розпізнавання (${model.title}, ${model.sizeMb} МБ)", "Розшифровка мови прямо на телефоні, без інтернету",
                ModelManager.isReady(ctx, model), false),
        )
    }

    fun intentFor(ctx: Context, key: String): Intent? {
        val pkg = Uri.parse("package:${ctx.packageName}")
        return when (key) {
            "files" -> Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg)
            "listener" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(ctx, CallNotificationListener::class.java).flattenToString())
            "a11y" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            "appinfo" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            else -> null
        }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
