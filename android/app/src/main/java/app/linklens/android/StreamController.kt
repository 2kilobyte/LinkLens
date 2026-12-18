package app.linklens.android

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.core.content.ContextCompat
import app.linklens.android.media.CameraState
import app.linklens.android.media.CameraStreamer
import app.linklens.android.media.MicStreamer
import app.linklens.android.media.ScreenStreamer
import android.media.projection.MediaProjection
import app.linklens.android.media.SpeakerPlayer
import app.linklens.android.net.AuthException
import app.linklens.android.net.Connection
import app.linklens.android.net.PcTarget
import app.linklens.android.net.Proto
import app.linklens.android.share.Sharing
import app.linklens.android.util.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class Phase { Idle, Connecting, NeedPin, Connected, Error }

data class UiState(
    val phase: Phase = Phase.Idle,
    val target: PcTarget? = null,
    val pcName: String = "",
    val error: String? = null,
    val wrongPin: Boolean = false,
    val streaming: Boolean = false,
    val webcam: Boolean = true,
    /** Share the phone screen instead of the camera */
    val screen: Boolean = false,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val screenRunning: Boolean = false,
    /** Android 14+: true = one app is shared, false = the whole screen, null = not known */
    val screenSingleApp: Boolean? = null,
    /** Android 14+: the shared app is on screen (a hidden app shows its last picture on the PC) */
    val screenContentVisible: Boolean = true,
    /** Also send what the phone plays (Android 10+, while the screen is shared) */
    val phoneSound: Boolean = true,
    val mic: Boolean = true,
    val speaker: Boolean = false,
    val speakerAvailable: Boolean = false,
    val resolution: String = "720p",
    val fps: Int = 30,
    /** "landscape" / "portrait": the picture keeps that orientation whatever the phone does; "auto" follows the phone */
    val orientation: String = "landscape",
    val camera: CameraState = CameraState(),
    val micMuted: Boolean = false,
    val micLevel: Float = 0f,
    val noiseSuppression: Boolean = true,
    val micGain: Float = 1f,
    val speakerVolume: Float = 1f,
    val latencyMs: Long = 0,
    val bitrateKbps: Long = 0,
    val reconnecting: Boolean = false,
    val pcOs: String = "",
)

/**
 * Owns the connection and all media. Lives as long as the process; the foreground
 * [StreamService] keeps the process alive while streaming.
 */
