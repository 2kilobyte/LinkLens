package app.linklens.android.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.Inet4Address
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Finds LinkLens desktops on the local network via mDNS / DNS-SD. */
class Discovery(context: Context) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null
    private val _pcs = MutableStateFlow<List<PcTarget>>(emptyList())
    val pcs: StateFlow<List<PcTarget>> = _pcs
    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching

    private val resolveQueue = ConcurrentLinkedQueue<NsdServiceInfo>()
    private val resolving = AtomicBoolean(false)
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (listener != null) return
        multicastLock = wifi.createMulticastLock("linklens-mdns").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                _searching.value = true
            }
            override fun onDiscoveryStopped(serviceType: String) {
                _searching.value = false
            }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "discovery failed $errorCode")
                _searching.value = false
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                resolveQueue.add(info)
                resolveNext()
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _pcs.value = _pcs.value.filterNot { it.name == info.serviceName }
            }
        }
        listener = l
        runCatching { nsd.discoverServices(Proto.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (!resolving.compareAndSet(false, true)) return
        val info = resolveQueue.poll()
        if (info == null) {
            resolving.set(false)
            return
        }
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                resolving.set(false)
                resolveNext()
            }

            override fun onServiceResolved(si: NsdServiceInfo) {
                val hosts = mutableListOf<String>()
                if (Build.VERSION.SDK_INT >= 34) {
                    si.hostAddresses.filterIsInstance<Inet4Address>().forEach { hosts += it.hostAddress ?: "" }
                }
                si.host?.let { if (it is Inet4Address) hosts += it.hostAddress ?: "" }
                val attrs = si.attributes
                val name = attrs["name"]?.let { String(it) } ?: si.serviceName
                val id = attrs["id"]?.let { String(it) } ?: ""
                val target = PcTarget(name, hosts.filter { it.isNotEmpty() }.distinct(), si.port, "", id)
                if (target.hosts.isNotEmpty()) {
                    _pcs.value = (_pcs.value.filterNot { it.key == target.key || it.name == target.name } + target)
                        .sortedBy { it.name.lowercase() }
                }
                resolving.set(false)
                resolveNext()
            }
        })
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        runCatching { multicastLock?.release() }
        multicastLock = null
        _searching.value = false
    }

    companion object {
        private const val TAG = "LinkLens"
    }
}
