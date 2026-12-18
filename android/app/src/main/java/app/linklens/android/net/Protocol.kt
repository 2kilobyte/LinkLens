package app.linklens.android.net

import android.net.Uri
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

/** LinkLens wire protocol v1. See docs/PROTOCOL.md in the repository. */
object Proto {
    const val VERSION = 1
    const val DEFAULT_PORT = 47321
    const val SERVICE_TYPE = "_linklens._tcp."
    const val HEADER = 14
    const val MAX_PAYLOAD = 16 * 1024 * 1024

    const val HELLO = 0x01
    const val WELCOME = 0x02
    const val CONFIG = 0x03
    const val VIDEO_CONFIG = 0x10
    const val VIDEO_FRAME = 0x11
    /** Phone screen as its own stream, next to the camera (PCs that say "screen_stream") */
    const val SCREEN_CONFIG = 0x12
    const val SCREEN_FRAME = 0x13
    const val MIC_AUDIO = 0x20
    const val SPEAKER_AUDIO = 0x21
    const val CONTROL = 0x30
    const val STATUS = 0x31
    const val PING = 0x40
    const val PONG = 0x41
    const val BYE = 0x7F

    // Sharing connection (HELLO "purpose":"transfer")
    const val CLIP_TEXT = 0x50
    const val FILE_BEGIN = 0x51
    const val FILE_CHUNK = 0x52
    const val FILE_END = 0x53
    const val FILE_CANCEL = 0x55
    const val CHUNK_SIZE = 512 * 1024

    const val FLAG_KEYFRAME = 0x01

    fun nowUs(): Long = System.currentTimeMillis() * 1000L
}

class Packet(val type: Int, val payload: ByteArray, val flags: Int = 0, val pts: Long = Proto.nowUs()) {
    val isVideo get() = type == Proto.VIDEO_FRAME || type == Proto.VIDEO_CONFIG
    val isScreen get() = type == Proto.SCREEN_FRAME || type == Proto.SCREEN_CONFIG
}

fun writePacket(out: OutputStream, p: Packet) {
    val hdr = ByteBuffer.allocate(Proto.HEADER)
    hdr.put(p.type.toByte())
    hdr.put(p.flags.toByte())
    hdr.putInt(p.payload.size)
    hdr.putLong(p.pts)
    out.write(hdr.array())
    out.write(p.payload)
}

fun readPacket(input: DataInputStream): Packet {
    val hdr = ByteArray(Proto.HEADER)
    input.readFully(hdr)
    val bb = ByteBuffer.wrap(hdr)
    val type = bb.get().toInt() and 0xff
    val flags = bb.get().toInt() and 0xff
    val len = bb.int
    val pts = bb.long
    if (len < 0 || len > Proto.MAX_PAYLOAD) throw IOException("bad packet length $len")
    val payload = ByteArray(len)
    input.readFully(payload)
    return Packet(type, payload, flags, pts)
}

/** A PC we can connect to. */
data class PcTarget(
    val name: String,
    val hosts: List<String>,
    val port: Int = Proto.DEFAULT_PORT,
    val pin: String = "",
    val id: String = "",
) {
    val key: String get() = id.ifEmpty { hosts.firstOrNull() ?: name }

    companion object {
        /** Parses linklens://connect?h=ip1,ip2&p=port&k=pin&n=name */
        fun fromUri(text: String): PcTarget? {
            val uri = runCatching { Uri.parse(text.trim()) }.getOrNull() ?: return null
            if (uri.scheme != "linklens" || uri.host != "connect") return null
            val hosts = uri.getQueryParameter("h")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            if (hosts.isEmpty()) return null
            return PcTarget(
                name = uri.getQueryParameter("n") ?: hosts.first(),
                hosts = hosts,
                port = uri.getQueryParameter("p")?.toIntOrNull() ?: Proto.DEFAULT_PORT,
                pin = uri.getQueryParameter("k") ?: "",
            )
        }
    }
}
