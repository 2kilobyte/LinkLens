package app.linklens.android.media

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import app.linklens.android.net.Packet
import app.linklens.android.net.Proto

/**
 * Phone screen -> VirtualDisplay -> hardware H.264 encoder. Uses the same packets as the camera,
 * so the PC shows the screen in its preview and virtual camera (usable in OBS and for recording).
 *
 * One MediaProjection allows only one VirtualDisplay (Android 14+), so on rotation we keep the
 * display and only swap in a new encoder of the right size.
 */
class ScreenStreamer(
    private val ctx: Context,
    private val onPacket: (Packet) -> Unit,
    private val onState: (width: Int, height: Int, running: Boolean) -> Unit,
    private val onProjectionStopped: () -> Unit,
    /** Android 14+: whether the user shared one app (true) or the whole screen, and whether that content is visible now. */
    private val onScope: (singleApp: Boolean?, visible: Boolean) -> Unit = { _, _ -> },
) {
    private val thread = HandlerThread("ll-screen").apply { start() }
    private val handler = Handler(thread.looper)
    private val dm = ctx.getSystemService(DisplayManager::class.java)

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var csd: ByteArray? = null
    private var maxLong = 1280
    private var fps = 30
    private var width = 0
    private var height = 0
    @Volatile var running = false
        private set
    /** Send as its own stream (SCREEN_*) instead of in place of the camera (VIDEO_*). */
    @Volatile var separate = false
    private var singleApp: Boolean? = null
    private var contentVisible = true

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            handler.post { teardown() }
            onProjectionStopped()
        }
        // Android 14+: size of what is captured. A single shared app is smaller than the screen.
        override fun onCapturedContentResize(width: Int, height: Int) {
            val (sw, sh) = realScreen()
            val full = (width >= sw - 8 && height >= sh - 8) || (width >= sh - 8 && height >= sw - 8)
            singleApp = !full
            onScope(singleApp, contentVisible)
        }
        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            contentVisible = isVisible
            onScope(singleApp, isVisible)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) handler.post { reconfigureIfRotated() }
        }
    }

    val hasProjection get() = projection != null

    /** Takes ownership of [mp]. */
    fun attach(mp: MediaProjection) = handler.post {
        teardown()
        singleApp = null; contentVisible = true
        projection = mp
        mp.registerCallback(projectionCallback, handler)
    }

    /** [maxLongSide]: 1280 (720p), 1920 (1080p) or 2560 (4K tier, capped by the screen size). */
    fun start(maxLongSide: Int, fps: Int) = handler.post {
        maxLong = maxLongSide
        this.fps = fps
        val mp = projection ?: return@post
        try {
            val (w, h, dpi) = targetSize()
            val enc = createEncoder(w, h)
            if (display == null) {
                display = mp.createVirtualDisplay("LinkLens", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, enc, null, handler)
                dm.registerDisplayListener(displayListener, handler)
            } else {
                display?.resize(w, h, dpi)
                display?.surface = enc
            }
            width = w; height = h
            running = true
            onState(w, h, true)
        } catch (e: Exception) {
            Log.e(TAG, "screen capture failed", e)
            running = false
            onState(0, 0, false)
        }
    }

    fun requestKeyFrame() = handler.post {
        runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    /** Stops capturing and gives up the projection (the user must allow it again next time). */
    fun stop() = handler.post { teardown() }

    fun release() {
        stop()
        thread.quitSafely()
    }

    private fun teardown() {
        runCatching { dm.unregisterDisplayListener(displayListener) }
        runCatching { display?.release() }
        display = null
        releaseEncoder()
        projection?.let { p ->
            runCatching { p.unregisterCallback(projectionCallback) }
            runCatching { p.stop() }
        }
        projection = null
        if (running) {
            running = false
            onState(0, 0, false)
        }
    }

    private fun reconfigureIfRotated() {
        if (!running || display == null) return
        val (w, h, dpi) = targetSize()
        if (w == width && h == height) return
        try {
            val enc = createEncoder(w, h)
            display?.resize(w, h, dpi)
            display?.surface = enc
            width = w; height = h
            onState(w, h, true)
        } catch (e: Exception) {
            Log.e(TAG, "rotate failed", e)
        }
    }

    private fun realScreen(): Pair<Int, Int> {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    /** Screen size scaled so the long side fits [maxLong], rounded to multiples of 16. */
    private fun targetSize(): Triple<Int, Int, Int> {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        val sw = metrics.widthPixels
        val sh = metrics.heightPixels
        val long = maxOf(sw, sh)
        val scale = if (long > maxLong) maxLong.toFloat() / long else 1f
        fun r16(v: Float) = maxOf(16, (v / 16f).toInt() * 16)
        return Triple(r16(sw * scale), r16(sh * scale), metrics.densityDpi)
    }

    private fun bitrate(w: Int, h: Int): Int {
        val px = w.toLong() * h
        val base = when {
            px >= 2_000_000 -> 12_000_000
            px >= 900_000 -> 8_000_000
            else -> 5_000_000
        }
        return if (fps >= 60) (base * 1.4).toInt() else base
    }

    private fun createEncoder(w: Int, h: Int): Surface {
        display?.surface = null // detach before the old encoder surface goes away
        releaseEncoder()
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        fun format(baseline: Boolean) = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate(w, h))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            // A still screen produces no new frames: repeat the last one so the PC keeps a live picture.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / fps * 3)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
            if (baseline) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
        }
        val c = MediaCodec.createEncoderByType(mime)
        val cb = object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {}
            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                try {
                    val buf = codec.getOutputBuffer(index)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        buf.get(data)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            csd = data
                            onPacket(Packet(if (separate) Proto.SCREEN_CONFIG else Proto.VIDEO_CONFIG, data))
                        } else {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val payload = if (key && csd != null) csd!! + data else data
                            onPacket(Packet(if (separate) Proto.SCREEN_FRAME else Proto.VIDEO_FRAME, payload, if (key) Proto.FLAG_KEYFRAME else 0, info.presentationTimeUs))
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                } catch (_: IllegalStateException) {
                }
            }
            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) { Log.e(TAG, "screen codec", e) }
            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {}
        }
        c.setCallback(cb, handler)
        try {
            c.configure(format(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            c.reset()
            c.setCallback(cb, handler)
            c.configure(format(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        val s = c.createInputSurface()
        c.start()
        codec = c
        surface = s
        csd = null
        return s
    }

    private fun releaseEncoder() {
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        codec = null
        surface?.let { runCatching { it.release() } }
        surface = null
    }

    companion object {
        private const val TAG = "LinkLens"
        fun isMainThread() = Looper.myLooper() == Looper.getMainLooper()
    }
}
