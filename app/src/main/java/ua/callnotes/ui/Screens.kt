package ua.callnotes.ui

import android.media.MediaPlayer
import android.media.MediaRecorder
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ua.callnotes.core.CallRecord
import ua.callnotes.core.ModelManager
import ua.callnotes.core.Models
import ua.callnotes.core.Prefs
import ua.callnotes.core.RecState
import ua.callnotes.core.Records
import ua.callnotes.core.Share
import ua.callnotes.core.Transcriber
import ua.callnotes.core.TranscriptFormat
import ua.callnotes.service.CallGuardService
import ua.callnotes.service.DecisionReceiver
import ua.callnotes.service.QuickPanel
import ua.callnotes.service.AdbShell
import ua.callnotes.service.CallNotificationListener
import ua.callnotes.service.ScreenRecordings
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ============================================================== Старт / чекліст

@Composable
fun SetupScreen(tick: Int, act: MainActivity) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var guard by remember { mutableStateOf(prefs.guardEnabled) }
    val items = remember(tick, guard) { Setup.items(ctx) }
    var running by remember { mutableStateOf(CallGuardService.running) }
    LaunchedEffect(tick, guard) { while (true) { running = CallGuardService.running; delay(1000) } }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer)) {
            Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (running) "Запис дзвінків увімкнено" else "Запис дзвінків вимкнено", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (running) "Вартовий сидить і чекає дзвінків" else "Увімкни, коли пройдеш чекліст нижче",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = guard, onCheckedChange = { on ->
                    guard = on
                    if (on) {
                        prefs.guardEnabled = true
                        if (items.first { it.key == "mic" }.ok) act.maybeStartGuard() else act.requestPerms()
                    } else CallGuardService.stop(ctx)
                })
            }
        }

        Text("Чекліст", style = MaterialTheme.typography.titleMedium)
        items.forEach { item ->
            Card(Modifier.fillMaxWidth().clickable {
                when (item.key) {
                    "mic", "phone", "notif" -> act.requestPerms()
                    "model" -> Toast.makeText(ctx, "Налаштування → Модель розпізнавання", Toast.LENGTH_SHORT).show()
                    "a11y" -> if (!item.ok && Setup.managedByOrg(ctx))
                        Toast.makeText(ctx, "Заблоковано адміністратором пристрою — тут я безсилий", Toast.LENGTH_LONG).show()
                    else Setup.intentFor(ctx, item.key)?.let { runCatching { ctx.startActivity(it) } }
                    else -> Setup.intentFor(ctx, item.key)?.let { runCatching { ctx.startActivity(it) } }
                }
            }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (item.ok) Icons.Default.CheckCircle else if (item.critical) Icons.Default.Error else Icons.Default.Warning,
                        null,
                        tint = if (item.ok) Color(0xFF2E7D32) else if (item.critical) MaterialTheme.colorScheme.error else Color(0xFFF9A825),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, fontWeight = FontWeight.SemiBold)
                        Text(item.why, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        Card {
            Column(Modifier.padding(12.dp)) {
                Text("Вручну в Samsung (раз і назавжди)", fontWeight = FontWeight.SemiBold)
                Text(
                    "1. Телефон → ⋮ → Налаштування → Запис викликів → «Автоматично записувати виклики» → Усі виклики.\n" +
                        "2. Налаштування → Акумулятор → Обмеження фонового використання → «Ніколи не присипляти» → додай CallNotes.\n" +
                        "3. Месенджери: на початку дзвінка шторка → «Запис екрана» (звук: «Звуки мультимедіа та мікрофон»), після дзвінка — зупини. Решту CallNotes зробить сам.",
                    style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = { Setup.intentFor(ctx, "appinfo")?.let(ctx::startActivity) }) { Text("Відкрити «Про додаток»") }
            }
        }
    }
}

// ============================================================== Список записів

