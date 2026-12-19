package com.arnold.radarwifi

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.abs
import kotlin.math.roundToInt

data class ProbeResult(
    val index: Int,
    val target: String,
    val dnsMs: Long?,
    val tcpMs: Long?,
    val tlsMs: Long?,
    val httpMs: Long?,
    val httpCode: Int?,
    val success: Boolean,
    val error: String? = null
) {
    val totalMs: Long?
        get() {
            if (!success) return null
            return (dnsMs ?: 0L) + (tcpMs ?: 0L) + (tlsMs ?: 0L) + (httpMs ?: 0L)
        }
}

enum class ConnectionVerdict(val title: String, val detail: String, val colorHex: String) {
    STABLE(
        "Internet estable",
        "La conexión responde rápido y sin pérdidas en DNS, TCP y TLS.",
        "#81C995"
    ),
    SLOW_OR_UNSTABLE(
        "Conectado pero lento o con cortes",
        "Hay salida a internet, pero con latencia alta, jitter o sondas fallidas.",
        "#FDD663"
    ),
    NO_INTERNET(
        "Conectado al Wi-Fi pero SIN salida a internet",
        "Ninguna sonda logró completar el handshake externo. Revisa el router o el proveedor.",
        "#F28B82"
    )
}

data class DiagnosticSummary(
    val probes: List<ProbeResult>,
    val totalCount: Int,
    val successCount: Int,
    val lossPercent: Int,
    val avgDnsMs: Int?,
    val avgTcpMs: Int?,
    val avgTlsMs: Int?,
    val avgHttpMs: Int?,
    val avgTotalMs: Int?,
    val minTotalMs: Int?,
    val maxTotalMs: Int?,
    val jitterMs: Int?,
    val verdict: ConnectionVerdict
)

object InternetDiagnostics {
    data class ProbeTarget(val host: String, val port: Int, val path: String?, val isIpLiteral: Boolean)

    val DEFAULT_TARGETS = listOf(
        ProbeTarget("connectivitycheck.gstatic.com", 443, "/generate_204", false),
        ProbeTarget("connectivitycheck.gstatic.com", 443, "/generate_204", false),
        ProbeTarget("connectivitycheck.gstatic.com", 443, "/generate_204", false),
        ProbeTarget("1.1.1.1", 443, null, true),
        ProbeTarget("1.1.1.1", 443, null, true)
    )

    fun summarizeProbes(probes: List<ProbeResult>): DiagnosticSummary {
        val total = probes.size
        val ok = probes.filter { it.success }
        val successCount = ok.size
        val lossPercent = if (total == 0) 100 else (((total - successCount) * 100.0) / total).roundToInt()

        fun avgOf(values: List<Long>): Int? =
            if (values.isEmpty()) null else values.average().roundToInt()

        val avgDns = avgOf(ok.mapNotNull { it.dnsMs })
        val avgTcp = avgOf(ok.mapNotNull { it.tcpMs })
        val avgTls = avgOf(ok.mapNotNull { it.tlsMs })
        val avgHttp = avgOf(ok.mapNotNull { it.httpMs })

        val totals = ok.mapNotNull { it.totalMs }
        val avgTotal = avgOf(totals)
        val minTotal = totals.minOrNull()?.toInt()
        val maxTotal = totals.maxOrNull()?.toInt()

        val jitterSamples = if (totals.size >= 2) totals else ok.mapNotNull { it.tcpMs }
        val jitter = if (jitterSamples.size >= 2) {
            var sumDiff = 0L
            for (i in 1 until jitterSamples.size) {
                sumDiff += abs(jitterSamples[i] - jitterSamples[i - 1])
            }
            (sumDiff.toDouble() / (jitterSamples.size - 1)).roundToInt()
        } else if (jitterSamples.size == 1) {
            0
        } else {
            null
        }

        val verdict = when {
            successCount == 0 -> ConnectionVerdict.NO_INTERNET
            lossPercent >= 20 || (avgTcp != null && avgTcp > 250) || (avgTotal != null && avgTotal > 900) || (jitter != null && jitter > 150) ->
                ConnectionVerdict.SLOW_OR_UNSTABLE
            else -> ConnectionVerdict.STABLE
        }

        return DiagnosticSummary(
            probes = probes,
            totalCount = total,
            successCount = successCount,
            lossPercent = lossPercent,
            avgDnsMs = avgDns,
            avgTcpMs = avgTcp,
            avgTlsMs = avgTls,
            avgHttpMs = avgHttp,
            avgTotalMs = avgTotal,
            minTotalMs = minTotal,
            maxTotalMs = maxTotal,
            jitterMs = jitter,
            verdict = verdict
        )
    }

