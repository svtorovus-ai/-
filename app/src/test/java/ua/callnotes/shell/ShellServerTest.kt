package ua.callnotes.shell

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** Піднімаємо помічника окремим JVM-процесом (як app_process на телефоні) і говоримо з ним по сокету. */
class ShellServerTest {
    private val token = "0123456789abcdef0123456789abcdef"
    private lateinit var proc: Process

    private fun send(line: String): String? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", ShellServer.PORT), 1000)
            s.soTimeout = 3000
            s.getOutputStream().write("$line\n".toByteArray()); s.getOutputStream().flush()
            s.getInputStream().bufferedReader().readLine()
        }
    } catch (e: Exception) { null }

    @Before fun start() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        proc = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), ShellServer::class.java.name, token, "42")
            .redirectErrorStream(true).start()
        repeat(50) { if (send("$token ping") == null) Thread.sleep(100) }
    }

    @After fun stop() {
        proc.destroy()
        proc.waitFor() // наступний тест не повинен натрапити на ще живий старий процес
    }

    @Test fun pingReturnsVersion() = assertEquals("pong 42", send("$token ping"))

    @Test fun wrongTokenGetsNothing() = assertNull(send("wrongtokenwrongtokenwrongtoken00 ping"))

    @Test fun unknownCommandRejected() = assertEquals("unknown", send("$token rm -rf /"))

    @Test fun clickRunsCommandAndReportsResult() {
        // на хості нема `cmd`, тож чекаємо звіт про помилку — головне, що не падає і відповідає
        val r = send("$token click-record-tile")!!
        assertTrue(r, r.startsWith("error") || r.startsWith("exit="))
    }

    @Test fun secondInstanceExitsQuietly() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val p2 = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), ShellServer::class.java.name, token, "43").start()
        assertEquals(0, p2.waitFor())
        assertEquals("pong 42", send("$token ping")) // перший живий
    }

    @Test fun quitStopsServer() {
        assertEquals("bye", send("$token quit"))
        proc.waitFor()
        assertNull(send("$token ping"))
    }
}
