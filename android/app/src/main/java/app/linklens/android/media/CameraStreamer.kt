package app.linklens.android.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import app.linklens.android.net.Packet
import app.linklens.android.net.Proto

data class CameraState(
    val facing: String = "back",
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val torch: Boolean = false,
    val torchAvailable: Boolean = false,
    val zoom: Float = 1f,
    val zoomMax: Float = 1f,
    val exposure: Int = 0,
    val exposureMin: Int = 0,
    val exposureMax: Int = 0,
    val sensorOrientation: Int = 90,
    val fps60Supported: Boolean = false,
    val uhdSupported: Boolean = false,
    val error: String? = null,
    val running: Boolean = false,
)

/**
 * Camera2 -> hardware H.264 encoder (MediaCodec, input surface).
 * An optional on-screen preview surface is attached to the same capture session.
 */
class CameraStreamer(
    context: Context,
    private val onPacket: (Packet) -> Unit,
    private val onState: (CameraState) -> Unit,
) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("ll-camera").apply { start() }
    private val handler = Handler(thread.looper)
    private val codecThread = HandlerThread("ll-codec").apply { start() }
    private val codecHandler = Handler(codecThread.looper)

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var codec: MediaCodec? = null
    private var encoderSurface: Surface? = null
    private var previewSurface: Surface? = null
    private var previewSize: Size? = null
    private var chars: CameraCharacteristics? = null
    private var csd: ByteArray? = null
    private var generation = 0

    @Volatile var state = CameraState()
        private set

    private var reqWidth = 1280
    private var reqHeight = 720
    private var reqFps = 30
    private var reqFacing = "back"
    private var afRegion: MeteringRectangle? = null

    private fun publish(s: CameraState) {
        state = s
        onState(s)
    }

    // ---------- Public API (thread safe: everything runs on the camera thread) ----------

    fun start(facing: String, width: Int, height: Int, fps: Int) = handler.post {
        reqFacing = facing; reqWidth = width; reqHeight = height; reqFps = fps
        restart()
    }

    fun stop() = handler.post { closeAll(); publish(state.copy(running = false)) }

    fun release() {
        handler.post {
            closeAll()
            thread.quitSafely()
            codecThread.quitSafely()
        }
    }

    fun switchCamera() = handler.post {
        reqFacing = if (reqFacing == "back") "front" else "back"
        if (device != null) restart()
    }

    /** Attach/detach the on-screen preview (re-creates the capture session). */
    fun setPreviewSurface(surface: Surface?, size: Size?) = handler.post {
        if (previewSurface == surface) return@post
        previewSurface = surface
        previewSize = size
        if (device != null) createSession()
    }

    fun previewSizeFor(maxW: Int = 1280): Size {
        val c = chars ?: return Size(1280, 720)
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return Size(1280, 720)
        val sizes = map.getOutputSizes(SurfaceTexture::class.java) ?: return Size(1280, 720)
        val aspect = state.width.toFloat() / state.height.coerceAtLeast(1)
        return sizes.filter { it.width <= maxW && kotlin.math.abs(it.width.toFloat() / it.height - aspect) < 0.02f }
            .maxByOrNull { it.width * it.height } ?: Size(1280, 720)
    }

    fun setTorch(on: Boolean) = handler.post {
        publish(state.copy(torch = on && state.torchAvailable)); repeat()
    }

    fun setZoom(ratio: Float) = handler.post {
        publish(state.copy(zoom = ratio.coerceIn(1f, state.zoomMax))); repeat()
    }

    fun setExposure(index: Int) = handler.post {
        publish(state.copy(exposure = index.coerceIn(state.exposureMin, state.exposureMax))); repeat()
    }

    fun autoFocus() = handler.post { afRegion = null; repeat(triggerAf = true) }

    /** x,y in 0..1 relative to the sensor image. */
    fun focusAt(x: Float, y: Float) = handler.post {
        val active = chars?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
        val cx = (active.left + x.coerceIn(0f, 1f) * active.width()).toInt()
        val cy = (active.top + y.coerceIn(0f, 1f) * active.height()).toInt()
        val half = (active.width() * 0.08f).toInt()
        val r = Rect(cx - half, cy - half, cx + half, cy + half)
        r.intersect(active)
        afRegion = MeteringRectangle(r, MeteringRectangle.METERING_WEIGHT_MAX - 1)
        repeat(triggerAf = true)
    }

    // ---------- Adaptive bitrate: back off when the network drops frames, recover slowly ----------
    private var targetBitrate = 0
    private var currentBitrate = 0
    private var lastCongestion = 0L

    /** The connection had to drop frames: lower the bitrate (down to 35 % of the target). */
    fun onCongestion() = codecHandler.post {
        if (targetBitrate == 0) return@post
        lastCongestion = System.currentTimeMillis()
        setBitrate(maxOf((currentBitrate * 0.7).toInt(), (targetBitrate * 0.35).toInt()))
    }

    private val recover = object : Runnable {
        override fun run() {
            if (targetBitrate > 0 && currentBitrate < targetBitrate && System.currentTimeMillis() - lastCongestion > 4000) {
                setBitrate(minOf(targetBitrate, (currentBitrate * 1.15).toInt()))
            }
            codecHandler.postDelayed(this, 2000)
        }
    }

    private fun setBitrate(b: Int) {
        if (b == currentBitrate) return
        currentBitrate = b
        runCatching { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, b) }) }
    }

    private fun cbrSupported(): Boolean = runCatching {
        android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
            .firstOrNull { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
            ?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.encoderCapabilities
            ?.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) == true
    }.getOrDefault(false)

    fun requestKeyFrame() = codecHandler.post {
        runCatching {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
    }

    // ---------- Internals ----------

    /**
     * First camera facing the right way. When 60 FPS is wanted, prefer a camera of that side that
     * offers it: on many phones only one of the back camera ids lists a 60 FPS range.
     */
    private fun cameraIdFor(facing: String, wantSixty: Boolean = false): String? {
        val want = if (facing == "front") CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val ids = manager.cameraIdList.filter { id ->
            runCatching { manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == want }.getOrDefault(false)
        }
        if (wantSixty) {
            ids.firstOrNull { id ->
                runCatching {
                    manager.getCameraCharacteristics(id).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().any { it.upper >= 60 }
                }.getOrDefault(false)
            }?.let { return it }
        }
        return ids.firstOrNull() ?: manager.cameraIdList.firstOrNull()
    }

    /** Highest frame rate the camera can deliver to the encoder at this size. */
    private fun maxFpsAt(map: android.hardware.camera2.params.StreamConfigurationMap, size: Size): Int {
        val minNs = runCatching { map.getOutputMinFrameDuration(MediaCodec::class.java, size) }.getOrDefault(0L)
        return if (minNs > 0) (1_000_000_000L / minNs).toInt() else 30
    }

    private fun closeAll() {
        generation++
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        val c = codec
        codec = null
        if (c != null) {
            runCatching { c.stop() }
            runCatching { c.release() }
        }
        runCatching { encoderSurface?.release() }
        encoderSurface = null
        csd = null
    }

    @SuppressLint("MissingPermission")
    private fun restart() {
        closeAll()
        val gen = generation
        val id = cameraIdFor(reqFacing, wantSixty = reqFps >= 60)
        if (id == null) {
            publish(state.copy(error = "No camera", running = false)); return
        }
        val c = manager.getCameraCharacteristics(id)
        chars = c
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val encSizes = map.getOutputSizes(MediaCodec::class.java).orEmpty().toList()
        val size = chooseSize(encSizes, reqWidth, reqHeight)
        val fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
        val sixty = fpsRanges.any { it.upper >= 60 } && maxFpsAt(map, size) >= 59
        val fps = if (reqFps >= 60 && sixty) 60 else 30
        val zoomMax = if (Build.VERSION.SDK_INT >= 30) {
            c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper ?: 1f
        } else {
            c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        }
        val ev = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(0, 0)
        publish(
            CameraState(
                facing = reqFacing,
                width = size.width,
                height = size.height,
                fps = fps,
                torch = false,
                torchAvailable = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
                zoom = 1f,
                zoomMax = zoomMax,
                exposure = 0,
                exposureMin = ev.lower,
                exposureMax = ev.upper,
                sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
                fps60Supported = sixty,
                uhdSupported = encSizes.any { it.width >= 3840 && it.height >= 2160 },
                error = null,
                running = false,
            )
        )
        try {
            setupEncoder(size.width, size.height, fps)
        } catch (e: Exception) {
            Log.e(TAG, "encoder", e)
            publish(state.copy(error = "Encoder: ${e.message}")); return
        }
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    if (gen != generation) { cam.close(); return }
                    device = cam
                    createSession()
                }
                override fun onDisconnected(cam: CameraDevice) {
                    cam.close()
                    if (device == cam) device = null
                    publish(state.copy(running = false, error = "Camera disconnected"))
                }
                override fun onError(cam: CameraDevice, error: Int) {
                    cam.close()
                    if (device == cam) device = null
                    publish(state.copy(running = false, error = "Camera error $error"))
                }
            }, handler)
        } catch (e: Exception) {
            publish(state.copy(error = "Camera: ${e.message}"))
        }
    }

    private fun chooseSize(sizes: List<Size>, w: Int, h: Int): Size {
        if (sizes.isEmpty()) return Size(w, h)
        sizes.firstOrNull { it.width == w && it.height == h }?.let { return it }
        val aspect = w.toFloat() / h
        val sameAspect = sizes.filter { kotlin.math.abs(it.width.toFloat() / it.height - aspect) < 0.02f }
        return sameAspect.filter { it.width <= w }.maxByOrNull { it.width }
            ?: sameAspect.minByOrNull { it.width }
            ?: sizes.minByOrNull { kotlin.math.abs(it.width - w) + kotlin.math.abs(it.height - h) }!!
    }

    private fun bitrateFor(w: Int, h: Int, fps: Int): Int {
        val px = w.toLong() * h
        // Enough for a clean picture, low enough that home Wi-Fi does not queue up frames.
        val base = when {
            px >= 3840L * 2160 -> 20_000_000
            px >= 1920L * 1080 -> 8_000_000
            px >= 1280L * 720 -> 4_500_000
            else -> 2_500_000
        }
        return if (fps >= 60) (base * 1.4).toInt() else base
    }

    private fun setupEncoder(w: Int, h: Int, fps: Int) {
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        fun format(baseline: Boolean) = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateFor(w, h, fps))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_BITRATE_MODE, if (cbrSupported()) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time
            if (Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LATENCY, 1)
            if (baseline) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, when {
                    w * h >= 3840 * 2160 -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
                    w * h >= 1920 * 1080 && fps >= 60 -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
                    w * h >= 1920 * 1080 -> MediaCodecInfo.CodecProfileLevel.AVCLevel4
                    fps >= 60 -> MediaCodecInfo.CodecProfileLevel.AVCLevel32
                    else -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
                })
            }
        }
        val c = MediaCodec.createEncoderByType(mime)
        val callback = object : MediaCodec.Callback() {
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
                            onPacket(Packet(Proto.VIDEO_CONFIG, data))
                        } else {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val payload = if (key && csd != null) csd!! + data else data
                            onPacket(Packet(Proto.VIDEO_FRAME, payload, if (key) Proto.FLAG_KEYFRAME else 0, info.presentationTimeUs))
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                } catch (e: IllegalStateException) {
                    // codec was stopped concurrently
                }
            }
            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                Log.e(TAG, "codec error", e)
            }
            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {}
        }
        targetBitrate = bitrateFor(w, h, fps); currentBitrate = targetBitrate
        codecHandler.removeCallbacks(recover); codecHandler.postDelayed(recover, 2000)
        c.setCallback(callback, codecHandler)
        try {
            c.configure(format(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            Log.w(TAG, "baseline not supported at ${w}x$h, using encoder default profile")
            c.reset()
            c.setCallback(callback, codecHandler)
            c.configure(format(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        encoderSurface = c.createInputSurface()
        c.start()
        codec = c
    }

    private fun createSession() {
        val cam = device ?: return
        val enc = encoderSurface ?: return
        val gen = generation
        runCatching { session?.close() }
        session = null
        val targets = listOfNotNull(enc, previewSurface)
        val cb = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != generation) { s.close(); return }
                session = s
                publish(state.copy(running = true, error = null))
                repeat()
            }
            override fun onConfigureFailed(s: CameraCaptureSession) {
                if (previewSurface != null) {
                    Log.w(TAG, "session with preview failed, retrying without preview")
                    previewSurface = null
                    createSession()
                } else {
                    publish(state.copy(running = false, error = "Camera configuration failed"))
                }
            }
        }
        try {
            @Suppress("DEPRECATION")
            cam.createCaptureSession(targets, cb, handler)
        } catch (e: Exception) {
            publish(state.copy(running = false, error = "Session: ${e.message}"))
        }
    }

    private fun repeat(triggerAf: Boolean = false) {
        val s = session ?: return
        val cam = device ?: return
        val c = chars ?: return
        try {
            val b = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
            encoderSurface?.let { b.addTarget(it) }
            previewSurface?.let { b.addTarget(it) }
            val st = state
            val ranges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            val range = ranges.filter { it.upper == st.fps }.maxByOrNull { it.lower }
                ?: ranges.filter { it.upper >= st.fps }.minByOrNull { it.upper }
            range?.let { b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, st.exposure)
            b.set(CaptureRequest.FLASH_MODE, if (st.torch) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
            val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty()
            val region = afRegion
            if (region != null && afModes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO)) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
            } else if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            if (Build.VERSION.SDK_INT >= 30) {
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, st.zoom)
            } else if (st.zoom > 1f) {
                val a = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)!!
                val cw = (a.width() / st.zoom).toInt()
                val ch = (a.height() / st.zoom).toInt()
                val l = a.left + (a.width() - cw) / 2
                val t = a.top + (a.height() - ch) / 2
                b.set(CaptureRequest.SCALER_CROP_REGION, Rect(l, t, l + cw, t + ch))
            }
            s.setRepeatingRequest(b.build(), null, handler)
            if (triggerAf && region != null) {
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                s.capture(b.build(), null, handler)
            }
        } catch (e: Exception) {
            Log.w(TAG, "repeat: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "LinkLens"
    }
}
