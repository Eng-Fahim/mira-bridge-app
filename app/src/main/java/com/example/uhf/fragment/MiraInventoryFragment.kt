package com.example.uhf.fragment

import android.content.Context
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class CleanAuditStatus {
    MATCHED,
    UNCATALOGUED,
    MISSING
}

enum class CleanAuditTab {
    ALL,
    MATCHED,
    UNCATALOGUED,
    MISSING
}

data class CleanJewelryRow(
    val epc: String,
    val title: String,
    val karat: String,
    val weight: Double,
    val price: Double,
    val readCount: Int,
    val rssi: Int,
    val lastSeen: String,
    val status: CleanAuditStatus
)

data class CleanAuditUiState(
    val isArabic: Boolean = true,
    val branchName: String = "Main Branch - Sanaa",
    val branchId: Int = 0,
    val isReaderConnected: Boolean = false,
    val isScanning: Boolean = false,
    val isLoadingCatalog: Boolean = false,
    val powerDbm: Float = 27f,
    val allowDuplicates: Boolean = true,
    val soundEnabled: Boolean = true,
    val vibrateEnabled: Boolean = true,
    val readMode: String = "EPC",
    val activeTab: CleanAuditTab = CleanAuditTab.ALL,
    val searchQuery: String = "",
    val expectedCount: Int = 0,
    val matchedCount: Int = 0,
    val uncataloguedCount: Int = 0,
    val missingCount: Int = 0,
    val totalTagReads: Int = 0,
    val scannedWeightGrams: Double = 0.0,
    val readsPerSecond: Int = 0,
    val elapsedSeconds: Long = 0L,
    val statusBanner: String? = null,
    val isErrorBanner: Boolean = false,
    val items: List<CleanJewelryRow> = emptyList()
)

