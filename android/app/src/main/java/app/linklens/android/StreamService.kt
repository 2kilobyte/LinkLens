package app.linklens.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that keeps camera/mic/speaker streaming alive when the app is in the
 * background, and holds a low-latency Wi-Fi lock for smooth video.
 */
class StreamService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val cam = intent?.getBooleanExtra(EXTRA_CAM, false) ?: false
        val mic = intent?.getBooleanExtra(EXTRA_MIC, false) ?: false
        val spk = intent?.getBooleanExtra(EXTRA_SPK, false) ?: false
        createChannel()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, StreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (intent?.action == ACTION_STOP) {
            StreamController.stopStreaming()
            stopSelf()
            return START_NOT_STICKY
        }
        val pc = StreamController.state.value.pcName
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_linklens)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text, pc))
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), stop)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        var types = 0
        if (Build.VERSION.SDK_INT >= 30) {
            if (cam && granted(android.Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (mic && granted(android.Manifest.permission.RECORD_AUDIO)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        // Screen sharing: new consent in this intent, or a capture that is already running
        val projData: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra(EXTRA_PROJ_DATA, Intent::class.java)
            else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_PROJ_DATA)
        val projCode = intent?.getIntExtra(EXTRA_PROJ_CODE, 0) ?: 0
        val st = StreamController.state.value
        val screen = projData != null || (st.screen && (st.screenRunning || StreamController.hasProjection))
        if (Build.VERSION.SDK_INT >= 29 && screen) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 29 && (spk || types == 0)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, n, types)
        } catch (e: Exception) {
            // e.g. started from background; streaming still works while the app is visible
            android.util.Log.w("LinkLens", "startForeground failed: ${e.message}")
        }
        acquireLocks()
        if (projData != null) {
            try {
                val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
                mpm.getMediaProjection(projCode, projData)?.let { StreamController.onProjection(it) }
            } catch (e: Exception) {
                android.util.Log.w("LinkLens", "screen capture not allowed: ${e.message}")
                StreamController.onProjectionFailed()
            }
        }
        return START_NOT_STICKY
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "linklens:stream").apply { setReferenceCounted(false); acquire() }
        }
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "linklens:stream").apply {
                setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L)
            }
        }
    }

    override fun onDestroy() {
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        wifiLock = null; wakeLock = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // User swiped the app away: stop cleanly.
        StreamController.disconnect()
        stopSelf()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    companion object {
        private const val CHANNEL = "stream"
        private const val NOTIF_ID = 42
        private const val EXTRA_CAM = "cam"
        private const val EXTRA_MIC = "mic"
        private const val EXTRA_SPK = "spk"
        private const val ACTION_STOP = "app.linklens.android.STOP"
        private const val EXTRA_PROJ_CODE = "proj_code"
        private const val EXTRA_PROJ_DATA = "proj_data"

        fun start(ctx: Context, cam: Boolean, mic: Boolean, spk: Boolean, projCode: Int = 0, projData: Intent? = null) {
            val i = Intent(ctx, StreamService::class.java)
                .putExtra(EXTRA_CAM, cam).putExtra(EXTRA_MIC, mic).putExtra(EXTRA_SPK, spk)
            if (projData != null) i.putExtra(EXTRA_PROJ_CODE, projCode).putExtra(EXTRA_PROJ_DATA, projData)
            ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, StreamService::class.java))
        }
    }
}
