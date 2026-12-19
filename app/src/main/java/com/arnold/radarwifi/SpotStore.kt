package com.arnold.radarwifi

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class SpotMeasurement(
    val id: String = UUID.randomUUID().toString(),
    val spotName: String,
    val ssid: String,
    val rssi: Int,
    val band: String,
    val channel: Int,
    val linkSpeedMbps: Int,
    val timestampMs: Long
)

object SpotStore {
    val PRESET_SPOTS = listOf("Pegado al router", "Cama", "Escritorio", "Puerta", "Living")

    fun toJson(items: List<SpotMeasurement>): String {
        val arr = JSONArray()
        for (it in items) {
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("spotName", it.spotName)
                    put("ssid", it.ssid)
                    put("rssi", it.rssi)
                    put("band", it.band)
                    put("channel", it.channel)
                    put("linkSpeedMbps", it.linkSpeedMbps)
                    put("timestampMs", it.timestampMs)
                }
            )
        }
        return JSONObject().put("version", 1).put("spots", arr).toString()
    }

    fun fromJson(raw: String): List<SpotMeasurement> {
        return try {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("spots") ?: return emptyList()
            val out = mutableListOf<SpotMeasurement>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("spotName", "").trim()
                if (name.isEmpty()) continue
                out.add(
                    SpotMeasurement(
                        id = o.optString("id", UUID.randomUUID().toString()).ifBlank { UUID.randomUUID().toString() },
                        spotName = name,
                        ssid = o.optString("ssid", "—"),
                        rssi = o.optInt("rssi", WifiMath.INVALID_RSSI),
                        band = o.optString("band", "—"),
                        channel = o.optInt("channel", 0),
                        linkSpeedMbps = o.optInt("linkSpeedMbps", 0),
                        timestampMs = o.optLong("timestampMs", 0L)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun load(file: File): List<SpotMeasurement> {
        if (!file.exists()) return emptyList()
        return fromJson(file.readText())
    }

    fun save(file: File, items: List<SpotMeasurement>) {
        file.parentFile?.mkdirs()
        file.writeText(toJson(items))
    }

    fun isRouterSpot(name: String): Boolean {
        val n = name.trim().lowercase()
        return n == "pegado al router" || n.contains("router")
    }

    /**
     * Returns dBm difference relative to the most recent "Pegado al router" measurement.
     * Negative value means weaker than next to the router (e.g., -20 dB).
     */
    fun routerDelta(item: SpotMeasurement, allItems: List<SpotMeasurement>): Int? {
        if (isRouterSpot(item.spotName)) return null
        val routerRef = allItems
            .filter { isRouterSpot(it.spotName) && it.rssi > WifiMath.INVALID_RSSI }
            .maxByOrNull { it.timestampMs }
            ?: return null
        if (item.rssi <= WifiMath.INVALID_RSSI) return null
        return item.rssi - routerRef.rssi
    }

    fun sortSpots(items: List<SpotMeasurement>, strongestFirst: Boolean): List<SpotMeasurement> {
        return if (strongestFirst) {
            items.sortedWith(compareByDescending<SpotMeasurement> { it.rssi }.thenByDescending { it.timestampMs })
        } else {
            items.sortedByDescending { it.timestampMs }
        }
    }
}
