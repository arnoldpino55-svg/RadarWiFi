package com.arnold.radarwifi

import org.junit.Assert.*
import org.junit.Test

class InternetDiagnosticsTest {
    @Test fun summarizesStableProbesCorrectly() {
        val probes = listOf(
            ProbeResult(1, "gstatic", 12, 20, 35, 18, 204, true), // total 85
            ProbeResult(2, "gstatic", 10, 22, 33, 20, 204, true), // total 85
            ProbeResult(3, "gstatic", 14, 18, 38, 25, 204, true), // total 95
            ProbeResult(4, "1.1.1.1:443", null, 16, 30, null, null, true), // total 46
            ProbeResult(5, "1.1.1.1:443", null, 14, 28, null, null, true)  // total 42
        )
        val s = InternetDiagnostics.summarizeProbes(probes)
        assertEquals(5, s.totalCount)
        assertEquals(5, s.successCount)
        assertEquals(0, s.lossPercent)
        assertEquals(12, s.avgDnsMs)
        assertEquals(18, s.avgTcpMs)
        assertEquals(33, s.avgTlsMs)
        assertEquals(21, s.avgHttpMs)
        assertEquals(42, s.minTotalMs)
        assertEquals(95, s.maxTotalMs)
        assertNotNull(s.jitterMs)
        assertEquals(ConnectionVerdict.STABLE, s.verdict)
    }

    @Test fun detectsSlowOrUnstableWithPacketLoss() {
        val probes = listOf(
            ProbeResult(1, "gstatic", 20, 40, 60, 30, 204, true),
            ProbeResult(2, "gstatic", null, null, null, null, null, false, "Timeout"),
            ProbeResult(3, "gstatic", 25, 50, 70, 35, 204, true),
            ProbeResult(4, "1.1.1.1:443", null, 35, 55, null, null, true),
            ProbeResult(5, "1.1.1.1:443", null, 30, 50, null, null, true)
        )
        val s = InternetDiagnostics.summarizeProbes(probes)
        assertEquals(20, s.lossPercent)
        assertEquals(ConnectionVerdict.SLOW_OR_UNSTABLE, s.verdict)
    }

    @Test fun detectsNoInternetWhenAllFail() {
        val probes = (1..5).map {
            ProbeResult(it, "target", null, null, null, null, null, false, "UnknownHostException")
        }
        val s = InternetDiagnostics.summarizeProbes(probes)
        assertEquals(0, s.successCount)
        assertEquals(100, s.lossPercent)
        assertNull(s.avgTcpMs)
        assertEquals(ConnectionVerdict.NO_INTERNET, s.verdict)
    }

    @Test fun parsesHttpStatusLines() {
        assertEquals(204, InternetDiagnostics.parseHttpStatusCode("HTTP/1.1 204 No Content"))
        assertEquals(200, InternetDiagnostics.parseHttpStatusCode("HTTP/1.1 200 OK"))
        assertNull(InternetDiagnostics.parseHttpStatusCode(null))
        assertNull(InternetDiagnostics.parseHttpStatusCode("GARBAGE"))
    }
}
