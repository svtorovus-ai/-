package ua.callnotes.ui

import android.app.Activity
import android.os.Bundle
import ua.callnotes.core.Prefs
import ua.callnotes.core.Records
import ua.callnotes.core.Share

/** Невидимий «трамплін» з повідомлення в Signal (з BroadcastReceiver Android 12+ активності відкривати не дає). */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Records.init(this)
        val rec = intent.getStringExtra(EXTRA_ID)?.let { Records.find(it) }
        if (rec != null) {
            val full = Prefs(this).signalFullText
            if (intent.getBooleanExtra(EXTRA_SIGNAL, true)) Share.toSignal(this, rec, full) else Share.anywhere(this, rec, full)
        }
        finish()
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_SIGNAL = "signal"
    }
}
