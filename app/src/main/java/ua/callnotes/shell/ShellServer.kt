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

    // Кнопки підтвердження діалогу Samsung «Почати записування?» різними мовами
    private val startWords = listOf("Розпочати запис", "Почати запис", "Start recording", "Начать запись", "Розпочати", "Начать")
    private val stopWords = listOf("Зупинити", "Стоп", "Stop", "Остановить")

    /** Натиснути плитку → дочекатись діалогу → тапнути «Розпочати запис». */
    private fun startRecord(): String {
        exec("cmd", "statusbar", "click-tile", TILE)
        // діалог з'являється не миттєво; шукаємо кнопку до ~8с
        for (i in 0 until 10) {
            Thread.sleep(600)
            val tap = findAndTap(startWords)
            if (tap != null) return "started: тап $tap"
            // якщо вже пише (сповіщення) — можливо діалогу не було
        }
        return "no-dialog (кнопку старту не знайшов)"
    }

    private fun stopRecord(): String {
        val tap = findAndTap(stopWords)
        return tap?.let { "stopped: тап $it" } ?: run { exec("cmd", "statusbar", "click-tile", TILE); "stop via tile" }
    }

    /** uiautomator dump → знайти вузол із текстом зі списку → input tap у центр. */
    private fun findAndTap(words: List<String>): String? {
        val dump = "/data/local/tmp/cn_ui.xml"
        exec("sh", "-c", "uiautomator dump $dump >/dev/null 2>&1")
        val xml = try { java.io.File(dump).readText() } catch (e: Exception) { return null }
        // шукаємо <node ... text="СЛОВО" ... bounds="[x1,y1][x2,y2]" .../> (text може бути до або після bounds)
        val nodeRe = Regex("<node[^>]*>")
        val boundsRe = Regex("bounds=\"\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]\"")
        for (node in nodeRe.findAll(xml)) {
            val n = node.value
            if (words.none { w -> n.contains("text=\"$w\"", ignoreCase = true) || n.contains(">$w<") }) continue
            val b = boundsRe.find(n) ?: continue
            val (x1, y1, x2, y2) = b.destructured
            val cx = (x1.toInt() + x2.toInt()) / 2
            val cy = (y1.toInt() + y2.toInt()) / 2
            if (cx <= 0 || cy <= 0) continue
            exec("input", "tap", cx.toString(), cy.toString())
            return "$cx,$cy"
        }
        return null
    }

    private fun exec(vararg cmd: String): String = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        "exit=${p.waitFor()} ${out.trim()}"
    } catch (e: Exception) {
        "error ${e.message}"
    }
}
