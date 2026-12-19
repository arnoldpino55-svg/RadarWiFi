package com.arnold.radarwifi

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.bottomnavigation.BottomNavigationView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var content: FrameLayout
    private lateinit var nav: BottomNavigationView
    private lateinit var wifiMonitor: WifiMonitor
    private lateinit var tonePlayer: RadarTonePlayer
    private lateinit var spotsFile: File
    private lateinit var checklistFile: File

    private val mainHandler = Handler(Looper.getMainLooper())
    private val diagExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var currentTab = TAB_RADAR
    private var liveState = LiveWifiState()
    private var scanStatus = ScanStatus()
    private var spots = mutableListOf<SpotMeasurement>()
    private var spotsStrongestFirst = true
    private var spotInputText = ""

    private var bandFilter: WifiBand? = null // null = Todas

    private var diagRunning = false
    private var diagProgressText = ""
    private var diagSummary: DiagnosticSummary? = null

    private var checklist = mutableListOf<ChecklistStep>()

    // Live view handles for Tab 1 so RSSI updates don't reset scroll or EditText focus
    private var radarDbmTv: TextView? = null
    private var radarQualityTv: TextView? = null
    private var radarAdviceTv: TextView? = null
    private var radarBar: ProgressBar? = null
    private var radarSsidTv: TextView? = null
    private var radarBandTv: TextView? = null
    private var radarChannelTv: TextView? = null
    private var radarSpeedTv: TextView? = null
    private var radarToneHintTv: TextView? = null

    // Cooldown ticker for Tab 2
    private var channelCooldownTv: TextView? = null
    private val cooldownTicker = object : Runnable {
        override fun run() {
            if (currentTab == TAB_CHANNELS) {
                updateChannelCooldownLabel()
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    companion object {
        private const val TAB_RADAR = 1
        private const val TAB_CHANNELS = 2
        private const val TAB_INTERNET = 3
        private const val TAB_PLAN = 4
        private const val REQ_PERMISSIONS = 101

        val BG = Color.parseColor("#0E0F13")
        val CARD = Color.parseColor("#1A1C23")
        val CARD2 = Color.parseColor("#242733")
        val ACCENT = Color.parseColor("#8AB4F8")
        val GREEN = Color.parseColor("#81C995")
        val YELLOW = Color.parseColor("#FDD663")
        val ORANGE = Color.parseColor("#FFB86B")
        val RED = Color.parseColor("#F28B82")
        val TEXT = Color.parseColor("#E8EAED")
        val MUTED = Color.parseColor("#9AA0A6")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        spotsFile = File(filesDir, "spots.json")
        checklistFile = File(filesDir, "checklist.json")
        spots = SpotStore.load(spotsFile).toMutableList()
        checklist = ChecklistStore.load(checklistFile).toMutableList()

        wifiMonitor = WifiMonitor(
            context = this,
            onLiveUpdate = { state ->
                liveState = state
                if (currentTab == TAB_RADAR) {
                    updateRadarLiveViews()
                }
            },
            onScanUpdate = { status ->
                scanStatus = status
                if (currentTab == TAB_CHANNELS) {
                    renderCurrentTab()
                }
            }
        )

        tonePlayer = RadarTonePlayer { liveState.rssi }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(8))
        }
        val titleTv = TextView(this).apply {
            text = "Radar Wi-Fi"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(TEXT)
        }
        val badgeTv = TextView(this).apply {
            text = "S20 FE"
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ACCENT)
            background = pillBg(CARD2, ACCENT)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        header.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(badgeTv)
        root.addView(header)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        nav = BottomNavigationView(this).apply {
            inflateMenu(R.menu.bottom_nav)
            setBackgroundColor(CARD)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            val colors = intArrayOf(ACCENT, MUTED)
            itemIconTintList = ColorStateList(states, colors)
            itemTextColor = ColorStateList(states, colors)
            labelVisibilityMode = BottomNavigationView.LABEL_VISIBILITY_LABELED
            setOnItemSelectedListener { item ->
                currentTab = when (item.itemId) {
                    R.id.nav_radar -> TAB_RADAR
                    R.id.nav_channels -> TAB_CHANNELS
                    R.id.nav_internet -> TAB_INTERNET
                    R.id.nav_plan -> TAB_PLAN
                    else -> TAB_RADAR
                }
                renderCurrentTab()
                true
            }
        }
        root.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        setContentView(root)
        renderCurrentTab()
    }

    override fun onResume() {
        super.onResume()
        wifiMonitor.start()
        tonePlayer.onResume()
        renderCurrentTab()
    }

    override fun onPause() {
        super.onPause()
        tonePlayer.onPause()
        wifiMonitor.stop()
        mainHandler.removeCallbacks(cooldownTicker)
    }

    override fun onDestroy() {
        super.onDestroy()
        tonePlayer.release()
        diagExecutor.shutdownNow()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            wifiMonitor.refreshInitialSnapshot()
            renderCurrentTab()
        }
    }

    private fun renderCurrentTab() {
        mainHandler.removeCallbacks(cooldownTicker)
        clearRadarHandles()
        channelCooldownTv = null
        content.removeAllViews()

        val view = when (currentTab) {
            TAB_RADAR -> buildRadarTab()
            TAB_CHANNELS -> buildChannelsTab()
            TAB_INTERNET -> buildInternetTab()
            TAB_PLAN -> buildPlanTab()
            else -> buildRadarTab()
        }
        content.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        if (currentTab == TAB_RADAR) {
            updateRadarLiveViews()
        } else if (currentTab == TAB_CHANNELS) {
            updateChannelCooldownLabel()
            mainHandler.postDelayed(cooldownTicker, 1000L)
        }
    }

    private fun clearRadarHandles() {
        radarDbmTv = null
        radarQualityTv = null
        radarAdviceTv = null
        radarBar = null
        radarSsidTv = null
        radarBandTv = null
        radarChannelTv = null
        radarSpeedTv = null
        radarToneHintTv = null
    }

    // ==================== TAB 1: RADAR ====================

    private fun buildRadarTab(): View {
        val scroll = ScrollView(this)
        val col = vCol(pad = 14)

        addPermissionOrLocationBannerIfNeeded(col)

        // Live signal gauge card
        val gaugeCard = card()
        val dbmRow = hRow(Gravity.CENTER_VERTICAL)
        val dbmTv = TextView(this).apply {
            textSize = 42f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(TEXT)
        }
        val qualityTv = TextView(this).apply {
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        dbmRow.addView(dbmTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dbmRow.addView(qualityTv)
        gaugeCard.addView(dbmRow)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(14)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        }
        gaugeCard.addView(bar)

        val adviceTv = mutedText("", 13f)
        gaugeCard.addView(adviceTv)

        val metaGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val row1 = hRow(Gravity.CENTER_VERTICAL)
        val ssidTv = metricBox("Red (SSID)", "—")
        val bandTv = metricBox("Banda", "—")
        row1.addView(ssidTv.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { rightMargin = dp(6) })
        row1.addView(bandTv.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val row2 = hRow(Gravity.CENTER_VERTICAL).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        val chTv = metricBox("Canal", "—")
        val spdTv = metricBox("Velocidad enlace", "—")
        row2.addView(chTv.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        row2.addView(spdTv.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        metaGrid.addView(row1)
        metaGrid.addView(row2)
        gaugeCard.addView(metaGrid)

        // Legend
        gaugeCard.addView(
            mutedText("Escala: Verde -50 a -65 · Amarilla -66 a -75 · Naranja -76 a -85 · Roja < -85 dBm", 11f).apply {
                setPadding(0, dp(10), 0, 0)
            }
        )
        col.addView(gaugeCard)

        radarDbmTv = dbmTv
        radarQualityTv = qualityTv
        radarAdviceTv = adviceTv
        radarBar = bar
        radarSsidTv = ssidTv.second
        radarBandTv = bandTv.second
        radarChannelTv = chTv.second
        radarSpeedTv = spdTv.second

        // Radar sound card
        val soundCard = card()
        val soundRow = hRow(Gravity.CENTER_VERTICAL)
        val soundLabelCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        soundLabelCol.addView(boldText("🔊 Sonido tipo radar", 15f))
        val toneHint = mutedText("Más rápido y agudo cuanto mejor llega el Wi-Fi", 12f)
        radarToneHintTv = toneHint
        soundLabelCol.addView(toneHint)

        val toneSwitch = Switch(this).apply {
            isChecked = tonePlayer.enabled
            setOnCheckedChangeListener { _, checked ->
                tonePlayer.setEnabled(checked)
                updateRadarLiveViews()
            }
        }
        soundRow.addView(soundLabelCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        soundRow.addView(toneSwitch)
        soundCard.addView(soundRow)
        col.addView(soundCard)

        // Save measurement by spot card
        val saveCard = card()
        saveCard.addView(boldText("📍 Guardar medición por lugar", 15f))
        saveCard.addView(mutedText("Guarda «Pegado al router» y luego tu cama o escritorio para comparar cuántos dB se pierden.", 12f).apply {
            setPadding(0, dp(2), 0, dp(8))
        })

        val input = EditText(this).apply {
            hint = "Ej: Cama, Escritorio, Pegado al router…"
            setText(spotInputText)
            setTextColor(TEXT)
            setHintTextColor(MUTED)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = roundedBg(CARD2, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val chipsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(8))
        }
        val chipsRow = hRow(Gravity.CENTER_VERTICAL)
        for (preset in SpotStore.PRESET_SPOTS) {
            val chip = TextView(this).apply {
                text = preset
                textSize = 12f
                setTextColor(ACCENT)
                background = pillBg(CARD2, ACCENT)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener {
                    input.setText(preset)
                    input.setSelection(preset.length)
                    spotInputText = preset
                }
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
        }
        chipsScroll.addView(chipsRow)
        saveCard.addView(chipsScroll)

        val saveRow = hRow(Gravity.CENTER_VERTICAL)
        val saveBtn = primaryBtn("Guardar punto") {
            val name = input.text.toString().trim()
            if (name.isEmpty()) {
                toast("Escribe o toca un lugar primero")
                return@primaryBtn
            }
            if (!liveState.connected || liveState.rssi <= WifiMath.INVALID_RSSI) {
                toast("Conéctate a una red Wi-Fi para guardar su dBm")
                return@primaryBtn
            }
            val item = SpotMeasurement(
                spotName = name,
                ssid = liveState.ssid,
                rssi = liveState.rssi,
                band = liveState.band.label,
                channel = liveState.channel,
                linkSpeedMbps = liveState.linkSpeedMbps,
                timestampMs = System.currentTimeMillis()
            )
            spots.add(0, item)
            SpotStore.save(spotsFile, spots)
            spotInputText = ""
            toast("Guardado: $name (${item.rssi} dBm)")
            renderCurrentTab()
        }
        saveRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        saveRow.addView(saveBtn)
        saveCard.addView(saveRow)
        col.addView(saveCard)

        // Saved spots comparison list
        val listCard = card()
        val listHeader = hRow(Gravity.CENTER_VERTICAL)
        listHeader.addView(boldText("Puntos guardados (${spots.size})", 15f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (spots.isNotEmpty()) {
            val sortBtn = secondaryBtn(if (spotsStrongestFirst) "Orden: Más fuerte" else "Orden: Recientes") {
                spotsStrongestFirst = !spotsStrongestFirst
                renderCurrentTab()
            }
            listHeader.addView(sortBtn)
        }
        listCard.addView(listHeader)

        if (spots.isEmpty()) {
            listCard.addView(mutedText("Todavía no guardas mediciones. Empieza guardando «Pegado al router» y luego tu pieza.", 13f).apply {
                setPadding(0, dp(8), 0, dp(4))
            })
        } else {
            val sorted = SpotStore.sortSpots(spots, spotsStrongestFirst)
            val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
            for (m in sorted) {
                val q = WifiMath.classifySignal(m.rssi)
                val qColor = Color.parseColor(q.colorHex)
                val delta = SpotStore.routerDelta(m, spots)

                val itemBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(CARD2, 10)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    }
                }
                val top = hRow(Gravity.CENTER_VERTICAL)
                top.addView(boldText(m.spotName, 14f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                top.addView(TextView(this).apply {
                    text = "${m.rssi} dBm"
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(qColor)
                    setPadding(0, 0, dp(10), 0)
                })
                top.addView(TextView(this).apply {
                    text = "✕"
                    textSize = 15f
                    setTextColor(MUTED)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    setOnClickListener {
                        spots.removeAll { it.id == m.id }
                        SpotStore.save(spotsFile, spots)
                        renderCurrentTab()
                    }
                })
                itemBox.addView(top)

                val chTxt = if (m.channel > 0) "Canal ${m.channel}" else "Canal —"
                val spdTxt = if (m.linkSpeedMbps > 0) "${m.linkSpeedMbps} Mbps" else "— Mbps"
                itemBox.addView(mutedText("${m.ssid} · ${m.band} · $chTxt · $spdTxt", 12f).apply {
                    setPadding(0, dp(3), 0, 0)
                })

                val bottom = hRow(Gravity.CENTER_VERTICAL).apply { setPadding(0, dp(3), 0, 0) }
                val deltaText = when {
                    SpotStore.isRouterSpot(m.spotName) -> "Referencia router"
                    delta != null -> {
                        val sign = if (delta > 0) "+" else ""
                        "$sign$delta dB vs. router"
                    }
                    else -> q.label
                }
                bottom.addView(TextView(this).apply {
                    text = deltaText
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (delta != null && delta <= -20) ORANGE else ACCENT)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                bottom.addView(mutedText(fmt.format(Date(m.timestampMs)), 11f))
                itemBox.addView(bottom)

                listCard.addView(itemBox)
            }

            val clearBtn = dangerBtn("Borrar todas las mediciones") {
                AlertDialog.Builder(this)
                    .setTitle("Borrar mediciones")
                    .setMessage("¿Eliminar los ${spots.size} puntos guardados?")
                    .setPositiveButton("Borrar") { _, _ ->
                        spots.clear()
                        SpotStore.save(spotsFile, spots)
                        renderCurrentTab()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
            }
            listCard.addView(clearBtn)
        }
        col.addView(listCard)

        scroll.addView(col)
        return scroll
    }

    private fun updateRadarLiveViews() {
        val dbmTv = radarDbmTv ?: return
        val q = WifiMath.classifySignal(liveState.rssi)
        val qColor = Color.parseColor(q.colorHex)

        dbmTv.text = if (liveState.connected && liveState.rssi > WifiMath.INVALID_RSSI) {
            "${liveState.rssi} dBm"
        } else {
            "— dBm"
        }
        dbmTv.setTextColor(qColor)

        radarQualityTv?.apply {
            text = q.label
            setTextColor(qColor)
            background = pillBg(CARD2, qColor)
        }
        radarAdviceTv?.text = q.advice

        radarBar?.apply {
            progress = WifiMath.rssiToPercent(liveState.rssi)
            progressTintList = ColorStateList.valueOf(qColor)
            progressBackgroundTintList = ColorStateList.valueOf(CARD2)
        }

        radarSsidTv?.text = if (liveState.connected) liveState.ssid else "Sin Wi-Fi"
        radarBandTv?.text = if (liveState.connected) liveState.band.label else "—"
        radarChannelTv?.text = if (liveState.connected && liveState.channel > 0) {
            val dfs = if (WifiMath.isDfsChannel(liveState.band, liveState.channel)) " (DFS)" else ""
            "Canal ${liveState.channel}$dfs"
        } else {
            "—"
        }
        radarSpeedTv?.text = if (liveState.connected && liveState.linkSpeedMbps > 0) {
            "${liveState.linkSpeedMbps} Mbps"
        } else {
            "—"
        }

        radarToneHintTv?.text = if (tonePlayer.enabled) {
            val spec = WifiMath.radarToneForRssi(liveState.rssi)
            "Activo: pitido cada ${spec.intervalMs} ms (${spec.freqHz} Hz) sin forzar escaneos"
        } else {
            "Apagado · Más rápido y agudo cuanto mejor llega el Wi-Fi"
        }
    }

    // ==================== TAB 2: CANALES ====================

    private fun buildChannelsTab(): View {
        val scroll = ScrollView(this)
        val col = vCol(pad = 14)

        addPermissionOrLocationBannerIfNeeded(col)

        // Scan control card
        val ctrlCard = card()
        val scanRow = hRow(Gravity.CENTER_VERTICAL)
        val scanBtn = primaryBtn(if (scanStatus.scanning) "Escaneando…" else "📡 Escanear ahora") {
            wifiMonitor.requestManualScan()
            updateChannelCooldownLabel()
        }.apply {
            isEnabled = !scanStatus.scanning
        }
        scanRow.addView(scanBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val cooldownTv = mutedText("", 12f).apply {
            setPadding(dp(12), 0, 0, 0)
        }
        channelCooldownTv = cooldownTv
        scanRow.addView(cooldownTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        ctrlCard.addView(scanRow)

        val statusColor = if (scanStatus.throttled) YELLOW else MUTED
        ctrlCard.addView(TextView(this).apply {
            text = scanStatus.message
            textSize = 12f
            setTextColor(statusColor)
            setPadding(0, dp(8), 0, 0)
        })
        if (scanStatus.lastUpdatedMs > 0L) {
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            ctrlCard.addView(mutedText("Último escaneo válido: ${fmt.format(Date(scanStatus.lastUpdatedMs))}", 11f).apply {
                setPadding(0, dp(2), 0, 0)
            })
        }
        col.addView(ctrlCard)

        // Band filter chips
        val filterRow = hRow(Gravity.CENTER_VERTICAL).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        val filters = listOf<Pair<String, WifiBand?>>(
            "Todas (${scanStatus.networks.size})" to null,
            "2,4 GHz (${scanStatus.networks.count { it.band == WifiBand.BAND_24 }})" to WifiBand.BAND_24,
            "5 GHz (${scanStatus.networks.count { it.band == WifiBand.BAND_5 }})" to WifiBand.BAND_5
        )
        for ((label, band) in filters) {
            val active = bandFilter == band
            val chip = TextView(this).apply {
                text = label
                textSize = 12f
                setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) BG else TEXT)
                background = pillBg(if (active) ACCENT else CARD, if (active) ACCENT else CARD2)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener {
                    bandFilter = band
                    renderCurrentTab()
                }
            }
            filterRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(8)
            })
        }
        col.addView(filterRow)

        // Recommended channel card
        val recCard = card()
        recCard.addView(boldText("⭐ Canal recomendado", 15f))
        val rec24 = ChannelAnalyzer.recommend24Ghz(scanStatus.networks)
        val rec5 = ChannelAnalyzer.recommend5Ghz(scanStatus.networks)

        if (bandFilter == null || bandFilter == WifiBand.BAND_24) {
            recCard.addView(buildRecommendationBlock("2,4 GHz (canales 1, 6, 11)", rec24))
        }
        if (bandFilter == null || bandFilter == WifiBand.BAND_5) {
            recCard.addView(buildRecommendationBlock("5 GHz sin DFS (36, 40, 44, 48)", rec5))
        }
        col.addView(recCard)

        // Nearby networks list
        val filtered = when (bandFilter) {
            WifiBand.BAND_24 -> scanStatus.networks.filter { it.band == WifiBand.BAND_24 }
            WifiBand.BAND_5 -> scanStatus.networks.filter { it.band == WifiBand.BAND_5 }
            else -> scanStatus.networks
        }

        val netsCard = card()
        netsCard.addView(boldText("Redes cercanas (${filtered.size})", 15f))
        if (filtered.isEmpty()) {
            netsCard.addView(mutedText("No hay redes para mostrar en este filtro. Pulsa «Escanear ahora» (con Ubicación activada).", 13f).apply {
                setPadding(0, dp(8), 0, dp(4))
            })
        } else {
            for (n in filtered) {
                val q = WifiMath.classifySignal(n.rssi)
                val qColor = Color.parseColor(q.colorHex)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(CARD2, 10)
                    setPadding(dp(12), dp(9), dp(12), dp(9))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(7)
                    }
                }
                val top = hRow(Gravity.CENTER_VERTICAL)
                top.addView(boldText(n.ssid, 14f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                top.addView(TextView(this).apply {
                    text = "● ${n.rssi} dBm"
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(qColor)
                })
                row.addView(top)

                val dfsTag = if (n.isDfs) " · ⚠ DFS" else ""
                row.addView(mutedText("${n.band.label} · Canal ${n.channel}$dfsTag · ${WifiMath.channelWidthLabel(n.channelWidthMhz)} · ${n.security}", 12f).apply {
                    setPadding(0, dp(3), 0, 0)
                })
                netsCard.addView(row)
            }
        }
        col.addView(netsCard)

        scroll.addView(col)
        return scroll
    }

    private fun buildRecommendationBlock(title: String, rec: ChannelRecommendation): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(CARD2, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        val top = hRow(Gravity.CENTER_VERTICAL)
        top.addView(boldText(title, 13f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(this).apply {
            text = "Mejor: Canal ${rec.bestChannel}"
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(GREEN)
            background = pillBg(CARD, GREEN)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        box.addView(top)
        box.addView(mutedText(rec.reason, 12f).apply { setPadding(0, dp(4), 0, dp(6)) })

        val chips = hRow(Gravity.CENTER_VERTICAL)
        for (st in rec.stats) {
            val isBest = st.channel == rec.bestChannel
            val tv = TextView(this).apply {
                text = "Ch ${st.channel}: ${st.apCount} APs"
                textSize = 11f
                setTextColor(if (isBest) GREEN else MUTED)
                background = pillBg(CARD, if (isBest) GREEN else CARD2)
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
            chips.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                rightMargin = dp(6)
            })
        }
        box.addView(chips)
        return box
    }

    private fun updateChannelCooldownLabel() {
        val tv = channelCooldownTv ?: return
        val now = System.currentTimeMillis()
        val rem = wifiMonitor.throttleTracker.scansRemaining(now)
        val waitMs = wifiMonitor.throttleTracker.nextSlotWaitMs(now)
        tv.text = if (rem > 0) {
            "Límite Android: $rem/4 escaneos disponibles (ventana 2 min)"
        } else {
            val sec = ((waitMs + 999L) / 1000L).coerceAtLeast(1L)
            "En enfriamiento: próximo cupo en ~${sec}s"
        }
    }

    // ==================== TAB 3: INTERNET ====================

    private fun buildInternetTab(): View {
        val scroll = ScrollView(this)
        val col = vCol(pad = 14)

        val ctrlCard = card()
        ctrlCard.addView(boldText("🌐 Diagnóstico real de internet (DNS / TCP / TLS)", 15f))
        ctrlCard.addView(
            mutedText(
                "Ejecuta 5 sondas reales a connectivitycheck.gstatic.com (HTTPS 204) y 1.1.1.1:443 sin usar ping ICMP (que muchos routers bloquean).",
                12f
            ).apply { setPadding(0, dp(4), 0, dp(10)) }
        )

        val runBtn = primaryBtn(if (diagRunning) "Probando conexión…" else "▶ Probar conexión (5 sondas)") {
            startInternetDiagnostic()
        }.apply {
            isEnabled = !diagRunning
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        ctrlCard.addView(runBtn)

        if (diagProgressText.isNotBlank()) {
            ctrlCard.addView(mutedText(diagProgressText, 12f).apply { setPadding(0, dp(8), 0, 0) })
        }
        col.addView(ctrlCard)

        val summary = diagSummary
        if (summary != null) {
            // Verdict card
            val vColor = Color.parseColor(summary.verdict.colorHex)
            val verdictCard = card()
            verdictCard.addView(TextView(this).apply {
                text = summary.verdict.title
                textSize = 17f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(vColor)
            })
            verdictCard.addView(mutedText(summary.verdict.detail, 13f).apply { setPadding(0, dp(4), 0, dp(10)) })

            // Handshake breakdown rows
            fun fmtMs(v: Int?): String = if (v != null) "$v ms" else "—"
            val r1 = hRow(Gravity.CENTER_VERTICAL)
            r1.addView(metricBox("Resolución DNS", fmtMs(summary.avgDnsMs)).first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
            r1.addView(metricBox("Handshake TCP", fmtMs(summary.avgTcpMs)).first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            verdictCard.addView(r1)

            val r2 = hRow(Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
            }
            r2.addView(metricBox("Handshake TLS", fmtMs(summary.avgTlsMs)).first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
            r2.addView(metricBox("HTTP 204", fmtMs(summary.avgHttpMs)).first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            verdictCard.addView(r2)

            val minMax = if (summary.minTotalMs != null && summary.maxTotalMs != null) {
                "${summary.minTotalMs}–${summary.maxTotalMs} ms"
            } else "—"
            val r3 = hRow(Gravity.CENTER_VERTICAL).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
            }
            r3.addView(metricBox("Total prom. / mín–máx", "${fmtMs(summary.avgTotalMs)} ($minMax)").first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f).apply { rightMargin = dp(6) })
            r3.addView(metricBox("Jitter", fmtMs(summary.jitterMs)).first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f).apply { rightMargin = dp(6) })
            r3.addView(metricBox("Pérdidas", "${summary.lossPercent}%").first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f))
            verdictCard.addView(r3)

            col.addView(verdictCard)

            // Individual probe details
            val probesCard = card()
            probesCard.addView(boldText("Detalle por sonda (${summary.successCount}/${summary.totalCount} exitosas)", 14f))
            for (p in summary.probes) {
                val pBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedBg(CARD2, 10)
                    setPadding(dp(11), dp(8), dp(11), dp(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(7)
                    }
                }
                val top = hRow(Gravity.CENTER_VERTICAL)
                top.addView(boldText("#${p.index} · ${p.target}", 12f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                top.addView(TextView(this).apply {
                    text = if (p.success) "OK (${p.totalMs} ms)" else "FALLÓ"
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (p.success) GREEN else RED)
                })
                pBox.addView(top)

                if (p.success) {
                    val parts = mutableListOf<String>()
                    if (p.dnsMs != null) parts.add("DNS ${p.dnsMs}ms")
                    if (p.tcpMs != null) parts.add("TCP ${p.tcpMs}ms")
                    if (p.tlsMs != null) parts.add("TLS ${p.tlsMs}ms")
                    if (p.httpMs != null) parts.add("HTTP ${p.httpCode ?: ""} ${p.httpMs}ms".trim())
                    pBox.addView(mutedText(parts.joinToString(" · "), 11f).apply { setPadding(0, dp(3), 0, 0) })
                } else {
                    pBox.addView(TextView(this).apply {
                        text = p.error ?: "Error de conexión"
                        textSize = 11f
                        setTextColor(RED)
                        setPadding(0, dp(3), 0, 0)
                    })
                }
                probesCard.addView(pBox)
            }
            col.addView(probesCard)
        }

        scroll.addView(col)
        return scroll
    }

    private fun startInternetDiagnostic() {
        if (diagRunning) return
        diagRunning = true
        diagProgressText = "Ejecutando sonda 1 de 5…"
        diagSummary = null
        renderCurrentTab()

        diagExecutor.execute {
            val partial = mutableListOf<ProbeResult>()
            val summary = InternetDiagnostics.runFullDiagnostic { probe ->
                partial.add(probe)
                val nextNum = (partial.size + 1).coerceAtMost(InternetDiagnostics.DEFAULT_TARGETS.size)
                mainHandler.post {
                    diagProgressText = if (partial.size < InternetDiagnostics.DEFAULT_TARGETS.size) {
                        "Sonda ${partial.size}/5 lista · ejecutando sonda $nextNum de 5…"
                    } else {
                        "Prueba finalizada."
                    }
                    if (currentTab == TAB_INTERNET) renderCurrentTab()
                }
            }
            mainHandler.post {
                diagRunning = false
                diagSummary = summary
                diagProgressText = "Última prueba: ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())}"
                if (currentTab == TAB_INTERNET) renderCurrentTab()
            }
        }
    }

    // ==================== TAB 4: PLAN S20 FE ====================

    private fun buildPlanTab(): View {
        val scroll = ScrollView(this)
        val col = vCol(pad = 14)

        // Safe Samsung / Android Settings shortcuts
        val shortcutsCard = card()
        shortcutsCard.addView(boldText("⚡ Atajos rápidos a Ajustes (S20 FE)", 15f))
        shortcutsCard.addView(mutedText("Usa solo accesos oficiales de Android verificados para que nunca se cierre la app.", 12f).apply {
            setPadding(0, dp(2), 0, dp(8))
        })

        val shortcuts = listOf(
            "📶 Ajustes de Wi-Fi" to Intent(Settings.ACTION_WIFI_SETTINGS),
            "📡 Conexiones / Red" to Intent(Settings.ACTION_WIRELESS_SETTINGS),
            "📍 Ubicación (GPS)" to Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS),
            "🔋 Optimización de batería" to Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            "⚙ Permisos de Radar Wi-Fi" to Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
        )
        for ((label, intent) in shortcuts) {
            val btn = secondaryBtn(label) {
                openSettingSafely(intent, label)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(6)
                }
            }
            shortcutsCard.addView(btn)
        }
        col.addView(shortcutsCard)

        // Progress card
        val doneCount = checklist.count { it.done }
        val totalCount = checklist.size
        val progCard = card()
        val progHeader = hRow(Gravity.CENTER_VERTICAL)
        progHeader.addView(boldText("Checklist Plan S20 FE ($doneCount/$totalCount)", 15f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        progHeader.addView(secondaryBtn("Reiniciar") {
            AlertDialog.Builder(this)
                .setTitle("Reiniciar checklist")
                .setMessage("¿Desmarcar todos los pasos del Plan S20 FE?")
                .setPositiveButton("Reiniciar") { _, _ ->
                    checklist = ChecklistStore.defaultSteps().toMutableList()
                    ChecklistStore.save(checklistFile, checklist)
                    renderCurrentTab()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        })
        progCard.addView(progHeader)

        val progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = totalCount.coerceAtLeast(1)
            progress = doneCount
            progressTintList = ColorStateList.valueOf(GREEN)
            progressBackgroundTintList = ColorStateList.valueOf(CARD2)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10)).apply {
                topMargin = dp(8)
            }
        }
        progCard.addView(progBar)
        col.addView(progCard)

        // Grouped steps
        val sections = checklist.groupBy { it.section }
        for ((sectionTitle, steps) in sections) {
            val secCard = card()
            secCard.addView(TextView(this).apply {
                text = sectionTitle
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ACCENT)
                setPadding(0, 0, 0, dp(6))
            })
            for (step in steps) {
                val itemRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(0, dp(6), 0, dp(6))
                }
                val cb = CheckBox(this).apply {
                    isChecked = step.done
                    buttonTintList = ColorStateList.valueOf(ACCENT)
                    setOnCheckedChangeListener { _, checked ->
                        val idx = checklist.indexOfFirst { it.id == step.id }
                        if (idx >= 0) {
                            checklist[idx] = checklist[idx].copy(done = checked)
                            ChecklistStore.save(checklistFile, checklist)
                            renderCurrentTab()
                        }
                    }
                }
                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(4), 0, 0, 0)
                }
                textCol.addView(TextView(this).apply {
                    text = step.title
                    textSize = 13.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(if (step.done) MUTED else TEXT)
                })
                textCol.addView(mutedText(step.detail, 12f).apply { setPadding(0, dp(2), 0, 0) })

                itemRow.addView(cb)
                itemRow.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                secCard.addView(itemRow)
            }
            col.addView(secCard)
        }

        scroll.addView(col)
        return scroll
    }

    // ==================== BANNERS & SAFE INTENTS ====================

    private fun addPermissionOrLocationBannerIfNeeded(parent: LinearLayout) {
        val hasPerms = wifiMonitor.hasAllPermissions()
        val locOn = wifiMonitor.isLocationEnabled()
        if (hasPerms && locOn) return

        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg(Color.parseColor("#2B2318"), YELLOW)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        val msg = when {
            !hasPerms && !locOn -> "Faltan permisos de Ubicación / Wi-Fi cercano y la Ubicación (GPS) está apagada. Sin eso, Android muestra <unknown ssid> y escaneos vacíos."
            !hasPerms -> "Faltan permisos de Ubicación / Dispositivos Wi-Fi cercanos para leer el nombre de la red (SSID) y escanear canales."
            else -> "La Ubicación (GPS) del teléfono está apagada. En Android 13 es obligatoria para leer el SSID y listar redes cercanas."
        }
        banner.addView(TextView(this).apply {
            text = "⚠ $msg"
            textSize = 12.5f
            setTextColor(YELLOW)
        })
        val actions = hRow(Gravity.CENTER_VERTICAL).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        if (!hasPerms) {
            actions.addView(primaryBtn("Dar permisos") {
                requestPermissions(wifiMonitor.requiredPermissions(), REQ_PERMISSIONS)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        if (!locOn) {
            actions.addView(secondaryBtn("Activar Ubicación") {
                openSettingSafely(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS), "Ubicación")
            })
        }
        banner.addView(actions)
        parent.addView(banner)
    }

    private fun openSettingSafely(intent: Intent, label: String) {
        try {
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
            } else {
                toast("Tu equipo no tiene acceso directo para «$label»")
            }
        } catch (_: Exception) {
            toast("No se pudo abrir «$label» desde este dispositivo")
        }
    }

    // ==================== UI HELPERS ====================

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun vCol(pad: Int = 0): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (pad > 0) setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
    }

    private fun hRow(grav: Int = Gravity.START): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = grav
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(CARD, 14)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        }
    }

    private fun metricBox(label: String, value: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(CARD2, 10)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        box.addView(mutedText(label, 11f))
        val valTv = boldText(value, 14f).apply { setPadding(0, dp(2), 0, 0) }
        box.addView(valTv)
        return box to valTv
    }

    private fun boldText(t: String, sp: Float): TextView = TextView(this).apply {
        text = t
        textSize = sp
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(TEXT)
    }

    private fun mutedText(t: String, sp: Float): TextView = TextView(this).apply {
        text = t
        textSize = sp
        setTextColor(MUTED)
    }

    private fun primaryBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(BG)
        background = roundedBg(ACCENT, 10)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        minHeight = 0
        minimumHeight = 0
        setOnClickListener { onClick() }
    }

    private fun secondaryBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(TEXT)
        background = roundedBg(CARD2, 10)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        minHeight = 0
        minimumHeight = 0
        setOnClickListener { onClick() }
    }

    private fun dangerBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(RED)
        background = pillBg(CARD2, RED)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        minHeight = 0
        minimumHeight = 0
        setOnClickListener { onClick() }
    }

    private fun roundedBg(fill: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun pillBg(fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
