package ua.callnotes.service

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Розгортає шторку з плитками (там «Запис екрана»), щоб на старті дзвінка лишився один тап.
 * API StatusBarManager.expandSettingsPanel прихований, але дозвіл EXPAND_STATUS_BAR — звичайний.
 */
object QuickPanel {
    private const val TAG = "QuickPanel"
    @Volatile var lastError: String? = null; private set

    @SuppressLint("WrongConstant")
    fun open(ctx: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.addHiddenApiExemptions("Landroid/app/StatusBarManager;")
        val sbm = ctx.getSystemService("statusbar")!!
        sbm.javaClass.getMethod("expandSettingsPanel").invoke(sbm)
        lastError = null
        true
    } catch (e: Throwable) {
        val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        lastError = "${cause.javaClass.simpleName}: ${cause.message?.take(120)}"
        Log.w(TAG, "expandSettingsPanel failed", cause)
        false
    }
}
