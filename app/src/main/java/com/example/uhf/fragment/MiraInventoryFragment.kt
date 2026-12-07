package com.example.uhf.fragment

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import com.example.uhf.MiraRfid.MiraIRFIDReader
import com.example.uhf.MiraRfid.RFIDManager
import com.example.uhf.R
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.api.MiraApiClient
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.model.InventoryItem
import com.example.uhf.utils.RFIDCodeUtils
import com.example.uhf.utils.SoundManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class AuditTagStatus {
    MATCHED,
    UNCATALOGUED,
    MISSING
}

enum class AuditFilterTab {
    ALL,
    MATCHED,
    UNCATALOGUED,
    MISSING
}

data class JewelryAuditRow(
    val epc: String,
    val title: String,
    val karat: String,
    val weight: Double,
    val readCount: Int,
    val rssi: Int,
    val lastSeen: String,
    val status: AuditTagStatus
)

data class JewelryAuditUiState(
    val branchName: String = "الفرع الرئيسي - صنعاء",
    val branchId: Int = 0,
    val isConnected: Boolean = false,
    val isScanning: Boolean = false,
    val isLoadingCatalog: Boolean = false,
    val powerDbm: Float = 27f,
    val allowDuplicates: Boolean = true,
    val soundEnabled: Boolean = true,
    val activeTab: AuditFilterTab = AuditFilterTab.ALL,
    val searchQuery: String = "",
    val expectedCount: Int = 0,
    val matchedCount: Int = 0,
    val uncataloguedCount: Int = 0,
    val missingCount: Int = 0,
    val totalTagReads: Int = 0,
    val scannedWeightGrams: Double = 0.0,
    val readsPerSecond: Int = 0,
    val elapsedSeconds: Long = 0L,
    val messageText: String? = null,
    val isMessageError: Boolean = false,
    val rows: List<JewelryAuditRow> = emptyList()
)

