package ua.callnotes.service

import android.content.Context
import android.media.MediaRecorder
import android.util.Log
import java.io.File

/**
 * Власний запис з мікрофона. Без root Android 10+ не віддає «чистий» звук дзвінка,
 * тому пишемо мікрофон: свій голос — завжди, співрозмовника — коли він на гучному зв'язку
 * (або як пощастить з прошивкою Samsung).
 */
class CallRecorder(private val ctx: Context) {
    private var rec: MediaRecorder? = null
    var file: File? = null; private set
    var maxAmplitude = 0; private set
    var silenced = false; private set

    fun start(out: File, source: Int): Boolean {
        for (src in listOf(source, MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC).distinct()) {
            try {
                val r = MediaRecorder(ctx).apply {
                    setAudioSource(src)
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioChannels(1)
                    setAudioSamplingRate(16_000)
                    setAudioEncodingBitRate(48_000)
                    setOutputFile(out)
                    prepare()
                    start()
                }
                rec = r; file = out
                Log.i(TAG, "recording started, source=$src -> $out")
                return true
            } catch (e: Exception) {
                Log.w(TAG, "source $src failed: ${e.message}")
                out.delete()
            }
        }
        return false
    }

    /** Викликати періодично: ловимо «тихе глушіння» системою і реальну гучність. */
    fun poll() {
        val r = rec ?: return
        try {
            maxAmplitude = maxOf(maxAmplitude, r.maxAmplitude)
            if (r.activeRecordingConfiguration?.isClientSilenced == true) silenced = true
        } catch (_: Exception) {}
    }

    /** @return файл або null, якщо нічого не записалось */
    fun stop(): File? {
        val r = rec ?: return null
        rec = null
        poll()
        return try {
            r.stop(); r.release()
            file?.takeIf { it.exists() && it.length() > 1024 }
        } catch (e: RuntimeException) {
            // stop() кидає, якщо не встиг записати жодного кадру
            r.release(); file?.delete(); null
        }
    }

    val isRecording get() = rec != null

    companion object { private const val TAG = "CallRecorder" }
}
