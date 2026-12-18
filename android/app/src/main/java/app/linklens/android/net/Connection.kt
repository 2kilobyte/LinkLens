package app.linklens.android.net

import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class AuthException(val reason: String, val pcName: String) : IOException(reason)

/**
 * One TCP session with the desktop app.
 * Audio/control packets always go first; video is dropped (until the next key frame) when the
 * network cannot keep up, so latency stays low instead of building a backlog.
 */
class Connection(
    private val socket: Socket,
    private val input: DataInputStream,
    private val out: BufferedOutputStream,
    val welcome: JSONObject,
    val host: String,
    val port: Int,
) {
    interface Listener {
        fun onControl(cmd: String, value: Any?)
        fun onSpeakerAudio(pcm: ByteArray)
        fun onClosed(reason: String?)
        fun onNeedKeyFrame()
        fun onNeedScreenKeyFrame() {}
    }

    var listener: Listener? = null
    val pcName: String = welcome.optString("pc_name", host)
    val pcId: String = welcome.optString("pc_id", "")
    val speakerAvailable: Boolean = welcome.optBoolean("speaker", false)
    /** The PC takes the phone screen as a separate stream, so camera and screen can run together. */
    val screenStream: Boolean = welcome.optBoolean("screen_stream", false)

    private val lock = Object()
    private val priority = ArrayDeque<Packet>()
    private val video = ArrayDeque<Packet>()
    private val screen = ArrayDeque<Packet>()
    private var screenWaitingForKey = false
    private var screenTurn = false
    private val closed = AtomicBoolean(false)
    private var waitingForKey = false
    val latencyMs = AtomicLong(0)
    val bytesSent = AtomicLong(0)
    @Volatile var lastRx = System.currentTimeMillis()

    fun start() {
        Thread({ writerLoop() }, "ll-writer").apply { priority = Thread.MAX_PRIORITY; start() }
        Thread({ readerLoop() }, "ll-reader").start()
        Thread({ keepAlive() }, "ll-ping").start()
    }

    val isOpen get() = !closed.get()

    fun send(p: Packet) {
        if (closed.get()) return
        synchronized(lock) {
            if (p.isScreen) {
                val key = p.type == Proto.SCREEN_CONFIG || (p.flags and Proto.FLAG_KEYFRAME) != 0
                if (screenWaitingForKey && !key) return
                if (key) screenWaitingForKey = false
                if (screen.size >= 8 && !key) {
                    screen.clear()
                    screenWaitingForKey = true
                    listener?.onNeedScreenKeyFrame()
                    return
                }
                screen.addLast(p)
            } else if (p.isVideo) {
                val key = p.type == Proto.VIDEO_CONFIG || (p.flags and Proto.FLAG_KEYFRAME) != 0
                if (waitingForKey && !key) return
                if (key) waitingForKey = false
                // Backlog of more than ~8 frames: drop everything and wait for a key frame.
                if (video.size >= 8 && !key) {
                    video.clear()
                    waitingForKey = true
                    listener?.onNeedKeyFrame()
                    return
                }
                video.addLast(p)
            } else {
                if (priority.size > 200) priority.pollFirst() // never block audio producers
                priority.addLast(p)
            }
            lock.notifyAll()
        }
    }

    fun sendJson(type: Int, obj: JSONObject) = send(Packet(type, obj.toString().toByteArray()))

    private fun writerLoop() {
        try {
            while (!closed.get()) {
                val p: Packet = synchronized(lock) {
                    while (priority.isEmpty() && video.isEmpty() && screen.isEmpty() && !closed.get()) lock.wait(200)
                    if (closed.get()) return
                    // Audio/control first; camera and screen take turns so neither starves the other.
                    priority.pollFirst() ?: run {
                        screenTurn = !screenTurn
                        if (screenTurn) screen.pollFirst() ?: video.pollFirst() else video.pollFirst() ?: screen.pollFirst()
                    }
                } ?: continue
                writePacket(out, p)
                bytesSent.addAndGet(p.payload.size.toLong() + Proto.HEADER)
                val more = synchronized(lock) { priority.isNotEmpty() || video.isNotEmpty() || screen.isNotEmpty() }
                if (!more) out.flush()
            }
        } catch (e: Exception) {
            close("write: ${e.message}")
        }
    }

    private fun readerLoop() {
        try {
            while (!closed.get()) {
                val p = readPacket(input)
                lastRx = System.currentTimeMillis()
                when (p.type) {
                    Proto.CONTROL -> {
                        val o = JSONObject(String(p.payload))
                        listener?.onControl(o.optString("cmd"), if (o.isNull("value")) null else o.opt("value"))
                    }
                    Proto.SPEAKER_AUDIO -> listener?.onSpeakerAudio(p.payload)
                    Proto.PING -> send(Packet(Proto.PONG, p.payload))
                    Proto.PONG -> if (p.payload.size == 8) {
                        val sent = java.nio.ByteBuffer.wrap(p.payload).long
                        latencyMs.set((Proto.nowUs() - sent) / 1000)
                    }
                    Proto.BYE -> {
                        close(String(p.payload).ifEmpty { "closed by PC" })
                        return
                    }
                }
            }
        } catch (e: Exception) {
            close("read: ${e.message}")
        }
    }

    private fun keepAlive() {
        while (!closed.get()) {
            try {
                Thread.sleep(1000)
            } catch (_: InterruptedException) {
                return
            }
            val buf = java.nio.ByteBuffer.allocate(8).putLong(Proto.nowUs()).array()
            send(Packet(Proto.PING, buf))
            if (System.currentTimeMillis() - lastRx > 8000) close("timeout")
        }
    }

    fun close(reason: String? = null) {
        if (!closed.compareAndSet(false, true)) return
        Log.i(TAG, "closing: $reason")
        try {
            synchronized(lock) { lock.notifyAll() }
            if (reason == null) {
                // polite goodbye
                runCatching { writePacket(out, Packet(Proto.BYE, "bye".toByteArray())); out.flush() }
            }
            socket.close()
        } catch (_: Exception) {
        }
        listener?.onClosed(reason)
    }

    companion object {
        private const val TAG = "LinkLens"

        /**
         * Connects to the first reachable host, performs HELLO/WELCOME.
         * Throws [AuthException] when the PC needs a (correct) PIN.
         */
        fun open(target: PcTarget, pin: String, hello: JSONObject): Connection {
            var lastError: Exception = IOException("no hosts")
            for (host in target.hosts) {
                val socket = Socket()
                try {
                    socket.tcpNoDelay = true
                    socket.sendBufferSize = 512 * 1024
                    socket.receiveBufferSize = 256 * 1024
                    runCatching { socket.trafficClass = 0x10 /* IPTOS_LOWDELAY */ }
                    socket.connect(InetSocketAddress(host, target.port), 2500)
                    socket.soTimeout = 6000
                    val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
                    hello.put("pin", pin)
                    writePacket(out, Packet(Proto.HELLO, hello.toString().toByteArray()))
                    out.flush()
                    val inp = DataInputStream(BufferedInputStream(socket.getInputStream(), 64 * 1024))
                    val w = readPacket(inp)
                    if (w.type != Proto.WELCOME) throw IOException("unexpected reply")
                    val json = JSONObject(String(w.payload))
                    if (!json.optBoolean("ok")) {
                        socket.close()
                        throw AuthException(json.optString("reason"), json.optString("pc_name", target.name))
                    }
                    socket.soTimeout = 0
                    return Connection(socket, inp, out, json, host, target.port)
                } catch (e: AuthException) {
                    throw e
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    lastError = e
                }
            }
            throw lastError
        }
    }
}
