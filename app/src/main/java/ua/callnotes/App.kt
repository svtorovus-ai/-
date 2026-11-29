package ua.callnotes

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import ua.callnotes.core.Notifier
import ua.callnotes.core.Records

class App : Application() {
    /** Скоуп на весь процес: розшифровка, коли вартовий вимкнений, але додаток відкритий. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()
        Records.init(this)
        Notifier.createChannels(this)
    }
}