@Composable
fun RecordsScreen(onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val version by Records.version.collectAsState()
    val list by produceState(initialValue = emptyList<CallRecord>(), version) {
        value = withContext(Dispatchers.IO) { Records.all() }
    }
    if (list.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Поки пусто. Подзвони комусь 🙂", style = MaterialTheme.typography.titleMedium)
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(list, key = { it.id }) { r ->
            Card(Modifier.fillMaxWidth().clickable { onOpen(r.id) }) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            when (r.direction) { "in" -> Icons.AutoMirrored.Filled.CallReceived; "out" -> Icons.AutoMirrored.Filled.CallMade; else -> Icons.Default.Phone },
                            null, Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(r.who, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(stateLabel(r), style = MaterialTheme.typography.labelMedium, color = stateColor(r))
                    }
                    Text(
                        "${r.appLabel} · ${fmtDate(r.startedAt)} · ${TranscriptFormat.ts(r.durationSec * 1000)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (r.state == RecState.TRANSCRIBING) LinearProgressIndicator(progress = { r.progress / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    r.keyPoints?.takeIf { r.state == RecState.DONE }?.let {
                        Text(it.lineSequence().take(2).joinToString("\n"), style = MaterialTheme.typography.bodySmall, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
                    }
                    r.warning?.let { Text("⚠️ $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    if (r.state == RecState.PENDING) {
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { ua.callnotes.core.Notifier.cancel(ctx, r.id); DecisionReceiver.decideSave(ctx, r.id) }) { Text("💾 Зберегти") }
                            OutlinedButton(onClick = { ua.callnotes.core.Notifier.cancel(ctx, r.id); Records.discard(r.id) }) { Text("🗑 Видалити") }
                        }
                    }
                }
            }
        }
    }
}

private fun stateLabel(r: CallRecord) = when (r.state) {
    RecState.RECORDING -> "● запис"
    RecState.PENDING -> "чекає рішення"
    RecState.SAVED -> "збережено"
    RecState.QUEUED -> "в черзі"
    RecState.TRANSCRIBING -> "розшифровка ${r.progress}%"
    RecState.DONE -> "✓ текст"
    RecState.FAILED -> "помилка"
}

