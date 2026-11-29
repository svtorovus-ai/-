package ua.callnotes.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Порожній сервіс спеціальних можливостей. Нічого не читає і не тисне.
 * Потрібен, бо Android дозволяє сервісам доступності писати мікрофон паралельно з дзвінком
 * (звичайний додаток у цей момент отримує тишу), і Samsung його не вбиває у фоні.
 */
class KeepAliveAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() { connected = true }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: android.content.Intent?): Boolean { connected = false; return super.onUnbind(intent) }

    companion object { @Volatile var connected = false }
}
