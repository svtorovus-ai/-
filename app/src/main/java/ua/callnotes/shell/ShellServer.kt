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

    /** Натиснути плитку → підтвердити діалог(и). Повертає детальний звіт для лога. */
    private fun startRecord(): String {
        val report = StringBuilder()
        exec("cmd", "statusbar", "click-tile", TILE)
        var tapped = false
        var sawAnyNode = false
        for (round in 1..2) {
            var nodes = emptyList<Node>()
            for (i in 0 until 6) {
                Thread.sleep(500)
                nodes = dumpNodes()
                if (nodes.any { matches(it.text, startWords) }) break
            }
            if (nodes.isNotEmpty()) sawAnyNode = true
            report.append("екран$round(n=${nodes.size})=[")
                .append(nodes.joinToString(" | ") { "${it.text}@${it.cx},${it.cy}${if (it.clickable) "*" else ""}" }.take(350)).append("] ")
            val target = nodes.firstOrNull { matches(it.text, startWords) && it.clickable }
                ?: nodes.firstOrNull { matches(it.text, startWords) }
            if (target != null) {
                exec("input", "tap", target.cx.toString(), target.cy.toString())
                report.append("тап «${target.text}»@${target.cx},${target.cy}; ")
                tapped = true
                Thread.sleep(1500)
            } else break
        }
        // Запасний варіант: кнопка «Розпочати запис» у діалозі — типова, тож Enter її підтверджує.
        // Робимо, якщо точного тапу не вийшло (uiautomator не побачив діалог або кнопку).
        if (!tapped) {
            exec("input", "keyevent", "66") // KEYCODE_ENTER
            report.append("fallback: Enter (uiautomator ${if (sawAnyNode) "бачив екран, але не кнопку" else "НІЧОГО не побачив"}); ")
        }
        return (if (tapped) "tapped: " else "fallback: ") + report.toString().trim()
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
