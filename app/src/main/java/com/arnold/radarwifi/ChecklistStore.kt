package com.arnold.radarwifi

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ChecklistStep(
    val id: String,
    val section: String,
    val title: String,
    val detail: String,
    val done: Boolean = false
)

object ChecklistStore {
    fun defaultSteps(): List<ChecklistStep> = listOf(
        ChecklistStep("p0_1", "Paso 0 · Diagnóstico rápido", "Medir señal pegado al router y en tu pieza", "Usa la pestaña Radar y guarda «Pegado al router» y tu punto habitual para ver cuántos dB se pierden."),
        ChecklistStep("p0_2", "Paso 0 · Diagnóstico rápido", "Comparar con otro celular en los mismos lugares", "Si otro celular capta igual de mal lejos y bien cerca, es distancia; si el S20 FE falla pegado al router, revisa Paso 2."),
        ChecklistStep("p0_3", "Paso 0 · Diagnóstico rápido", "Probar sin funda (si es gruesa, metálica o con imán)", "Algunas fundas atenúan varios dB cuando la señal ya está al límite."),
        ChecklistStep("p0_4", "Paso 0 · Diagnóstico rápido", "Reiniciar router y celular (o Modo avión 15–20 s)", "Descarta bloqueos temporales del chip Wi-Fi o del router."),

        ChecklistStep("p1_1", "Paso 1 · Intelligent Wi-Fi y Batería (S20 FE)", "Desactivar «Cambiar a datos móviles»", "Ajustes → Conexiones → Wi-Fi → ⋮ → Intelligent Wi-Fi. Evita que abandone una red débil."),
        ChecklistStep("p1_2", "Paso 1 · Intelligent Wi-Fi y Batería (S20 FE)", "Desactivar «Cambiar a mejores redes Wi-Fi»", "En el mismo menú de Intelligent Wi-Fi. Evita que oculte o suelte tu red cuando baja la señal."),
        ChecklistStep("p1_3", "Paso 1 · Intelligent Wi-Fi y Batería (S20 FE)", "Desactivar «Modo de ahorro de energía Wi-Fi»", "En Intelligent Wi-Fi. Reduce cortes al impedir que el Wi-Fi entre en bajo consumo."),
        ChecklistStep("p1_4", "Paso 1 · Intelligent Wi-Fi y Batería (S20 FE)", "Desactivar Ahorro de energía y Ahorro de datos", "Cuidado del dispositivo → Batería (apaga Ahorro de energía mientras pruebas) y Uso de datos → Ahorro de datos."),
        ChecklistStep("p1_5", "Paso 1 · Intelligent Wi-Fi y Batería (S20 FE)", "Olvidar la red Wi-Fi y volver a conectarte", "Mantén pulsada tu red en Ajustes Wi-Fi → Olvidar red → vuelve a ingresar la contraseña."),

        ChecklistStep("p2_1", "Paso 2 · Restablecer y descartar apps", "Restablecer ajustes de red (anota tus claves antes)", "Ajustes → Administración general → Restablecer → Restablecer ajustes de red. No borra fotos ni apps."),
        ChecklistStep("p2_2", "Paso 2 · Restablecer y descartar apps", "Revisar Actualización de software del sistema", "Ajustes → Actualización de software → Descargar e instalar."),
        ChecklistStep("p2_3", "Paso 2 · Restablecer y descartar apps", "Probar en Modo seguro (descartar VPN o limpiadores)", "Mantén pulsado Encendido → mantén pulsado Apagar → Modo seguro. Si allí funciona bien, una app interfiere."),
        ChecklistStep("p2_4", "Paso 2 · Restablecer y descartar apps", "Diagnóstico oficial en Samsung Members", "Abre Samsung Members → Asistencia → Diagnóstico del teléfono → Wi-Fi."),

        ChecklistStep("p3_1", "Paso 3 · Router (2,4 GHz y canales)", "Conectar el S20 FE a la banda 2,4 GHz", "2,4 GHz atraviesa mejor paredes que 5 GHz. Si tienen el mismo nombre, sepáralas (desactiva band steering)."),
        ChecklistStep("p3_2", "Paso 3 · Router (2,4 GHz y canales)", "En 2,4 GHz usar canal 1, 6 u 11 (ancho 20 MHz)", "Mira la pestaña Canales para elegir el menos saturado por vecinos."),
        ChecklistStep("p3_3", "Paso 3 · Router (2,4 GHz y canales)", "En 5 GHz usar canal 36, 40, 44 o 48 (sin DFS)", "Evita canales DFS (52–144), donde el router puede cambiar de canal y hacer desaparecer la red."),
        ChecklistStep("p3_4", "Paso 3 · Router (2,4 GHz y canales)", "Ubicar el router en alto y despejado", "Fuera de muebles, lejos del suelo, microondas, espejos, metal y paredes gruesas."),

        ChecklistStep("p4_1", "Paso 4 · Si sigue bajo -75 dBm: acercar señal", "Evaluar cable + router viejo o repetidor bien ubicado", "Si sigue bajo -75 dBm, ningún ajuste crea señal: usa cable de red + router viejo como AP, o un repetidor puesto donde aún lleguen -60 a -65 dBm.")
    )

    fun toJson(steps: List<ChecklistStep>): String {
        val doneIds = JSONArray()
        steps.filter { it.done }.forEach { doneIds.put(it.id) }
        return JSONObject().put("version", 1).put("doneIds", doneIds).toString()
    }

    fun fromJson(raw: String): List<ChecklistStep> {
        val doneSet = mutableSetOf<String>()
        try {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("doneIds")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i, "")
                    if (id.isNotBlank()) doneSet.add(id)
                }
            }
        } catch (_: Exception) {
            // Ignore malformed file and return unchecked defaults
        }
        return defaultSteps().map { it.copy(done = doneSet.contains(it.id)) }
    }

    fun load(file: File): List<ChecklistStep> {
        if (!file.exists()) return defaultSteps()
        return fromJson(file.readText())
    }

    fun save(file: File, steps: List<ChecklistStep>) {
        file.parentFile?.mkdirs()
        file.writeText(toJson(steps))
    }
}