@Composable
private fun stateColor(r: CallRecord) = when (r.state) {
    RecState.PENDING, RecState.FAILED -> MaterialTheme.colorScheme.error
    RecState.DONE -> Color(0xFF2E7D32)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun fmtDate(t: Long) = SimpleDateFormat("dd.MM HH:mm", Locale.forLanguageTag("uk")).format(Date(t))

// ============================================================== Один запис

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(id: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val version by Records.version.collectAsState()
    val rec by produceState<CallRecord?>(initialValue = null, version, id) { value = withContext(Dispatchers.IO) { Records.find(id) } }
    val segs by produceState(initialValue = emptyList<ua.callnotes.core.KeyPoints.Seg>(), rec?.state, rec?.dir) {
        value = rec?.let { r -> withContext(Dispatchers.IO) { TranscriptFormat.readSegments(r.segmentsFile) } } ?: emptyList()
    }
    var confirmDelete by remember { mutableStateOf(false) }

    // ---- плеєр
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableFloatStateOf(0f) }
    var dur by remember { mutableIntStateOf(1) }
    DisposableEffect(rec?.audio?.absolutePath) {
        val f = rec?.audio
        val mp = f?.let { runCatching { MediaPlayer().apply { setDataSource(it.absolutePath); prepare() } }.getOrNull() }
        player.value = mp
        dur = mp?.duration?.coerceAtLeast(1) ?: 1
        mp?.setOnCompletionListener { playing = false }
        onDispose { mp?.release(); player.value = null; playing = false }
    }
    LaunchedEffect(playing) {
        while (playing) { player.value?.let { pos = it.currentPosition.toFloat() }; delay(300) }
    }
    fun seek(ms: Long) { player.value?.let { it.seekTo(ms.toInt()); pos = ms.toFloat(); if (!playing) { it.start(); playing = true } } }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(rec?.who ?: "…") },
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
        )
    }) { pad ->
        val r = rec
        if (r == null) {
            Column(Modifier.padding(pad).padding(16.dp)) { Text("Запис не знайдено (вже видалили?)") }
            return@Scaffold
        }
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(TranscriptFormat.header(r), style = MaterialTheme.typography.bodyMedium)
            r.warning?.let { Text("⚠️ $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            if (player.value != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        player.value?.let { if (playing) it.pause() else it.start() }
                        playing = !playing
                    }) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null) }
                    Slider(value = pos, onValueChange = { pos = it; player.value?.seekTo(it.toInt()) }, valueRange = 0f..dur.toFloat(), modifier = Modifier.weight(1f))
                    Text(TranscriptFormat.ts(pos.toLong()), style = MaterialTheme.typography.labelSmall)
                }
            } else Text("Аудіо немає", style = MaterialTheme.typography.bodySmall)

            if (r.state == RecState.PENDING) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { ua.callnotes.core.Notifier.cancel(ctx, r.id); DecisionReceiver.decideSave(ctx, r.id) }) { Text("💾 Зберегти") }
                    OutlinedButton(onClick = { ua.callnotes.core.Notifier.cancel(ctx, r.id); Records.discard(r.id); onClose() }) { Text("🗑 Видалити") }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(enabled = r.state == RecState.DONE, onClick = { Share.toSignal(ctx, r, prefs.signalFullText) }) { Text("📨 Signal") }
                FilledTonalButton(enabled = r.state == RecState.DONE, onClick = { Share.anywhere(ctx, r, prefs.signalFullText) }) { Text("Поділитись") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (r.state) {
                    RecState.QUEUED, RecState.TRANSCRIBING -> OutlinedButton(onClick = { Transcriber.cancelCurrent() }) { Text("Зупинити розшифровку") }
                    RecState.PENDING, RecState.RECORDING -> {}
                    else -> OutlinedButton(enabled = r.audio != null, onClick = {
                        if (!ModelManager.isReady(ctx, Models.byId(prefs.model))) {
                            Toast.makeText(ctx, "Спершу скачай модель у Налаштуваннях", Toast.LENGTH_LONG).show()
                        } else {
                            r.warning = null
                            Transcriber.enqueue(r)
                            CallGuardService.ensureRunning(ctx)
                        }
                    }) { Text(if (r.state == RecState.DONE) "Розшифрувати знову" else "Розшифрувати") }
                }
                TextButton(onClick = { confirmDelete = true }) { Text("Видалити", color = MaterialTheme.colorScheme.error) }
            }

            if (r.state == RecState.TRANSCRIBING) {
                LinearProgressIndicator(progress = { r.progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("Розшифровка ${r.progress}% — можна закрити додаток, повідомлю коли готово", style = MaterialTheme.typography.bodySmall)
            }

            r.keyPoints?.let {
                HorizontalDivider()
                Text("🔑 Тези", style = MaterialTheme.typography.titleMedium)
                SelectionContainer { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
            if (segs.isNotEmpty()) {
                HorizontalDivider()
                Text("📝 Повний текст (тапни рядок — відтворю з цього місця)", style = MaterialTheme.typography.titleMedium)
                segs.forEach { s ->
                    Row(Modifier.fillMaxWidth().clickable { seek(s.t0Ms) }.padding(vertical = 2.dp)) {
                        Text(TranscriptFormat.ts(s.t0Ms), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(52.dp))
                        Text(s.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Text("Тека: ${r.dir.absolutePath}", style = MaterialTheme.typography.labelSmall)
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Видалити назавжди?") },
            text = { Text("Аудіо і текст буде знищено без відновлення.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; Records.discard(id); onClose() }) { Text("Видалити") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Ні") } },
        )
    }
}

// ============================================================== Налаштування

@Composable
fun SettingsScreen(tick: Int) {
    val ctx = LocalContext.current
    val p = remember { Prefs(ctx) }
    var refresh by remember { mutableIntStateOf(0) }
    // поки качається модель — перевіряємо раз на 2 с
    LaunchedEffect(Unit) { while (true) { delay(2000); refresh++ } }
    val r = refresh + tick

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Section("Звичайні дзвінки (GSM)")
        Radio("Брати запис Samsung (обидві сторони, рекомендую)", p.gsmMode == Prefs.GSM_SAMSUNG) { p.gsmMode = Prefs.GSM_SAMSUNG; refresh++ }
        Radio("Писати самому з мікрофона (якщо Samsung не пише)", p.gsmMode == Prefs.GSM_OWN) { p.gsmMode = Prefs.GSM_OWN; refresh++ }
        Toggle("Видаляти оригінал Samsung після копіювання (запис дзвінка / відео запису екрана)", p.deleteSamsungOriginal) { p.deleteSamsungOriginal = it; refresh++ }

        Section("Месенджери (WhatsApp, Signal, Telegram, Viber…)")
        Toggle("Записувати дзвінки в месенджерах", p.recordVoip) { p.recordVoip = it; refresh++ }
        Radio("Через «Запис екрана» Samsung (обидві сторони, рекомендую)", p.voipMode == Prefs.VOIP_SCREEN) { p.voipMode = Prefs.VOIP_SCREEN; refresh++ }
        Radio("Свій мікрофон (співрозмовника чути лише на гучному)", p.voipMode == Prefs.VOIP_MIC) { p.voipMode = Prefs.VOIP_MIC; refresh++ }
        if (p.voipMode == Prefs.VOIP_SCREEN) {
            AdbSetupCard()
            Toggle("Вмикати запис екрана самому (через налагодження)", p.adbAuto) { p.adbAuto = it; refresh++ }
            Toggle("Якщо не вийшло — розгортати шторку з «Записом екрана»", p.autoScreen) { p.autoScreen = it; refresh++ }
            Toggle("Після дзвінка зупиняти запис екрана самому", p.autoStopScreen) { p.autoStopScreen = it; refresh++ }
            Toggle("Нагадування «тисни Запис екрана»", p.remindScreen) { p.remindScreen = it; refresh++ }
            ScreenRecorderTest()
            Text("Чекати зупинки запису екрана після дзвінка: ${p.screenWaitMin} хв", style = MaterialTheme.typography.bodySmall)
            Slider(value = p.screenWaitMin.toFloat(), onValueChange = { p.screenWaitMin = it.toInt().coerceAtLeast(1); refresh++ }, valueRange = 1f..60f)
        }
        Text("Джерело звуку для режиму «мікрофон» і GSM «писати самому»:", style = MaterialTheme.typography.bodySmall)
        listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION (за замовчуванням)",
            MediaRecorder.AudioSource.MIC to "MIC",
            MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED (сирий, краще ловить гучний зв'язок)",
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION (з шумодавом)",
            MediaRecorder.AudioSource.CAMCORDER to "CAMCORDER",
        ).forEach { (v, t) -> Radio(t, p.audioSource == v) { p.audioSource = v; refresh++ } }

        Section("Після дзвінка")
        Toggle("Питати «зберегти чи видалити»", p.askAfterCall) { p.askAfterCall = it; refresh++ }
        Toggle("Одразу розшифровувати збережене", p.autoTranscribe) { p.autoTranscribe = it; refresh++ }
        Toggle("В Signal слати повний текст (інакше — тільки тези)", p.signalFullText) { p.signalFullText = it; refresh++ }
        Text("Ігнорувати розмови коротші за ${p.minSeconds} с", style = MaterialTheme.typography.bodySmall)
        Slider(value = p.minSeconds.toFloat(), onValueChange = { p.minSeconds = it.toInt(); refresh++ }, valueRange = 0f..30f, steps = 29)

        Section("Модель розпізнавання (працює офлайн)")
        Models.ALL.forEach { m ->
            val ready = remember(r) { ModelManager.isReady(ctx, m) }
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = p.model == m.id, onClick = { p.model = m.id; refresh++ })
                    Column(Modifier.weight(1f)) {
                        Text("${m.title} · ${m.sizeMb} МБ", fontWeight = FontWeight.SemiBold)
                        Text(m.note, style = MaterialTheme.typography.bodySmall)
                    }
                    if (ready) TextButton(onClick = { ModelManager.delete(ctx, m); refresh++ }) { Text("Видалити") }
                    else TextButton(onClick = {
                        ModelManager.download(ctx, m)
                        Toast.makeText(ctx, "Качаю ${m.title}, прогрес у шторці", Toast.LENGTH_SHORT).show()
                    }) { Text("Скачати") }
                }
            }
        }
        val vadReady = remember(r) { ModelManager.vadReady(ctx) }
        Toggle("VAD: пропускати тишу (менше вигаданого тексту)", p.useVad) { p.useVad = it; refresh++ }
        if (p.useVad && !vadReady) TextButton(onClick = { ModelManager.downloadVad(ctx) }) { Text("Скачати VAD (~1 МБ)") }

        Text("Мова розмов:", style = MaterialTheme.typography.bodySmall)
        listOf("uk" to "Українська", "ru" to "Російська", "en" to "Англійська", "auto" to "Автовизначення (часто промахується — не раджу)")
            .forEach { (v, t) -> Radio(t, p.language == v) { p.language = v; refresh++ } }

        Spacer(Modifier.height(12.dp))
        Text("Записи лежать у: ${Records.savedRoot.absolutePath}", style = MaterialTheme.typography.labelSmall)
    }
}

