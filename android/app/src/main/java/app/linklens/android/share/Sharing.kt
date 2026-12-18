package app.linklens.android.share

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import app.linklens.android.net.Packet
import app.linklens.android.net.PcTarget
import app.linklens.android.net.Proto
import app.linklens.android.net.readPacket
import app.linklens.android.net.writePacket
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** One batch of files (a single file, several files or a whole folder) in either direction. */
data class TransferItem(
    val id: String,
    val incoming: Boolean,
    val name: String,
    val files: Int,
    val filesDone: Int = 0,
    val bytes: Long,
    val bytesDone: Long = 0,
    /** queued | active | done | failed | cancelled */
    val state: String = "queued",
    /** Received single file: content:// or file:// to open it */
    val openUri: String? = null,
    /** Received: sub-folder under Download/LinkLens that holds the whole batch (common parent) */
    val folder: List<String>? = null,
    val error: String? = null,
)

data class ShareMessage(val incoming: Boolean, val text: String, val at: Long = System.currentTimeMillis())

data class ShareState(
    val connected: Boolean = false,
    /** The PC app is too old for sharing */
    val unsupported: Boolean = false,
    val items: List<TransferItem> = emptyList(),
    val messages: List<ShareMessage> = emptyList(),
    /** Things shared into LinkLens from other apps while not connected */
    val pending: Int = 0,
)

/**
 * File, folder and text/link sharing with the PC over a second TCP connection, so large
 * transfers never slow down the video stream. See docs/PROTOCOL.md ("Sharing").
 */
object Sharing {
    private const val TAG = "LinkLens"
    private const val HISTORY = 60

    private lateinit var app: Context
    private val _state = MutableStateFlow(ShareState())
    val state: StateFlow<ShareState> = _state

    /** Emits the item id of each batch received completely from the PC. */
    private val _received = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val received: SharedFlow<String> = _received

    @Volatile private var link: Link? = null
    private val outQueue = LinkedBlockingDeque<OutBatch>()
    private val pendingTexts = mutableListOf<String>()
    private val cancels = ConcurrentHashMap<String, AtomicBoolean>()
    private val nextId = AtomicLong(System.currentTimeMillis())

    fun init(context: Context) {
        if (!::app.isInitialized) app = context.applicationContext
    }

    // ------------------------------------------------------------------ connection

    /** Called by StreamController after the media session is up. */
    fun open(target: PcTarget, host: String, pin: String, hello: JSONObject, supported: Boolean) {
        close()
        if (!supported) {
            _state.update { it.copy(connected = false, unsupported = true) }
            return
        }
        _state.update { it.copy(unsupported = false) }
        Thread({
            try {
                val l = Link.open(host, target.port, pin, JSONObject(hello.toString()).put("purpose", "transfer"))
                link = l
                _state.update { it.copy(connected = true) }
                l.start()
                flushPending()
            } catch (e: Exception) {
                Log.w(TAG, "sharing link failed: ${e.message}")
                _state.update { it.copy(connected = false) }
            }
        }, "ll-share-open").start()
    }

    fun close() {
        link?.close()
        link = null
        _state.update { it.copy(connected = false) }
    }

    private fun onLinkClosed(l: Link) {
        if (link === l) link = null
        _state.update { s ->
            s.copy(connected = link != null, items = s.items.map {
                if (it.state == "active") it.copy(state = "failed", error = "disconnected") else it
            })
        }
    }

    // ------------------------------------------------------------------ public API

    fun sendText(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val l = link
        if (l == null) {
            synchronized(pendingTexts) { pendingTexts.add(t) }
            updatePending()
            return false
        }
        l.enqueue(Packet(Proto.CLIP_TEXT, JSONObject().put("text", t).toString().toByteArray()))
        addMessage(ShareMessage(false, t))
        return true
    }

