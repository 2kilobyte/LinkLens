package app.linklens.android.media

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import app.linklens.android.net.Packet
import app.linklens.android.net.Proto
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

const val AUDIO_RATE = 48000

/**
 * Phone microphone and/or the phone's own sound (what apps play, Android 10+ while the screen is
 * shared) -> 10 ms PCM s16le mono packets. Both are mixed when both are on.
 */
class MicStreamer(private val onPacket: (Packet) -> Unit, private val onLevel: (Float) -> Unit) {
    @Volatile var muted = false
    @Volatile var gain = 1.0f
    @Volatile private var running = false
    private var thread: Thread? = null
    private var ns: NoiseSuppressor? = null
    private var aec: AcousticEchoCanceler? = null
    private var agc: AutomaticGainControl? = null
    @Volatile var noiseSuppression = true
        set(value) {
            field = value
            runCatching { ns?.enabled = value }
        }

    @SuppressLint("MissingPermission")
    fun start(echoCancel: Boolean, useMic: Boolean = true, projection: android.media.projection.MediaProjection? = null) {
        if (running) return
        running = true
        thread = Thread({
            val chunk = AUDIO_RATE / 100 // 480 samples = 10 ms
            val minBuf = AudioRecord.getMinBufferSize(AUDIO_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val source = if (echoCancel || noiseSuppression) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
            val rec: AudioRecord? = if (!useMic) null else try {
                AudioRecord(source, AUDIO_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, chunk * 2 * 4))
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED || run { it.release(); false } }
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord", e); null
            }
            val pb: AudioRecord? = if (projection != null && android.os.Build.VERSION.SDK_INT >= 29) openPlaybackCapture(projection, maxOf(minBuf, chunk * 2 * 8)) else null
            val clock = rec ?: pb
            if (clock == null) { running = false; return@Thread }
            if (rec != null) {
                val sid = rec.audioSessionId
                if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(sid)?.apply { enabled = noiseSuppression }
                if (echoCancel && AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
                if (AutomaticGainControl.isAvailable()) agc = AutomaticGainControl.create(sid)?.apply { enabled = false }
            }
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            rec?.startRecording()
            pb?.startRecording()
            val samples = ShortArray(chunk)
            val other = ShortArray(chunk)
            var levelTick = 0
            try {
                while (running) {
                    var read = 0
                    while (read < chunk && running) {
                        val n = clock.read(samples, read, chunk - read)
                        if (n <= 0) break
                        read += n
                    }
                    if (read <= 0) continue
                    // Mic is the clock when on; mix in whatever phone sound is ready right now.
                    var otherN = 0
                    if (rec != null && pb != null && android.os.Build.VERSION.SDK_INT >= 23) {
                        otherN = pb.read(other, 0, read, AudioRecord.READ_NON_BLOCKING).coerceAtLeast(0)
                    }
                    val out = ByteArray(read * 2)
                    var peak = 0
                    val g = if (muted) 0f else gain
                    for (i in 0 until read) {
                        val micPart = if (rec != null) samples[i] * g else 0f
                        val phonePart = if (rec == null) samples[i].toFloat() else if (i < otherN) other[i].toFloat() else 0f
                        val v = (micPart + phonePart).toInt().coerceIn(-32768, 32767)
                        if (abs(v) > peak) peak = abs(v)
                        out[i * 2] = (v and 0xff).toByte()
                        out[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    }
                    onPacket(Packet(Proto.MIC_AUDIO, out))
                    if (++levelTick % 5 == 0) onLevel(peak / 32768f)
                }
            } finally {
                rec?.let { runCatching { it.stop() }; it.release() }
                pb?.let { runCatching { it.stop() }; it.release() }
                ns?.release(); aec?.release(); agc?.release()
                ns = null; aec = null; agc = null
            }
        }, "ll-mic").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        onLevel(0f)
    }

    @SuppressLint("MissingPermission")
    @androidx.annotation.RequiresApi(29)
    private fun openPlaybackCapture(mp: android.media.projection.MediaProjection, buf: Int): AudioRecord? = try {
        val cfg = android.media.AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            // Never capture our own speaker output (PC sound played on the phone) or it echoes back
            .excludeUid(android.os.Process.myUid())
            .build()
        AudioRecord.Builder()
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(AUDIO_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(buf)
            .setAudioPlaybackCaptureConfig(cfg)
            .build()
            .takeIf { it.state == AudioRecord.STATE_INITIALIZED || run { it.release(); false } }
    } catch (e: Exception) {
        Log.w(TAG, "phone sound capture unavailable: ${e.message}"); null
    }

    companion object { private const val TAG = "LinkLens" }
}

/** PC audio (48 kHz stereo s16le) -> phone speaker / headphones, low latency. */
class SpeakerPlayer {
    private val queue = ArrayBlockingQueue<ByteArray>(30) // ~300 ms max
    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var volume = 1.0f
        set(v) {
            field = v
            runCatching { track?.setVolume(v) }
        }
    private var track: AudioTrack? = null

    fun start() {
        if (running) return
        running = true
        queue.clear()
        thread = Thread({
            val minBuf = AudioTrack.getMinBufferSize(AUDIO_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(AUDIO_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, 1920 * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            track = t
            t.setVolume(volume)
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            // Pre-buffer ~40 ms to absorb Wi-Fi jitter
            while (running && queue.size < 4) Thread.sleep(5)
            t.play()
            try {
                while (running) {
                    val b = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    // Keep latency bounded: drop if we fell far behind
                    while (queue.size > 12) queue.poll()
                    t.write(b, 0, b.size)
                }
            } finally {
                runCatching { t.stop() }
                t.release()
                track = null
            }
        }, "ll-speaker").apply { start() }
    }

    fun push(pcm: ByteArray) {
        if (!running) return
        if (!queue.offer(pcm)) {
            queue.poll()
            queue.offer(pcm)
        }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        queue.clear()
    }
}