class MiraInventoryFragment : Fragment() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val fragmentScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val catalogByEpc = ConcurrentHashMap<String, InventoryItem>()
    private val rowsMap = ConcurrentHashMap<String, JewelryAuditRow>()
    private val lastReadMsMap = ConcurrentHashMap<String, Long>()

    private val uiState = mutableStateOf(JewelryAuditUiState())
    private var scanningActive = false
    private var sessionStartMs = 0L
    private var elapsedAccumulatedMs = 0L
    private var readsThisSecond = 0

    private var rfidManager: RFIDManager? = null
    private var apiClient: MiraApiClient? = null
    private var branchesManager: MiraBranchesManager? = null
    private var soundManager: SoundManager? = null

    private val readerListener = object : MiraIRFIDReader.OnTagReadListener {
        override fun onTagRead(rawEpc: String?, rssi: Int) {
            if (!scanningActive || rawEpc.isNullOrBlank()) return
            val epc = InventoryItem.normalizeEpc(
                RFIDCodeUtils.normalizeCodeToEpc(rawEpc, emptyMap())
            )
            if (epc.isEmpty()) return

            val now = SystemClock.elapsedRealtime()
            val prev = lastReadMsMap[epc]
            if (!uiState.value.allowDuplicates && prev != null && (now - prev) < 160L) {
                return
            }
            lastReadMsMap[epc] = now

            mainHandler.post {
                if (scanningActive) {
                    handleTagRead(epc, rssi)
                }
            }
        }

        override fun onScanStarted() {
            mainHandler.post {
                scanningActive = true
                if (sessionStartMs == 0L) sessionStartMs = SystemClock.elapsedRealtime()
                uiState.value = uiState.value.copy(
                    isScanning = true,
                    isConnected = true,
                    messageText = null,
                    isMessageError = false
                )
            }
        }

        override fun onScanStopped() {
            mainHandler.post {
                applyStoppedState()
            }
        }

        override fun onConnectionChanged(connected: Boolean) {
            mainHandler.post {
                uiState.value = uiState.value.copy(isConnected = connected)
            }
        }

        override fun onError(error: String?) {
            mainHandler.post {
                scanningActive = false
                applyStoppedState()
                val text = error?.takeIf { it.isNotBlank() } ?: "تعذر تشغيل القارئ"
                uiState.value = uiState.value.copy(
                    isScanning = false,
                    messageText = text,
                    isMessageError = true
                )
            }
        }
    }

    private val statsTicker = object : Runnable {
        override fun run() {
            if (scanningActive) {
                val activeDelta = if (sessionStartMs > 0L) {
                    SystemClock.elapsedRealtime() - sessionStartMs
                } else 0L
                val totalSec = (elapsedAccumulatedMs + activeDelta) / 1000L
                val rps = readsThisSecond
                readsThisSecond = 0
                uiState.value = uiState.value.copy(
                    readsPerSecond = rps,
                    elapsedSeconds = totalSec
                )
            } else {
                readsThisSecond = 0
                if (uiState.value.readsPerSecond != 0) {
                    uiState.value = uiState.value.copy(readsPerSecond = 0)
                }
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        bindDependencies()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MiraAuditTheme {
                    SimpleStrongAuditView(
                        state = uiState.value,
                        onToggleScan = {
                            if (scanningActive) stopScanning() else startScanning()
                        },
                        onReset = { resetSession() },
                        onRefreshCatalog = { loadCatalog(force = true) },
                        onTabChange = { tab ->
                            uiState.value = uiState.value.copy(activeTab = tab)
                            refreshListAndStats()
                        },
                        onSearchChange = { query ->
                            uiState.value = uiState.value.copy(searchQuery = query)
                            refreshListAndStats()
                        },
                        onPowerChange = { dbm ->
                            uiState.value = uiState.value.copy(powerDbm = dbm)
                            pushPowerToReader(dbm.toInt())
                        },
                        onDuplicatesChange = { allow ->
                            uiState.value = uiState.value.copy(allowDuplicates = allow)
                        },
                        onSoundChange = { enabled ->
                            uiState.value = uiState.value.copy(soundEnabled = enabled)
                        },
                        onClearMessage = {
                            uiState.value = uiState.value.copy(messageText = null, isMessageError = false)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        bindDependencies()
        mainHandler.removeCallbacks(statsTicker)
        mainHandler.postDelayed(statsTicker, 1000L)
        if (catalogByEpc.isEmpty() && !uiState.value.isLoadingCatalog) {
            loadCatalog(force = false)
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(statsTicker)
        if (scanningActive) stopScanning()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mainHandler.removeCallbacks(statsTicker)
        stopScanning()
        detachListener()
    }

    override fun onDestroy() {
        super.onDestroy()
        fragmentScope.cancel()
    }

    // ==================== واجهة الاستدعاء من UHFMainActivity ====================

    fun startScanning(): Boolean {
        bindDependencies()
        val mgr = rfidManager
        if (mgr == null) {
            uiState.value = uiState.value.copy(
                isScanning = false,
                isConnected = false,
                messageText = "القارئ غير متصل — تحقق من جهاز Chainway C72",
                isMessageError = true
            )
            return false
        }

        try {
            mgr.stopScan()
        } catch (_: Exception) {}

        detachListener()
        attachListener(mgr)
        lastReadMsMap.clear()
        pushPowerToReader(uiState.value.powerDbm.toInt())

        scanningActive = true
        sessionStartMs = SystemClock.elapsedRealtime()
        readsThisSecond = 0

        uiState.value = uiState.value.copy(
            isScanning = true,
            isConnected = true,
            messageText = null,
            isMessageError = false
        )

        return try {
            mgr.startScan(object : RFIDManager.ReadyCallback {
                override fun onReady(reader: MiraIRFIDReader?) {
                    mainHandler.post {
                        if (!scanningActive) return@post
                        if (sessionStartMs == 0L) sessionStartMs = SystemClock.elapsedRealtime()
                        uiState.value = uiState.value.copy(
                            isScanning = true,
                            isConnected = true,
                            messageText = null,
                            isMessageError = false
                        )
                    }
                }

                override fun onError(reason: String?) {
                    mainHandler.post {
                        scanningActive = false
                        applyStoppedState()
                        uiState.value = uiState.value.copy(
                            isScanning = false,
                            messageText = reason?.takeIf { it.isNotBlank() } ?: "تعذر بدء القارئ",
                            isMessageError = true
                        )
                    }
                }
            })
            true
        } catch (e: Exception) {
            scanningActive = false
            applyStoppedState()
            uiState.value = uiState.value.copy(
                isScanning = false,
                messageText = e.message ?: "خطأ عند بدء المسح",
                isMessageError = true
            )
            false
        }
    }

    fun stopScanning() {
        val wasActive = scanningActive || uiState.value.isScanning
        scanningActive = false
        try {
            rfidManager?.stopScan()
        } catch (_: Exception) {}
        if (wasActive) {
            applyStoppedState()
        } else {
            uiState.value = uiState.value.copy(isScanning = false, readsPerSecond = 0)
        }
    }

    fun isScanning(): Boolean = scanningActive || uiState.value.isScanning

    fun getScannedCount(): Int = uiState.value.matchedCount + uiState.value.uncataloguedCount

    // ==================== العمليات الداخلية ====================

    private fun bindDependencies() {
        val ctx = context ?: return
        val mgr = runCatching { RFIDManager.getInstance(ctx) }.getOrNull()
        if (mgr != null) {
            rfidManager = mgr
            attachListener(mgr)
        }
        apiClient = runCatching { MiraApiClient.getInstance(ctx) }.getOrNull()

        val act = activity as? UHFMainActivity
        if (act != null) {
            runCatching {
                val field = act.javaClass.getDeclaredField("branchesManager")
                field.isAccessible = true
                branchesManager = field.get(act) as? MiraBranchesManager
            }
            runCatching {
                val field = act.javaClass.getDeclaredField("soundManager")
                field.isAccessible = true
                soundManager = field.get(act) as? SoundManager
            }
        }

        val bId = branchesManager?.activeBranchId ?: uiState.value.branchId
        val bName = runCatching { branchesManager?.activeBranchName }.getOrNull()
            ?.takeIf { !it.isNullOrBlank() }
            ?: if (bId > 0) "الفرع #$bId" else "الفرع الرئيسي - صنعاء"

        uiState.value = uiState.value.copy(
            branchId = bId,
            branchName = bName,
            isConnected = rfidManager != null
        )
    }

    private fun attachListener(mgr: RFIDManager) {
        runCatching { mgr.removeListener(readerListener) }
        runCatching { mgr.addListener(readerListener) }
    }

    private fun detachListener() {
        val mgr = rfidManager ?: return
        runCatching { mgr.removeListener(readerListener) }
    }

    private fun pushPowerToReader(dbm: Int) {
        val safeDbm = dbm.coerceIn(5, 30)
        val mgr = rfidManager ?: return
        runCatching {
            val setter = mgr.javaClass.methods.firstOrNull {
                it.name in listOf("setPower", "setAntennaPower", "setPowerDbm") && it.parameterTypes.size == 1
            }
            setter?.invoke(mgr, safeDbm)
        }
    }

    private fun applyStoppedState() {
        if (sessionStartMs > 0L) {
            elapsedAccumulatedMs += (SystemClock.elapsedRealtime() - sessionStartMs)
            sessionStartMs = 0L
        }
        uiState.value = uiState.value.copy(
            isScanning = false,
            readsPerSecond = 0,
            elapsedSeconds = elapsedAccumulatedMs / 1000L
        )
    }

    private fun handleTagRead(epc: String, rssi: Int) {
        readsThisSecond++
        val nowStr = timeFormatter.format(Date())
        val existing = rowsMap[epc]

        if (existing != null) {
            val becameMatched = existing.status == AuditTagStatus.MISSING
            rowsMap[epc] = existing.copy(
                readCount = existing.readCount + 1,
                rssi = rssi,
                lastSeen = nowStr,
                status = if (becameMatched) AuditTagStatus.MATCHED else existing.status
            )
            if (becameMatched) playBeep(known = true)
        } else {
            val catalogItem = catalogByEpc[epc]
            if (catalogItem != null) {
                rowsMap[epc] = JewelryAuditRow(
                    epc = epc,
                    title = catalogItem.title.ifBlank { "قطعة مجوهرات" },
                    karat = catalogItem.karat.ifBlank { "—" },
                    weight = catalogItem.weight,
                    readCount = 1,
                    rssi = rssi,
                    lastSeen = nowStr,
                    status = AuditTagStatus.MATCHED
                )
                playBeep(known = true)
            } else {
                rowsMap[epc] = JewelryAuditRow(
                    epc = epc,
                    title = "غير مسجل في السيرفر",
                    karat = "—",
                    weight = 0.0,
                    readCount = 1,
                    rssi = rssi,
                    lastSeen = nowStr,
                    status = AuditTagStatus.UNCATALOGUED
                )
                playBeep(known = false)
            }
        }
        refreshListAndStats()
    }

    private fun playBeep(known: Boolean) {
        if (!uiState.value.soundEnabled) return
        runCatching {
            val snd = soundManager ?: return
            val feedbackValue = if (known) {
                SoundManager.FeedbackType.KNOWN_ITEM
            } else {
                SoundManager.FeedbackType.values().firstOrNull {
                    it.name.contains("UNKNOWN", ignoreCase = true) ||
                        it.name.contains("ALERT", ignoreCase = true) ||
                        it.name.contains("ERROR", ignoreCase = true)
                } ?: SoundManager.FeedbackType.KNOWN_ITEM
            }
            snd.playBeep(feedbackValue)
        }
    }

    private fun resetSession() {
        if (scanningActive) stopScanning()
        elapsedAccumulatedMs = 0L
        sessionStartMs = 0L
        readsThisSecond = 0
        lastReadMsMap.clear()
        rebuildMissingRows()
        uiState.value = uiState.value.copy(
            elapsedSeconds = 0L,
            readsPerSecond = 0,
            messageText = "تم تصفير الجلسة بنجاح",
            isMessageError = false
        )
        refreshListAndStats()
    }

    private fun rebuildMissingRows() {
        rowsMap.clear()
        for ((epc, item) in catalogByEpc) {
            rowsMap[epc] = JewelryAuditRow(
                epc = epc,
                title = item.title.ifBlank { "قطعة مجوهرات" },
                karat = item.karat.ifBlank { "—" },
                weight = item.weight,
                readCount = 0,
                rssi = -100,
                lastSeen = "",
                status = AuditTagStatus.MISSING
            )
        }
    }

    private fun loadCatalog(force: Boolean) {
        val api = apiClient ?: return
        if (uiState.value.isLoadingCatalog) return
        if (!force && catalogByEpc.isNotEmpty()) {
            refreshListAndStats()
            return
        }

        val branchId = uiState.value.branchId
        uiState.value = uiState.value.copy(isLoadingCatalog = true)

        fragmentScope.launch(Dispatchers.IO) {
            val loaded = LinkedHashMap<String, InventoryItem>()
            runCatching {
                val resp = api.getBranchItemsListWithLongTimeout(branchId)
                val arr = extractItemsArray(resp?.data)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val status = obj.optString("vault_status", obj.optString("status", "in_stock"))
                            .lowercase(Locale.US)
                        if (status in setOf("sold", "returned", "deleted", "transferred", "melted", "scrap")) {
                            continue
                        }

                        val rawEpc = listOf("rfid_epc", "epc", "tag_epc", "uid", "rfid")
                            .firstNotNullOfOrNull { key ->
                                obj.optString(key, "").trim().takeIf { it.isNotEmpty() && it != "null" }
                            }
                            .orEmpty()
                        val epc = InventoryItem.normalizeEpc(rawEpc)
                        if (epc.isEmpty()) continue

                        val title = listOf("item_title", "title", "name", "item_name")
                            .firstNotNullOfOrNull { key ->
                                obj.optString(key, "").trim().takeIf { it.isNotEmpty() && it != "null" }
                            }
                            ?: "قطعة مجوهرات"
                        val karat = listOf("gold_karat", "karat", "purity_code", "purity")
                            .firstNotNullOfOrNull { key ->
                                obj.optString(key, "").trim().takeIf { it.isNotEmpty() && it != "null" }
                            }
                            ?: "—"
                        val weight = listOf("net_weight_grams", "gross_weight_grams", "weight_grams", "weight")
                            .firstNotNullOfOrNull { key ->
                                obj.optDouble(key, 0.0).takeIf { !it.isNaN() && it > 0.0 }
                            }
                            ?: 0.0

                        loaded[epc] = InventoryItem(epc, "", "", title, karat).apply {
                            this.weight = weight
                        }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (loaded.isNotEmpty()) {
                    val scannedSnapshot = rowsMap.values
                        .filter { it.status != AuditTagStatus.MISSING }
                        .associateBy { it.epc }

                    catalogByEpc.clear()
                    catalogByEpc.putAll(loaded)
                    rebuildMissingRows()

                    for ((epc, oldRow) in scannedSnapshot) {
                        val cat = catalogByEpc[epc]
                        rowsMap[epc] = if (cat != null) {
                            oldRow.copy(
                                title = cat.title,
                                karat = cat.karat,
                                weight = cat.weight,
                                status = AuditTagStatus.MATCHED
                            )
                        } else {
                            oldRow.copy(status = AuditTagStatus.UNCATALOGUED)
                        }
                    }
                }
                uiState.value = uiState.value.copy(isLoadingCatalog = false)
                refreshListAndStats()
            }
        }
    }

    private fun extractItemsArray(root: JSONObject?): JSONArray? {
        if (root == null) return null
        for (k in listOf("items", "jewelry_items", "catalog", "expected_items", "data", "records")) {
            root.optJSONArray(k)?.let { return it }
        }
        val nested = root.optJSONObject("data") ?: return null
        for (k in listOf("items", "jewelry_items", "catalog", "expected_items", "records")) {
            nested.optJSONArray(k)?.let { return it }
        }
        return null
    }

    private fun refreshListAndStats() {
        val st = uiState.value
        val q = st.searchQuery.trim().lowercase(Locale.US)
        var matched = 0
        var uncat = 0
        var missing = 0
        var totalReads = 0
        var totalWeight = 0.0

        val filtered = ArrayList<JewelryAuditRow>()
        for (row in rowsMap.values) {
            totalReads += row.readCount
            when (row.status) {
                AuditTagStatus.MATCHED -> {
                    matched++
                    totalWeight += row.weight
                }
                AuditTagStatus.UNCATALOGUED -> uncat++
                AuditTagStatus.MISSING -> missing++
            }

            val tabOk = when (st.activeTab) {
                AuditFilterTab.ALL -> row.status != AuditTagStatus.MISSING
                AuditFilterTab.MATCHED -> row.status == AuditTagStatus.MATCHED
                AuditFilterTab.UNCATALOGUED -> row.status == AuditTagStatus.UNCATALOGUED
                AuditFilterTab.MISSING -> row.status == AuditTagStatus.MISSING
            }
            val searchOk = q.isEmpty() ||
                row.title.lowercase(Locale.US).contains(q) ||
                row.epc.lowercase(Locale.US).contains(q) ||
                row.karat.lowercase(Locale.US).contains(q)

            if (tabOk && searchOk) {
                filtered.add(row)
            }
        }

        filtered.sortWith(
            compareBy<JewelryAuditRow> {
                when (it.status) {
                    AuditTagStatus.UNCATALOGUED -> 0
                    AuditTagStatus.MATCHED -> 1
                    AuditTagStatus.MISSING -> 2
                }
            }.thenByDescending { it.lastSeen }
        )

        uiState.value = st.copy(
            expectedCount = catalogByEpc.size,
            matchedCount = matched,
            uncataloguedCount = uncat,
            missingCount = missing,
            totalTagReads = totalReads,
            scannedWeightGrams = totalWeight,
            rows = filtered
        )
    }
}

// ==================== الواجهة والهوية البصرية ====================

private val BgNavy = Color(0xFF0A101D)
private val CardNavy = Color(0xFF10192B)
private val InnerNavy = Color(0xFF162238)
private val AccentGold = Color(0xFFF5B942)
private val AccentEmerald = Color(0xFF10B981)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentRose = Color(0xFFF43F5E)
private val AccentCyan = Color(0xFF22D3EE)
private val TextLight = Color(0xFFF8FAFC)
private val TextDim = Color(0xFF94A3B8)

private val CairoFont = FontFamily(
    Font(R.font.cairo_regular, FontWeight.Normal),
    Font(R.font.cairo_bold, FontWeight.Bold)
)

@Composable
private fun MiraAuditTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = AccentGold,
            secondary = AccentEmerald,
            background = BgNavy,
            surface = CardNavy,
            onPrimary = BgNavy,
            onBackground = TextLight,
            onSurface = TextLight
        ),
        typography = Typography(
            bodyLarge = LocalTextStyle.current.copy(fontFamily = CairoFont),
            bodyMedium = LocalTextStyle.current.copy(fontFamily = CairoFont),
            titleMedium = LocalTextStyle.current.copy(fontFamily = CairoFont),
            labelLarge = LocalTextStyle.current.copy(fontFamily = CairoFont)
        ),
        content = content
    )
}

@Composable
private fun SimpleStrongAuditView(
    state: JewelryAuditUiState,
    onToggleScan: () -> Unit,
    onReset: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onTabChange: (AuditFilterTab) -> Unit,
    onSearchChange: (String) -> Unit,
    onPowerChange: (Float) -> Unit,
    onDuplicatesChange: (Boolean) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    onClearMessage: () -> Unit
) {
    var showOptionsDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgNavy)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = CardNavy,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "جرد الذهب الذكي • MIRA ID™",
                            color = TextLight,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            fontFamily = CairoFont
                        )
                        Text(
                            text = "${state.branchName} • ${if (state.isScanning) "جاري المسح..." else "جاهز"}",
                            color = if (state.isScanning) AccentEmerald else AccentGold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            color = if (state.isConnected) AccentEmerald.copy(alpha = 0.16f) else AccentRose.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, if (state.isConnected) AccentEmerald else AccentRose)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (state.isConnected) AccentEmerald else AccentRose)
                                )
                                Text(
                                    text = if (state.isConnected) "متصل" else "غير متصل",
                                    color = if (state.isConnected) AccentEmerald else AccentRose,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = CairoFont
                                )
                            }
                        }

                        IconButton(onClick = onRefreshCatalog, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = AccentCyan)
                        }
                        IconButton(onClick = { showOptionsDialog = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = AccentGold)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${state.powerDbm.toInt()} dBm",
                        color = AccentGold,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = state.powerDbm,
                        onValueChange = onPowerChange,
                        valueRange = 5f..30f,
                        colors = SliderDefaults.colors(
                            thumbColor = AccentGold,
                            activeTrackColor = AccentGold
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onToggleScan,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isScanning) AccentRose else AccentEmerald,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.weight(1.4f).height(44.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isScanning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (state.isScanning) "إيقاف" else "بدء المسح",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            fontFamily = CairoFont
                        )
                    }

                    OutlinedButton(
                        onClick = onReset,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = AccentGold, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تصفير", color = AccentGold, fontWeight = FontWeight.Bold, fontSize = 12.sp, fontFamily = CairoFont)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(InnerNavy)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${state.elapsedSeconds}s • ${state.readsPerSecond} tags/s",
                        color = AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "الوزن: ${String.format(Locale.US, "%.2f", state.scannedWeightGrams)}g",
                        color = AccentGold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "${state.matchedCount}/${state.expectedCount} MATCH",
                        color = AccentEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${state.totalTagReads} TAG",
                        color = TextLight,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        state.messageText?.let { msg ->
            Surface(
                color = if (state.isMessageError) AccentRose.copy(alpha = 0.16f) else AccentEmerald.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (state.isMessageError) AccentRose else AccentEmerald),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = msg,
                        color = if (state.isMessageError) AccentRose else AccentEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onClearMessage, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = TextDim)
                    }
                }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = state.activeTab == AuditFilterTab.ALL,
                    onClick = { onTabChange(AuditFilterTab.ALL) },
                    label = { Text("الممسوح (${state.matchedCount + state.uncataloguedCount})", fontSize = 11.sp, fontFamily = CairoFont) }
                )
            }
            item {
                FilterChip(
                    selected = state.activeTab == AuditFilterTab.MATCHED,
                    onClick = { onTabChange(AuditFilterTab.MATCHED) },
                    label = { Text("مطابق (${state.matchedCount})", fontSize = 11.sp, fontFamily = CairoFont) }
                )
            }
            item {
                FilterChip(
                    selected = state.activeTab == AuditFilterTab.UNCATALOGUED,
                    onClick = { onTabChange(AuditFilterTab.UNCATALOGUED) },
                    label = { Text("غير مسجل (${state.uncataloguedCount})", fontSize = 11.sp, fontFamily = CairoFont) }
                )
            }
            item {
                FilterChip(
                    selected = state.activeTab == AuditFilterTab.MISSING,
                    onClick = { onTabChange(AuditFilterTab.MISSING) },
                    label = { Text("مفقود (${state.missingCount})", fontSize = 11.sp, fontFamily = CairoFont) }
                )
            }
        }

        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchChange,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            placeholder = {
                Text(
                    text = "بحث بالاسم أو العيار أو EPC...",
                    color = TextDim,
                    fontSize = 12.sp,
                    fontFamily = CairoFont
                )
            },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = AccentGold) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AccentGold,
                unfocusedBorderColor = InnerNavy,
                focusedTextColor = TextLight,
                unfocusedTextColor = TextLight
            ),
            modifier = Modifier.fillMaxWidth()
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(state.rows, key = { it.epc }) { row ->
                val accent = when (row.status) {
                    AuditTagStatus.MATCHED -> AccentEmerald
                    AuditTagStatus.UNCATALOGUED -> AccentAmber
                    AuditTagStatus.MISSING -> AccentRose
                }
                val badge = when (row.status) {
                    AuditTagStatus.MATCHED -> "مطابق ✓"
                    AuditTagStatus.UNCATALOGUED -> "غير مسجل في السيرفر"
                    AuditTagStatus.MISSING -> "مفقود"
                }

                Surface(
                    color = CardNavy,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.2.dp, accent.copy(alpha = 0.75f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = row.title,
                                color = TextLight,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp,
                                fontFamily = CairoFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${row.karat} • ${String.format(Locale.US, "%.2fg", row.weight)} • EPC: ${row.epc}",
                                color = accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (row.lastSeen.isNotBlank()) {
                                Text(
                                    text = "آخر قراءة: ${row.lastSeen} • ${row.rssi} dBm",
                                    color = TextDim,
                                    fontSize = 10.sp,
                                    fontFamily = CairoFont
                                )
                            }
                        }

                        Spacer(Modifier.width(8.dp))

                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Surface(
                                color = accent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = badge,
                                    color = accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = CairoFont,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Text(
                                text = "x${row.readCount}",
                                color = AccentGold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showOptionsDialog) {
        AlertDialog(
            onDismissRequest = { showOptionsDialog = false },
            containerColor = CardNavy,
            title = {
                Text("إعدادات الجرد", color = AccentGold, fontWeight = FontWeight.Bold, fontFamily = CairoFont)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("احتساب قراءات التكرار", color = TextLight, fontSize = 12.sp, fontFamily = CairoFont)
                        Switch(checked = state.allowDuplicates, onCheckedChange = onDuplicatesChange)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("صوت التنبيه", color = TextLight, fontSize = 12.sp, fontFamily = CairoFont)
                        Switch(checked = state.soundEnabled, onCheckedChange = onSoundChange)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showOptionsDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentGold, contentColor = BgNavy)
                ) {
                    Text("تم", fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                }
            }
        )
    }
}