class MiraInventoryFragment : Fragment() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val fullCatalog = ConcurrentHashMap<String, InventoryItem>()
    private val rowsByEpc = ConcurrentHashMap<String, CleanJewelryRow>()
    private val recentDebounceMs = ConcurrentHashMap<String, Long>()

    private val _state = mutableStateOf(CleanAuditUiState())
    private var scanStartElapsedMs: Long = 0L
    private var accumulatedMs: Long = 0L
    private var secondReadsCounter: Int = 0
    private var isScanningFlag: Boolean = false

    private var rfidManager: RFIDManager? = null
    private var apiClient: MiraApiClient? = null
    private var branchesManager: MiraBranchesManager? = null
    private var soundManager: SoundManager? = null

    private val tagListener = object : MiraIRFIDReader.OnTagReadListener {
        override fun onTagRead(rawEpc: String?, rssi: Int) {
            if (!isScanningFlag || rawEpc.isNullOrBlank()) return
            val normalized = InventoryItem.normalizeEpc(
                RFIDCodeUtils.normalizeCodeToEpc(rawEpc, emptyMap())
            )
            if (normalized.isEmpty()) return

            val nowMs = SystemClock.elapsedRealtime()
            val prevMs = recentDebounceMs[normalized]
            if (!_state.value.allowDuplicates && prevMs != null && (nowMs - prevMs) < 180L) {
                return
            }
            recentDebounceMs[normalized] = nowMs

            mainHandler.post {
                if (!isScanningFlag) return@post
                onTagAccepted(normalized, rssi)
            }
        }

        override fun onScanStarted() {
            mainHandler.post {
                isScanningFlag = true
                scanStartElapsedMs = SystemClock.elapsedRealtime()
                _state.value = _state.value.copy(
                    isScanning = true,
                    statusBanner = null,
                    isErrorBanner = false
                )
            }
        }

        override fun onScanStopped() {
            mainHandler.post {
                finalizeScanStopUi()
            }
        }

        override fun onConnectionChanged(connected: Boolean) {
            mainHandler.post {
                _state.value = _state.value.copy(isReaderConnected = connected)
            }
        }

        override fun onError(error: String?) {
            mainHandler.post {
                isScanningFlag = false
                finalizeScanStopUi()
                val msg = if (!error.isNullOrBlank()) error
                else if (_state.value.isArabic) "تعذر تشغيل القارئ" else "Reader error"
                _state.value = _state.value.copy(
                    isScanning = false,
                    statusBanner = msg,
                    isErrorBanner = true
                )
            }
        }
    }

    private val tickerRunnable = object : Runnable {
        override fun run() {
            if (isScanningFlag) {
                val runningMs = if (scanStartElapsedMs > 0L) {
                    SystemClock.elapsedRealtime() - scanStartElapsedMs
                } else 0L
                val totalSec = (accumulatedMs + runningMs) / 1000L
                val rps = secondReadsCounter
                secondReadsCounter = 0
                _state.value = _state.value.copy(
                    readsPerSecond = rps,
                    elapsedSeconds = totalSec
                )
            } else {
                secondReadsCounter = 0
                if (_state.value.readsPerSecond != 0) {
                    _state.value = _state.value.copy(readsPerSecond = 0)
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
        bindHostDependencies()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MiraCleanJewelryAuditTheme {
                    CleanJewelryAuditScreen(
                        state = _state.value,
                        onToggleScan = {
                            if (isScanningFlag) stopScanning() else startScanning()
                        },
                        onResetSession = { resetAuditSession() },
                        onReloadCatalog = { fetchBranchCatalog(force = true) },
                        onTabSelected = { tab ->
                            _state.value = _state.value.copy(activeTab = tab)
                            rebuildSnapshot()
                        },
                        onSearchChanged = { q ->
                            _state.value = _state.value.copy(searchQuery = q)
                            rebuildSnapshot()
                        },
                        onPowerChanged = { dbm ->
                            _state.value = _state.value.copy(powerDbm = dbm)
                            applyPowerSafe(dbm.toInt())
                        },
                        onToggleDuplicates = { allow ->
                            _state.value = _state.value.copy(allowDuplicates = allow)
                        },
                        onToggleSound = { enabled ->
                            _state.value = _state.value.copy(soundEnabled = enabled)
                        },
                        onSelectReadMode = { mode ->
                            _state.value = _state.value.copy(readMode = mode)
                        },
                        onDismissBanner = {
                            _state.value = _state.value.copy(statusBanner = null, isErrorBanner = false)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        bindHostDependencies()
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.postDelayed(tickerRunnable, 1000L)
        if (fullCatalog.isEmpty() && !_state.value.isLoadingCatalog) {
            fetchBranchCatalog(force = false)
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(tickerRunnable)
        if (isScanningFlag) {
            stopScanning()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mainHandler.removeCallbacks(tickerRunnable)
        stopScanning()
        detachListenerSafe()
    }

    // ==================== دوال الربط مع UHFMainActivity ====================

    fun startScanning(): Boolean {
        bindHostDependencies()
        val mgr = rfidManager
        if (mgr == null) {
            _state.value = _state.value.copy(
                isScanning = false,
                isReaderConnected = false,
                statusBanner = if (_state.value.isArabic)
                    "القارئ غير متصل — تحقق من جهاز Chainway C72"
                else "Reader not connected — check Chainway C72",
                isErrorBanner = true
            )
            return false
        }

        // إيقاف أي جلسة سابقة وتنظيف الحالات قبل البدء لضمان إعادة تشغيل نظيفة 100%
        try {
            mgr.stopScan()
        } catch (_: Exception) {}

        detachListenerSafe()
        attachListenerSafe(mgr)
        recentDebounceMs.clear()
        applyPowerSafe(_state.value.powerDbm.toInt())

        isScanningFlag = true
        scanStartElapsedMs = SystemClock.elapsedRealtime()
        secondReadsCounter = 0

        _state.value = _state.value.copy(
            isScanning = true,
            isReaderConnected = true,
            statusBanner = null,
            isErrorBanner = false
        )

        return try {
            mgr.startScan(object : RFIDManager.ReadyCallback {
                override fun onReady(reader: MiraIRFIDReader?) {
                    mainHandler.post {
                        isScanningFlag = true
                        if (scanStartElapsedMs == 0L) {
                            scanStartElapsedMs = SystemClock.elapsedRealtime()
                        }
                        _state.value = _state.value.copy(
                            isScanning = true,
                            isReaderConnected = true,
                            statusBanner = null,
                            isErrorBanner = false
                        )
                    }
                }

                override fun onError(reason: String?) {
                    mainHandler.post {
                        isScanningFlag = false
                        finalizeScanStopUi()
                        val msg = reason?.takeIf { it.isNotBlank() }
                            ?: if (_state.value.isArabic)
                                "تعذر بدء القارئ — أعد المحاولة"
                            else "Failed to start reader — retry"
                        _state.value = _state.value.copy(
                            isScanning = false,
                            statusBanner = msg,
                            isErrorBanner = true
                        )
                    }
                }
            })
            true
        } catch (e: Exception) {
            isScanningFlag = false
            finalizeScanStopUi()
            _state.value = _state.value.copy(
                isScanning = false,
                statusBanner = e.message ?: if (_state.value.isArabic) "خطأ عند بدء الجرد" else "Scan start error",
                isErrorBanner = true
            )
            false
        }
    }

    fun stopScanning() {
        val wasScanning = isScanningFlag || _state.value.isScanning
        isScanningFlag = false

        try {
            rfidManager?.stopScan()
        } catch (_: Exception) {}

        if (wasScanning) {
            finalizeScanStopUi()
        } else {
            _state.value = _state.value.copy(isScanning = false, readsPerSecond = 0)
        }
    }

    fun isScanning(): Boolean = isScanningFlag || _state.value.isScanning

    fun getScannedCount(): Int = _state.value.matchedCount + _state.value.uncataloguedCount

    // ==================== المنطق الداخلي للجرد والكتالوج ====================

    private fun bindHostDependencies() {
        val host = activity as? UHFMainActivity ?: return
        val mgr = runCatching { host.rfidManager }.getOrNull()
        val api = runCatching { host.apiClient }.getOrNull()
        val br = runCatching { host.branchesManager }.getOrNull()
        val snd = runCatching { host.soundManager }.getOrNull()

        if (mgr != null) {
            rfidManager = mgr
            attachListenerSafe(mgr)
        }
        if (api != null) apiClient = api
        if (br != null) branchesManager = br
        if (snd != null) soundManager = snd

        val bId = br?.activeBranchId ?: _state.value.branchId
        val bName = runCatching { br?.activeBranchName }.getOrNull()
            ?.takeIf { !it.isNullOrBlank() }
            ?: if (bId > 0) "Branch #$bId" else "Main Branch - Sanaa"

        _state.value = _state.value.copy(
            branchId = bId,
            branchName = bName,
            isReaderConnected = rfidManager != null
        )
    }

    private fun attachListenerSafe(mgr: RFIDManager) {
        runCatching { mgr.removeListener(tagListener) }
        runCatching { mgr.addListener(tagListener) }
    }

    private fun detachListenerSafe() {
        val mgr = rfidManager ?: return
        runCatching { mgr.removeListener(tagListener) }
    }

    private fun applyPowerSafe(dbm: Int) {
        val clamped = dbm.coerceIn(5, 30)
        val mgr = rfidManager ?: return
        runCatching {
            val method = mgr.javaClass.methods.firstOrNull {
                it.name in listOf("setPower", "setAntennaPower", "setPowerDbm") && it.parameterTypes.size == 1
            }
            method?.invoke(mgr, clamped)
        }
    }

    private fun finalizeScanStopUi() {
        if (scanStartElapsedMs > 0L) {
            accumulatedMs += (SystemClock.elapsedRealtime() - scanStartElapsedMs)
            scanStartElapsedMs = 0L
        }
        val totalSec = accumulatedMs / 1000L
        _state.value = _state.value.copy(
            isScanning = false,
            readsPerSecond = 0,
            elapsedSeconds = totalSec
        )
    }

    private fun onTagAccepted(epc: String, rssi: Int) {
        secondReadsCounter++
        val nowTime = timeFmt.format(Date())
        val prev = rowsByEpc[epc]

        if (prev != null) {
            val wasMissing = prev.status == CleanAuditStatus.MISSING
            val nextStatus = if (wasMissing) CleanAuditStatus.MATCHED else prev.status
            rowsByEpc[epc] = prev.copy(
                readCount = prev.readCount + 1,
                rssi = rssi,
                lastSeen = nowTime,
                status = nextStatus
            )
            if (wasMissing) playFeedbackBeep(isKnown = true)
        } else {
            val catItem = fullCatalog[epc]
            if (catItem != null) {
                rowsByEpc[epc] = CleanJewelryRow(
                    epc = epc,
                    title = catItem.title.ifBlank { "قطعة مجوهرات" },
                    karat = catItem.karat.ifBlank { "—" },
                    weight = catItem.weight,
                    price = catItem.price,
                    readCount = 1,
                    rssi = rssi,
                    lastSeen = nowTime,
                    status = CleanAuditStatus.MATCHED
                )
                playFeedbackBeep(isKnown = true)
            } else {
                rowsByEpc[epc] = CleanJewelryRow(
                    epc = epc,
                    title = if (_state.value.isArabic) "غير مسجل في السيرفر" else "Not in Server",
                    karat = "—",
                    weight = 0.0,
                    price = 0.0,
                    readCount = 1,
                    rssi = rssi,
                    lastSeen = nowTime,
                    status = CleanAuditStatus.UNCATALOGUED
                )
                playFeedbackBeep(isKnown = false)
            }
        }
        rebuildSnapshot()
    }

    private fun playFeedbackBeep(isKnown: Boolean) {
        if (!_state.value.soundEnabled) return
        runCatching {
            val fb = if (isKnown) SoundManager.FeedbackType.KNOWN_ITEM else SoundManager.FeedbackType.NEW_ITEM
            soundManager?.playBeep(fb)
        }
    }

    private fun resetAuditSession() {
        if (isScanningFlag) stopScanning()
        accumulatedMs = 0L
        scanStartElapsedMs = 0L
        secondReadsCounter = 0
        recentDebounceMs.clear()
        seedRowsFromCatalog()
        _state.value = _state.value.copy(
            elapsedSeconds = 0L,
            readsPerSecond = 0,
            statusBanner = if (_state.value.isArabic) "تم تصفير الجلسة لبدء جرد جديد" else "Session reset for fresh audit",
            isErrorBanner = false
        )
        rebuildSnapshot()
    }

    private fun seedRowsFromCatalog() {
        rowsByEpc.clear()
        for ((epc, item) in fullCatalog) {
            rowsByEpc[epc] = CleanJewelryRow(
                epc = epc,
                title = item.title.ifBlank { "قطعة مجوهرات" },
                karat = item.karat.ifBlank { "—" },
                weight = item.weight,
                price = item.price,
                readCount = 0,
                rssi = -100,
                lastSeen = "",
                status = CleanAuditStatus.MISSING
            )
        }
    }

    private fun fetchBranchCatalog(force: Boolean) {
        val api = apiClient ?: return
        if (_state.value.isLoadingCatalog) return
        if (!force && fullCatalog.isNotEmpty()) {
            rebuildSnapshot()
            return
        }

        val branchId = _state.value.branchId
        _state.value = _state.value.copy(isLoadingCatalog = true)

        kotlinx.coroutines.MainScope().launch(Dispatchers.IO) {
            val loaded = LinkedHashMap<String, InventoryItem>()
            runCatching {
                val resp = api.getBranchItemsListWithLongTimeout(branchId)
                val root = resp?.data
                val arr = extractArray(root)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val st = obj.optString("vault_status", obj.optString("status", "in_stock"))
                            .lowercase(Locale.US)
                        if (st in setOf("sold", "returned", "deleted", "transferred", "melted", "scrap")) continue

                        val rawEpc = listOf("rfid_epc", "epc", "tag_epc", "uid", "rfid")
                            .firstNotNullOfOrNull { k -> obj.optString(k, "").trim().takeIf { it.isNotEmpty() && it != "null" } }
                            .orEmpty()
                        val normEpc = InventoryItem.normalizeEpc(rawEpc)
                        if (normEpc.isEmpty()) continue

                        val title = listOf("item_title", "title", "name", "item_name")
                            .firstNotNullOfOrNull { k -> obj.optString(k, "").trim().takeIf { it.isNotEmpty() && it != "null" } }
                            ?: "قطعة مجوهرات"
                        val karat = listOf("gold_karat", "karat", "purity_code", "purity")
                            .firstNotNullOfOrNull { k -> obj.optString(k, "").trim().takeIf { it.isNotEmpty() && it != "null" } }
                            ?: "—"
                        val weight = listOf("net_weight_grams", "gross_weight_grams", "weight_grams", "weight")
                            .firstNotNullOfOrNull { k -> obj.optDouble(k, 0.0).takeIf { !it.isNaN() && it > 0.0 } }
                            ?: 0.0
                        val price = listOf("retail_price_usd", "selling_price", "price_usd", "price")
                            .firstNotNullOfOrNull { k -> obj.optDouble(k, 0.0).takeIf { !it.isNaN() && it > 0.0 } }
                            ?: 0.0

                        loaded[normEpc] = InventoryItem(normEpc, "", "", title, karat).apply {
                            this.weight = weight
                            this.price = price
                        }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (loaded.isNotEmpty()) {
                    fullCatalog.clear()
                    fullCatalog.putAll(loaded)
                    val scannedKeep = rowsByEpc.values.filter { it.status != CleanAuditStatus.MISSING }.associateBy { it.epc }
                    seedRowsFromCatalog()
                    for ((epc, scanned) in scannedKeep) {
                        val cat = fullCatalog[epc]
                        rowsByEpc[epc] = if (cat != null) {
                            scanned.copy(
                                title = cat.title,
                                karat = cat.karat,
                                weight = cat.weight,
                                price = cat.price,
                                status = CleanAuditStatus.MATCHED
                            )
                        } else {
                            scanned.copy(status = CleanAuditStatus.UNCATALOGUED)
                        }
                    }
                }
                _state.value = _state.value.copy(isLoadingCatalog = false)
                rebuildSnapshot()
            }
        }
    }

    private fun extractArray(root: JSONObject?): JSONArray? {
        if (root == null) return null
        for (k in listOf("items", "jewelry_items", "catalog", "expected_items", "data", "records")) {
            root.optJSONArray(k)?.let { return it }
        }
        val sub = root.optJSONObject("data") ?: return null
        for (k in listOf("items", "jewelry_items", "catalog", "expected_items", "records")) {
            sub.optJSONArray(k)?.let { return it }
        }
        return null
    }

    private fun rebuildSnapshot() {
        val st = _state.value
        val q = st.searchQuery.trim().lowercase(Locale.US)
        var matched = 0
        var uncat = 0
        var missing = 0
        var totalReads = 0
        var scannedWeight = 0.0

        val filtered = ArrayList<CleanJewelryRow>()
        for (row in rowsByEpc.values) {
            totalReads += row.readCount
            when (row.status) {
                CleanAuditStatus.MATCHED -> {
                    matched++
                    scannedWeight += row.weight
                }
                CleanAuditStatus.UNCATALOGUED -> uncat++
                CleanAuditStatus.MISSING -> missing++
            }

            val tabMatch = when (st.activeTab) {
                CleanAuditTab.ALL -> row.status != CleanAuditStatus.MISSING
                CleanAuditTab.MATCHED -> row.status == CleanAuditStatus.MATCHED
                CleanAuditTab.UNCATALOGUED -> row.status == CleanAuditStatus.UNCATALOGUED
                CleanAuditTab.MISSING -> row.status == CleanAuditStatus.MISSING
            }
            val searchMatch = q.isEmpty() ||
                row.title.lowercase(Locale.US).contains(q) ||
                row.epc.lowercase(Locale.US).contains(q) ||
                row.karat.lowercase(Locale.US).contains(q)

            if (tabMatch && searchMatch) {
                filtered.add(row)
            }
        }

        filtered.sortWith(
            compareBy<CleanJewelryRow> {
                when (it.status) {
                    CleanAuditStatus.UNCATALOGUED -> 0
                    CleanAuditStatus.MATCHED -> 1
                    CleanAuditStatus.MISSING -> 2
                }
            }.thenByDescending { it.lastSeen }
        )

        _state.value = st.copy(
            expectedCount = fullCatalog.size,
            matchedCount = matched,
            uncataloguedCount = uncat,
            missingCount = missing,
            totalTagReads = totalReads,
            scannedWeightGrams = scannedWeight,
            items = filtered
        )
    }
}

// ==================== الهوية البصرية وواجهة الشاشة ====================

private val MiraNavyBg = Color(0xFF0A101D)
private val MiraCardBg = Color(0xFF10192B)
private val MiraCardInner = Color(0xFF162238)
private val MiraGold = Color(0xFFF5B942)
private val MiraEmerald = Color(0xFF10B981)
private val MiraAmber = Color(0xFFF59E0B)
private val MiraRose = Color(0xFFF43F5E)
private val MiraCyan = Color(0xFF22D3EE)
private val MiraTextPrimary = Color(0xFFF8FAFC)
private val MiraTextMuted = Color(0xFF94A3B8)

private val CairoFontFamily = FontFamily(
    Font(R.font.cairo_regular, FontWeight.Normal),
    Font(R.font.cairo_bold, FontWeight.Bold)
)

@Composable
private fun MiraCleanJewelryAuditTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = MiraGold,
            secondary = MiraEmerald,
            background = MiraNavyBg,
            surface = MiraCardBg,
            onPrimary = MiraNavyBg,
            onBackground = MiraTextPrimary,
            onSurface = MiraTextPrimary
        ),
        typography = Typography(
            bodyLarge = LocalTextStyle.current.copy(fontFamily = CairoFontFamily),
            bodyMedium = LocalTextStyle.current.copy(fontFamily = CairoFontFamily),
            titleMedium = LocalTextStyle.current.copy(fontFamily = CairoFontFamily),
            labelLarge = LocalTextStyle.current.copy(fontFamily = CairoFontFamily)
        ),
        content = content
    )
}

@Composable
private fun CleanJewelryAuditScreen(
    state: CleanAuditUiState,
    onToggleScan: () -> Unit,
    onResetSession: () -> Unit,
    onReloadCatalog: () -> Unit,
    onTabSelected: (CleanAuditTab) -> Unit,
    onSearchChanged: (String) -> Unit,
    onPowerChanged: (Float) -> Unit,
    onToggleDuplicates: (Boolean) -> Unit,
    onToggleSound: (Boolean) -> Unit,
    onSelectReadMode: (String) -> Unit,
    onDismissBanner: () -> Unit
) {
    var showSettingsSheet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MiraNavyBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // الترويسة العلوية وهوية الفرع وحالة الاتصال
        Surface(
            color = MiraCardBg,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MiraGold.copy(alpha = 0.35f)),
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
                            text = if (state.isArabic) "جرد الذهب الذكي • MIRA ID™" else "Smart Gold Audit • MIRA ID™",
                            color = MiraTextPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            fontFamily = CairoFontFamily
                        )
                        Text(
                            text = "${state.branchName} • ${if (state.isScanning) "نشط" else "جاهز"}",
                            color = if (state.isScanning) MiraEmerald else MiraGold,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFontFamily
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            color = if (state.isReaderConnected) MiraEmerald.copy(alpha = 0.16f) else MiraRose.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, if (state.isReaderConnected) MiraEmerald else MiraRose)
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
                                        .background(if (state.isReaderConnected) MiraEmerald else MiraRose)
                                )
                                Text(
                                    text = if (state.isReaderConnected) "متصل" else "غير متصل",
                                    color = if (state.isReaderConnected) MiraEmerald else MiraRose,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = CairoFontFamily
                                )
                            }
                        }

                        IconButton(onClick = onReloadCatalog, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = MiraCyan)
                        }
                        IconButton(onClick = { showSettingsSheet = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = MiraGold)
                        }
                    }
                }

                // شريط القدرة dBm وأوضاع القراءة
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "dbm ${state.powerDbm.toInt()}",
                        color = MiraGold,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp
                    )
                    Slider(
                        value = state.powerDbm,
                        onValueChange = onPowerChanged,
                        valueRange = 5f..30f,
                        colors = SliderDefaults.colors(
                            thumbColor = MiraGold,
                            activeTrackColor = MiraGold
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("EPC", "EPC+TID").forEach { mode ->
                            FilterChip(
                                selected = state.readMode == mode,
                                onClick = { onSelectReadMode(mode) },
                                label = { Text(mode, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                            )
                        }
                    }
                }

                // أزرار التحكم الرئيسية: بدء/إيقاف - تصفير - إعدادات
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onToggleScan,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isScanning) MiraRose else MiraEmerald,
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
                            text = if (state.isScanning) "إيقاف" else "مسح",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            fontFamily = CairoFontFamily
                        )
                    }

                    OutlinedButton(
                        onClick = onResetSession,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MiraGold.copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = MiraGold, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تصفير", color = MiraGold, fontWeight = FontWeight.Bold, fontSize = 12.sp, fontFamily = CairoFontFamily)
                    }

                    OutlinedButton(
                        onClick = { showSettingsSheet = true },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MiraCyan.copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f).height(44.dp)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, tint = MiraCyan, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إعداد", color = MiraCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp, fontFamily = CairoFontFamily)
                    }
                }

                // شريط المؤشرات المباشرة (السرعة، الوقت، الوزن، المطابق، الإجمالي)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MiraCardInner)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${state.elapsedSeconds}s • ${state.readsPerSecond} tags/s",
                        color = MiraCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "الوزن: ${String.format(Locale.US, "%.2f", state.scannedWeightGrams)}g",
                        color = MiraGold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = CairoFontFamily
                    )
                    Text(
                        text = "${state.matchedCount}/${state.expectedCount} MATCH",
                        color = MiraEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${state.totalTagReads} TAG",
                        color = MiraTextPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // رسالة الحالة أو التنبيه إن وُجدت
        state.statusBanner?.let { banner ->
            Surface(
                color = if (state.isErrorBanner) MiraRose.copy(alpha = 0.16f) else MiraEmerald.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (state.isErrorBanner) MiraRose else MiraEmerald),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = banner,
                        color = if (state.isErrorBanner) MiraRose else MiraEmerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFontFamily,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismissBanner, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = null, tint = MiraTextMuted)
                    }
                }
            }
        }

        // تبويبات الفلترة وحقل البحث
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                FilterChip(
                    selected = state.activeTab == CleanAuditTab.ALL,
                    onClick = { onTabSelected(CleanAuditTab.ALL) },
                    label = { Text("الممسوح (${state.matchedCount + state.uncataloguedCount})", fontSize = 11.sp, fontFamily = CairoFontFamily) }
                )
            }
            item {
                FilterChip(
                    selected = state.activeTab == CleanAuditTab.MATCHED,
                    onClick = { onTabSelected(CleanAuditTab.MATCHED) },
                    label = { Text("مطابق (${state.matchedCount})", fontSize = 11.sp, fontFamily = CairoFontFamily) }
                )
            }
            item {
                FilterChip(
                    selected = state.activeTab == CleanAuditTab.UNCATALOGUED,
                    onClick = { onTabSelected(CleanAuditTab.UNCATALOGUED) },
                    label = { Text("غير مسجل (${state.uncataloguedCount})", fontSize = 11.sp, fontFamily = CairoFontFamily) }
                )
            }
            item {
                FilterChip(
                    selected = state.activeTab == CleanAuditTab.MISSING,
                    onClick = { onTabSelected(CleanAuditTab.MISSING) },
                    label = { Text("مفقود (${state.missingCount})", fontSize = 11.sp, fontFamily = CairoFontFamily) }
                )
            }
        }

        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchChanged,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            placeholder = {
                Text(
                    text = "بحث باسم القطعة أو العيار أو EPC...",
                    color = MiraTextMuted,
                    fontSize = 12.sp,
                    fontFamily = CairoFontFamily
                )
            },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = MiraGold) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MiraGold,
                unfocusedBorderColor = MiraCardInner,
                focusedTextColor = MiraTextPrimary,
                unfocusedTextColor = MiraTextPrimary
            ),
            modifier = Modifier.fillMaxWidth()
        )

        // قائمة القطع الممسوحة والمطابقة
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(state.items, key = { it.epc }) { row ->
                val accent = when (row.status) {
                    CleanAuditStatus.MATCHED -> MiraEmerald
                    CleanAuditStatus.UNCATALOGUED -> MiraAmber
                    CleanAuditStatus.MISSING -> MiraRose
                }
                val badgeText = when (row.status) {
                    CleanAuditStatus.MATCHED -> "مطابق ✓"
                    CleanAuditStatus.UNCATALOGUED -> "غير مسجل في السيرفر"
                    CleanAuditStatus.MISSING -> "مفقود"
                }

                Surface(
                    color = MiraCardBg,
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
                                color = MiraTextPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp,
                                fontFamily = CairoFontFamily,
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
                                    color = MiraTextMuted,
                                    fontSize = 10.sp,
                                    fontFamily = CairoFontFamily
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
                                    text = badgeText,
                                    color = accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = CairoFontFamily,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Text(
                                text = "x${row.readCount}",
                                color = MiraGold,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        AlertDialog(
            onDismissRequest = { showSettingsSheet = false },
            containerColor = MiraCardBg,
            title = {
                Text("إعدادات الجرد السريع", color = MiraGold, fontWeight = FontWeight.Bold, fontFamily = CairoFontFamily)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("احتساب قراءات التكرار", color = MiraTextPrimary, fontSize = 12.sp, fontFamily = CairoFontFamily)
                        Switch(checked = state.allowDuplicates, onCheckedChange = onToggleDuplicates)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("صوت التنبيه", color = MiraTextPrimary, fontSize = 12.sp, fontFamily = CairoFontFamily)
                        Switch(checked = state.soundEnabled, onCheckedChange = onToggleSound)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { showSettingsSheet = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MiraGold, contentColor = MiraNavyBg)
                ) {
                    Text("تم", fontWeight = FontWeight.Bold, fontFamily = CairoFontFamily)
                }
            }
        )
    }
}