/** Разове спарювання з власним «Бездротовим налагодженням» + тест повної автоматики. */
@Composable
private fun AdbSetupCard() {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    val paired = remember(tick) { AdbShell.pairedFlag(ctx) }
    val secure = remember(tick) { AdbShell.hasSecureSettings(ctx) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Повна автоматика: бездротове налагодження", fontWeight = FontWeight.SemiBold)
            var helper by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(tick) { while (true) { helper = AdbShell.helperAlive(ctx); delay(3000) } }
            Text(
                (if (paired) "✅ Спарено" else "❌ Не спарено") + " · " +
                    (if (secure) "✅ вмикаю налагодження сам" else "❌ вмикати налагодження сам не можу") + "\n" +
                    (if (AdbShell.wirelessOn(ctx)) "⚠️ Бездротове налагодження зараз увімкнене\n" else "✅ Бездротове налагодження вимкнене\n") +
                    when (helper) {
                        true -> "✅ Помічник працює (Wi-Fi не потрібен до перезавантаження)"
                        false -> "⏸ Помічник не запущений — підніму сам при першому Wi-Fi"
                        null -> "…"
                    },
                style = MaterialTheme.typography.bodySmall,
            )
            if (paired && helper == false) TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { status = if (AdbShell.ensureHelper(ctx)) "✅ Помічник запущений" else "❌ ${AdbShell.lastLog}"; busy = false; tick++ }
            }) { Text("Запустити помічника зараз (потрібен Wi-Fi)") }
            if (!paired) Text(
                "Разово: розділи екран (Fold). Зліва — Налаштування → Параметри розробника → Бездротове налагодження → " +
                    "увімкни → «Підключити пристрій за кодом». Справа тут — введи 6 цифр і «Спарити». Порт знайду сам.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedTextField(
                    value = code, onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    label = { Text("Код") }, singleLine = true, modifier = Modifier.width(120.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                )
                TextButton(enabled = !busy && code.length == 6, onClick = {
                    busy = true
                    scope.launch {
                        status = "Шукаю вікно спарювання…"
                        status = AdbShell.pair(ctx, code, null)
                        if (status.startsWith("✅")) {
                            status += "\nЗапускаю помічника…"
                            status = status.substringBeforeLast("\n") + "\n" +
                                (if (AdbShell.ensureHelper(ctx)) {
                                    // налагодження більше не потрібне — гасимо, щоб не висіло
                                    "✅ Помічник працює — тепер і без Wi-Fi до перезавантаження. " +
                                        (if (AdbShell.wirelessOff(ctx)) "Бездротове налагодження вимкнув." else "Вимкни бездротове налагодження сам — воно більше не потрібне.")
                                } else "❌ ${AdbShell.lastLog}")
                        }
                        busy = false; tick++
                    }
                }) { Text(if (paired) "Перепарити" else "Спарити") }
            }
            TextButton(enabled = !busy && paired, onClick = {
                busy = true
                scope.launch {
                    val t0 = System.currentTimeMillis()
                    status = "Тисну плитку «Запис екрана»…"
                    ua.callnotes.core.Diag.i("Test", "перед click: ${ScreenRecordings.snapshot()}")
                    val r = AdbShell.clickScreenRecordTile(ctx)
                    ua.callnotes.core.Diag.i("Test", "click → ${r.getOrNull() ?: r.exceptionOrNull()?.message}")
                    if (r.isFailure) { status = "❌ ${AdbShell.lastLog}"; busy = false; return@launch }
                    var rec = false
                    repeat(10) { if (!rec) { delay(1000); rec = ScreenRecordings.isRecording(t0) } }
                    ua.callnotes.core.Diag.i("Test", "після 10с: rec=$rec ${ScreenRecordings.snapshot()}")
                    if (!rec) {
                        status = "❌ Команду виконано, але запис не пішов. Вивід: ${AdbShell.lastLog}. " +
                            "Якщо висить вікно вибору звуку Samsung — обери «Мультимедіа та мікрофон» + «Більше не показувати» і повтори."
                        busy = false; return@launch
                    }
                    status = "✅ Запис іде. Зупиняю за 5 с…"
                    delay(5000)
                    val pressed = CallNotificationListener.stopScreenRecording()
                    delay(3000)
                    if (ScreenRecordings.isRecording(System.currentTimeMillis() - 2000)) { AdbShell.clickScreenRecordTile(ctx); delay(3000) }
                    status = if (ScreenRecordings.isRecording(System.currentTimeMillis() - 2000))
                        "⚠️ Вмикаю сам, а вимкнути не вийшло — зупини руками і скинь мені скрін."
                    else "✅ ПОВНА АВТОМАТИКА: вмикаю і вимикаю сам${if (pressed != null) " (стоп кнопкою $pressed)" else " (стоп плиткою)"}. Тестове відео можна видалити."
                    busy = false
                }
            }) { Text("▶ Тест: ввімкнути й вимкнути запис екрана") }
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Перевірка без дзвінка: (1) чи розгортається шторка з фону, (2) чи вмію зупиняти запис екрана сам. */
@Composable
private fun ScreenRecorderTest() {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp)) {
            Text("Перевірка (дзвонити не треба)", fontWeight = FontWeight.SemiBold)
            Text(
                "Тапни «Перевірити», вийди на робочий стіл. За 5 с шторка розгорнеться сама — тапни «Запис екрана». " +
                    "Через 10 с після старту CallNotes сам його зупинить.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !running, onClick = {
                running = true
                scope.launch {
                    val t0 = System.currentTimeMillis()
                    for (i in 5 downTo 1) { status = "Виходь на робочий стіл… $i"; delay(1000) }
                    val opened = QuickPanel.open(ctx)
                    status = if (opened) "Шторка: ✅. Тапни «Запис екрана» (чекаю 60 с)…" else "Шторка: ❌ ${QuickPanel.lastError}. Увімкни запис екрана сам (чекаю 60 с)…"
                    var rec = false
                    repeat(60) { if (!rec) { delay(1000); rec = ScreenRecordings.isRecording(t0) } }
                    if (!rec) { status = "Запис екрана так і не почався — тест перервано."; running = false; return@launch }
                    delay(10_000)
                    val actions = CallNotificationListener.screenRecordingActions()
                    val pressed = CallNotificationListener.stopScreenRecording()
                    delay(4_000)
                    val stillRec = ScreenRecordings.isRecording(System.currentTimeMillis() - 2_000)
                    status = buildString {
                        append(if (opened) "Шторка: ✅ розгортається сама\n" else "Шторка: ❌ ${QuickPanel.lastError}\n")
                        append(
                            when {
                                pressed != null && !stillRec -> "Авто-стоп: ✅ натиснув $pressed"
                                pressed != null -> "Авто-стоп: ⚠️ натиснув $pressed, але запис іде. Кнопки: $actions"
                                actions == null -> "Авто-стоп: ❌ не бачу повідомлення запису екрана (Доступ до сповіщень?)"
                                else -> "Авто-стоп: ❌ не знайшов кнопку. Кнопки: $actions"
                            },
                        )
                        if (stillRec) append("\nЗупини запис руками.")
                    }
                    running = false
                }
            }) { Text(if (running) "Перевіряю…" else "▶ Перевірити") }
        }
    }
}

