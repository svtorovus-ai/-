package ua.callnotes.shell

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/** Клієнт до помічника: одна команда — одна відповідь. null, якщо помічник не запущений. */
object ShellClient {
    @Volatile private var cachedToken: String? = null

    /** Секрет, яким помічник відрізняє CallNotes від будь-кого іншого на localhost. */
    fun token(ctx: Context): String = cachedToken ?: run {
        val f = File(ctx.filesDir, "adb/helper.token").apply { parentFile?.mkdirs() }
        val t = f.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.length >= 32 }
            ?: ByteArray(24).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }.also { f.writeText(it) }
        cachedToken = t; t
    }

    suspend fun call(ctx: Context, cmd: String, timeoutMs: Int = 8_000): String? = withContext(Dispatchers.IO) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", ShellServer.PORT), 1_000)
                s.soTimeout = timeoutMs
                s.getOutputStream().write("${token(ctx)} $cmd\n".toByteArray()); s.getOutputStream().flush()
                s.getInputStream().bufferedReader().readLine()
            }
        } catch (e: Exception) { null }
    }

    /** versionCode запущеного помічника або null. */
    suspend fun aliveVersion(ctx: Context): Long? =
        call(ctx, "ping", 2_000)?.takeIf { it.startsWith("pong") }?.substringAfter(' ')?.toLongOrNull()
}
