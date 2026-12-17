package app.linklens.android.util

import android.content.Context
import android.content.SharedPreferences
import app.linklens.android.net.PcTarget
import app.linklens.android.net.Proto
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("linklens", Context.MODE_PRIVATE)

    val deviceId: String
        get() = sp.getString("device_id", null) ?: UUID.randomUUID().toString().replace("-", "").take(16).also {
            sp.edit().putString("device_id", it).apply()
        }

    var onboardingDone: Boolean
        get() = sp.getBoolean("onboarding_done", false)
        set(v) = sp.edit().putBoolean("onboarding_done", v).apply()

    var webcam: Boolean
        get() = sp.getBoolean("mode_webcam", true)
        set(v) = sp.edit().putBoolean("mode_webcam", v).apply()
    var mic: Boolean
        get() = sp.getBoolean("mode_mic", true)
        set(v) = sp.edit().putBoolean("mode_mic", v).apply()
    var speaker: Boolean
        get() = sp.getBoolean("mode_speaker", false)
        set(v) = sp.edit().putBoolean("mode_speaker", v).apply()

    /** "720p", "1080p" or "4k" */
    var resolution: String
        get() = sp.getString("resolution", "720p") ?: "720p"
        set(v) = sp.edit().putString("resolution", v).apply()
    var fps: Int
        get() = sp.getInt("fps", 30)
        set(v) = sp.edit().putInt("fps", v).apply()
    var facing: String
        get() = sp.getString("facing", "back") ?: "back"
        set(v) = sp.edit().putString("facing", v).apply()

    /** How the webcam picture is turned: "landscape" (fixed, default), "portrait" (fixed) or "auto". */
    var orientation: String
        get() = sp.getString("orientation", "landscape") ?: "landscape"
        set(v) = sp.edit().putString("orientation", v).apply()

    var phoneSound: Boolean
        get() = sp.getBoolean("phone_sound", true)
        set(v) = sp.edit().putBoolean("phone_sound", v).apply()
    var noiseSuppression: Boolean
        get() = sp.getBoolean("ns", true)
        set(v) = sp.edit().putBoolean("ns", v).apply()
    var micGain: Float
        get() = sp.getFloat("mic_gain", 1f)
        set(v) = sp.edit().putFloat("mic_gain", v).apply()
    var speakerVolume: Float
        get() = sp.getFloat("spk_vol", 1f)
        set(v) = sp.edit().putFloat("spk_vol", v).apply()

    /** Epoch millis until which HD (1080p/4K/60 FPS) is unlocked by a rewarded ad. */
    var hdUnlockedUntil: Long
        get() = sp.getLong("hd_until", 0L)
        set(v) = sp.edit().putLong("hd_until", v).apply()
    val hdUnlocked: Boolean get() = System.currentTimeMillis() < hdUnlockedUntil

    var keepScreenOn: Boolean
        get() = sp.getBoolean("keep_screen_on", true)
        set(v) = sp.edit().putBoolean("keep_screen_on", v).apply()
    var autoReconnect: Boolean
        get() = sp.getBoolean("auto_reconnect", true)
        set(v) = sp.edit().putBoolean("auto_reconnect", v).apply()

    var lastInterstitialAt: Long
        get() = sp.getLong("last_interstitial", 0L)
        set(v) = sp.edit().putLong("last_interstitial", v).apply()

    var recent: List<PcTarget>
        get() = runCatching {
            val arr = JSONArray(sp.getString("recent", "[]"))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val hosts = o.getJSONArray("hosts")
                PcTarget(
                    name = o.optString("name"),
                    hosts = (0 until hosts.length()).map { hosts.getString(it) },
                    port = o.optInt("port", Proto.DEFAULT_PORT),
                    pin = "",
                    id = o.optString("id"),
                )
            }
        }.getOrDefault(emptyList())
        set(list) {
            val arr = JSONArray()
            list.take(5).forEach { t ->
                arr.put(JSONObject().apply {
                    put("name", t.name)
                    put("hosts", JSONArray(t.hosts))
                    put("port", t.port)
                    put("id", t.id)
                })
            }
            sp.edit().putString("recent", arr.toString()).apply()
        }

    fun remember(t: PcTarget) {
        recent = listOf(t.copy(pin = "")) + recent.filterNot { it.key == t.key || it.name == t.name }
    }
}