object StreamController : Connection.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    lateinit var prefs: Prefs
        private set

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private var conn: Connection? = null
    private var camera: CameraStreamer? = null
    private var mic: MicStreamer? = null
    private var screenStreamer: ScreenStreamer? = null
    private var projection: MediaProjection? = null
    /** What the running audio sender was started with, so we restart it when that changes */
    private var audioKey: String? = null
    private val speaker = SpeakerPlayer()
    private var statusJob: Job? = null
    private var orientation: OrientationEventListener? = null
    private var deviceRotation = 0
    private var lastSentRotation = -1
    private var userDisconnect = false
    private var lastTarget: PcTarget? = null

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = Prefs(app)
        Sharing.init(app)
        _state.update {
            it.copy(
                webcam = prefs.webcam, mic = prefs.mic, speaker = prefs.speaker,
                resolution = prefs.resolution, fps = prefs.fps,
                noiseSuppression = prefs.noiseSuppression, micGain = prefs.micGain,
                speakerVolume = prefs.speakerVolume, phoneSound = prefs.phoneSound,
                orientation = prefs.orientation,
            )
        }
        resetToFreeTier()
    }

    // ---------------- Connection ----------------

    fun connect(target: PcTarget, pin: String = target.pin) {
        if (_state.value.phase == Phase.Connecting) return
        userDisconnect = false
        lastTarget = target
        _state.update { it.copy(phase = Phase.Connecting, target = target, pcName = target.name, error = null) }
        scope.launch {
            try {
                val hello = JSONObject().apply {
                    put("proto", Proto.VERSION)
                    put("device_id", prefs.deviceId)
                    put("device_name", deviceName())
                    put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    put("app_version", BuildConfig.VERSION_NAME)
                }
                val c = Connection.open(target, pin, hello)
                c.listener = this@StreamController
                conn = c
                c.start()
                val saved = target.copy(hosts = listOf(c.host) + target.hosts.filter { it != c.host }, id = c.pcId.ifEmpty { target.id }, name = c.pcName)
                prefs.remember(saved)
                lastTarget = saved
                _state.update {
                    it.copy(
                        phase = Phase.Connected, pcName = c.pcName, target = saved, wrongPin = false,
                        speakerAvailable = c.speakerAvailable, reconnecting = false,
                        pcOs = c.welcome.optString("os"),
                    )
                }
                startStatusLoop()
                // Second connection for files, folders, text and links
                Sharing.open(saved, c.host, pin, hello, c.welcome.optBoolean("transfer", false))
                if (_state.value.streaming) applyMedia() // resumed after reconnect
            } catch (e: AuthException) {
                _state.update {
                    it.copy(
                        phase = if (e.reason == "busy") Phase.Error else Phase.NeedPin,
                        pcName = e.pcName, wrongPin = e.reason == "wrong_pin",
                        error = if (e.reason == "busy") "busy" else null,
                    )
                }
            } catch (e: Exception) {
                if (_state.value.reconnecting) {
                    _state.update { it.copy(phase = Phase.Idle) } // the reconnect loop retries
                } else {
                    _state.update { it.copy(phase = Phase.Error, error = "connect_failed") }
                    if (_state.value.streaming) stopStreaming()
                }
            }
        }
    }

    fun cancelPin() = _state.update { it.copy(phase = Phase.Idle, wrongPin = false) }
    fun clearError() = _state.update { it.copy(phase = if (conn?.isOpen == true) Phase.Connected else Phase.Idle, error = null) }

    fun disconnect() {
        userDisconnect = true
        stopStreaming()
        conn?.close(null)
        conn = null
        Sharing.close()
        statusJob?.cancel()
        _state.update { it.copy(phase = Phase.Idle, streaming = false, reconnecting = false) }
        resetToFreeTier()
    }

    override fun onClosed(reason: String?) {
        conn = null
        Sharing.close()
        statusJob?.cancel()
        val wasStreaming = _state.value.streaming
        if (userDisconnect) return
        if (wasStreaming && prefs.autoReconnect && lastTarget != null) {
            // keep media state; try to reconnect for ~30 s
            pauseMedia()
            _state.update { it.copy(phase = Phase.Connecting, reconnecting = true) }
            scope.launch {
                repeat(15) {
                    delay(2000)
                    if (userDisconnect || conn != null) return@launch
                    _state.update { it.copy(phase = Phase.Idle) }
                    connect(lastTarget!!, "")
                    // wait for the attempt to finish
                    while (_state.value.phase == Phase.Connecting && isActive) delay(200)
                    if (conn != null) return@launch
                    if (_state.value.phase == Phase.NeedPin) return@launch
                }
                _state.update { it.copy(reconnecting = false) }
                stopStreaming()
                resetToFreeTier()
                _state.update { it.copy(phase = Phase.Error, error = "connect_failed", reconnecting = false) }
            }
        } else {
            stopStreaming()
            resetToFreeTier()
            _state.update { it.copy(phase = Phase.Idle) }
        }
    }

    // ---------------- Streaming ----------------

    fun setModes(
        webcam: Boolean = _state.value.webcam, mic: Boolean = _state.value.mic, speaker: Boolean = _state.value.speaker,
        screen: Boolean = _state.value.screen,
    ) {
        // A PC that takes the screen as its own stream can show camera and screen together.
        // Older PC apps have one video slot, so there the two are exclusive.
        val both = conn?.screenStream == true
        val cam = if (!both && screen && !_state.value.screen) false else webcam
        val scr = if (!both && webcam && !_state.value.webcam) false else screen
        prefs.webcam = cam; prefs.mic = mic; prefs.speaker = speaker
        _state.update { it.copy(webcam = cam, mic = mic, speaker = speaker, screen = scr) }
        if (!scr) { screenStreamer?.stop(); projection = null }
        if (_state.value.streaming) {
            if (!cam && !mic && !speaker && !scr) stopStreaming() else {
                updateServiceTypes()
                applyMedia()
            }
        }
    }

    fun setQuality(resolution: String = _state.value.resolution, fps: Int = _state.value.fps) {
        prefs.resolution = resolution; prefs.fps = fps
        _state.update { it.copy(resolution = resolution, fps = fps) }
        if (_state.value.streaming && _state.value.webcam) restartCamera()
        if (_state.value.streaming && _state.value.screen) startScreenCapture()
    }

    // ---------------- Screen sharing ----------------

    /** The user allowed screen capture: start (or keep) streaming with the screen as video. */
    fun startScreenShare(resultCode: Int, data: Intent) {
        val c = conn ?: return
        if (c.screenStream) {
            // Camera keeps going to the virtual camera; the screen becomes a second source.
            _state.update { it.copy(screen = true, streaming = true) }
        } else {
            _state.update { it.copy(screen = true, webcam = false, streaming = true) }
            prefs.webcam = false
            camera?.stop()
        }
        val s = _state.value
        // The foreground service must run with type mediaProjection before the projection is created.
        StreamService.start(app, s.webcam, s.mic, s.speaker, resultCode, data)
    }

    /** Called by [StreamService] once it is in the foreground. */
    fun onProjection(mp: MediaProjection) {
        projection = mp
        _state.update { it.copy(screenSingleApp = null, screenContentVisible = true) }
        ensureScreen().separate = conn?.screenStream == true
        ensureScreen().attach(mp)
        // attach() runs on the capture thread, so start explicitly (queued right after it) instead
        // of relying on applyMedia(), which may look before the projection is attached.
        startScreenCapture()
        applyMedia()
    }

    fun onProjectionFailed() {
        _state.update { it.copy(screen = false, screenRunning = false) }
        val s = _state.value
        if (!s.webcam && !s.mic && !s.speaker) stopStreaming() else applyMedia()
    }

    private fun ensureScreen(): ScreenStreamer = screenStreamer ?: ScreenStreamer(app,
        onPacket = { p -> conn?.send(p) },
        onState = { w, h, running ->
            _state.update { it.copy(screenWidth = w, screenHeight = h, screenRunning = running) }
            if (running) sendConfig()
        },
        onProjectionStopped = {
            // Stopped from the system UI (status bar chip / notification)
            projection = null
            _state.update { it.copy(screen = false, screenRunning = false) }
            if (_state.value.streaming) applyMedia()
            val s = _state.value
            if (s.streaming) { if (!s.webcam && !s.mic && !s.speaker) stopStreaming() else sendConfig() }
        },
        onScope = { single, visible -> _state.update { it.copy(screenSingleApp = single, screenContentVisible = visible) } },
    ).also { screenStreamer = it }

    private fun startScreenCapture() {
        val s = _state.value
        val long = when (s.resolution) { "4k" -> 2560; "1080p" -> 1920; else -> 1280 }
        ensureScreen().separate = conn?.screenStream == true
        ensureScreen().start(long, s.fps)
    }

    /**
     * 1080p / 4K / 60 FPS are unlocked by a rewarded ad each time the user picks them, and only
     * for the current session. When the session ends we fall back to the free 720p30.
     */
    fun resetToFreeTier() {
        if (_state.value.resolution != "720p" || _state.value.fps != 30) {
            prefs.resolution = "720p"; prefs.fps = 30
            _state.update { it.copy(resolution = "720p", fps = 30) }
        }
    }

    fun startStreaming() {
        val s = _state.value
        if (conn == null || s.streaming) return
        if (!s.webcam && !s.mic && !s.speaker && !s.screen) return
        _state.update { it.copy(streaming = true) }
        StreamService.start(app, s.webcam, s.mic, s.speaker)
        applyMedia()
    }

    fun stopStreaming() {
        val was = _state.value.streaming
        _state.update { it.copy(streaming = false, micLevel = 0f) }
        pauseMedia()
        screenStreamer?.stop()
        projection = null
        conn?.sendJson(Proto.CONFIG, configJson(false, false, false))
        if (was) StreamService.stop(app)
    }

    private fun updateServiceTypes() {
        val s = _state.value
        StreamService.start(app, s.webcam, s.mic, s.speaker)
    }

    private fun pauseMedia() {
        camera?.stop()
        mic?.stop()
        mic = null
        audioKey = null
        speaker.stop()
        orientation?.disable()
        orientation = null
    }

    private fun applyMedia() {
        val c = conn ?: return
        if (!c.screenStream && _state.value.webcam && _state.value.screen) {
            // Reconnected to an older PC app that has one video slot: keep the screen.
            prefs.webcam = false
            _state.update { it.copy(webcam = false) }
        }
        val s = _state.value
        // Webcam
        if (s.webcam) {
            if (camera?.state?.running != true) restartCamera()
            startOrientation()
        } else {
            camera?.stop()
            orientation?.disable(); orientation = null
        }
        // Screen
        if (s.screen) {
            val sc = screenStreamer
            if (sc != null && sc.hasProjection) {
                // Reconnected to a PC of a different kind: restart so packets use the right type.
                val sep = c.screenStream
                if (!sc.running || sc.separate != sep) startScreenCapture() else sc.requestKeyFrame()
            }
        }
        // Mic and/or phone sound (what apps play, while the screen is shared)
        val pb = if (s.screen && s.phoneSound && Build.VERSION.SDK_INT >= 29 && hasPermission(android.Manifest.permission.RECORD_AUDIO)) projection else null
        val sendAudio = s.mic || pb != null
        val key = "${s.mic}|${pb?.hashCode()}|${s.speaker}"
        if (sendAudio) {
            if (mic != null && audioKey != key) { mic?.stop(); mic = null }
            if (mic == null) {
                audioKey = key
                mic = MicStreamer({ p -> conn?.send(p) }, { lvl -> _state.update { it.copy(micLevel = lvl) } }).also {
                    it.noiseSuppression = s.noiseSuppression
                    it.gain = s.micGain
                    it.muted = s.micMuted
                    it.start(echoCancel = s.speaker, useMic = s.mic, projection = pb)
                }
            }
        } else {
            mic?.stop(); mic = null; audioKey = null
        }
        // Speaker
        if (s.speaker && c.speakerAvailable) {
            speaker.volume = s.speakerVolume
            speaker.start()
        } else speaker.stop()
        c.sendJson(Proto.CONFIG, configJson(videoOn(), sendAudio, s.speaker && c.speakerAvailable))
    }

    private fun ensureCamera(): CameraStreamer = camera ?: CameraStreamer(app,
        onPacket = { p -> conn?.send(p) },
        onState = { cs ->
            val prev = _state.value.camera
            _state.update { it.copy(camera = cs) }
            val changed = cs.width != prev.width || cs.height != prev.height || cs.facing != prev.facing || cs.fps != prev.fps
            if (cs.running && (changed || !prev.running)) sendConfig()
        }
    ).also { camera = it }

    private fun restartCamera() {
        val s = _state.value
        val (w, h) = when (s.resolution) {
            "4k" -> 3840 to 2160
            "1080p" -> 1920 to 1080
            else -> 1280 to 720
        }
        ensureCamera().start(prefs.facing, w, h, s.fps)
        // CONFIG with the real size is sent when the camera reports it is running (onState).
    }

    private fun sendConfig() {
        val s = _state.value
        if (!s.streaming) return
        conn?.sendJson(Proto.CONFIG, configJson(videoOn(), mic != null, s.speaker && (conn?.speakerAvailable == true)))
    }

    /** Whether the main video (camera, or the screen on an older PC app) is on. */
    private fun videoOn(): Boolean {
        val s = _state.value
        return if (conn?.screenStream == true) s.webcam else s.webcam || (s.screen && s.screenRunning)
    }

    /** For [StreamService]: screen capture is set up (it may not have produced a frame yet). */
    val hasProjection: Boolean get() = projection != null

    private fun configJson(video: Boolean, mic: Boolean, speaker: Boolean): JSONObject {
        val st = _state.value
        val cs = st.camera
        val screen = st.screen && st.screenRunning
        val separate = conn?.screenStream == true
        return JSONObject().apply {
            if (separate) {
                // The screen is its own stream; "video" is always the camera.
                put("screen", JSONObject().apply {
                    put("enabled", screen && st.streaming)
                    put("width", st.screenWidth); put("height", st.screenHeight); put("fps", st.fps)
                    put("codec", "h264"); put("facing", "screen"); put("rotation", 0)
                })
            }
            put("video", JSONObject().apply {
                put("enabled", video)
                if (screen && !separate) {
                    put("width", st.screenWidth); put("height", st.screenHeight); put("fps", st.fps)
                    put("codec", "h264"); put("facing", "screen")
                    put("rotation", 0) // the screen is captured upright
                } else {
                    put("width", cs.width); put("height", cs.height); put("fps", cs.fps)
                    put("codec", "h264"); put("facing", cs.facing)
                    put("rotation", rotationHint())
                }
            })
            put("mic", JSONObject().apply { put("enabled", mic); put("rate", 48000); put("channels", 1) })
            put("speaker", JSONObject().apply { put("enabled", speaker); put("rate", 48000); put("channels", 2) })
        }
    }

    /** Clockwise rotation the PC should apply so the picture is upright. */
    private fun rotationHint(): Int {
        val cs = _state.value.camera
        // Fixed orientations ignore how the phone is turned. "Landscape" = phone on its side with
        // the top to the left, the usual way to hold a phone for video.
        val held = when (_state.value.orientation) {
            "portrait" -> 0
            "auto" -> deviceRotation
            else -> 270
        }
        val dev = if (cs.facing == "front") -held else held
        return ((cs.sensorOrientation + dev) % 360 + 360) % 360
    }

    private fun startOrientation() {
        if (orientation != null) return
        orientation = object : OrientationEventListener(app, SensorManager.SENSOR_DELAY_NORMAL) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val snapped = when (o) {
                    in 45 until 135 -> 90
                    in 135 until 225 -> 180
                    in 225 until 315 -> 270
                    else -> 0
                }
                if (snapped != deviceRotation) {
                    deviceRotation = snapped
                    if (_state.value.orientation != "auto") return
                    val r = rotationHint()
                    if (r != lastSentRotation && _state.value.streaming) {
                        lastSentRotation = r
                        sendConfig()
                    }
                }
            }
        }.also { if (it.canDetectOrientation()) it.enable() }
    }

    // ---------------- Controls (from UI or PC) ----------------

    fun switchCamera() {
        prefs.facing = if (prefs.facing == "back") "front" else "back"
        camera?.switchCamera()
    }
    fun setTorch(on: Boolean) = camera?.setTorch(on)
    fun setZoom(z: Float) = camera?.setZoom(z)
    fun setExposure(e: Int) = camera?.setExposure(e)
    fun focusAt(x: Float, y: Float) = camera?.focusAt(x, y)
    fun autoFocus() = camera?.autoFocus()
    fun setMicMuted(m: Boolean) { mic?.muted = m; _state.update { it.copy(micMuted = m) } }
    fun setOrientation(o: String) {
        prefs.orientation = o
        _state.update { it.copy(orientation = o) }
        lastSentRotation = rotationHint()
        sendConfig()
    }
    fun setPhoneSound(on: Boolean) {
        prefs.phoneSound = on
        _state.update { it.copy(phoneSound = on) }
        if (_state.value.streaming) applyMedia()
    }
    fun setNoiseSuppression(on: Boolean) { prefs.noiseSuppression = on; mic?.noiseSuppression = on; _state.update { it.copy(noiseSuppression = on) } }
    fun setMicGain(g: Float) { prefs.micGain = g; mic?.gain = g; _state.update { it.copy(micGain = g) } }
    fun setSpeakerVolume(v: Float) { prefs.speakerVolume = v; speaker.volume = v; _state.update { it.copy(speakerVolume = v) } }
    fun setPreviewSurface(surface: Surface?, size: Size?) = camera?.setPreviewSurface(surface, size)
    fun previewSize(): Size = camera?.previewSizeFor() ?: Size(1280, 720)

    override fun onControl(cmd: String, value: Any?) {
        when (cmd) {
            "switch_camera" -> switchCamera()
            "torch" -> setTorch(value as? Boolean ?: !_state.value.camera.torch)
            "zoom" -> (value as? Number)?.let { setZoom(it.toFloat()) }
            "exposure" -> (value as? Number)?.let { setExposure(it.toInt()) }
            "focus_auto" -> autoFocus()
            "focus_at" -> (value as? JSONObject)?.let { focusAt(it.optDouble("x", .5).toFloat(), it.optDouble("y", .5).toFloat()) }
            "request_keyframe" -> when {
                value == "screen" -> screenStreamer?.requestKeyFrame()
                conn?.screenStream == true -> camera?.requestKeyFrame()
                else -> { camera?.requestKeyFrame(); screenStreamer?.requestKeyFrame() }
            }
            "mic_mute" -> setMicMuted(value as? Boolean ?: !_state.value.micMuted)
        }
        sendStatus()
    }

    override fun onSpeakerAudio(pcm: ByteArray) = speaker.push(pcm)
    override fun onNeedKeyFrame() {
        camera?.onCongestion(); camera?.requestKeyFrame()
        if (conn?.screenStream != true) screenStreamer?.requestKeyFrame()
    }
    override fun onNeedScreenKeyFrame() { screenStreamer?.requestKeyFrame() }

    private fun startStatusLoop() {
        statusJob?.cancel()
        statusJob = scope.launch {
            var lastBytes = 0L
            while (isActive) {
                sendStatus()
                val c = conn
                if (c != null) {
                    val b = c.bytesSent.get()
                    _state.update { it.copy(latencyMs = c.latencyMs.get() / 2, bitrateKbps = (b - lastBytes) * 8 / 2000) }
                    lastBytes = b
                }
                delay(2000)
            }
        }
    }

    private fun sendStatus() {
        val c = conn ?: return
        val cs = _state.value.camera
        val bat = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bat?.let {
            val l = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val sc = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (l >= 0) l * 100 / sc else null
        }
        val plugged = (bat?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        c.sendJson(Proto.STATUS, JSONObject().apply {
            level?.let { put("battery", it) }
            put("charging", plugged)
            put("facing", cs.facing)
            put("torch", cs.torch)
            put("zoom", cs.zoom.toDouble())
            put("zoom_max", cs.zoomMax.toDouble())
            put("exposure", cs.exposure)
            put("exposure_min", cs.exposureMin)
            put("exposure_max", cs.exposureMax)
            put("mic_muted", _state.value.micMuted)
            put("streaming", _state.value.streaming)
        })
    }

    private fun deviceName(): String {
        val n = runCatching {
            android.provider.Settings.Global.getString(app.contentResolver, "device_name")
        }.getOrNull()
        return n?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
    }

    @Suppress("unused")
    private fun hasPermission(p: String) = ContextCompat.checkSelfPermission(app, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
}
