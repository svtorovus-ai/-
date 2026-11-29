package ua.callnotes.core

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File

object ModelManager {
    fun dir(ctx: Context) = File(ctx.getExternalFilesDir(null), "models").apply { mkdirs() }
    fun file(ctx: Context, m: WhisperModel) = File(dir(ctx), m.file)
    fun vadFile(ctx: Context) = File(dir(ctx), Models.VAD_FILE)

    fun isReady(ctx: Context, m: WhisperModel): Boolean {
        val f = file(ctx, m)
        // недокачаний файл DownloadManager тримає під іншим ім'ям, але про всяк випадок перевіримо розмір
        return f.exists() && f.length() > m.sizeMb * 1024L * 1024L * 8 / 10
    }

    fun vadReady(ctx: Context) = vadFile(ctx).let { it.exists() && it.length() > 100_000 }

    fun download(ctx: Context, m: WhisperModel): Long = enqueue(ctx, m.url, m.file, "Модель Whisper ${m.title}")
    fun downloadVad(ctx: Context): Long = enqueue(ctx, Models.VAD_URL, Models.VAD_FILE, "Детектор мови (VAD)")

    private fun enqueue(ctx: Context, url: String, name: String, title: String): Long {
        File(dir(ctx), name).delete()
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle(title)
            .setDestinationInExternalFilesDir(ctx, "models", name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setAllowedOverMetered(true)
        return ctx.getSystemService(DownloadManager::class.java).enqueue(req)
    }

    fun delete(ctx: Context, m: WhisperModel) = file(ctx, m).delete()
}
