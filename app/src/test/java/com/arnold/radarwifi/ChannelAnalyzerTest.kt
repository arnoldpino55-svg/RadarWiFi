package com.arnold.radarwifi

import org.junit.Assert.*
import org.junit.Test

class ChannelAnalyzerTest {
    private fun ap(ssid: String, rssi: Int, freq: Int): ScannedNetwork {
        val band = WifiMath.frequencyToBand(freq)
        val ch = WifiMath.frequencyToChannel(freq)
        return ScannedNetwork(
            ssid = ssid,
            bssid = "00:11:22:33:44:55",
            rssi = rssi,
            frequencyMhz = freq,
            band = band,
            channel = ch,
            isDfs = WifiMath.isDfsChannel(band, ch),
            channelWidthMhz = 20,
            security = "WPA2"
        )
    }

    @Test fun recommendsCleanest24GhzChannelAmong1_6_11() {
        val nets = listOf(
            ap("Vecino1", -55, 2412), // ch 1 strong
            ap("Vecino2", -60, 2412), // ch 1 strong
            ap("Vecino3", -58, 2437), // ch 6 strong
            ap("Vecino4", -62, 2442), // ch 7 overlaps 6 strongly
            ap("VecinoLejos", -90, 2462) // ch 11 very weak
        )
        val rec = ChannelAnalyzer.recommend24Ghz(nets)
        assertEquals(11, rec.bestChannel)
        assertEquals(listOf(1, 6, 11), rec.stats.map { it.channel })
    }

    @Test fun recommendsCleanest5GhzNonDfsChannelAndCountsDfs() {
        val nets = listOf(
            ap("A5", -55, 5180), // ch 36
            ap("B5", -58, 5200), // ch 40
            ap("C5", -60, 5240), // ch 48
            ap("DfsNet1", -50, 5260), // ch 52 DFS
            ap("DfsNet2", -52, 5500)  // ch 100 DFS
        )
        val rec = ChannelAnalyzer.recommend5Ghz(nets)
        assertEquals(44, rec.bestChannel)
        assertEquals(2, rec.dfsDetectedCount)
        assertEquals(listOf(36, 40, 44, 48), rec.stats.map { it.channel })
        assertTrue(rec.stats.none { it.isDfs })
    }

    @Test fun parsesSecurityLabels() {
        assertEquals("WPA3", ChannelAnalyzer.parseSecurity("[WPA2-PSK-CCMP][RSN-SAE-CCMP][ESS]"))
        assertEquals("WPA2", ChannelAnalyzer.parseSecurity("[WPA2-PSK-CCMP][ESS]"))
        assertEquals("WPA", ChannelAnalyzer.parseSecurity("[WPA-PSK-TKIP][ESS]"))
        assertEquals("WEP", ChannelAnalyzer.parseSecurity("[WEP][ESS]"))
        assertEquals("Abierta", ChannelAnalyzer.parseSecurity("[ESS]"))
    }

    @Test fun throttleTrackerEnforces4ScansPer2Minutes() {
        val tracker = ScanThrottleTracker(windowMs = 120_000L, maxScans = 4)
        assertEquals(4, tracker.scansRemaining(0L))
        tracker.recordScan(1_000L)
        tracker.recordScan(10_000L)
        tracker.recordScan(20_000L)
        tracker.recordScan(30_000L)
        assertFalse(tracker.canScan(40_000L))
        assertEquals(0, tracker.scansRemaining(40_000L))
        assertEquals(81_000L, tracker.nextSlotWaitMs(40_000L))

        // After 120s since first scan (1_000 + 120_000 = 121_000), a slot opens
        assertTrue(tracker.canScan(121_000L))
        assertEquals(1, tracker.scansRemaining(121_000L))
        assertEquals(0L, tracker.nextSlotWaitMs(121_000L))
    }
}
