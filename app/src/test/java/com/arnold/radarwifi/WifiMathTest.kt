package com.arnold.radarwifi

import org.junit.Assert.*
import org.junit.Test

class WifiMathTest {
    @Test fun frequencyToBandAndChannel24Ghz() {
        assertEquals(WifiBand.BAND_24, WifiMath.frequencyToBand(2412))
        assertEquals(1, WifiMath.frequencyToChannel(2412))
        assertEquals(6, WifiMath.frequencyToChannel(2437))
        assertEquals(11, WifiMath.frequencyToChannel(2462))
        assertEquals(14, WifiMath.frequencyToChannel(2484))
        assertFalse(WifiMath.isDfsChannel(WifiBand.BAND_24, 6))
    }

    @Test fun frequencyToBandAndChannel5GhzAndDfs() {
        assertEquals(WifiBand.BAND_5, WifiMath.frequencyToBand(5180))
        assertEquals(36, WifiMath.frequencyToChannel(5180))
        assertFalse(WifiMath.isDfsChannel(WifiBand.BAND_5, 36))
        assertFalse(WifiMath.isDfsChannel(WifiBand.BAND_5, 48))

        assertEquals(52, WifiMath.frequencyToChannel(5260))
        assertTrue(WifiMath.isDfsChannel(WifiBand.BAND_5, 52))
        assertTrue(WifiMath.isDfsChannel(WifiBand.BAND_5, 100))
        assertTrue(WifiMath.isDfsChannel(WifiBand.BAND_5, 144))
        assertFalse(WifiMath.isDfsChannel(WifiBand.BAND_5, 149))
    }

    @Test fun unknownFrequencyHandledCleanly() {
        assertEquals(WifiBand.UNKNOWN, WifiMath.frequencyToBand(0))
        assertEquals(0, WifiMath.frequencyToChannel(0))
        assertEquals(WifiBand.BAND_6, WifiMath.frequencyToBand(5955))
        assertEquals(1, WifiMath.frequencyToChannel(5955))
    }

    @Test fun signalClassificationMatchesThresholds() {
        assertEquals(SignalQuality.GOOD, WifiMath.classifySignal(-50))
        assertEquals(SignalQuality.GOOD, WifiMath.classifySignal(-65))
        assertEquals(SignalQuality.WEAK_USABLE, WifiMath.classifySignal(-66))
        assertEquals(SignalQuality.WEAK_USABLE, WifiMath.classifySignal(-75))
        assertEquals(SignalQuality.VERY_WEAK, WifiMath.classifySignal(-76))
        assertEquals(SignalQuality.VERY_WEAK, WifiMath.classifySignal(-85))
        assertEquals(SignalQuality.ALMOST_NONE, WifiMath.classifySignal(-86))
        assertEquals(SignalQuality.ALMOST_NONE, WifiMath.classifySignal(-98))
        assertEquals(SignalQuality.NO_SIGNAL, WifiMath.classifySignal(-127))
        assertEquals(SignalQuality.NO_SIGNAL, WifiMath.classifySignal(Int.MIN_VALUE))
    }

    @Test fun radarToneGetsFasterAndHigherWithStrongerSignal() {
        val strong = WifiMath.radarToneForRssi(-52)
        val medium = WifiMath.radarToneForRssi(-70)
        val weak = WifiMath.radarToneForRssi(-88)
        assertTrue(strong.intervalMs < medium.intervalMs)
        assertTrue(medium.intervalMs < weak.intervalMs)
        assertTrue(strong.freqHz > medium.freqHz)
        assertTrue(medium.freqHz > weak.freqHz)
    }

    @Test fun rssiPercentAndSsidCleaning() {
        assertEquals(100, WifiMath.rssiToPercent(-40))
        assertEquals(0, WifiMath.rssiToPercent(-100))
        assertEquals(0, WifiMath.rssiToPercent(-127))
        assertEquals("Casa_2.4", WifiMath.cleanSsid("\"Casa_2.4\""))
        assertEquals("(Red oculta)", WifiMath.cleanSsid(""))
        assertEquals("<unknown ssid>", WifiMath.cleanSsid("<unknown ssid>"))
    }
}