    /**
     * Legitimate active-connection diagnostic measuring DNS, TCP handshake, TLS handshake,
     * and optional HTTP HEAD /generate_204 without ICMP ping.
     */
    fun runSingleProbe(
        index: Int,
        target: ProbeTarget,
        timeoutMs: Int = 4500
    ): ProbeResult {
        val label = if (target.path != null) "${target.host}${target.path}" else "${target.host}:${target.port}"
        var dnsMs: Long? = null
        var tcpMs: Long? = null
        var tlsMs: Long? = null
        var httpMs: Long? = null
        var httpCode: Int? = null
        var rawSocket: Socket? = null
        var sslSocket: SSLSocket? = null

        return try {
            val addr = if (target.isIpLiteral) {
                InetAddress.getByName(target.host)
            } else {
                val t0 = System.nanoTime()
                val resolved = InetAddress.getByName(target.host)
                dnsMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                resolved
            }

            rawSocket = Socket()
            val tTcp0 = System.nanoTime()
            rawSocket.connect(InetSocketAddress(addr, target.port), timeoutMs)
            tcpMs = ((System.nanoTime() - tTcp0) / 1_000_000L).coerceAtLeast(1L)
            rawSocket.soTimeout = timeoutMs

            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sslSocket = factory.createSocket(rawSocket, target.host, target.port, true) as SSLSocket
            sslSocket.soTimeout = timeoutMs
            if (!target.isIpLiteral) {
                val params: SSLParameters = sslSocket.sslParameters
                params.serverNames = listOf(SNIHostName(target.host))
                sslSocket.sslParameters = params
            }
            val tTls0 = System.nanoTime()
            sslSocket.startHandshake()
            tlsMs = ((System.nanoTime() - tTls0) / 1_000_000L).coerceAtLeast(1L)

            if (target.path != null) {
                val tHttp0 = System.nanoTime()
                val out = sslSocket.outputStream
                val req = "HEAD ${target.path} HTTP/1.1\r\nHost: ${target.host}\r\nUser-Agent: RadarWiFi/1.0\r\nConnection: close\r\n\r\n"
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()
                val reader = BufferedReader(InputStreamReader(sslSocket.inputStream, Charsets.US_ASCII))
                val statusLine = reader.readLine()
                httpMs = ((System.nanoTime() - tHttp0) / 1_000_000L).coerceAtLeast(1L)
                httpCode = parseHttpStatusCode(statusLine)
                if (httpCode == null || httpCode !in 200..399) {
                    return ProbeResult(
                        index = index,
                        target = label,
                        dnsMs = dnsMs,
                        tcpMs = tcpMs,
                        tlsMs = tlsMs,
                        httpMs = httpMs,
                        httpCode = httpCode,
                        success = false,
                        error = "HTTP inesperado (${statusLine ?: "sin respuesta"})"
                    )
                }
            }

            ProbeResult(
                index = index,
                target = label,
                dnsMs = dnsMs,
                tcpMs = tcpMs,
                tlsMs = tlsMs,
                httpMs = httpMs,
                httpCode = httpCode,
                success = true,
                error = null
            )
        } catch (e: Exception) {
            ProbeResult(
                index = index,
                target = label,
                dnsMs = dnsMs,
                tcpMs = tcpMs,
                tlsMs = tlsMs,
                httpMs = httpMs,
                httpCode = httpCode,
                success = false,
                error = e.javaClass.simpleName + (if (!e.message.isNullOrBlank()) ": ${e.message}" else "")
            )
        } finally {
            try { sslSocket?.close() } catch (_: Exception) {}
            try { rawSocket?.close() } catch (_: Exception) {}
        }
    }

    fun parseHttpStatusCode(statusLine: String?): Int? {
        if (statusLine.isNullOrBlank()) return null
        val parts = statusLine.trim().split(" ")
        if (parts.size < 2) return null
        return parts[1].toIntOrNull()
    }

    fun runFullDiagnostic(onProbeDone: (ProbeResult) -> Unit = {}): DiagnosticSummary {
        val results = mutableListOf<ProbeResult>()
        DEFAULT_TARGETS.forEachIndexed { idx, target ->
            val res = runSingleProbe(idx + 1, target)
            results.add(res)
            onProbeDone(res)
        }
        return summarizeProbes(results)
    }
}
