package ua.callnotes.shell

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Помічник із правами оболонки (uid shell). Запускається через app_process з бездротового
 * налагодження і далі живе сам — без Wi-Fi і без ADB — до перезавантаження.
 * Спить на 127.0.0.1:[PORT] (tcp, бо SELinux може не пустити додаток до unix-сокета shell),
 * приймає лише запити з секретним токеном CallNotes і виконує лише фіксовані команди.
 *
 * Аргументи: <token> <versionCode>
 */
object ShellServer {
    const val PORT = 47213
    const val TILE = "com.samsung.android.app.smartcapture/com.samsung.android.app.screenrecorder.view.RecordScreenTile"

    @JvmStatic
    fun main(args: Array<String>) {
        System.err.println("callnotes_shell: start, args=${args.size}")
        val token = args.getOrNull(0)?.takeIf { it.length >= 16 } ?: run { System.err.println("bad token arg"); exitProcess(2) }
        val version = args.getOrNull(1) ?: "0"
        val server = try {
            // reuseAddress — щоб після quit/оновлення новий помічник міг одразу зайняти порт (без TIME_WAIT)
            ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), PORT), 8) }
        } catch (e: Exception) {
            System.err.println("bind failed (вже запущений?): $e")
            exitProcess(0)
        }
        System.err.println("listening 127.0.0.1:$PORT")
        while (true) {
            val s = try { server.accept() } catch (e: Exception) { continue }
            thread { handle(s, token, version) }
        }
    }

    private fun handle(s: Socket, token: String, version: String) {
        s.use { sock ->
            try {
                sock.soTimeout = 20_000
                val line = sock.getInputStream().bufferedReader().readLine()?.trim() ?: return
                val (t, cmd) = line.split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                if (t != token) return
                val reply = when (cmd) {
                    "ping" -> "pong $version"
                    "click-record-tile" -> exec("cmd", "statusbar", "click-tile", TILE)
                    "start-record" -> startRecord()
                    "stop-record" -> stopRecord()
                    "quit" -> { sock.getOutputStream().write("bye\n".toByteArray()); sock.getOutputStream().flush(); exitProcess(0) }
                    else -> "unknown"
                }
                sock.getOutputStream().write((reply.replace('\n', ' ') + "\n").toByteArray())
                sock.getOutputStream().flush()
            } catch (_: Exception) {}
        }
    }

    // Кнопки підтвердження (Samsung «Почати записування?» і системний дозвіл) різними мовами
    private val startWords = listOf("Розпочати запис", "Почати запис", "Start recording", "Начать запись",
        "Почати зараз", "Начать сейчас", "Start now", "Розпочати", "Начать", "Дозволити", "Allow", "ОК", "OK")
    private val stopWords = listOf("Зупинити", "Стоп", "Stop", "Остановить")

    data class Node(val text: String, val cx: Int, val cy: Int, val clickable: Boolean)

    // Ознаки, що на екрані діалог Samsung «Почати записування?»
    private fun dialogShown(nodes: List<Node>) =
        nodes.any { it.text.contains("записуванн", true) || it.text.contains("record", true) || it.text.trimEnd().endsWith("?") }

    private fun dialogGone(): Boolean { Thread.sleep(1200); return !dialogShown(dumpNodes()) }

    /** Короткий текст, схожий на кнопку (а не заголовок/опис діалогу). */
    private fun isButtonText(t: String) =
        t.length in 2..24 && !t.contains("?") && !t.contains("доступ", true) && !t.contains("інформац", true)

    private fun screenSize(): Pair<Int, Int> {
        val out = exec("wm", "size") // "exit=0 Physical size: 968x2376"
        val m = Regex("(\\d{3,5})x(\\d{3,5})").find(out) ?: return 1080 to 2340
        return m.groupValues[1].toInt() to m.groupValues[2].toInt()
    }

    /** Чи йде зараз захоплення екрана (активна MediaProjection). */
    private fun projecting(): Boolean {
        val out = exec("dumpsys", "media_projection")
        // активний сеанс згадує пакет або "ContentRecordingSession"; "(none)"/порожньо = нема
        return out.contains("ContentRecordingSession", true) ||
            out.contains("smartcapture", true) ||
            Regex("mProjectionGrant=(?!null)", RegexOption.IGNORE_CASE).containsMatchIn(out)
    }

    private fun projectionDump() = exec("sh", "-c", "dumpsys media_projection 2>/dev/null | head -20").take(300)

    /**
     * Натиснути плитку → підтвердити діалог → ПЕРЕВІРИТИ, що запис реально пішов (media_projection).
     * Кнопки «Розпочати запис» нема в дереві uiautomator, тож тиснемо по координатах і Enter,
     * і якщо захоплення не почалось — пробуємо ще раз інакше.
     */
    private fun startRecord(): String {
        val r = StringBuilder()
        val (w, h) = screenSize()
        // координати правої нижньої кнопки «Розпочати запис» на кількох типових розкладках
        val spots = listOf((w * 0.74).toInt() to (h * 0.955).toInt(), (w * 0.72).toInt() to (h * 0.93).toInt())

        for (attempt in 1..2) {
            exec("cmd", "statusbar", "click-tile", TILE)
            var nodes = emptyList<Node>()
            for (i in 0 until 10) { Thread.sleep(500); nodes = dumpNodes(); if (dialogShown(nodes)) break }
            if (!dialogShown(nodes)) {
                // діалогу нема — можливо вже пише або плитка зупинила; перевіримо
                Thread.sleep(2000)
                if (projecting()) return "started: без діалогу (вже пише); $r"
                r.append("спроба$attempt: діалогу нема (n=${nodes.size}); ")
                continue
            }
            // тиснемо «Розпочати запис»: спершу Enter, потім координати
            exec("input", "keyevent", "66")
            Thread.sleep(3500) // відлік 3-2-1
            if (projecting()) return "started: Enter; екран ${w}x$h; $r"
            val (cx, cy) = spots[attempt - 1]
            exec("input", "tap", cx.toString(), cy.toString())
            Thread.sleep(3500)
            if (projecting()) return "started: coord $cx,$cy; екран ${w}x$h; $r"
            r.append("спроба$attempt: не пішло (coord $cx,$cy, dialogGone=${dialogGone()}); proj=[${projectionDump()}]; ")
        }
        return "fail: екран=${w}x$h; $r"
    }

    private fun stopRecord(): String {
        val nodes = dumpNodes()
        val t = nodes.firstOrNull { matches(it.text, stopWords) }
        return if (t != null) { exec("input", "tap", t.cx.toString(), t.cy.toString()); "stopped: тап «${t.text}»" }
        else { exec("cmd", "statusbar", "click-tile", TILE); "stop via tile" }
    }

    private fun matches(text: String, words: List<String>) =
        words.any { text.equals(it, true) || text.contains(it, true) }

    /** Усі вузли екрана з текстом: текст, центр, чи клікабельний. */
    private fun dumpNodes(): List<Node> {
        val dump = "/data/local/tmp/cn_ui.xml"
        exec("sh", "-c", "uiautomator dump $dump >/dev/null 2>&1")
        val xml = try { java.io.File(dump).readText() } catch (e: Exception) { return emptyList() }
        val textRe = Regex("text=\"([^\"]*)\"")
        val clickRe = Regex("clickable=\"(true|false)\"")
        val boundsRe = Regex("bounds=\"\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]\"")
        return Regex("<node[^>]*>").findAll(xml).mapNotNull { m ->
            val n = m.value
            val text = textRe.find(n)?.groupValues?.get(1) ?: ""
            val b = boundsRe.find(n) ?: return@mapNotNull null
            val (x1, y1, x2, y2) = b.destructured
            val cx = (x1.toInt() + x2.toInt()) / 2
            val cy = (y1.toInt() + y2.toInt()) / 2
            if (cx <= 0 || cy <= 0 || (text.isBlank())) return@mapNotNull null
            Node(text, cx, cy, clickRe.find(n)?.groupValues?.get(1) == "true")
        }.toList()
    }

    private fun exec(vararg cmd: String): String = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        "exit=${p.waitFor()} ${out.trim()}"
    } catch (e: Exception) {
        "error ${e.message}"
    }
}
