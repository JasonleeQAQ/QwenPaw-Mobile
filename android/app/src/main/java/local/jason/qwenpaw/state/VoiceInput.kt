package local.jason.qwenpaw.state

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import local.jason.qwenpaw.BuildVariant
import local.jason.qwenpaw.net.ApiError
import local.jason.qwenpaw.net.userMessage
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

/** 16 kHz 单声道 16 位 PCM 套上 WAV 头。 */
fun wav(pcm: ByteArray, rate: Int = 16_000): ByteArray = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()); putInt(36 + pcm.size); put("WAVEfmt ".toByteArray()); putInt(16)
    putShort(1); putShort(1); putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
    put("data".toByteArray()); putInt(pcm.size); put(pcm)
}.array()

/** 录音并转成文字。转写失败时保留录音（只在内存里），可以重试。 */
class VoiceInput(private val scope: CoroutineScope) {
    sealed interface Phase {
        data object Idle : Phase
        data object Starting : Phase
        data object Recording : Phase
        data object Transcribing : Phase
        data class Failed(val why: String) : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.Idle); private set
    var elapsed by mutableLongStateOf(0L); private set
    /** 0..1 的音量。 */
    var level by mutableFloatStateOf(0f); private set
    val isActive get() = phase != Phase.Idle

    private var job: Job? = null
    private var recording: ByteArray? = null
    @Volatile private var stopping = false
    private var transcribe: suspend (ByteArray) -> String = { "" }
    private var deliver: (String) -> Unit = {}

    /** 调用前必须已取得麦克风权限。 */
    fun start(transcribe: suspend (ByteArray) -> String, deliver: (String) -> Unit, onError: (String) -> Unit) {
        if (phase != Phase.Idle) return
        this.transcribe = transcribe
        this.deliver = deliver
        phase = Phase.Starting
        elapsed = 0
        level = 0f
        stopping = false
        job = scope.launch {
            val pcm = try { withContext(Dispatchers.IO) { if (BuildVariant.voiceSample) sample() else capture() } } catch (e: CancellationException) { throw e
            } catch (_: Exception) { phase = Phase.Idle; onError("无法开始录音：麦克风不可用"); return@launch }
            if (pcm.size < BYTES_PER_SECOND * 4 / 10) { reset(); return@launch }
            recording = wav(pcm)
            run()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun capture(): ByteArray {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 12800))
        try {
            check(r.state == AudioRecord.STATE_INITIALIZED)
            r.startRecording()
            check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(3200) // 0.1 秒
            withContext(Dispatchers.Main) { phase = Phase.Recording }
            while (!stopping && out.size() < LIMIT_SECONDS * BYTES_PER_SECOND) {
                val n = r.read(chunk, 0, chunk.size)
                if (n <= 0) break // 麦克风被系统收走时，已录的部分照常转写。
                out.write(chunk, 0, n)
                val loud = loudness(chunk, n)
                withContext(Dispatchers.Main) { elapsed = out.size() / BYTES_PER_SECOND.toLong(); level = loud }
            }
            return out.toByteArray()
        } finally { runCatching { r.stop() }; r.release() }
    }

    private suspend fun sample(): ByteArray {
        val start = SystemClock.elapsedRealtime()
        withContext(Dispatchers.Main) { phase = Phase.Recording; level = 0.5f }
        while (!stopping) { delay(100); withContext(Dispatchers.Main) { elapsed = (SystemClock.elapsedRealtime() - start) / 1000 } }
        return ByteArray(BYTES_PER_SECOND)
    }

    private fun loudness(b: ByteArray, n: Int): Float {
        var sum = 0.0
        for (i in 0 until n - 1 step 2) { val s = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xFF)) / 32768.0; sum += s * s }
        val db = 20 * log10(maxOf(sqrt(sum / (n / 2)), 1e-6))
        return ((db + 50) / 45).coerceIn(0.0, 1.0).toFloat()
    }

    fun finish() { if (phase == Phase.Recording) stopping = true }

    fun retry() { if (phase is Phase.Failed && recording != null) job = scope.launch { run() } }

    private suspend fun run() {
        val data = recording ?: return
        phase = Phase.Transcribing
        try {
            val text = transcribe(data)
            deliver(text)
            reset()
        } catch (e: ApiError) { phase = Phase.Failed(e.userMessage) }
    }

    fun cancel() { if (isActive) { stopping = true; job?.cancel(); reset() } }

    private fun reset() { recording = null; phase = Phase.Idle }

    companion object {
        const val RATE = 16_000
        const val BYTES_PER_SECOND = RATE * 2
        const val LIMIT_SECONDS = 5 * 60
    }
}
