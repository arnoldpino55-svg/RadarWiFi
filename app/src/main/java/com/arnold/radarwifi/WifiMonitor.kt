package com.arnold.radarwifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper

data class LiveWifiState(
    val connected: Boolean = false,
    val ssid: String = "Sin conexión",
    val rssi: Int = WifiMath.INVALID_RSSI,
    val frequencyMhz: Int = 0,
    val band: WifiBand = WifiBand.UNKNOWN,
    val channel: Int = 0,
    val linkSpeedMbps: Int = 0,
    val updatedAtMs: Long = 0L
)

data class ScanStatus(
    val networks: List<ScannedNetwork> = emptyList(),
    val lastUpdatedMs: Long = 0L,
    val scanning: Boolean = false,
    val throttled: Boolean = false,
    val message: String = "Pulsa «Escanear ahora» para ver redes cercanas."
)

class WifiMonitor(
    private val context: Context,
    private val onLiveUpdate: (LiveWifiState) -> Unit,
    private val onScanUpdate: (ScanStatus) -> Unit
) {
    private val appCtx = context.applicationContext
    private val connectivityManager = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifiManager = appCtx.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val locationManager = appCtx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val mainHandler = Handler(Looper.getMainLooper())

    val throttleTracker = ScanThrottleTracker()

    @Volatile
    var latestLive: LiveWifiState = LiveWifiState()
        private set

    @Volatile
    var latestScan: ScanStatus = ScanStatus()
        private set

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var scanReceiverRegistered = false

    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val updated = intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
            val results = readScanResultsSafe()
            val now = System.currentTimeMillis()
            val status = if (updated) {
                ScanStatus(
                    networks = results,
                    lastUpdatedMs = now,
                    scanning = false,
                    throttled = false,
                    message = "Escaneo actualizado: ${results.size} redes visibles."
                )
            } else {
                val kept = if (results.isNotEmpty()) results else latestScan.networks
                ScanStatus(
                    networks = kept,
                    lastUpdatedMs = if (latestScan.lastUpdatedMs > 0L) latestScan.lastUpdatedMs else now,
                    scanning = false,
                    throttled = true,
                    message = "Android limitó el escaneo (máx. 4 cada 2 min). Mostrando últimos resultados válidos (${kept.size} redes)."
                )
            }
            latestScan = status
            mainHandler.post { onScanUpdate(status) }
        }
    }

    fun isLocationEnabled(): Boolean {
        return try {
            locationManager.isLocationEnabled
        } catch (_: Exception) {
            false
        }
    }

    fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.NEARBY_WIFI_DEVICES
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun hasAllPermissions(): Boolean {
        return requiredPermissions().all {
            appCtx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasFineLocationPermission(): Boolean {
        return appCtx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    fun start() {
        registerNetworkCallback()
        registerScanReceiver()
        refreshInitialSnapshot()
    }

    fun stop() {
        unregisterNetworkCallback()
        unregisterScanReceiver()
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cb = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) {
                    val caps = connectivityManager.getNetworkCapabilities(network)
                    if (caps != null) handleCapabilities(caps)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    handleCapabilities(caps)
                }

                override fun onLost(network: Network) {
                    emitDisconnected()
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    refreshLegacyWifiInfo()
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    refreshLegacyWifiInfo(caps)
                }

                override fun onLost(network: Network) {
                    emitDisconnected()
                }
            }
        }

        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        try {
            connectivityManager.registerNetworkCallback(req, cb)
            networkCallback = cb
        } catch (_: Exception) {
            networkCallback = null
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        try {
            connectivityManager.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
        }
        networkCallback = null
    }

    private fun registerScanReceiver() {
        if (scanReceiverRegistered) return
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appCtx.registerReceiver(scanReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appCtx.registerReceiver(scanReceiver, filter)
            }
            scanReceiverRegistered = true
        } catch (_: Exception) {
            scanReceiverRegistered = false
        }
    }

    private fun unregisterScanReceiver() {
        if (!scanReceiverRegistered) return
        try {
            appCtx.unregisterReceiver(scanReceiver)
        } catch (_: Exception) {
        }
        scanReceiverRegistered = false
    }

    fun refreshInitialSnapshot() {
        try {
            val active = connectivityManager.activeNetwork
            val caps = if (active != null) connectivityManager.getNetworkCapabilities(active) else null
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    handleCapabilities(caps)
                } else {
                    refreshLegacyWifiInfo(caps)
                }
            } else {
                emitDisconnected()
            }
        } catch (_: Exception) {
            emitDisconnected()
        }

        // Also seed cached scan results if already available without triggering a new scan
        val cached = readScanResultsSafe()
        if (cached.isNotEmpty() && latestScan.networks.isEmpty()) {
            latestScan = latestScan.copy(
                networks = cached,
                message = "Mostrando ${cached.size} redes en caché del sistema. Pulsa «Escanear ahora» para refrescar."
            )
            mainHandler.post { onScanUpdate(latestScan) }
        }
    }

    private fun handleCapabilities(caps: NetworkCapabilities) {
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            emitDisconnected()
            return
        }
        val wifiInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps.transportInfo as? WifiInfo
        } else {
            null
        }

        if (wifiInfo != null) {
            emitFromWifiInfo(wifiInfo, caps)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val signal = caps.signalStrength
            val state = LiveWifiState(
                connected = true,
                ssid = if (!isLocationEnabled() || !hasFineLocationPermission()) "<unknown ssid>" else "Wi-Fi conectado",
                rssi = if (signal != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) signal else WifiMath.INVALID_RSSI,
                frequencyMhz = 0,
                band = WifiBand.UNKNOWN,
                channel = 0,
                linkSpeedMbps = 0,
                updatedAtMs = System.currentTimeMillis()
            )
            latestLive = state
            mainHandler.post { onLiveUpdate(state) }
        } else {
            refreshLegacyWifiInfo(caps)
        }
    }

    @Suppress("DEPRECATION")
    private fun refreshLegacyWifiInfo(caps: NetworkCapabilities? = null) {
        try {
            val info = wifiManager.connectionInfo
            if (info != null && info.networkId != -1) {
                emitFromWifiInfo(info, caps)
            } else {
                emitDisconnected()
            }
        } catch (_: Exception) {
            emitDisconnected()
        }
    }

    private fun emitFromWifiInfo(info: WifiInfo, caps: NetworkCapabilities?) {
        val rawRssi = info.rssi
        val rssi = if (rawRssi > WifiMath.INVALID_RSSI && rawRssi <= 0) {
            rawRssi
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && caps != null && caps.signalStrength != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) {
            caps.signalStrength
        } else {
            WifiMath.INVALID_RSSI
        }
        val freq = info.frequency
        val band = WifiMath.frequencyToBand(freq)
        val ch = WifiMath.frequencyToChannel(freq)
        val state = LiveWifiState(
            connected = true,
            ssid = WifiMath.cleanSsid(info.ssid),
            rssi = rssi,
            frequencyMhz = freq,
            band = band,
            channel = ch,
            linkSpeedMbps = info.linkSpeed.coerceAtLeast(0),
            updatedAtMs = System.currentTimeMillis()
        )
        latestLive = state
        mainHandler.post { onLiveUpdate(state) }
    }

    private fun emitDisconnected() {
        val state = LiveWifiState(
            connected = false,
            ssid = "Sin Wi-Fi conectado",
            rssi = WifiMath.INVALID_RSSI,
            updatedAtMs = System.currentTimeMillis()
        )
        latestLive = state
        mainHandler.post { onLiveUpdate(state) }
    }

    @Suppress("DEPRECATION")
    fun requestManualScan(): Boolean {
        val now = System.currentTimeMillis()
        if (!hasAllPermissions()) {
            val st = latestScan.copy(
                scanning = false,
                message = "Faltan permisos de Ubicación / Dispositivos Wi-Fi cercanos para escanear."
            )
            latestScan = st
            onScanUpdate(st)
            return false
        }
        if (!isLocationEnabled()) {
            val st = latestScan.copy(
                scanning = false,
                message = "Activa la Ubicación (GPS) del teléfono: si está apagada, Android devuelve la lista vacía."
            )
            latestScan = st
            onScanUpdate(st)
            return false
        }

        val started = try {
            wifiManager.startScan()
        } catch (_: Exception) {
            false
        }

        if (started) {
            throttleTracker.recordScan(now)
            val st = latestScan.copy(
                scanning = true,
                throttled = false,
                message = "Escaneando redes cercanas…"
            )
            latestScan = st
            onScanUpdate(st)
            return true
        } else {
            val cached = readScanResultsSafe()
            val kept = if (cached.isNotEmpty()) cached else latestScan.networks
            val waitSec = ((throttleTracker.nextSlotWaitMs(now) + 999L) / 1000L).coerceAtLeast(0L)
            val waitTxt = if (waitSec > 0L) " Espera ~${waitSec}s." else " Espera unos segundos."
            val st = latestScan.copy(
                networks = kept,
                scanning = false,
                throttled = true,
                message = "Android limitó el escaneo (máx. 4 cada 2 min).$waitTxt Mostrando últimos resultados válidos (${kept.size} redes)."
            )
            latestScan = st
            onScanUpdate(st)
            return false
        }
    }

    @SuppressLint("MissingPermission")
    private fun readScanResultsSafe(): List<ScannedNetwork> {
        if (!hasFineLocationPermission()) return emptyList()
        return try {
            val raw: List<ScanResult> = wifiManager.scanResults ?: emptyList()
            raw.map { sr ->
                val ssidRaw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    sr.wifiSsid?.toString()
                } else {
                    @Suppress("DEPRECATION")
                    sr.SSID
                }
                val cleanName = WifiMath.cleanSsid(ssidRaw).let {
                    if (it == "<unknown ssid>") "(Red oculta)" else it
                }
                val band = WifiMath.frequencyToBand(sr.frequency)
                val channel = WifiMath.frequencyToChannel(sr.frequency)
                val widthMhz = when (sr.channelWidth) {
                    ScanResult.CHANNEL_WIDTH_20MHZ -> 20
                    ScanResult.CHANNEL_WIDTH_40MHZ -> 40
                    ScanResult.CHANNEL_WIDTH_80MHZ -> 80
                    ScanResult.CHANNEL_WIDTH_160MHZ -> 160
                    ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
                    else -> 20
                }
                ScannedNetwork(
                    ssid = cleanName,
                    bssid = sr.BSSID.orEmpty(),
                    rssi = sr.level,
                    frequencyMhz = sr.frequency,
                    band = band,
                    channel = channel,
                    isDfs = WifiMath.isDfsChannel(band, channel),
                    channelWidthMhz = widthMhz,
                    security = ChannelAnalyzer.parseSecurity(sr.capabilities)
                )
            }.sortedByDescending { it.rssi }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
