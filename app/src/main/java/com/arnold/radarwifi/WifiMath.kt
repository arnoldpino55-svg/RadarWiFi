package com.arnold.radarwifi

enum class WifiBand(val label: String) {
    BAND_24("2,4 GHz"),
    BAND_5("5 GHz"),
    BAND_6("6 GHz"),
    UNKNOWN("Desconocida")
}

enum class SignalQuality(val label: String, val colorHex: String, val advice: String) {
    GOOD("Buena", "#81C995", "Señal sólida para llamadas, video y uso normal"),
    WEAK_USABLE("Débil pero usable", "#FDD663", "Usable sobre todo en 2,4 GHz; evita paredes extra"),
    VERY_WEAK("Muy débil", "#FFB86B", "Riesgo de cortes; acerca el equipo o usa 2,4 GHz"),
    ALMOST_NONE("Casi sin señal", "#F28B82", "Casi imposible mantener conexión estable"),
    NO_SIGNAL("Sin señal Wi-Fi", "#9AA0A6", "No hay red Wi-Fi conectada")
}

data class RadarBeepSpec(
    val intervalMs: Long,
    val freqHz: Int,
    val durationMs: Int
)

object WifiMath {
    const val INVALID_RSSI = -127

    fun frequencyToBand(freqMhz: Int): WifiBand = when (freqMhz) {
        in 2412..2484 -> WifiBand.BAND_24
        in 5170..5895 -> WifiBand.BAND_5
        in 5955..7115 -> WifiBand.BAND_6
        else -> WifiBand.UNKNOWN
    }

    fun frequencyToChannel(freqMhz: Int): Int = when {
        freqMhz == 2484 -> 14
        freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
        freqMhz in 5170..5895 -> (freqMhz - 5000) / 5
        freqMhz in 5955..7115 -> (freqMhz - 5950) / 5
        else -> 0
    }

    fun isDfsChannel(band: WifiBand, channel: Int): Boolean {
        return band == WifiBand.BAND_5 && channel in 52..144
    }

    fun classifySignal(rssi: Int): SignalQuality = when {
        rssi <= INVALID_RSSI || rssi == Int.MIN_VALUE || rssi > 0 -> SignalQuality.NO_SIGNAL
        rssi >= -65 -> SignalQuality.GOOD
        rssi in -75..-66 -> SignalQuality.WEAK_USABLE
        rssi in -85..-76 -> SignalQuality.VERY_WEAK
        else -> SignalQuality.ALMOST_NONE
    }

    fun rssiToPercent(rssi: Int): Int {
        if (rssi <= INVALID_RSSI || rssi == Int.MIN_VALUE || rssi > 0) return 0
        val clamped = rssi.coerceIn(-100, -45)
        return ((clamped + 100) * 100) / 55
    }

    /**
     * Maps RSSI to radar beep cadence and pitch: stronger signal = faster & higher pitch.
     */
    fun radarToneForRssi(rssi: Int): RadarBeepSpec = when {
        rssi <= INVALID_RSSI || rssi == Int.MIN_VALUE || rssi > 0 ->
            RadarBeepSpec(intervalMs = 1500L, freqHz = 300, durationMs = 70)
        rssi >= -55 -> RadarBeepSpec(intervalMs = 350L, freqHz = 1200, durationMs = 65)
        rssi >= -65 -> RadarBeepSpec(intervalMs = 520L, freqHz = 980, durationMs = 70)
        rssi >= -75 -> RadarBeepSpec(intervalMs = 760L, freqHz = 740, durationMs = 75)
        rssi >= -85 -> RadarBeepSpec(intervalMs = 1050L, freqHz = 520, durationMs = 80)
        else -> RadarBeepSpec(intervalMs = 1380L, freqHz = 360, durationMs = 85)
    }

    fun cleanSsid(raw: String?): String {
        if (raw.isNullOrBlank()) return "(Red oculta)"
        val trimmed = raw.trim().removeSurrounding("\"")
        if (trimmed.isBlank() || trimmed.equals("<unknown ssid>", ignoreCase = true)) {
            return "<unknown ssid>"
        }
        return trimmed
    }

    fun channelWidthLabel(widthMhz: Int): String = if (widthMhz > 0) "$widthMhz MHz" else "—"
}