    /** Files picked or shared from other apps. */
    fun sendUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        Thread({
            val files = uris.mapNotNull { describe(it) }
            if (files.isNotEmpty()) queue(files, if (files.size == 1) files[0].rel else "${files.size} files")
        }, "ll-share-scan").start()
    }

    /** A whole folder picked with ACTION_OPEN_DOCUMENT_TREE. */
    fun sendTree(tree: Uri) {
        Thread({
            try {
                val rootId = DocumentsContract.getTreeDocumentId(tree)
                val rootName = queryName(DocumentsContract.buildDocumentUriUsingTree(tree, rootId)) ?: "Folder"
                val files = mutableListOf<OutFile>()
                walk(tree, rootId, rootName, files)
                if (files.isNotEmpty()) queue(files, rootName)
            } catch (e: Exception) {
                Log.w(TAG, "folder scan failed", e)
            }
        }, "ll-share-scan").start()
    }

    fun cancel(id: String) {
        cancels[id]?.set(true)
        if (outQueue.removeIf { it.id == id }) setItem(id) { it.copy(state = "cancelled") }
        if (id.startsWith("in-")) {
            link?.enqueue(Packet(Proto.FILE_CANCEL, JSONObject().put("batch", id.removePrefix("in-")).toString().toByteArray()))
            setItem(id) { if (it.state == "active") it.copy(state = "cancelled") else it }
        }
    }

    fun clearHistory() = _state.update { s ->
        s.copy(items = s.items.filter { it.state == "active" || it.state == "queued" }, messages = emptyList())
    }

    // ------------------------------------------------------------------ outgoing

    private class OutFile(val uri: Uri, val rel: String, val size: Long)
    private class OutBatch(val id: String, val files: List<OutFile>, val cancel: AtomicBoolean)

    private fun queue(files: List<OutFile>, name: String) {
        val id = "p${nextId.incrementAndGet()}"
        val cancel = AtomicBoolean(false)
        cancels[id] = cancel
        upsert(TransferItem(id, false, name, files.size, bytes = files.sumOf { it.size }))
        outQueue.add(OutBatch(id, files, cancel))
        updatePending()
        link?.wakeSender()
    }

    private fun describe(uri: Uri): OutFile? = try {
        var name: String? = null
        var size = -1L
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                name = c.getString(0)
                if (!c.isNull(1)) size = c.getLong(1)
            }
        }
        if (name == null) name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        if (size < 0) size = measure(uri)
        OutFile(uri, name!!, size)
    } catch (e: Exception) {
        Log.w(TAG, "cannot read $uri", e); null
    }

    /** Some providers don't report a size: count the bytes once. */
    private fun measure(uri: Uri): Long {
        app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { if (it.length >= 0) return it.length }
        var n = 0L
        app.contentResolver.openInputStream(uri)?.use { s ->
            val buf = ByteArray(256 * 1024)
            while (true) { val r = s.read(buf); if (r < 0) break; n += r }
        }
        return n
    }

    private fun queryName(uri: Uri): String? =
        app.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    private fun walk(tree: Uri, docId: String, rel: String, out: MutableList<OutFile>) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val entries = mutableListOf<Array<Any?>>()
        app.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) entries.add(arrayOf(c.getString(0), c.getString(1), c.getString(2), if (c.isNull(3)) -1L else c.getLong(3)))
        }
        entries.sortBy { (it[1] as String?)?.lowercase() }
        for (e in entries) {
            val id = e[0] as String
            val name = (e[1] as String?) ?: continue
            val child = "$rel/$name"
            if (e[2] == DocumentsContract.Document.MIME_TYPE_DIR) {
                walk(tree, id, child, out)
            } else {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                var size = e[3] as Long
                if (size < 0) size = runCatching { measure(uri) }.getOrDefault(0L)
                out.add(OutFile(uri, child, size))
            }
        }
    }

    /** Sends queued batches one after another. Runs on the link's sender thread. */
    private fun senderLoop(l: Link) {
        while (l.isOpen) {
            val batch = outQueue.pollFirst(1, TimeUnit.SECONDS) ?: continue
            if (!sendBatch(l, batch)) {
                if (!l.isOpen) {
                    // Put it back so it is retried on the next connection.
                    if (!batch.cancel.get()) {
                        outQueue.addFirst(batch)
                        setItem(batch.id) { it.copy(state = "queued", bytesDone = 0, filesDone = 0, error = null) }
                    }
                    return
                }
            }
        }
    }

    private fun sendBatch(l: Link, b: OutBatch): Boolean {
        val total = b.files.sumOf { it.size }
        val name = _state.value.items.firstOrNull { it.id == b.id }?.name ?: ""
        setItem(b.id) { it.copy(state = "active") }
        var done = 0L
        var lastUi = 0L
        val buf = ByteArray(Proto.CHUNK_SIZE)
        fun cancelRemote() = l.put(Packet(Proto.FILE_CANCEL, JSONObject().put("batch", b.id).toString().toByteArray()))
        b.files.forEachIndexed { n, f ->
            val fileId = "${b.id}-$n"
            val begin = JSONObject()
                .put("id", fileId).put("batch", b.id).put("path", f.rel).put("size", f.size)
                .put("batch_name", name).put("batch_files", b.files.size).put("batch_bytes", total)
            if (!l.put(Packet(Proto.FILE_BEGIN, begin.toString().toByteArray()))) return false
            var sent = 0L
            try {
                val input = app.contentResolver.openInputStream(f.uri) ?: throw IOException("cannot open ${f.rel}")
                input.use { s ->
                    while (sent < f.size) {
                        if (b.cancel.get()) {
                            cancelRemote()
                            setItem(b.id) { it.copy(state = "cancelled") }
                            return false
                        }
                        val want = minOf(buf.size.toLong(), f.size - sent).toInt()
                        val r = s.read(buf, 0, want)
                        if (r <= 0) break
                        if (!l.put(Packet(Proto.FILE_CHUNK, buf.copyOf(r)))) return false
                        sent += r; done += r
                        val now = System.currentTimeMillis()
                        if (now - lastUi > 200) {
                            lastUi = now
                            val d = done
                            setItem(b.id) { it.copy(bytesDone = d, filesDone = n) }
                        }
                    }
                }
            } catch (e: Exception) {
                cancelRemote()
                setItem(b.id) { it.copy(state = "failed", error = e.message) }
                return false
            }
            if (sent != f.size) {
                cancelRemote()
                setItem(b.id) { it.copy(state = "failed", error = "${f.rel} changed while sending") }
                return false
            }
            if (!l.put(Packet(Proto.FILE_END, JSONObject().put("id", fileId).toString().toByteArray()))) return false
        }
        setItem(b.id) { it.copy(state = "done", bytesDone = it.bytes, filesDone = it.files) }
        cancels.remove(b.id)
        return true
    }

    private fun flushPending() {
        val texts = synchronized(pendingTexts) { pendingTexts.toList().also { pendingTexts.clear() } }
        texts.forEach { sendText(it) }
        updatePending()
        link?.wakeSender()
    }

    private fun updatePending() {
        val n = if (link == null) outQueue.size + synchronized(pendingTexts) { pendingTexts.size } else 0
        _state.update { it.copy(pending = n) }
    }

    // ------------------------------------------------------------------ incoming

    private class InFile(val id: String, val batch: String, val sink: Sink, val size: Long, var written: Long = 0)

    private fun handleIncoming(l: Link, p: Packet, cur: Array<InFile?>, cancelled: MutableSet<String>) {
        when (p.type) {
            Proto.CLIP_TEXT -> {
                val t = JSONObject(String(p.payload)).optString("text")
                if (t.isNotEmpty()) addMessage(ShareMessage(true, t))
            }
            Proto.FILE_BEGIN -> {
                cur[0]?.sink?.abort(); cur[0] = null
                val o = JSONObject(String(p.payload))
                val batch = o.optString("batch", o.optString("id"))
                if (batch in cancelled) return
                val itemId = "in-$batch"
                val size = o.optLong("size")
                if (_state.value.items.none { it.id == itemId }) {
                    cancels[itemId] = AtomicBoolean(false)
                    upsert(TransferItem(itemId, true, o.optString("batch_name"), o.optInt("batch_files", 1), bytes = o.optLong("batch_bytes", size), state = "active"))
                }
                val parts = safeParts(o.optString("path"))
                val dir = parts.dropLast(1)
                setItem(itemId) { it.copy(folder = it.folder?.let { f -> f.zip(dir).takeWhile { (a, b) -> a == b }.map { x -> x.first } } ?: dir) }
                try {
                    cur[0] = InFile(o.optString("id"), batch, Sink.create(app, parts), size)
                } catch (e: Exception) {
                    cancelled.add(batch)
                    l.enqueue(Packet(Proto.FILE_CANCEL, JSONObject().put("batch", batch).put("reason", "write_failed").toString().toByteArray()))
                    setItem(itemId) { it.copy(state = "failed", error = e.message) }
                }
            }
            Proto.FILE_CHUNK -> {
                val f = cur[0] ?: return
                val itemId = "in-${f.batch}"
                if (cancels[itemId]?.get() == true) {
                    cancelled.add(f.batch); f.sink.abort(); cur[0] = null; return
                }
                try {
                    f.sink.out.write(p.payload)
                    f.written += p.payload.size
                    addBytes(itemId, p.payload.size.toLong())
                } catch (e: Exception) {
                    cancelled.add(f.batch); f.sink.abort(); cur[0] = null
                    l.enqueue(Packet(Proto.FILE_CANCEL, JSONObject().put("batch", f.batch).put("reason", "write_failed").toString().toByteArray()))
                    setItem(itemId) { it.copy(state = "failed", error = e.message) }
                }
            }
            Proto.FILE_END -> {
                val f = cur[0] ?: return
                cur[0] = null
                val itemId = "in-${f.batch}"
                if (f.written == f.size) {
                    val uri = f.sink.finish()
                    var finished = false
                    setItem(itemId) {
                        val filesDone = it.filesDone + 1
                        val last = filesDone >= it.files
                        if (last) finished = true
                        it.copy(
                            filesDone = filesDone,
                            state = if (last) "done" else it.state,
                            bytesDone = if (last) it.bytes else it.bytesDone,
                            openUri = if (it.files == 1) uri?.toString() else null,
                        )
                    }
                    if (finished) _received.tryEmit(itemId)
                } else {
                    f.sink.abort()
                    setItem(itemId) { it.copy(state = "failed", error = "incomplete") }
                }
            }
            Proto.FILE_CANCEL -> {
                val batch = JSONObject(String(p.payload)).optString("batch")
                if (cur[0]?.batch == batch) { cur[0]?.sink?.abort(); cur[0] = null }
                setItem("in-$batch") { if (it.state == "active") it.copy(state = "cancelled") else it }
                cancels[batch]?.set(true) // PC stopped receiving one of ours
            }
        }
    }

    private fun safeParts(rel: String): List<String> {
        val parts = rel.split('/', '\\').filter { it.isNotEmpty() && it != "." && it != ".." }
            .map { s -> s.map { c -> if (c.code < 32 || c in "<>:\"|?*") '_' else c }.joinToString("").trimEnd('.', ' ').ifEmpty { "_" } }
        return parts.ifEmpty { listOf("file-${System.currentTimeMillis()}") }
    }

    // ------------------------------------------------------------------ state helpers

    private fun upsert(item: TransferItem) = _state.update { s ->
        val list = s.items.toMutableList()
        val i = list.indexOfFirst { it.id == item.id }
        if (i >= 0) list[i] = item else list.add(0, item)
        s.copy(items = list.take(HISTORY))
    }

    private fun setItem(id: String, f: (TransferItem) -> TransferItem) = _state.update { s ->
        s.copy(items = s.items.map { if (it.id == id) f(it) else it })
    }

    private val pendingBytes = ConcurrentHashMap<String, Long>()
    @Volatile private var lastByteUi = 0L
    private fun addBytes(id: String, n: Long) {
        pendingBytes.merge(id, n, Long::plus)
        val now = System.currentTimeMillis()
        if (now - lastByteUi > 200) {
            lastByteUi = now
            val add = pendingBytes.remove(id) ?: 0L
            setItem(id) { it.copy(bytesDone = it.bytesDone + add) }
        }
    }

    private fun addMessage(m: ShareMessage) = _state.update { s -> s.copy(messages = (listOf(m) + s.messages).take(HISTORY)) }

    // ------------------------------------------------------------------ saving

    /** Where a received file is written: MediaStore Downloads (Android 10+) or the public Download folder. */
    private class Sink(val out: OutputStream, private val onFinish: () -> Uri?, private val onAbort: () -> Unit) {
        fun finish(): Uri? = try { out.flush(); out.close(); onFinish() } catch (e: Exception) { onAbort(); null }
        fun abort() { runCatching { out.close() }; onAbort() }

        companion object {
            fun create(ctx: Context, parts: List<String>): Sink {
                val name = parts.last()
                val sub = parts.dropLast(1)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rel = (listOf(Environment.DIRECTORY_DOWNLOADS, "LinkLens") + sub).joinToString("/") + "/"
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.RELATIVE_PATH, rel)
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val cr = ctx.contentResolver
                    val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("cannot create $name")
                    val os = cr.openOutputStream(uri) ?: throw IOException("cannot write $name")
                    return Sink(
                        BufferedOutputStream(os, 256 * 1024),
                        onFinish = {
                            cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                            uri
                        },
                        onAbort = { runCatching { cr.delete(uri, null, null) } },
                    )
                }
                @Suppress("DEPRECATION")
                val publicDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "LinkLens")
                val base = if (canWrite(publicDir)) publicDir else File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "LinkLens")
                var dir = base
                sub.forEach { dir = File(dir, it) }
                dir.mkdirs()
                var file = File(dir, name)
                var n = 2
                val dot = name.lastIndexOf('.').takeIf { it > 0 }
                while (file.exists()) {
                    file = File(dir, if (dot != null) "${name.substring(0, dot)} ($n)${name.substring(dot)}" else "$name ($n)")
                    n++
                }
                val tmp = File(dir, file.name + ".linklens-part")
                return Sink(
                    BufferedOutputStream(tmp.outputStream(), 256 * 1024),
                    onFinish = {
                        tmp.renameTo(file)
                        android.media.MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), null, null)
                        runCatching { androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file) }.getOrNull()
                    },
                    onAbort = { tmp.delete() },
                )
            }

            private fun canWrite(dir: File): Boolean = runCatching { dir.mkdirs(); dir.isDirectory && dir.canWrite() }.getOrDefault(false)
        }
    }

    /** Human-readable place where received files end up. */
    fun receiveFolderLabel(): String = "Download/LinkLens"

    // ------------------------------------------------------------------ the link

    private class Link(private val socket: Socket, private val input: DataInputStream, private val out: BufferedOutputStream) {
        private val queue = LinkedBlockingQueue<Packet>(16)
        private val closed = AtomicBoolean(false)
        private var sender: Thread? = null
        val isOpen get() = !closed.get()

        fun start() {
            Thread({ writer() }, "ll-share-writer").start()
            Thread({ reader() }, "ll-share-reader").start()
            sender = Thread({ senderLoop(this) }, "ll-share-sender").also { it.start() }
            Thread({
                while (isOpen) {
                    try { Thread.sleep(3000) } catch (_: InterruptedException) { return@Thread }
                    enqueue(Packet(Proto.PING, java.nio.ByteBuffer.allocate(8).putLong(Proto.nowUs()).array()))
                }
            }, "ll-share-ping").start()
        }

        fun wakeSender() { /* sender polls the queue every second */ }

        /** Non-blocking (small control packets). */
        fun enqueue(p: Packet) { if (isOpen) queue.offer(p, 2, TimeUnit.SECONDS) }

        /** Blocking with back-pressure (file data). False when the link is gone. */
        fun put(p: Packet): Boolean {
            while (isOpen) if (queue.offer(p, 500, TimeUnit.MILLISECONDS)) return true
            return false
        }

        private fun writer() {
            try {
                while (isOpen) {
                    val p = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    writePacket(out, p)
                    if (queue.isEmpty()) out.flush()
                }
            } catch (e: Exception) {
                close()
            }
        }

        private fun reader() {
            val cur = arrayOfNulls<InFile>(1)
            val cancelled = mutableSetOf<String>()
            try {
                while (isOpen) {
                    val p = readPacket(input)
                    when (p.type) {
                        Proto.PING -> enqueue(Packet(Proto.PONG, p.payload))
                        Proto.PONG -> {}
                        Proto.BYE -> { close(); return }
                        else -> handleIncoming(this, p, cur, cancelled)
                    }
                }
            } catch (e: Exception) {
                close()
            } finally {
                cur[0]?.sink?.abort()
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            runCatching { socket.close() }
            onLinkClosed(this)
        }

        companion object {
            fun open(host: String, port: Int, pin: String, hello: JSONObject): Link {
                val socket = Socket()
                try {
                    socket.tcpNoDelay = true
                    socket.sendBufferSize = 1024 * 1024
                    socket.receiveBufferSize = 1024 * 1024
                    socket.keepAlive = true
                    socket.connect(InetSocketAddress(host, port), 4000)
                    socket.soTimeout = 8000
                    val out = BufferedOutputStream(socket.getOutputStream(), 256 * 1024)
                    hello.put("pin", pin)
                    writePacket(out, Packet(Proto.HELLO, hello.toString().toByteArray()))
                    out.flush()
                    val inp = DataInputStream(BufferedInputStream(socket.getInputStream(), 256 * 1024))
                    val w = readPacket(inp)
                    if (w.type != Proto.WELCOME || !JSONObject(String(w.payload)).optBoolean("ok")) throw IOException("refused")
                    socket.soTimeout = 45000 // the PC pings every 3 s
                    return Link(socket, inp, out)
                } catch (e: Exception) {
                    runCatching { socket.close() }
                    throw e
                }
            }
        }
    }
}
