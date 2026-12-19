package com.arnold.radarwifi

import kotlin.math.abs

data class ScannedNetwork(
    val ssid: String,
    val bssid: String,
    val rssi: Int,
    val frequencyMhz: Int,
    val band: WifiBand,
    val channel: Int,
    val isDfs: Boolean,
    val channelWidthMhz: Int,
    val security: String
)

data class ChannelStats(
    val channel: Int,
    val band: WifiBand,
    val apCount: Int,
    val congestionScore: Double,
    val strongestRssi: Int?,
    val isDfs: Boolean
)

data class ChannelRecommendation(
    val band: WifiBand,
    val bestChannel: Int,
    val reason: String,
    val stats: List<ChannelStats>,
    val dfsDetectedCount: Int
)

object ChannelAnalyzer {
    val CANDIDATES_24 = listOf(1, 6, 11)
    val CANDIDATES_5_NON_DFS = listOf(36, 40, 44, 48)

    fun parseSecurity(capabilities: String?): String {
        val c = capabilities.orEmpty().uppercase()
        return when {
            c.contains("SAE") || c.contains("WPA3") -> "WPA3"
            c.contains("WPA2") || c.contains("RSN") -> "WPA2"
            c.contains("WPA") -> "WPA"
            c.contains("WEP") -> "WEP"
            else -> "Abierta"
        }
    }

    private fun signalWeight(rssi: Int): Double {
        val norm = ((rssi.coerceIn(-100, -30) + 100) / 70.0)
        return 0.15 + norm * 1.25
    }

    fun recommend24Ghz(networks: List<ScannedNetwork>): ChannelRecommendation {
        val nets24 = networks.filter { it.band == WifiBand.BAND_24 && it.channel in 1..14 }
        val stats = CANDIDATES_24.map { ch ->
            var directCount = 0
            var score = 0.0
            var strongest: Int? = null
            for (n in nets24) {
                val dist = abs(n.channel - ch)
                if (dist == 0) {
                    directCount++
                    score += 1.0 + signalWeight(n.rssi)
                    strongest = if (strongest == null) n.rssi else maxOf(strongest, n.rssi)
                } else if (dist <= 3) {
                    val overlapFactor = (4 - dist) / 4.0
                    score += overlapFactor * signalWeight(n.rssi)
                }
            }
            ChannelStats(
                channel = ch,
                band = WifiBand.BAND_24,
                apCount = directCount,
                congestionScore = score,
                strongestRssi = strongest,
                isDfs = false
            )
        }
        val best = stats.minWith(compareBy<ChannelStats> { it.congestionScore }.thenBy { it.apCount }.thenBy { it.channel })
        val reason = if (nets24.isEmpty()) {
            "Sin redes 2,4 GHz detectadas; usa canal 1, 6 u 11 en 20 MHz."
        } else if (best.apCount == 0) {
            "Canal ${best.channel} sin redes directas (menor interferencia en 2,4 GHz, usa 20 MHz)."
        } else {
            "Canal ${best.channel} es el menos saturado (${best.apCount} APs directos; usa 20 MHz)."
        }
        return ChannelRecommendation(
            band = WifiBand.BAND_24,
            bestChannel = best.channel,
            reason = reason,
            stats = stats,
            dfsDetectedCount = 0
        )
    }

    fun recommend5Ghz(networks: List<ScannedNetwork>): ChannelRecommendation {
        val nets5 = networks.filter { it.band == WifiBand.BAND_5 && it.channel > 0 }
        val dfsCount = nets5.count { it.isDfs }
        val stats = CANDIDATES_5_NON_DFS.map { ch ->
            val onChannel = nets5.filter { it.channel == ch }
            val score = onChannel.sumOf { 1.0 + signalWeight(it.rssi) }
            val strongest = onChannel.maxOfOrNull { it.rssi }
            ChannelStats(
                channel = ch,
                band = WifiBand.BAND_5,
                apCount = onChannel.size,
                congestionScore = score,
                strongestRssi = strongest,
                isDfs = false
            )
        }
        val best = stats.minWith(compareBy<ChannelStats> { it.congestionScore }.thenBy { it.apCount }.thenBy { it.channel })
        val dfsNote = if (dfsCount > 0) " Se detectaron $dfsCount redes en canales DFS (52–144): evítalos." else ""
        val reason = if (nets5.isEmpty()) {
            "Sin redes 5 GHz detectadas; usa canal 36, 40, 44 o 48 (sin DFS)."
        } else if (best.apCount == 0) {
            "Canal ${best.channel} libre en 5 GHz (UNII-1, sin DFS).$dfsNote"
        } else {
            "Canal ${best.channel} es el menos ocupado en 5 GHz (${best.apCount} APs, sin DFS).$dfsNote"
        }
        return ChannelRecommendation(
            band = WifiBand.BAND_5,
            bestChannel = best.channel,
            reason = reason,
            stats = stats,
            dfsDetectedCount = dfsCount
        )
    }
}

/**
 * Tracks Android 13 foreground Wi-Fi scan throttling (max 4 scans per 2 minutes).
 */
class ScanThrottleTracker(
    private val windowMs: Long = 120_000L,
    private val maxScans: Int = 4
) {
    private val timestamps = mutableListOf<Long>()

    private fun prune(nowMs: Long) {
        timestamps.removeAll { nowMs - it >= windowMs }
    }

    fun recordScan(nowMs: Long) {
        prune(nowMs)
        timestamps.add(nowMs)
    }

    fun scansUsed(nowMs: Long): Int {
        prune(nowMs)
        return timestamps.size
    }

    fun scansRemaining(nowMs: Long): Int {
        prune(nowMs)
        return (maxScans - timestamps.size).coerceAtLeast(0)
    }

    fun canScan(nowMs: Long): Boolean = scansRemaining(nowMs) > 0

    fun nextSlotWaitMs(nowMs: Long): Long {
        prune(nowMs)
        if (timestamps.size < maxScans) return 0L
        val oldest = timestamps.minOrNull() ?: return 0L
        return (windowMs - (nowMs - oldest)).coerceAtLeast(0L)
    }
}
