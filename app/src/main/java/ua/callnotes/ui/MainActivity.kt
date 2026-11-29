package ua.callnotes.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ua.callnotes.App
import ua.callnotes.core.Prefs
import ua.callnotes.core.Transcriber
import ua.callnotes.service.BootReceiver
import ua.callnotes.service.CallGuardService

class MainActivity : ComponentActivity() {

    /** Інкрементуємо після повернення з системних налаштувань, щоб перерахувати чекліст. */
    private val resumeTick = mutableIntStateOf(0)
    private val openRec = mutableStateOf<String?>(null)

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        resumeTick.intValue++
        maybeStartGuard()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openRec.value = intent.getStringExtra(EXTRA_REC)
        setContent { AppTheme { Root() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_REC)?.let { openRec.value = it }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        getSystemService(android.app.NotificationManager::class.java).cancel(BootReceiver.BOOT_NOTIF)
        maybeStartGuard()
        // Якщо вартовий вимкнений — хоч поки додаток відкритий, черга розшифровки крутиться
        if (!CallGuardService.running) Transcriber.start(this, (application as App).scope)
    }

    fun requestPerms() = permLauncher.launch(Setup.runtimePerms)

    /** Мікрофонний foreground-сервіс можна стартувати лише з видимого екрана — тому тут. */
    fun maybeStartGuard() {
        if (Prefs(this).guardEnabled && !CallGuardService.running &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { CallGuardService.start(this) }.onFailure {
                Toast.makeText(this, "Не стартував вартовий: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    private fun Root() {
        var tab by rememberSaveable { mutableIntStateOf(if (Prefs(this).guardEnabled) 1 else 0) }
        val tick = resumeTick.intValue
        val rec = openRec.value

        if (rec != null) {
            BackHandler { openRec.value = null }
            RecordScreen(rec, onClose = { openRec.value = null })
            return
        }

        Scaffold(
            bottomBar = {
                NavigationBar {
                    NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Shield, null) }, label = { Text("Старт") })
                    NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Записи") })
                    NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.Settings, null) }, label = { Text("Налашт.") })
                    NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.AutoMirrored.Filled.ReceiptLong, null) }, label = { Text("Логи") })
                }
            },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                when (tab) {
                    0 -> SetupScreen(tick, this@MainActivity)
                    1 -> RecordsScreen(onOpen = { openRec.value = it })
                    2 -> SettingsScreen(tick)
                    else -> LogsScreen()
                }
            }
        }
    }

    companion object { const val EXTRA_REC = "rec" }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    MaterialTheme(colorScheme = scheme, content = content)
}