@Composable private fun Section(t: String) {
    Spacer(Modifier.height(10.dp))
    Text(t, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

@Composable private fun Toggle(t: String, v: Boolean, on: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { on(!v) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t, Modifier.weight(1f))
        Switch(checked = v, onCheckedChange = on)
    }
}

@Composable private fun Radio(t: String, selected: Boolean, on: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = on).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = on)
        Text(t, style = MaterialTheme.typography.bodyMedium)
    }
}

// ============================================================== Логи

@Composable
fun LogsScreen() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf("") }
    var auto by remember { mutableStateOf(true) }
    LaunchedEffect(auto) { while (auto) { text = ua.callnotes.core.Diag.full(); delay(1500) } }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text("Журнал подій", style = MaterialTheme.typography.titleMedium)
        Text(ua.callnotes.core.Diag.path(), style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("CallNotes log", ua.callnotes.core.Diag.full()))
                Toast.makeText(ctx, "Лог скопійовано", Toast.LENGTH_SHORT).show()
            }) { Text("Скопіювати") }
            OutlinedButton(onClick = {
                val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, ua.callnotes.core.Diag.full())
                ctx.startActivity(android.content.Intent.createChooser(i, "Надіслати лог"))
            }) { Text("Поділитись") }
            OutlinedButton(onClick = { ua.callnotes.core.Diag.clear(); text = "" }) { Text("Очистити") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = auto, onCheckedChange = { auto = it })
            Text("Оновлювати наживо", style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                text.ifEmpty { "Поки порожньо. Зроби дзвінок або натисни «Тест» у налаштуваннях." },
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        }
    }
}
