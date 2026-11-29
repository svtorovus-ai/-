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
                sock.soTimeout = 5_000
                val line = sock.getInputStream().bufferedReader().readLine()?.trim() ?: return
                val (t, cmd) = line.split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                if (t != token) return
                val reply = when (cmd) {
                    "ping" -> "pong $version"
                    "click-record-tile" -> exec("cmd", "statusbar", "click-tile", TILE)
                    "quit" -> { sock.getOutputStream().write("bye\n".toByteArray()); sock.getOutputStream().flush(); exitProcess(0) }
                    else -> "unknown"
                }
                sock.getOutputStream().write((reply.replace('\n', ' ') + "\n").toByteArray())
                sock.getOutputStream().flush()
            } catch (_: Exception) {}
        }
    }

    private fun exec(vararg cmd: String): String = try {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        "exit=${p.waitFor()} ${out.trim()}"
    } catch (e: Exception) {
        "error ${e.message}"
    }
}
