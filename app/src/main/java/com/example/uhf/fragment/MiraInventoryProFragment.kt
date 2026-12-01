package com.example.uhf.fragment

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.example.uhf.MiraRfid.MiraIRFIDReader
import com.example.uhf.MiraRfid.MiraReaderSettings
import com.example.uhf.MiraRfid.RFIDManager
import com.example.uhf.activity.BaseTabFragmentActivity
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.api.MiraApiClient
import com.example.uhf.dialog.PosPowerSettingsDialog
import com.example.uhf.manager.*
import com.example.uhf.tools.DeviceDetector
import com.example.uhf.tools.MiraLanguageHelper
import com.example.uhf.tools.SessionManager
import com.example.uhf.ui.theme.MiraJewelryTheme
import com.example.uhf.ui.theme.MiraTheme
import com.example.uhf.utils.MiraExecutorService
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * MiraInventoryProFragment v3.0
 * بنية عالية الأداء للجرد الفوري مع مزامنة كاملة للكتالوج متعدد الصفحات
 */
class MiraInventoryProFragment : MiraBaseFragment() {

    companion object {
        private const val TAG = "MiraInventoryPro"

        private const val KEYCODE_RFID_TRIGGER_1 = 139
        private const val KEYCODE_RFID_TRIGGER_2 = 280
        private const val KEYCODE_RFID_TRIGGER_3 = 293

        // تحديث الواجهة كل 300ms يمنع اختناق Compose مع إبقاء العدادات لحظية للعين
        private const val UI_SNAPSHOT_INTERVAL_MS = 300L
        // منع إغراق قناة الصوت عند القراءة السريعة (50+ بطاقة/ثانية)
        private const val BEEP_COOLDOWN_MS = 140L
        private const val TRIGGER_DEBOUNCE_MS = 180L
        private const val DEFAULT_INVENTORY_POWER_DBM = 27
    }

    enum class AuditFilterTab { ALL, MATCHED, MISSING, UNREGISTERED }

    enum class ItemAuditStatus { MATCHED, MISSING, UNREGISTERED }

    data class CatalogJewelryItem(
        val itemId: Int,
        val epc: String,
        val tid: String,
        val serialNo: String,
        val gtin: String,
        val title: String,
        val karat: String,
        val weight: Double,
        val priceUsd: Double,
        val location: String,
        val status: String
    )

    data class LiveTagMetric(
        val epc: String,
        var rssi: Int,
        var readCount: Int,
        var tidVerified: Boolean,
        val firstSeenMs: Long,
        var lastSeenMs: Long
    )

    data class AuditDisplayItem(
        val key: String,
        val itemId: Int,
        val epc: String,
        val tid: String,
        val serialNo: String,
        val title: String,
        val karat: String,
        val weight: Double,
        val priceUsd: Double,
        val auditStatus: ItemAuditStatus,
        val rssi: Int,
        val readCount: Int,
        val tidVerified: Boolean,
        val location: String,
        val lastSeenMs: Long = 0L
    )

    data class KaratSummary(
        val karat: String,
        val expectedCount: Int,
        val matchedCount: Int,
        val missingCount: Int,
        val expectedWeight: Double,
        val scannedWeight: Double,
        val matchedValueUsd: Double,
        val missingValueUsd: Double
    )

    data class ReconciledAuditReport(
        val sessionId: Long,
        val sessionUuid: String,
        val branchId: Int,
        val branchName: String,
        val auditorName: String,
        val auditTypeLabel: String,
        val startedAtMs: Long,
        val approvedAtMs: Long,
        val durationSeconds: Long,
        val expectedCount: Int,
        val matchedCount: Int,
        val missingCount: Int,
        val unregisteredCount: Int,
        val accuracyPercent: Int,
        val expectedWeight: Double,
        val scannedWeight: Double,
        val missingWeight: Double,
        val totalExpectedValueUsd: Double,
        val matchedValueUsd: Double,
        val missingValueUsd: Double,
        val riskCode: String,
        val riskTitleAr: String,
        val riskTitleEn: String,
        val isHighRisk: Boolean,
        val savedOnServer: Boolean,
        val screenshotFilePath: String?,
        val karatSummaries: List<KaratSummary>,
        val matchedItems: List<AuditDisplayItem>,
        val missingItems: List<AuditDisplayItem>,
        val unregisteredItems: List<AuditDisplayItem>
    )

    private data class ServerSyncOutcome(
        val success: Boolean,
        val sessionId: Long,
        val riskCode: String?,
        val errorMessage: String?
    )

    private val sdkExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "INV-SDK").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
        }
    }

    private val workerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "INV-WORKER").apply {
            priority = Thread.NORM_PRIORITY
            isDaemon = true
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val reconcileDirty = AtomicBoolean(false)
    private val isRecomputing = AtomicBoolean(false)
    private val readsInLastSecond = AtomicInteger(0)
    private val lastBeepTimestampMs = AtomicLong(0L)

    @Volatile
    private var lastTriggerToggleMs: Long = 0L

    @Volatile
    private var denseSessionConfigured: Boolean = false

    private var sessionManager: SessionManager? = null
    private var branchesManager: MiraBranchesManager? = null
    private var priceManager: MiraPriceManager? = null
    private var permissionManager: PermissionManager? = null
    private var apiClient: MiraApiClient? = null
    private var miraExecutor: MiraExecutorService? = null
    private var rfidManager: RFIDManager? = null
    private var rfidListener: MiraIRFIDReader.OnTagReadListener? = null
    private var backPressedCallback: OnBackPressedCallback? = null

    private val catalogByCode = ConcurrentHashMap<String, CatalogJewelryItem>()
    private val allCatalogItems = ConcurrentHashMap<String, CatalogJewelryItem>()
    private val scannedMetricsByKey = ConcurrentHashMap<String, LiveTagMetric>()

    @Volatile
    private var currentSessionUuid: String = UUID.randomUUID().toString()

    @Volatile
    private var activeServerSessionId: Long = 0L

    @Volatile
    private var auditStartedAtMs: Long = System.currentTimeMillis()

    @Volatile
    private var accumulatedElapsedMs: Long = 0L

    @Volatile
    private var currentScanSegmentStartMs: Long = 0L

    @Volatile
    private var savedPowerBeforeAudit: Int = -1

    private var isArabicUiState by mutableStateOf(true)
    private var branchNameState by mutableStateOf("")
    private var branchIdState by mutableIntStateOf(1)
    private var isScanningState by mutableStateOf(false)
    private var isSyncingCatalogState by mutableStateOf(false)
    private var isFinalizingState by mutableStateOf(false)
    private var hasRfidHardwareState by mutableStateOf(true)
    private var isRfidReadyState by mutableStateOf(false)
    private var activePowerDbmState by mutableIntStateOf(DEFAULT_INVENTORY_POWER_DBM)

    private var expectedCountState by mutableIntStateOf(0)
    private var matchedCountState by mutableIntStateOf(0)
    private var missingCountState by mutableIntStateOf(0)
    private var unregisteredCountState by mutableIntStateOf(0)
    private var accuracyPercentState by mutableIntStateOf(0)

    private var expectedWeightState by mutableDoubleStateOf(0.0)
    private var scannedWeightState by mutableDoubleStateOf(0.0)
    private var estimatedValueUsdState by mutableDoubleStateOf(0.0)

    private var elapsedSecondsState by mutableLongStateOf(0L)
    private var tagRatePerSecState by mutableIntStateOf(0)

    private var karatSummariesState by mutableStateOf<List<KaratSummary>>(emptyList())
    private var allDisplayItemsState by mutableStateOf<List<AuditDisplayItem>>(emptyList())

    private var selectedFilterTabState by mutableStateOf(AuditFilterTab.ALL)
    private var searchQueryState by mutableStateOf("")
    private var selectedKaratFilterState by mutableStateOf<String?>(null)

    private var approvedReportDialogState by mutableStateOf<ReconciledAuditReport?>(null)
    private var showResetConfirmDialogState by mutableStateOf(false)
    private var showExitConfirmDialogState by mutableStateOf(false)

    private var tickerRunnable: Runnable? = null
    private var snapshotLoopRunnable: Runnable? = null

    private fun resolveIsArabic(ctx: Context?): Boolean {
        val savedLang = ctx?.let { MiraLanguageHelper.getSavedLanguage(it) } ?: ""
        return isArabic ||
            savedLang.equals("ar", ignoreCase = true) ||
            AppCompatDelegate.getApplicationLocales().toLanguageTags().contains("ar") ||
            Locale.getDefault().language == "ar"
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val arabic = resolveIsArabic(ctx)
        isArabicUiState = arabic
        activePowerDbmState = readControlledInventoryPower(ctx.applicationContext)
        val composeDir = if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr

        return ComposeView(ctx).apply {
            layoutDirection = if (arabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                    MiraJewelryTheme {
                        MiraInventoryScreen()
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val ctx = requireContext().applicationContext
        isArabicUiState = resolveIsArabic(ctx)
        sessionManager = SessionManager(ctx)
        branchesManager = MiraBranchesManager.getInstance(ctx)
        priceManager = MiraPriceManager.getInstance(ctx)
        permissionManager = PermissionManager.getInstance(ctx)
        apiClient = MiraApiClient.getInstance(ctx)
        miraExecutor = MiraExecutorService.getInstance()

        branchIdState = getActiveBranchId()
        branchNameState = branchesManager?.activeBranchDisplayName ?: "Main Branch"
        activePowerDbmState = readControlledInventoryPower(ctx)

        hasRfidHardwareState = try {
            DeviceDetector.isRfidHardwareSupported()
        } catch (_: Exception) {
            true
        }

        setupRfidManager(ctx)
        setupBackHandler()

        loadCatalogFromLocalCache()
        syncBranchCatalogWithServer(silent = true)
    }

    override fun onStart() {
        super.onStart()
        try {
            (activity as? UHFMainActivity)?.setBottomNavVisible(false)
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        try {
            isArabicUiState = resolveIsArabic(context)
            (activity as? UHFMainActivity)?.setActiveInventoryFragment(this)
            warmUpRfidReaderForInventory()
            startLoops()
        } catch (e: Exception) {
            Log.e(TAG, "onResume error", e)
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            stopInventoryScan()
            stopLoops()
            (activity as? UHFMainActivity)?.setActiveInventoryFragment(null)
        } catch (e: Exception) {
            Log.e(TAG, "onPause error", e)
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            (activity as? UHFMainActivity)?.setBottomNavVisible(true)
        } catch (_: Exception) {
        }
    }

    override fun onDestroyView() {
        try {
            stopInventoryScan()
            stopLoops()
            if (denseSessionConfigured) {
                rfidManager?.clearDenseJewelrySession()
                denseSessionConfigured = false
            }
            restoreOriginalPower()

            backPressedCallback?.let {
                it.isEnabled = false
                it.remove()
            }
            backPressedCallback = null

            rfidListener?.let { listener ->
                rfidManager?.removeListener(listener)
            }
            rfidListener = null
            reconcileDirty.set(false)
            mainHandler.removeCallbacksAndMessages(null)
        } catch (e: Exception) {
            Log.e(TAG, "onDestroyView error", e)
        }
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!sdkExecutor.isShutdown) sdkExecutor.shutdownNow()
        if (!workerExecutor.isShutdown) workerExecutor.shutdownNow()
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Power Control Authority
    // ═══════════════════════════════════════════════════════════════════

    private fun readControlledInventoryPower(appCtx: Context): Int {
        return try {
            val settings = MiraReaderSettings.getInstance(appCtx)
            val raw = settings.inventoryPowerDbm
            if (raw > 0) raw else DEFAULT_INVENTORY_POWER_DBM
        } catch (_: Exception) {
            DEFAULT_INVENTORY_POWER_DBM
        }
    }

    private fun applyControlledPowerToHardware(newPower: Int, persistAsInventoryAuthority: Boolean) {
        val clamped = newPower.coerceIn(5, 33)
        activePowerDbmState = clamped
        val appCtx = getSafeAppContext() ?: return

        try {
            val settings = MiraReaderSettings.getInstance(appCtx)
            if (savedPowerBeforeAudit <= 0) {
                savedPowerBeforeAudit = settings.inventoryPowerDbm.takeIf { it > 0 }
                    ?: settings.powerDbm.takeIf { it > 0 }
                    ?: clamped
            }
            if (persistAsInventoryAuthority) {
                settings.inventoryPowerDbm = clamped
            }
        } catch (e: Exception) {
            Log.w(TAG, "applyControlledPowerToHardware settings warning: ${e.message}")
        }

        if (!sdkExecutor.isShutdown) {
            sdkExecutor.execute {
                runCatching {
                    if (!denseSessionConfigured) {
                        rfidManager?.configureDenseJewelrySession()
                        denseSessionConfigured = true
                    }
                    rfidManager?.setPower(clamped)
                    BaseTabFragmentActivity.getSharedReader()?.setPower(clamped)
                }
            }
        }
    }

    private fun openInventoryPowerDialog() {
        val dialogCtx = activity ?: context ?: return
        val currentControlledPower = readControlledInventoryPower(dialogCtx.applicationContext)
        activePowerDbmState = currentControlledPower

        PosPowerSettingsDialog.show(dialogCtx, isArabicUiState) { selectedPower ->
            applyControlledPowerToHardware(
                newPower = selectedPower,
                persistAsInventoryAuthority = true
            )
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  RFID Reader Setup & Hardware Trigger
    // ═══════════════════════════════════════════════════════════════════

    private fun setupRfidManager(ctx: Context) {
        rfidManager = RFIDManager.getInstance(ctx)
        rfidManager?.let { manager ->
            isRfidReadyState = manager.isReady
            val listener = object : MiraIRFIDReader.OnTagReadListener {
                override fun onTagRead(epc: String, rssi: Int) {
                    if (isScanningState && !isFinalizingState) {
                        onTagScanned(epc, rssi)
                    }
                }

                override fun onScanStarted() {
                    safeRun { isScanningState = true }
                }

                override fun onScanStopped() {
                    safeRun {
                        isScanningState = false
                        requestRecomputeImmediate(sortItems = true)
                    }
                }

                override fun onConnectionChanged(connected: Boolean) {
                    safeRun { isRfidReadyState = connected }
                }

                override fun onError(error: String) {
                    Log.e(TAG, "RFID Error: $error")
                }
            }
            rfidListener = listener
            manager.addListener(listener)
        }
    }

    private fun warmUpRfidReaderForInventory() {
        if (!hasRfidHardwareState) return
        val manager = rfidManager ?: return
        val appCtx = getSafeAppContext() ?: return

        try {
            val controlledPower = readControlledInventoryPower(appCtx)
            manager.ensureReady(object : RFIDManager.ReadyCallback {
                override fun onReady(reader: MiraIRFIDReader) {
                    safeRun { isRfidReadyState = true }
                    applyControlledPowerToHardware(controlledPower, persistAsInventoryAuthority = false)
                }

                override fun onError(reason: String) {
                    Log.w(TAG, "warmUpRfidReader warning: $reason")
                }
            })
        } catch (e: Exception) {
            Log.e(TAG, "warmUpRfidReaderForInventory error", e)
        }
    }

    private fun restoreOriginalPower() {
        val restoreTarget = savedPowerBeforeAudit
        savedPowerBeforeAudit = -1
        if (restoreTarget <= 0 || sdkExecutor.isShutdown) return

        sdkExecutor.execute {
            try {
                val appCtx = getSafeAppContext() ?: return@execute
                MiraReaderSettings.getInstance(appCtx).powerDbm = restoreTarget
                rfidManager?.setPower(restoreTarget)
                BaseTabFragmentActivity.getSharedReader()?.setPower(restoreTarget)
            } catch (_: Exception) {
            }
        }
    }

    override fun myOnKeyDwon(keyCode: Int, event: KeyEvent): Boolean {
        val isTrigger = keyCode == KEYCODE_RFID_TRIGGER_1 ||
            keyCode == KEYCODE_RFID_TRIGGER_2 ||
            keyCode == KEYCODE_RFID_TRIGGER_3

        if (!isTrigger) return false

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (approvedReportDialogState != null || isFinalizingState) return false
            val now = System.currentTimeMillis()
            if (now - lastTriggerToggleMs < TRIGGER_DEBOUNCE_MS) return true
            lastTriggerToggleMs = now

            if (isScanningState) {
                stopInventoryScan()
            } else {
                startInventoryScan()
            }
            return true
        }
        return event.action == KeyEvent.ACTION_DOWN
    }

    private fun startInventoryScan() {
        val manager = rfidManager ?: return
        if (isScanningState || isFinalizingState || sdkExecutor.isShutdown) return

        val appCtx = getSafeAppContext()
        val controlledPower = if (appCtx != null) {
            readControlledInventoryPower(appCtx)
        } else {
            activePowerDbmState
        }

        currentScanSegmentStartMs = System.currentTimeMillis()
        isScanningState = true
        activePowerDbmState = controlledPower

        sdkExecutor.execute {
            try {
                if (!denseSessionConfigured) {
                    manager.configureDenseJewelrySession()
                    denseSessionConfigured = true
                }
                if (manager.isScanning) {
                    runCatching { manager.stopScan() }
                }
                manager.startScan(object : RFIDManager.ReadyCallback {
                    override fun onReady(reader: MiraIRFIDReader) {
                        safeRun {
                            isRfidReadyState = true
                            isScanningState = true
                            playThrottledBeep()
                        }
                    }

                    override fun onError(reason: String) {
                        safeRun {
                            if (currentScanSegmentStartMs > 0L) {
                                accumulatedElapsedMs += (System.currentTimeMillis() - currentScanSegmentStartMs)
                                currentScanSegmentStartMs = 0L
                            }
                            isScanningState = false
                            showToast(
                                if (isArabicUiState) "⚠️ تعذر بدء المسح: $reason"
                                else "⚠️ Scan failed: $reason"
                            )
                        }
                    }
                })
            } catch (e: Exception) {
                Log.e(TAG, "startInventoryScan error", e)
                safeRun {
                    if (currentScanSegmentStartMs > 0L) {
                        accumulatedElapsedMs += (System.currentTimeMillis() - currentScanSegmentStartMs)
                        currentScanSegmentStartMs = 0L
                    }
                    isScanningState = false
                }
            }
        }
    }

    private fun stopInventoryScan() {
        val wasScanning = isScanningState
        if (currentScanSegmentStartMs > 0L) {
            accumulatedElapsedMs += (System.currentTimeMillis() - currentScanSegmentStartMs)
            currentScanSegmentStartMs = 0L
        }
        isScanningState = false
        tagRatePerSecState = 0
        if (wasScanning) {
            requestRecomputeImmediate(sortItems = true)
        }

        val manager = rfidManager ?: return
        if (sdkExecutor.isShutdown) {
            runCatching { manager.stopScan() }
            return
        }
        sdkExecutor.execute {
            runCatching { manager.stopScan() }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Zero-Lag O(1) Tag Ingestion + Scheduled Snapshot Reconciliation
    // ═══════════════════════════════════════════════════════════════════

    fun onTagScanned(rawEpc: String?, rssi: Int = -55) {
        if (rawEpc.isNullOrBlank() || isFinalizingState) return
        val cleanEpc = rawEpc.trim().uppercase(Locale.US)
        val now = System.currentTimeMillis()
        readsInLastSecond.incrementAndGet()

        val catalogItem = catalogByCode[cleanEpc]
        val canonicalKey = if (catalogItem != null) {
            buildCanonicalItemKey(catalogItem)
        } else {
            cleanEpc
        }

        val existing = scannedMetricsByKey[canonicalKey]
        if (existing == null) {
            val newMetric = LiveTagMetric(
                epc = catalogItem?.epc?.ifEmpty { catalogItem.serialNo.ifEmpty { cleanEpc } } ?: cleanEpc,
                rssi = rssi,
                readCount = 1,
                tidVerified = catalogItem != null && catalogItem.tid.isNotEmpty(),
                firstSeenMs = now,
                lastSeenMs = now
            )
            val prev = scannedMetricsByKey.putIfAbsent(canonicalKey, newMetric)
            if (prev == null) {
                playThrottledBeep()
                reconcileDirty.set(true)
            } else {
                prev.readCount += 1
                if (rssi > prev.rssi && rssi < 0) prev.rssi = rssi
                prev.lastSeenMs = now
            }
        } else {
            existing.readCount += 1
            if (rssi > existing.rssi && rssi < 0) {
                existing.rssi = rssi
            }
            existing.lastSeenMs = now
            if (existing.readCount % 15 == 0) {
                reconcileDirty.set(true)
            }
        }
    }

    fun onBarcodeScanned(rawCode: String?) {
        if (rawCode.isNullOrBlank()) return
        onTagScanned(rawCode.trim(), -40)
        requestRecomputeImmediate(sortItems = !isScanningState)
    }

    private fun playThrottledBeep() {
        val now = System.currentTimeMillis()
        val last = lastBeepTimestampMs.get()
        if (now - last >= BEEP_COOLDOWN_MS && lastBeepTimestampMs.compareAndSet(last, now)) {
            playAlertSound(1)
        }
    }

    private fun buildCanonicalItemKey(item: CatalogJewelryItem): String {
        val base = when {
            item.epc.isNotEmpty() -> item.epc
            item.serialNo.isNotEmpty() -> item.serialNo
            item.tid.isNotEmpty() -> item.tid
            item.gtin.isNotEmpty() -> item.gtin
            else -> "ITEM_${item.itemId}"
        }
        return base.trim().uppercase(Locale.US)
    }

    private fun requestRecomputeImmediate(sortItems: Boolean = false) {
        if (workerExecutor.isShutdown) {
            recomputeReconciliationState(sortItems)
            return
        }
        if (isRecomputing.compareAndSet(false, true)) {
            workerExecutor.execute {
                try {
                    reconcileDirty.set(false)
                    recomputeReconciliationState(sortItems)
                } finally {
                    isRecomputing.set(false)
                }
            }
        } else {
            reconcileDirty.set(true)
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Full Multi-Page Catalog Sync & Local Cache Persistence
    // ═══════════════════════════════════════════════════════════════════

    private fun loadCatalogFromLocalCache() {
        val appCtx = getSafeAppContext() ?: return
        val targetBranchId = getActiveBranchId()
        if (workerExecutor.isShutdown) return

        workerExecutor.execute {
            try {
                val cache = MiraLocalItemCache.getInstance(appCtx)
                val cachedList = extractBranchItemsFromCache(cache, targetBranchId)
                if (cachedList.isNotEmpty()) {
                    applyCatalogItems(cachedList)
                }
            } catch (e: Exception) {
                Log.e(TAG, "loadCatalogFromLocalCache error", e)
            }
        }
    }

    private fun syncBranchCatalogWithServer(silent: Boolean) {
        val appCtx = getSafeAppContext() ?: return
        val targetBranchId = getActiveBranchId()
        if (isSyncingCatalogState) return

        safeRun { isSyncingCatalogState = true }

        val netExec = miraExecutor?.networkExecutor ?: workerExecutor
        netExec.execute {
            try {
                flushPendingAuditsQueue()

                val cache = MiraLocalItemCache.getInstance(appCtx)
                val syncManager = MiraItemSyncManager.getInstance(appCtx)
                invokeSyncManagerRefresh(syncManager, targetBranchId)

                val mergedByKey = LinkedHashMap<String, CatalogJewelryItem>()

                // 1. ما تم تخزينه في SQLite عبر MiraItemSyncManager
                for (item in extractBranchItemsFromCache(cache, targetBranchId)) {
                    val k = buildCanonicalItemKey(item)
                    if (k.isNotEmpty()) mergedByKey[k] = item
                }

                // 2. الجلب الكامل متعدد الصفحات من السيرفر لجميع القطع النشطة بالفرع
                val client = apiClient ?: MiraApiClient.getInstance(appCtx)
                if (client != null) {
                    val remoteItems = fetchCompleteBranchCatalogFromServer(client, cache, targetBranchId)
                    for (item in remoteItems) {
                        val k = buildCanonicalItemKey(item)
                        if (k.isNotEmpty()) mergedByKey[k] = item
                    }
                }

                if (mergedByKey.isNotEmpty()) {
                    applyCatalogItems(ArrayList(mergedByKey.values))
                }

                safeRun {
                    isSyncingCatalogState = false
                    if (!silent) {
                        showToast(
                            if (isArabicUiState) "✅ تم تحديث الكتالوج بالكامل (${allCatalogItems.size} قطعة)"
                            else "✅ Full catalog synced (${allCatalogItems.size} items)"
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "syncBranchCatalogWithServer error", e)
                safeRun {
                    isSyncingCatalogState = false
                    if (!silent) {
                        showToast(
                            if (isArabicUiState) "⚠️ تعذرت المزامنة مع السيرفر، يتم العمل على الكاش المحلي"
                            else "⚠️ Server sync failed, using local cache"
                        )
                    }
                }
            }
        }
    }

    private fun fetchCompleteBranchCatalogFromServer(
        client: MiraApiClient,
        cache: MiraLocalItemCache,
        branchId: Int
    ): List<CatalogJewelryItem> {
        val merged = LinkedHashMap<String, CatalogJewelryItem>()

        fun absorbRawJsonObject(rawObj: JSONObject) {
            val parsed = parseCatalogJsonObject(rawObj, branchId) ?: return
            val key = buildCanonicalItemKey(parsed)
            if (key.isEmpty()) return
            merged[key] = parsed
            runCatching { cache.cacheItem(rawObj) }
        }

        // المسار أ: استدعاء دوال MiraApiClient المعرّفة في التطبيق
        val candidateCalls = listOf(
            "getBranchInventory" to arrayOf<Any>(branchId),
            "getMyBranchInventoryItems" to arrayOf<Any>(""),
            "getInventoryExpectedCatalog" to arrayOf<Any>(branchId, "")
        )
        for ((methodName, args) in candidateCalls) {
            val method = client.javaClass.methods.firstOrNull {
                it.name == methodName && it.parameterTypes.size == args.size
            } ?: continue

            val resp = runCatching { method.invoke(client, *args) }.getOrNull() ?: continue
            val dataObj = runCatching {
                val dField = resp.javaClass.fields.firstOrNull { it.name == "data" }
                dField?.get(resp) as? JSONObject
            }.getOrNull() ?: continue

            val arr = extractItemsArrayFromRoot(dataObj)
            if (arr != null && arr.length() > 0) {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { absorbRawJsonObject(it) }
                }
            }
        }

        // المسار ب: جلب جميع الصفحات من REST API دون التوقف عند أول 50 صفاً
        val baseUrl = resolveServerBaseUrl(client).trimEnd('/')
        val token = resolveAuthToken(client)
        if (baseUrl.isNotBlank()) {
            val endpointTemplates = listOf(
                "$baseUrl/api/v1/items?branch_id=$branchId&per_page=500&limit=500&page=%d",
                "$baseUrl/api/v1/inventory/items?branch_id=$branchId&per_page=500&limit=500&page=%d",
                "$baseUrl/api/v1/jewelry-items?branch_id=$branchId&per_page=500&limit=500&page=%d"
            )

            for (template in endpointTemplates) {
                val seenInEndpoint = HashSet<String>()
                var page = 1
                var gotAnyPage = false

                while (page <= 50) {
                    val url = String.format(Locale.US, template, page)
                    val (code, root) = executeAuthenticatedGet(url, token)
                    if (code !in 200..299 || root == null) break

                    val arr = extractItemsArrayFromRoot(root) ?: break
                    if (arr.length() == 0) break

                    gotAnyPage = true
                    var newItemsAddedInThisPage = 0

                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val rowFingerprint = "${obj.optInt("id", 0)}_${safeJsonString(obj, "rfid_epc", "serial_number", "gtin13")}"
                        if (seenInEndpoint.add(rowFingerprint)) {
                            newItemsAddedInThisPage++
                        }
                        absorbRawJsonObject(obj)
                    }

                    // حماية ضد السيرفرات التي تتجاهل ?page=2 وتعيد نفس الصفحة الأولى
                    if (newItemsAddedInThisPage == 0) break

                    // قراءة معلومات الترقيم من meta أو pagination أو data أو root
                    val metaObj = root.optJSONObject("meta")
                        ?: root.optJSONObject("pagination")
                        ?: root.optJSONObject("data")?.optJSONObject("meta")
                        ?: root.optJSONObject("data")?.optJSONObject("pagination")
                        ?: root.optJSONObject("data")
                        ?: root

                    val lastPage = metaObj.optInt("last_page", metaObj.optInt("total_pages", -1))
                    val totalRows = metaObj.optInt("total", metaObj.optInt("total_items", -1))

                    if (lastPage > 0 && page >= lastPage) break
                    if (totalRows > 0 && seenInEndpoint.size >= totalRows) break

                    page++
                }

                if (gotAnyPage) break
            }
        }

        return ArrayList(merged.values)
    }

    private fun extractItemsArrayFromRoot(root: JSONObject): JSONArray? {
        val dataNode = root.optJSONObject("data")
        return root.optJSONArray("items")
            ?: root.optJSONArray("data")
            ?: root.optJSONArray("products")
            ?: root.optJSONArray("jewelry_items")
            ?: dataNode?.optJSONArray("items")
            ?: dataNode?.optJSONArray("data")
            ?: dataNode?.optJSONArray("products")
            ?: dataNode?.optJSONArray("jewelry_items")
    }

    private fun executeAuthenticatedGet(
        urlStr: String,
        token: String
    ): Pair<Int, JSONObject?> {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 15000
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) {
                    val bearer = if (token.startsWith("Bearer ", true)) token else "Bearer $token"
                    setRequestProperty("Authorization", bearer)
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else ""
            val json = runCatching { JSONObject(rawText) }.getOrNull()
            code to json
        } catch (e: Exception) {
            Log.w(TAG, "GET $urlStr failed: ${e.message}")
            -1 to null
        } finally {
            conn?.disconnect()
        }
    }

    private fun safeJsonString(obj: JSONObject, vararg keys: String): String {
        for (k in keys) {
            if (!obj.has(k) || obj.isNull(k)) continue
            val v = obj.optString(k, "").trim()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) {
                return v
            }
        }
        return ""
    }

    private fun applyCatalogItems(items: List<CatalogJewelryItem>) {
        val nextAll = ConcurrentHashMap<String, CatalogJewelryItem>(items.size * 2)
        val nextByCode = ConcurrentHashMap<String, CatalogJewelryItem>(items.size * 4)

        for (item in items) {
            val primaryKey = buildCanonicalItemKey(item)
            nextAll[primaryKey] = item

            if (item.epc.isNotEmpty()) nextByCode[item.epc.trim().uppercase(Locale.US)] = item
            if (item.tid.isNotEmpty()) nextByCode[item.tid.trim().uppercase(Locale.US)] = item
            if (item.serialNo.isNotEmpty()) nextByCode[item.serialNo.trim().uppercase(Locale.US)] = item
            if (item.gtin.isNotEmpty()) nextByCode[item.gtin.trim().uppercase(Locale.US)] = item
        }

        allCatalogItems.clear()
        allCatalogItems.putAll(nextAll)

        catalogByCode.clear()
        catalogByCode.putAll(nextByCode)

        requestRecomputeImmediate(sortItems = !isScanningState)
    }

    private fun recomputeReconciliationState(sortItems: Boolean) {
        val catalogSnapshot = ArrayList(allCatalogItems.values)
        val scannedSnapshot = HashMap(scannedMetricsByKey)

        var matchedCount = 0
        var missingCount = 0
        var expectedWeight = 0.0
        var scannedWeight = 0.0
        var matchedValueUsd = 0.0
        var totalExpectedValueUsd = 0.0

        val matchedScannedKeys = HashSet<String>(catalogSnapshot.size * 2)
        val matchedList = ArrayList<AuditDisplayItem>(catalogSnapshot.size)
        val missingList = ArrayList<AuditDisplayItem>(catalogSnapshot.size)
        val karatMap = LinkedHashMap<String, MutableKaratAcc>()

        for (item in catalogSnapshot) {
            val key = buildCanonicalItemKey(item)
            val candidateKeys = listOfNotNull(
                key.takeIf { it.isNotEmpty() },
                item.epc.trim().uppercase(Locale.US).takeIf { it.isNotEmpty() },
                item.tid.trim().uppercase(Locale.US).takeIf { it.isNotEmpty() },
                item.serialNo.trim().uppercase(Locale.US).takeIf { it.isNotEmpty() },
                item.gtin.trim().uppercase(Locale.US).takeIf { it.isNotEmpty() }
            ).distinct()

            var matchedKey: String? = null
            var metric: LiveTagMetric? = null
            for (ck in candidateKeys) {
                val found = scannedSnapshot[ck]
                if (found != null) {
                    matchedKey = ck
                    metric = found
                    break
                }
            }

            val isMatched = metric != null
            val normKarat = normalizeKaratLabel(item.karat)
            val acc = karatMap.getOrPut(normKarat) { MutableKaratAcc(normKarat) }

            acc.expectedCount += 1
            acc.expectedWeight += item.weight
            expectedWeight += item.weight
            totalExpectedValueUsd += item.priceUsd

            if (isMatched) {
                matchedCount += 1
                scannedWeight += item.weight
                matchedValueUsd += item.priceUsd

                acc.matchedCount += 1
                acc.scannedWeight += item.weight
                acc.matchedValueUsd += item.priceUsd

                if (matchedKey != null) matchedScannedKeys.add(matchedKey)
                matchedScannedKeys.addAll(candidateKeys)

                matchedList.add(
                    AuditDisplayItem(
                        key = key,
                        itemId = item.itemId,
                        epc = item.epc,
                        tid = item.tid,
                        serialNo = item.serialNo,
                        title = item.title,
                        karat = normKarat,
                        weight = item.weight,
                        priceUsd = item.priceUsd,
                        auditStatus = ItemAuditStatus.MATCHED,
                        rssi = metric!!.rssi,
                        readCount = metric.readCount,
                        tidVerified = metric.tidVerified || item.tid.isNotEmpty(),
                        location = item.location,
                        lastSeenMs = metric.lastSeenMs
                    )
                )
            } else {
                missingCount += 1
                acc.missingCount += 1
                acc.missingValueUsd += item.priceUsd

                missingList.add(
                    AuditDisplayItem(
                        key = key,
                        itemId = item.itemId,
                        epc = item.epc,
                        tid = item.tid,
                        serialNo = item.serialNo,
                        title = item.title,
                        karat = normKarat,
                        weight = item.weight,
                        priceUsd = item.priceUsd,
                        auditStatus = ItemAuditStatus.MISSING,
                        rssi = 0,
                        readCount = 0,
                        tidVerified = false,
                        location = item.location,
                        lastSeenMs = 0L
                    )
                )
            }
        }

        val unregList = ArrayList<AuditDisplayItem>()
        var unregisteredCount = 0
        for ((scannedKey, metric) in scannedSnapshot) {
            val upperKey = scannedKey.trim().uppercase(Locale.US)
            val upperEpc = metric.epc.trim().uppercase(Locale.US)
            if (!matchedScannedKeys.contains(upperKey) && !matchedScannedKeys.contains(upperEpc)) {
                unregisteredCount += 1
                unregList.add(
                    AuditDisplayItem(
                        key = "UNREG_$upperKey",
                        itemId = 0,
                        epc = metric.epc.ifEmpty { upperKey },
                        tid = "",
                        serialNo = "",
                        title = if (isArabicUiState) "بطاقة غير مسجلة في الفرع" else "Unregistered Tag",
                        karat = "—",
                        weight = 0.0,
                        priceUsd = 0.0,
                        auditStatus = ItemAuditStatus.UNREGISTERED,
                        rssi = metric.rssi,
                        readCount = metric.readCount,
                        tidVerified = false,
                        location = "",
                        lastSeenMs = metric.lastSeenMs
                    )
                )
            }
        }

        // الفرز يتم فقط عند توقف المسح لمنع قفز العناصر وبطء LazyColumn أثناء المسح السريع
        if (sortItems) {
            matchedList.sortByDescending { it.lastSeenMs }
            unregList.sortByDescending { it.lastSeenMs }
        }

        val displayList = ArrayList<AuditDisplayItem>(matchedList.size + unregList.size + missingList.size).apply {
            addAll(matchedList)
            addAll(unregList)
            addAll(missingList)
        }

        val expectedCount = catalogSnapshot.size
        val accuracy = if (expectedCount > 0) {
            ((matchedCount.toDouble() / expectedCount.toDouble()) * 100.0).roundToInt()
        } else {
            0
        }

        val karatSummaries = karatMap.values.map {
            KaratSummary(
                karat = it.karat,
                expectedCount = it.expectedCount,
                matchedCount = it.matchedCount,
                missingCount = it.missingCount,
                expectedWeight = it.expectedWeight,
                scannedWeight = it.scannedWeight,
                matchedValueUsd = it.matchedValueUsd,
                missingValueUsd = it.missingValueUsd
            )
        }.sortedByDescending { it.karat.replace("K", "").toIntOrNull() ?: 0 }

        safeRun {
            expectedCountState = expectedCount
            matchedCountState = matchedCount
            missingCountState = missingCount
            unregisteredCountState = unregisteredCount
            accuracyPercentState = accuracy
            expectedWeightState = expectedWeight
            scannedWeightState = scannedWeight
            estimatedValueUsdState = if (matchedValueUsd > 0.0) matchedValueUsd else totalExpectedValueUsd
            karatSummariesState = karatSummaries
            allDisplayItemsState = displayList
        }
    }

    private data class MutableKaratAcc(
        val karat: String,
        var expectedCount: Int = 0,
        var matchedCount: Int = 0,
        var missingCount: Int = 0,
        var expectedWeight: Double = 0.0,
        var scannedWeight: Double = 0.0,
        var matchedValueUsd: Double = 0.0,
        var missingValueUsd: Double = 0.0
    )

    // ═══════════════════════════════════════════════════════════════════
    //  Approval Flow: Fast Screenshot + Server & DB Persistence
    // ═══════════════════════════════════════════════════════════════════

    private fun initiateAuditApproval() {
        if (isFinalizingState) return

        if (expectedCountState == 0 && matchedCountState == 0 && unregisteredCountState == 0) {
            showToast(if (isArabicUiState) "لا توجد بيانات جرد لاعتمادها" else "No inventory data to approve")
            return
        }

        if (isScanningState) {
            stopInventoryScan()
        }

        isFinalizingState = true

        captureAuditScreenshot { screenshotBase64, screenshotFile ->
            finalizeAndSaveAuditSession(screenshotBase64, screenshotFile)
        }
    }

    private fun captureAuditScreenshot(onCaptured: (base64: String?, savedFile: File?) -> Unit) {
        val act = activity
        val rootView = view
        if (act == null || rootView == null || rootView.width <= 0 || rootView.height <= 0) {
            onCaptured(null, null)
            return
        }

        try {
            val bitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
            val window = act.window

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && window != null) {
                val location = IntArray(2)
                rootView.getLocationInWindow(location)
                val rect = Rect(
                    location[0],
                    location[1],
                    location[0] + rootView.width,
                    location[1] + rootView.height
                )

                PixelCopy.request(
                    window,
                    rect,
                    bitmap,
                    { copyResult ->
                        if (copyResult == PixelCopy.SUCCESS) {
                            encodeAndSaveScreenshot(bitmap, onCaptured)
                        } else {
                            runCatching {
                                val canvas = Canvas(bitmap)
                                rootView.draw(canvas)
                            }
                            encodeAndSaveScreenshot(bitmap, onCaptured)
                        }
                    },
                    mainHandler
                )
            } else {
                val canvas = Canvas(bitmap)
                rootView.draw(canvas)
                encodeAndSaveScreenshot(bitmap, onCaptured)
            }
        } catch (e: Exception) {
            Log.e(TAG, "captureAuditScreenshot error", e)
            onCaptured(null, null)
        }
    }

    private fun encodeAndSaveScreenshot(
        rawBitmap: Bitmap,
        onCaptured: (base64: String?, savedFile: File?) -> Unit
    ) {
        if (workerExecutor.isShutdown) {
            if (!rawBitmap.isRecycled) rawBitmap.recycle()
            onCaptured(null, null)
            return
        }

        workerExecutor.execute {
            var scaledBitmap: Bitmap? = null
            try {
                val maxWidth = 640
                scaledBitmap = if (rawBitmap.width > maxWidth) {
                    val ratio = maxWidth.toFloat() / rawBitmap.width.toFloat()
                    val targetHeight = (rawBitmap.height * ratio).roundToInt()
                    Bitmap.createScaledBitmap(rawBitmap, maxWidth, targetHeight, true)
                } else {
                    rawBitmap
                }

                val baos = ByteArrayOutputStream()
                scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 65, baos)
                val bytes = baos.toByteArray()
                val base64Str = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)

                val appCtx = getSafeAppContext()
                var savedFile: File? = null
                if (appCtx != null) {
                    val dir = File(appCtx.cacheDir, "audit_screenshots").apply { mkdirs() }
                    val file = File(dir, "audit_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(file).use { out -> out.write(bytes) }
                    savedFile = file
                }

                safeRun { onCaptured(base64Str, savedFile) }
            } catch (e: Exception) {
                Log.e(TAG, "encodeAndSaveScreenshot error", e)
                safeRun { onCaptured(null, null) }
            } finally {
                if (scaledBitmap != null && scaledBitmap !== rawBitmap && !scaledBitmap.isRecycled) {
                    scaledBitmap.recycle()
                }
                if (!rawBitmap.isRecycled) {
                    rawBitmap.recycle()
                }
            }
        }
    }

    private fun finalizeAndSaveAuditSession(screenshotBase64: String?, screenshotFile: File?) {
        val approvedAtMs = System.currentTimeMillis()
        val durationSec = getCurrentElapsedSeconds()

        val allItems = ArrayList(allDisplayItemsState)
        val matchedList = allItems.filter { it.auditStatus == ItemAuditStatus.MATCHED }
        val missingList = allItems.filter { it.auditStatus == ItemAuditStatus.MISSING }
        val unregList = allItems.filter { it.auditStatus == ItemAuditStatus.UNREGISTERED }

        val expectedCount = expectedCountState
        val matchedCount = matchedList.size
        val missingCount = missingList.size
        val unregCount = unregList.size

        val accuracy = if (expectedCount > 0) {
            ((matchedCount.toDouble() / expectedCount.toDouble()) * 100.0).roundToInt()
        } else 0

        val expectedWeight = expectedWeightState
        val scannedWeight = scannedWeightState
        val missingWeight = (expectedWeight - scannedWeight).coerceAtLeast(0.0)

        val matchedValueUsd = matchedList.sumOf { it.priceUsd }
        val missingValueUsd = missingList.sumOf { it.priceUsd }
        val totalExpectedValueUsd = matchedValueUsd + missingValueUsd

        val riskInfo = evaluateAuditRisk(expectedCount, matchedCount, missingCount, unregCount)

        val payload = buildFullAuditSessionPayload(
            sessionIdOverride = activeServerSessionId,
            sessionUuidOverride = currentSessionUuid,
            branchIdOverride = branchIdState,
            startedAtMsOverride = auditStartedAtMs,
            approvedAtMs = approvedAtMs,
            durationSec = durationSec,
            expectedCount = expectedCount,
            matchedCount = matchedCount,
            missingCount = missingCount,
            unregisteredCount = unregCount,
            accuracy = accuracy,
            expectedWeight = expectedWeight,
            scannedWeight = scannedWeight,
            missingWeight = missingWeight,
            totalExpectedValueUsd = totalExpectedValueUsd,
            matchedValueUsd = matchedValueUsd,
            missingValueUsd = missingValueUsd,
            riskCode = riskInfo.first,
            karatSummaries = karatSummariesState,
            allItems = allItems,
            screenshotBase64 = screenshotBase64
        )

        val netExec = miraExecutor?.networkExecutor ?: workerExecutor
        netExec.execute {
            val outcome = syncAuditSessionWithServer(payload)

            val serverSessionId = if (outcome.sessionId > 0L) {
                activeServerSessionId = outcome.sessionId
                outcome.sessionId
            } else {
                activeServerSessionId
            }

            val finalRiskCode = outcome.riskCode?.takeIf { it.isNotBlank() && it != "null" }
                ?: riskInfo.first

            if (!outcome.success) {
                savePendingAuditOffline(payload)
            }

            val translatedRisk = translateRiskStatus(finalRiskCode, missingCount, expectedCount)

            val report = ReconciledAuditReport(
                sessionId = if (serverSessionId > 0L) serverSessionId else (System.currentTimeMillis() % 100000L),
                sessionUuid = currentSessionUuid,
                branchId = branchIdState,
                branchName = branchNameState,
                auditorName = sessionManager?.username ?: "POS Operator",
                auditTypeLabel = if (isArabicUiState) "جرد شامل" else "Full Audit",
                startedAtMs = auditStartedAtMs,
                approvedAtMs = approvedAtMs,
                durationSeconds = durationSec,
                expectedCount = expectedCount,
                matchedCount = matchedCount,
                missingCount = missingCount,
                unregisteredCount = unregCount,
                accuracyPercent = accuracy,
                expectedWeight = expectedWeight,
                scannedWeight = scannedWeight,
                missingWeight = missingWeight,
                totalExpectedValueUsd = totalExpectedValueUsd,
                matchedValueUsd = matchedValueUsd,
                missingValueUsd = missingValueUsd,
                riskCode = finalRiskCode,
                riskTitleAr = translatedRisk.first,
                riskTitleEn = translatedRisk.second,
                isHighRisk = translatedRisk.third,
                savedOnServer = outcome.success,
                screenshotFilePath = screenshotFile?.absolutePath,
                karatSummaries = karatSummariesState,
                matchedItems = matchedList,
                missingItems = missingList,
                unregisteredItems = unregList
            )

            safeRun {
                isFinalizingState = false
                approvedReportDialogState = report
                playAlertSound(1)

                val appCtx = getSafeAppContext()
                if (appCtx != null) {
                    appCtx.sendBroadcast(
                        Intent("com.example.uhf.REFRESH_INVENTORY").apply {
                            setPackage(appCtx.packageName)
                        }
                    )
                }

                if (outcome.success) {
                    showToast(
                        if (isArabicUiState) "✅ تم اعتماد الجلسة ورفعها للسيرفر بنجاح"
                        else "✅ Session approved & synced with server"
                    )
                } else {
                    val reason = outcome.errorMessage?.takeIf { it.isNotBlank() }
                    showToast(
                        if (reason != null) {
                            if (isArabicUiState) "⚠️ حُفظ محلياً — رد السيرفر: $reason"
                            else "⚠️ Saved locally — Server: $reason"
                        } else {
                            if (isArabicUiState) "📥 تم الاعتماد محلياً وسيُرفع للسيرفر عند توفر الاتصال"
                            else "📥 Approved locally; will sync when online"
                        }
                    )
                }
            }
        }
    }

    private fun buildFullAuditSessionPayload(
        sessionIdOverride: Long,
        sessionUuidOverride: String,
        branchIdOverride: Int,
        startedAtMsOverride: Long,
        approvedAtMs: Long,
        durationSec: Long,
        expectedCount: Int,
        matchedCount: Int,
        missingCount: Int,
        unregisteredCount: Int,
        accuracy: Int,
        expectedWeight: Double,
        scannedWeight: Double,
        missingWeight: Double,
        totalExpectedValueUsd: Double,
        matchedValueUsd: Double,
        missingValueUsd: Double,
        riskCode: String,
        karatSummaries: List<KaratSummary>,
        allItems: List<AuditDisplayItem>,
        screenshotBase64: String?
    ): JSONObject {
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)

        return JSONObject().apply {
            put("action", "FINALIZE_INVENTORY_SESSION")
            put("session_id", sessionIdOverride)
            put("local_uuid", sessionUuidOverride)
            put("branch_id", branchIdOverride)
            put("user_id", sessionManager?.userId ?: 0)
            put("username", sessionManager?.username ?: "")
            put("audit_type", "full")
            put("status", "approved")
            put("started_at", isoFormat.format(Date(startedAtMsOverride)))
            put("approved_at", isoFormat.format(Date(approvedAtMs)))
            put("duration_seconds", durationSec)

            put("expected_count", expectedCount)
            put("matched_count", matchedCount)
            put("missing_count", missingCount)
            put("unregistered_count", unregisteredCount)
            put("accuracy_percent", accuracy)

            put("expected_weight", expectedWeight)
            put("scanned_weight", scannedWeight)
            put("missing_weight", missingWeight)

            put("total_expected_value_usd", totalExpectedValueUsd)
            put("matched_value_usd", matchedValueUsd)
            put("missing_value_usd", missingValueUsd)
            put("risk_status", riskCode)

            if (!screenshotBase64.isNullOrEmpty()) {
                put("screenshot_base64", screenshotBase64)
            }

            val karatArray = JSONArray()
            for (k in karatSummaries) {
                karatArray.put(JSONObject().apply {
                    put("karat", k.karat)
                    put("expected_count", k.expectedCount)
                    put("matched_count", k.matchedCount)
                    put("missing_count", k.missingCount)
                    put("expected_weight", k.expectedWeight)
                    put("scanned_weight", k.scannedWeight)
                    put("matched_value_usd", k.matchedValueUsd)
                    put("missing_value_usd", k.missingValueUsd)
                })
            }
            put("karat_breakdown", karatArray)

            val itemsArray = JSONArray()
            val scannedOnlyArray = JSONArray()
            for (item in allItems) {
                val statusStr = when (item.auditStatus) {
                    ItemAuditStatus.MATCHED -> "matched"
                    ItemAuditStatus.MISSING -> "missing"
                    ItemAuditStatus.UNREGISTERED -> "unregistered"
                }
                itemsArray.put(JSONObject().apply {
                    put("item_id", item.itemId)
                    put("epc", item.epc)
                    put("tid", item.tid)
                    put("serial_no", item.serialNo)
                    put("title", item.title)
                    put("karat", item.karat)
                    put("weight", item.weight)
                    put("price_usd", item.priceUsd)
                    put("status", statusStr)
                    put("rssi", item.rssi)
                    put("read_count", item.readCount)
                    put("tid_verified", item.tidVerified)
                    put("location", item.location)
                })

                if (item.auditStatus != ItemAuditStatus.MISSING) {
                    scannedOnlyArray.put(JSONObject().apply {
                        put("item_id", item.itemId)
                        put("epc", item.epc)
                        put("tid", item.tid)
                        put("serial_no", item.serialNo)
                        put("rssi", item.rssi)
                        put("read_count", item.readCount)
                        put("tid_verified", item.tidVerified)
                    })
                }
            }
            put("items", itemsArray)
            put("scanned_items", scannedOnlyArray)
        }
    }

    private fun syncAuditSessionWithServer(payload: JSONObject): ServerSyncOutcome {
        val client = apiClient
        var sessionId = payload.optLong("session_id", 0L)
        var lastError: String? = null

        if (client != null) {
            val directRes = invokeAnyClientFinalizeMethod(client, payload)
            if (directRes != null && directRes.optBoolean("success", false)) {
                val dataObj = directRes.optJSONObject("data") ?: directRes
                val returnedId = dataObj.optLong("session_id", dataObj.optLong("id", sessionId))
                val risk = dataObj.optString("risk_status", "")
                return ServerSyncOutcome(true, returnedId, risk, null)
            }
        }

        val baseUrl = resolveServerBaseUrl(client)
        val authToken = resolveAuthToken(client)

        if (baseUrl.isBlank()) {
            return ServerSyncOutcome(false, sessionId, null, "Base URL missing")
        }

        val cleanBase = baseUrl.trimEnd('/')
        val targetBranch = payload.optInt("branch_id", branchIdState)
        val targetUuid = payload.optString("local_uuid", currentSessionUuid)

        if (sessionId <= 0L) {
            val startBody = JSONObject().apply {
                put("branch_id", targetBranch)
                put("audit_type", "full")
                put("local_uuid", targetUuid)
                put("expected_count", payload.optInt("expected_count", 0))
            }
            val startPaths = listOf(
                "$cleanBase/api/v1/inventory/sessions/start",
                "$cleanBase/api/v1/inventory/sessions"
            )
            for (url in startPaths) {
                val resp = executeAuthenticatedPost(url, authToken, startBody)
                if (resp.first in 200..299 && resp.second != null) {
                    val root = resp.second!!
                    val data = root.optJSONObject("data") ?: root
                    val newId = data.optLong("session_id", data.optLong("id", 0L))
                    if (newId > 0L) {
                        sessionId = newId
                        payload.put("session_id", newId)
                        break
                    }
                } else if (resp.first > 0) {
                    lastError = extractServerErrorMessage(resp.first, resp.second)
                }
            }
        }

        val scannedItems = payload.optJSONArray("scanned_items")
        if (sessionId > 0L && scannedItems != null && scannedItems.length() > 0) {
            val tagsArray = JSONArray()
            for (i in 0 until scannedItems.length()) {
                val itObj = scannedItems.optJSONObject(i) ?: continue
                val code = itObj.optString("epc", itObj.optString("serial_no", "")).trim()
                if (code.isNotEmpty()) {
                    tagsArray.put(JSONObject().apply {
                        put("code", code)
                        put("rssi", itObj.optInt("rssi", -55).toString())
                    })
                }
            }
            if (tagsArray.length() > 0) {
                val bulkBody = JSONObject().apply { put("tags", tagsArray) }
                val bulkUrl = "$cleanBase/api/v1/inventory/sessions/$sessionId/bulk-scan"
                val bulkResp = executeAuthenticatedPost(bulkUrl, authToken, bulkBody)
                if (bulkResp.first !in 200..299 && bulkResp.first > 0) {
                    lastError = extractServerErrorMessage(bulkResp.first, bulkResp.second)
                }
            }
        }

        val closeUrls = if (sessionId > 0L) {
            listOf(
                "$cleanBase/api/v1/inventory/sessions/$sessionId/close",
                "$cleanBase/api/v1/inventory/audit"
            )
        } else {
            listOf(
                "$cleanBase/api/v1/inventory/audit",
                "$cleanBase/api/v1/inventory/sessions/close"
            )
        }

        for (url in closeUrls) {
            val resp = executeAuthenticatedPost(url, authToken, payload)
            if (resp.first in 200..299 && resp.second != null) {
                val root = resp.second!!
                val data = root.optJSONObject("data") ?: root
                val returnedId = data.optLong("session_id", data.optLong("id", sessionId))
                val risk = data.optString("risk_status", "")
                return ServerSyncOutcome(true, returnedId, risk, null)
            } else if (resp.first > 0 && resp.first != 404) {
                lastError = extractServerErrorMessage(resp.first, resp.second)
            }
        }

        return ServerSyncOutcome(false, sessionId, null, lastError)
    }

    private fun invokeAnyClientFinalizeMethod(
        client: MiraApiClient,
        payload: JSONObject
    ): JSONObject? {
        val methodNames = listOf(
            "finalizeInventorySession",
            "closeInventorySession",
            "submitInventoryAudit",
            "submitInventoryAuditReport",
            "approveInventorySession"
        )
        for (name in methodNames) {
            try {
                val method = client.javaClass.methods.firstOrNull {
                    it.name == name && it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == JSONObject::class.java
                }
                if (method != null) {
                    val res = method.invoke(client, payload) ?: continue
                    if (res is JSONObject) return res
                    val isSuccessField = res.javaClass.fields.firstOrNull { it.name == "isSuccess" }
                    val dataField = res.javaClass.fields.firstOrNull { it.name == "data" }
                    val ok = (isSuccessField?.get(res) as? Boolean) ?: false
                    val dataObj = dataField?.get(res) as? JSONObject
                    return JSONObject().apply {
                        put("success", ok)
                        if (dataObj != null) put("data", dataObj)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Method $name invocation failed: ${e.message}")
            }
        }
        return null
    }

    private fun resolveServerBaseUrl(client: MiraApiClient?): String {
        try {
            if (client != null) {
                val m = client.javaClass.methods.firstOrNull {
                    (it.name == "getBaseUrl" || it.name == "getServerUrl") && it.parameterTypes.isEmpty()
                }
                val fromMethod = m?.invoke(client) as? String
                if (!fromMethod.isNullOrBlank()) return fromMethod

                val f = client.javaClass.declaredFields.firstOrNull {
                    it.name.equals("baseUrl", true) || it.name.equals("BASE_URL", true)
                }
                if (f != null) {
                    f.isAccessible = true
                    val v = f.get(client) as? String
                    if (!v.isNullOrBlank()) return v
                }
            }
        } catch (_: Exception) {
        }
        return try {
            val sm = sessionManager ?: return ""
            val m = sm.javaClass.methods.firstOrNull {
                (it.name == "getBaseUrl" || it.name == "getServerUrl" || it.name == "getApiUrl") &&
                    it.parameterTypes.isEmpty()
            }
            (m?.invoke(sm) as? String) ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun resolveAuthToken(client: MiraApiClient?): String {
        try {
            val sm = sessionManager
            if (sm != null) {
                val m = sm.javaClass.methods.firstOrNull {
                    (it.name == "getToken" || it.name == "getAuthToken" || it.name == "getAccessToken") &&
                        it.parameterTypes.isEmpty()
                }
                val t = m?.invoke(sm) as? String
                if (!t.isNullOrBlank()) return t
            }
            if (client != null) {
                val m = client.javaClass.methods.firstOrNull {
                    (it.name == "getToken" || it.name == "getAuthToken") && it.parameterTypes.isEmpty()
                }
                val t = m?.invoke(client) as? String
                if (!t.isNullOrBlank()) return t
            }
        } catch (_: Exception) {
        }
        return ""
    }

    private fun executeAuthenticatedPost(
        urlStr: String,
        token: String,
        body: JSONObject
    ): Pair<Int, JSONObject?> {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL(urlStr)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 12000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) {
                    val bearer = if (token.startsWith("Bearer ", true)) token else "Bearer $token"
                    setRequestProperty("Authorization", bearer)
                }
            }

            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            val json = runCatching { JSONObject(rawText) }.getOrNull()
            code to json
        } catch (e: Exception) {
            Log.w(TAG, "POST $urlStr failed: ${e.message}")
            -1 to null
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractServerErrorMessage(httpCode: Int, json: JSONObject?): String {
        val msg = json?.optString("message", "")?.takeIf { it.isNotBlank() && it != "null" }
        return if (msg != null) "HTTP $httpCode: $msg" else "HTTP $httpCode"
    }

    private fun savePendingAuditOffline(payload: JSONObject) {
        try {
            val ctx = getSafeAppContext() ?: return
            val dir = File(ctx.filesDir, "pending_audits").apply { mkdirs() }
            val file = File(dir, "pending_${System.currentTimeMillis()}.json")
            file.writeText(payload.toString(), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "savePendingAuditOffline error", e)
        }
    }

    private fun flushPendingAuditsQueue() {
        try {
            val ctx = getSafeAppContext() ?: return
            val dir = File(ctx.filesDir, "pending_audits")
            val files = dir.listFiles()?.filter { it.isFile && it.extension == "json" } ?: return
            for (file in files) {
                val payload = runCatching { JSONObject(file.readText(StandardCharsets.UTF_8)) }.getOrNull()
                if (payload == null) {
                    file.delete()
                    continue
                }
                val res = syncAuditSessionWithServer(payload)
                if (res.success) {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "flushPendingAuditsQueue error: ${e.message}")
        }
    }

    private fun resetAuditSession() {
        stopInventoryScan()
        scannedMetricsByKey.clear()
        readsInLastSecond.set(0)
        currentSessionUuid = UUID.randomUUID().toString()
        activeServerSessionId = 0L
        auditStartedAtMs = System.currentTimeMillis()
        accumulatedElapsedMs = 0L
        currentScanSegmentStartMs = 0L
        elapsedSecondsState = 0L
        tagRatePerSecState = 0
        selectedFilterTabState = AuditFilterTab.ALL
        selectedKaratFilterState = null
        searchQueryState = ""
        requestRecomputeImmediate(sortItems = true)
        showToast(if (isArabicUiState) "🔄 تم تصفير الجلسة لبدء جرد جديد" else "🔄 Audit session reset")
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Detailed PDF & CSV Report Generator
    // ═══════════════════════════════════════════════════════════════════

    private fun exportAndSharePdfReport(report: ReconciledAuditReport) {
        val ctx = context ?: return
        if (workerExecutor.isShutdown) return
        workerExecutor.execute {
            try {
                val pdfFile = generateDetailedPdfFile(ctx, report)
                safeRun {
                    shareGeneratedFile(
                        ctx = ctx,
                        file = pdfFile,
                        mimeType = "application/pdf",
                        chooserTitle = if (isArabicUiState) "مشاركة أو طباعة تقرير الجرد PDF" else "Share or Print Audit PDF"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "exportAndSharePdfReport error", e)
                safeRun {
                    showToast(
                        if (isArabicUiState) "❌ فشل إنشاء تقرير PDF: ${e.message}"
                        else "❌ PDF generation failed: ${e.message}"
                    )
                }
            }
        }
    }

    private fun exportAndShareCsvReport(report: ReconciledAuditReport) {
        val ctx = context ?: return
        if (workerExecutor.isShutdown) return
        workerExecutor.execute {
            try {
                val csvFile = generateDetailedCsvFile(ctx, report)
                safeRun {
                    shareGeneratedFile(
                        ctx = ctx,
                        file = csvFile,
                        mimeType = "text/csv",
                        chooserTitle = if (isArabicUiState) "تصدير تقرير الجرد CSV" else "Export Audit CSV"
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "exportAndShareCsvReport error", e)
                safeRun {
                    showToast(
                        if (isArabicUiState) "❌ فشل تصدير ملف CSV: ${e.message}"
                        else "❌ CSV export failed: ${e.message}"
                    )
                }
            }
        }
    }

    private fun sanitizePdfAscii(raw: String): String {
        return raw.replace(Regex("[^\\x20-\\x7E]"), "").trim().ifEmpty { "-" }
    }

    private fun generateDetailedPdfFile(context: Context, report: ReconciledAuditReport): File {
        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 32f

        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#0F172A")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val subTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#B45309")
            textSize = 10.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#0F172A")
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val bodyRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#1E293B")
            textSize = 9.5f
            textAlign = Paint.Align.RIGHT
        }
        val bodyLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#334155")
            textSize = 8.5f
            textAlign = Paint.Align.LEFT
        }
        val headerBgPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#FEF3C7")
            style = Paint.Style.FILL
        }
        val tableHeaderPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#1E293B")
            style = Paint.Style.FILL
        }
        val tableHeaderTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        val tableHeaderLeftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        val linePaint = Paint().apply {
            color = android.graphics.Color.parseColor("#CBD5E1")
            strokeWidth = 0.8f
        }

        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
        var canvas = page.canvas
        var y = margin

        fun ensureSpace(neededHeight: Float) {
            if (y + neededHeight > pageHeight - margin) {
                doc.finishPage(page)
                pageNum++
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                canvas = page.canvas
                y = margin
            }
        }

        val safeBranch = sanitizePdfAscii(report.branchName)
        val safeAuditor = sanitizePdfAscii(report.auditorName)

        canvas.drawRoundRect(margin, y, pageWidth - margin, y + 66f, 8f, 8f, headerBgPaint)
        canvas.drawText("MIRA TECHNOLOGY — INVENTORY AUDIT REPORT", pageWidth - margin - 12f, y + 24f, titlePaint)
        canvas.drawText(
            "Branch: $safeBranch (#${report.branchId})  |  Session #${report.sessionId}",
            pageWidth - margin - 12f,
            y + 42f,
            subTitlePaint
        )
        canvas.drawText(
            "Auditor: $safeAuditor  |  Date: ${dateFmt.format(Date(report.approvedAtMs))}",
            pageWidth - margin - 12f,
            y + 57f,
            bodyRightPaint
        )
        y += 80f

        canvas.drawText("1. Summary & Risk Assessment", pageWidth - margin, y, sectionPaint)
        y += 16f
        canvas.drawText(
            "Expected: ${report.expectedCount}  |  Matched: ${report.matchedCount}  |  Missing: ${report.missingCount}  |  Extra: ${report.unregisteredCount}",
            pageWidth - margin,
            y,
            bodyRightPaint
        )
        y += 15f
        canvas.drawText(
            String.format(
                Locale.US,
                "Accuracy: %d%%  |  Scanned Wt: %.2fg  |  Expected Wt: %.2fg  |  Diff: %.2fg",
                report.accuracyPercent,
                report.scannedWeight,
                report.expectedWeight,
                report.missingWeight
            ),
            pageWidth - margin,
            y,
            bodyRightPaint
        )
        y += 15f
        canvas.drawText(
            String.format(
                Locale.US,
                "Matched Value: $%,.2f  |  Missing Value: $%,.2f  |  Risk: %s",
                report.matchedValueUsd,
                report.missingValueUsd,
                report.riskCode
            ),
            pageWidth - margin,
            y,
            bodyRightPaint
        )
        y += 18f
        canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
        y += 18f

        if (report.karatSummaries.isNotEmpty()) {
            ensureSpace(60f)
            canvas.drawText("2. Karat Breakdown", pageWidth - margin, y, sectionPaint)
            y += 10f
            canvas.drawRect(margin, y, pageWidth - margin, y + 20f, tableHeaderPaint)
            canvas.drawText("Karat", pageWidth - margin - 10f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Exp", pageWidth - margin - 90f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Match", pageWidth - margin - 160f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Miss", pageWidth - margin - 230f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Scan Wt", pageWidth - margin - 330f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Exp Wt", pageWidth - margin - 430f, y + 14f, tableHeaderTextPaint)
            y += 20f

            for (k in report.karatSummaries) {
                ensureSpace(20f)
                canvas.drawText(sanitizePdfAscii(k.karat), pageWidth - margin - 10f, y + 14f, bodyRightPaint)
                canvas.drawText("${k.expectedCount}", pageWidth - margin - 90f, y + 14f, bodyRightPaint)
                canvas.drawText("${k.matchedCount}", pageWidth - margin - 160f, y + 14f, bodyRightPaint)
                canvas.drawText("${k.missingCount}", pageWidth - margin - 230f, y + 14f, bodyRightPaint)
                canvas.drawText(String.format(Locale.US, "%.2fg", k.scannedWeight), pageWidth - margin - 330f, y + 14f, bodyRightPaint)
                canvas.drawText(String.format(Locale.US, "%.2fg", k.expectedWeight), pageWidth - margin - 430f, y + 14f, bodyRightPaint)
                y += 18f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
            }
            y += 16f
        }

        if (report.missingItems.isNotEmpty()) {
            ensureSpace(50f)
            canvas.drawText("3. Missing Items (${report.missingItems.size})", pageWidth - margin, y, sectionPaint)
            y += 10f
            canvas.drawRect(margin, y, pageWidth - margin, y + 20f, tableHeaderPaint)
            canvas.drawText("Item", pageWidth - margin - 10f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Karat", pageWidth - margin - 180f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Wt", pageWidth - margin - 235f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("USD", pageWidth - margin - 300f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("EPC / Serial", margin + 8f, y + 14f, tableHeaderLeftPaint)
            y += 20f

            for (item in report.missingItems) {
                ensureSpace(20f)
                val cleanTitle = sanitizePdfAscii(item.title).ifEmpty { "Item #${item.itemId}" }
                val shortTitle = if (cleanTitle.length > 26) cleanTitle.take(26) + "..." else cleanTitle
                val codeText = sanitizePdfAscii(item.epc.ifEmpty { item.serialNo })
                canvas.drawText(shortTitle, pageWidth - margin - 10f, y + 14f, bodyRightPaint)
                canvas.drawText(sanitizePdfAscii(item.karat), pageWidth - margin - 180f, y + 14f, bodyRightPaint)
                canvas.drawText(String.format(Locale.US, "%.2fg", item.weight), pageWidth - margin - 235f, y + 14f, bodyRightPaint)
                canvas.drawText(String.format(Locale.US, "$%.0f", item.priceUsd), pageWidth - margin - 300f, y + 14f, bodyRightPaint)
                canvas.drawText(codeText, margin + 6f, y + 14f, bodyLeftPaint)
                y += 18f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
            }
            y += 16f
        }

        if (report.matchedItems.isNotEmpty()) {
            ensureSpace(50f)
            canvas.drawText("4. Matched Items (${report.matchedItems.size})", pageWidth - margin, y, sectionPaint)
            y += 10f
            canvas.drawRect(margin, y, pageWidth - margin, y + 20f, tableHeaderPaint)
            canvas.drawText("Item", pageWidth - margin - 10f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Karat", pageWidth - margin - 175f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("Wt", pageWidth - margin - 225f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("RSSI", pageWidth - margin - 285f, y + 14f, tableHeaderTextPaint)
            canvas.drawText("EPC / Reads", margin + 8f, y + 14f, tableHeaderLeftPaint)
            y += 20f

            for (item in report.matchedItems) {
                ensureSpace(20f)
                val cleanTitle = sanitizePdfAscii(item.title).ifEmpty { "Item #${item.itemId}" }
                val shortTitle = if (cleanTitle.length > 24) cleanTitle.take(24) + "..." else cleanTitle
                val codeText = "${sanitizePdfAscii(item.epc)} (${item.readCount}x)"
                canvas.drawText(shortTitle, pageWidth - margin - 10f, y + 14f, bodyRightPaint)
                canvas.drawText(sanitizePdfAscii(item.karat), pageWidth - margin - 175f, y + 14f, bodyRightPaint)
                canvas.drawText(String.format(Locale.US, "%.2fg", item.weight), pageWidth - margin - 225f, y + 14f, bodyRightPaint)
                canvas.drawText("${item.rssi}dBm", pageWidth - margin - 285f, y + 14f, bodyRightPaint)
                canvas.drawText(codeText, margin + 6f, y + 14f, bodyLeftPaint)
                y += 18f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
            }
            y += 16f
        }

        if (report.unregisteredItems.isNotEmpty()) {
            ensureSpace(45f)
            canvas.drawText("5. Unregistered Tags (${report.unregisteredItems.size})", pageWidth - margin, y, sectionPaint)
            y += 14f
            for (u in report.unregisteredItems) {
                ensureSpace(18f)
                canvas.drawText("EPC: ${sanitizePdfAscii(u.epc)}  |  RSSI: ${u.rssi}dBm  |  Reads: ${u.readCount}x", margin + 6f, y + 12f, bodyLeftPaint)
                y += 16f
            }
        }

        doc.finishPage(page)

        val outDir = File(context.cacheDir, "audit_reports").apply { mkdirs() }
        val outFile = File(outDir, "MIRA_Audit_Session_${report.sessionId}.pdf")
        FileOutputStream(outFile).use { fos -> doc.writeTo(fos) }
        doc.close()
        return outFile
    }

    private fun generateDetailedCsvFile(context: Context, report: ReconciledAuditReport): File {
        val outDir = File(context.cacheDir, "audit_reports").apply { mkdirs() }
        val outFile = File(outDir, "MIRA_Audit_Session_${report.sessionId}.csv")
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        FileOutputStream(outFile).use { fos ->
            fos.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            OutputStreamWriter(fos, StandardCharsets.UTF_8).use { writer ->
                writer.appendLine("MIRA TECHNOLOGY - INVENTORY AUDIT REPORT")
                writer.appendLine("Session ID,#${report.sessionId}")
                writer.appendLine("Branch,\"${report.branchName.replace("\"", "\"\"")}\"")
                writer.appendLine("Auditor,\"${report.auditorName.replace("\"", "\"\"")}\"")
                writer.appendLine("Approved At,\"${dateFmt.format(Date(report.approvedAtMs))}\"")
                writer.appendLine("Expected Count,${report.expectedCount}")
                writer.appendLine("Matched Count,${report.matchedCount}")
                writer.appendLine("Missing Count,${report.missingCount}")
                writer.appendLine("Unregistered Count,${report.unregisteredCount}")
                writer.appendLine("Accuracy %,${report.accuracyPercent}%")
                writer.appendLine("Expected Weight (g),${String.format(Locale.US, "%.2f", report.expectedWeight)}")
                writer.appendLine("Scanned Weight (g),${String.format(Locale.US, "%.2f", report.scannedWeight)}")
                writer.appendLine("Security Assessment,\"${report.riskTitleAr.replace("\"", "\"\"")}\"")
                writer.appendLine()

                writer.appendLine("KARAT BREAKDOWN")
                writer.appendLine("Karat,Expected,Matched,Missing,Scanned Weight (g),Expected Weight (g)")
                for (k in report.karatSummaries) {
                    writer.appendLine(
                        "${k.karat},${k.expectedCount},${k.matchedCount},${k.missingCount}," +
                            "${String.format(Locale.US, "%.2f", k.scannedWeight)}," +
                            "${String.format(Locale.US, "%.2f", k.expectedWeight)}"
                    )
                }
                writer.appendLine()

                writer.appendLine("DETAILED ITEMS LIST")
                writer.appendLine("Status,Title,Karat,Weight (g),Price (USD),Serial No,EPC,TID,TID Verified,RSSI (dBm),Read Count")
                val combined = report.missingItems + report.matchedItems + report.unregisteredItems
                for (item in combined) {
                    val statusAr = when (item.auditStatus) {
                        ItemAuditStatus.MATCHED -> "مطابق (Matched)"
                        ItemAuditStatus.MISSING -> "مفقود (Missing)"
                        ItemAuditStatus.UNREGISTERED -> "غير مسجل (Unregistered)"
                    }
                    val safeTitle = item.title.replace("\"", "\"\"")
                    writer.appendLine(
                        "\"$statusAr\",\"$safeTitle\",${item.karat}," +
                            "${String.format(Locale.US, "%.2f", item.weight)}," +
                            "${String.format(Locale.US, "%.2f", item.priceUsd)}," +
                            "\"${item.serialNo}\",\"${item.epc}\",\"${item.tid}\"," +
                            "${item.tidVerified},${item.rssi},${item.readCount}"
                    )
                }
            }
        }
        return outFile
    }

    private fun shareGeneratedFile(ctx: Context, file: File, mimeType: String, chooserTitle: String) {
        try {
            val authority = "${ctx.packageName}.fileprovider"
            val uri: Uri = FileProvider.getUriForFile(ctx, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, chooserTitle))
        } catch (e: Exception) {
            Log.e(TAG, "shareGeneratedFile error", e)
            showToast(
                if (isArabicUiState) "تم حفظ الملف في: ${file.name}"
                else "File saved: ${file.name}"
            )
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Timer, Snapshot Loop & Navigation
    // ═══════════════════════════════════════════════════════════════════

    private fun startLoops() {
        stopLoops()

        tickerRunnable = object : Runnable {
            override fun run() {
                if (isScanningState) {
                    elapsedSecondsState = getCurrentElapsedSeconds()
                    tagRatePerSecState = readsInLastSecond.getAndSet(0)
                } else {
                    readsInLastSecond.set(0)
                }
                mainHandler.postDelayed(this, 1000L)
            }
        }
        mainHandler.postDelayed(tickerRunnable!!, 1000L)

        snapshotLoopRunnable = object : Runnable {
            override fun run() {
                if (reconcileDirty.get()) {
                    requestRecomputeImmediate(sortItems = !isScanningState)
                }
                mainHandler.postDelayed(this, UI_SNAPSHOT_INTERVAL_MS)
            }
        }
        mainHandler.postDelayed(snapshotLoopRunnable!!, UI_SNAPSHOT_INTERVAL_MS)
    }

    private fun stopLoops() {
        tickerRunnable?.let { mainHandler.removeCallbacks(it) }
        tickerRunnable = null
        snapshotLoopRunnable?.let { mainHandler.removeCallbacks(it) }
        snapshotLoopRunnable = null
    }

    private fun getCurrentElapsedSeconds(): Long {
        val activeSegment = if (isScanningState && currentScanSegmentStartMs > 0L) {
            System.currentTimeMillis() - currentScanSegmentStartMs
        } else 0L
        return (accumulatedElapsedMs + activeSegment) / 1000L
    }

    private fun setupBackHandler() {
        if (activity == null) return
        backPressedCallback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback!!)
    }

    private fun handleBackNavigation() {
        if (approvedReportDialogState != null) {
            approvedReportDialogState = null
            return
        }
        if (isScanningState) {
            stopInventoryScan()
            return
        }
        if (matchedCountState > 0 || unregisteredCountState > 0) {
            showExitConfirmDialogState = true
            return
        }
        navigateAway()
    }

    private fun navigateAway() {
        stopInventoryScan()
        val act = activity as? UHFMainActivity ?: return
        act.setBottomNavVisible(true)
        act.navigationManager?.goToDashboard()
        act.syncCurrentFragment()
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Jetpack Compose Screen & Approval Dialog (Native RTL & LTR)
    // ═══════════════════════════════════════════════════════════════════

    @Composable
    private fun MiraInventoryScreen() {
        val colors = MiraTheme.colors
        val isAr = isArabicUiState
        val composeDir = if (isAr) LayoutDirection.Rtl else LayoutDirection.Ltr

        val filteredItems = remember(
            allDisplayItemsState,
            selectedFilterTabState,
            searchQueryState,
            selectedKaratFilterState
        ) {
            allDisplayItemsState.filter { item ->
                val matchesTab = when (selectedFilterTabState) {
                    AuditFilterTab.ALL -> true
                    AuditFilterTab.MATCHED -> item.auditStatus == ItemAuditStatus.MATCHED
                    AuditFilterTab.MISSING -> item.auditStatus == ItemAuditStatus.MISSING
                    AuditFilterTab.UNREGISTERED -> item.auditStatus == ItemAuditStatus.UNREGISTERED
                }
                val matchesKarat = selectedKaratFilterState == null ||
                    item.karat.equals(selectedKaratFilterState, ignoreCase = true)
                val q = searchQueryState.trim()
                val matchesQuery = q.isEmpty() ||
                    item.title.contains(q, ignoreCase = true) ||
                    item.epc.contains(q, ignoreCase = true) ||
                    item.serialNo.contains(q, ignoreCase = true)
                matchesTab && matchesKarat && matchesQuery
            }
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = colors.backgroundTop
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                InventoryTopHeader(
                    isArabic = isAr,
                    branchId = branchIdState,
                    branchName = branchNameState,
                    powerDbm = activePowerDbmState,
                    isSyncing = isSyncingCatalogState,
                    onSyncClick = { syncBranchCatalogWithServer(silent = false) },
                    onRefreshClick = { requestRecomputeImmediate(sortItems = true) },
                    onBackClick = { handleBackNavigation() }
                )

                InventorySummaryDashboardCard(
                    isArabic = isAr,
                    expectedCount = expectedCountState,
                    matchedCount = matchedCountState,
                    missingCount = missingCountState,
                    unregisteredCount = unregisteredCountState,
                    accuracyPercent = accuracyPercentState,
                    elapsedSeconds = elapsedSecondsState,
                    tagRate = tagRatePerSecState,
                    estimatedValueUsd = estimatedValueUsdState,
                    scannedWeight = scannedWeightState,
                    expectedWeight = expectedWeightState,
                    karatSummaries = karatSummariesState,
                    selectedKarat = selectedKaratFilterState,
                    onKaratToggle = { karat ->
                        selectedKaratFilterState = if (selectedKaratFilterState == karat) null else karat
                    }
                )

                InventoryFilterTabsRow(
                    isArabic = isAr,
                    selectedTab = selectedFilterTabState,
                    allCount = allDisplayItemsState.size,
                    matchedCount = matchedCountState,
                    missingCount = missingCountState,
                    unregisteredCount = unregisteredCountState,
                    onSelectTab = { selectedFilterTabState = it }
                )

                OutlinedTextField(
                    value = searchQueryState,
                    onValueChange = { searchQueryState = it },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                    placeholder = {
                        Text(
                            text = if (isAr) "بحث بالاسم، EPC، الباركود، أو الرقم التسلسلي..."
                            else "Search by name, EPC, barcode, or serial...",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.goldPrimary)
                    },
                    trailingIcon = {
                        if (searchQueryState.isNotEmpty()) {
                            IconButton(onClick = { searchQueryState = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = colors.textSecondary)
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.cardSurface,
                        unfocusedContainerColor = colors.cardSurface.copy(alpha = 0.7f),
                        focusedBorderColor = colors.goldPrimary,
                        unfocusedBorderColor = colors.textSecondary.copy(alpha = 0.25f),
                        cursorColor = colors.goldPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = filteredItems,
                        key = { it.key }
                    ) { item ->
                        InventoryAuditItemCard(
                            isArabic = isAr,
                            item = item
                        )
                    }
                }

                InventoryBottomControlBar(
                    isArabic = isAr,
                    isScanning = isScanningState,
                    isFinalizing = isFinalizingState,
                    onResetClick = { showResetConfirmDialogState = true },
                    onApproveClick = { initiateAuditApproval() },
                    onToggleScanClick = {
                        if (isScanningState) stopInventoryScan() else startInventoryScan()
                    },
                    onPowerSettingsClick = { openInventoryPowerDialog() }
                )
            }
        }

        approvedReportDialogState?.let { report ->
            AuditApprovalResultDialog(
                isArabic = isAr,
                composeDir = composeDir,
                report = report,
                onExportCsv = { exportAndShareCsvReport(report) },
                onExportPdf = { exportAndSharePdfReport(report) },
                onDismiss = { approvedReportDialogState = null }
            )
        }

        if (showResetConfirmDialogState) {
            CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                AlertDialog(
                    onDismissRequest = { showResetConfirmDialogState = false },
                    containerColor = colors.cardSurface,
                    title = {
                        Text(
                            text = if (isAr) "تصفير جلسة الجرد؟" else "Reset Audit Session?",
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                    },
                    text = {
                        Text(
                            text = if (isAr) "سيتم مسح القراءات الحالية والبدء من الصفر."
                            else "Current scanned tags will be cleared.",
                            color = colors.textSecondary
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showResetConfirmDialogState = false
                                resetAuditSession()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444))
                        ) {
                            Text(if (isAr) "تصفير" else "Reset", color = Color.White)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showResetConfirmDialogState = false }) {
                            Text(if (isAr) "إلغاء" else "Cancel", color = colors.textSecondary)
                        }
                    }
                )
            }
        }

        if (showExitConfirmDialogState) {
            CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                AlertDialog(
                    onDismissRequest = { showExitConfirmDialogState = false },
                    containerColor = colors.cardSurface,
                    title = {
                        Text(
                            text = if (isAr) "مغادرة الجرد دون اعتماد؟" else "Leave Without Approving?",
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                    },
                    text = {
                        Text(
                            text = if (isAr) "تمت قراءة $matchedCountState قطعة. هل تريد المغادرة دون حفظ التقرير؟"
                            else "$matchedCountState items scanned. Leave without saving?",
                            color = colors.textSecondary
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showExitConfirmDialogState = false
                                navigateAway()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.goldPrimary)
                        ) {
                            Text(if (isAr) "مغادرة" else "Leave", color = Color(0xFF0A0F1D))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showExitConfirmDialogState = false }) {
                            Text(if (isAr) "البقاء" else "Stay", color = colors.textSecondary)
                        }
                    }
                )
            }
        }
    }

    @Composable
    private fun InventoryTopHeader(
        isArabic: Boolean,
        branchId: Int,
        branchName: String,
        powerDbm: Int,
        isSyncing: Boolean,
        onSyncClick: () -> Unit,
        onRefreshClick: () -> Unit,
        onBackClick: () -> Unit
    ) {
        val colors = MiraTheme.colors

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackClick) {
                Icon(
                    imageVector = if (isArabic) Icons.Rounded.ArrowForward else Icons.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = colors.goldPrimary
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = if (isArabic) "جرد المجوهرات الذكي" else "Smart Jewelry Audit",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.goldPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isArabic) "فرع #$branchId • $branchName • ${powerDbm}dBm"
                    else "Branch #$branchId • $branchName • ${powerDbm}dBm",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(onClick = onRefreshClick) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        tint = colors.textPrimary
                    )
                }
                IconButton(onClick = onSyncClick, enabled = !isSyncing) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        tint = if (isSyncing) colors.goldPrimary else Color(0xFF0EA5E9)
                    )
                }
            }
        }
    }

    @Composable
    private fun InventorySummaryDashboardCard(
        isArabic: Boolean,
        expectedCount: Int,
        matchedCount: Int,
        missingCount: Int,
        unregisteredCount: Int,
        accuracyPercent: Int,
        elapsedSeconds: Long,
        tagRate: Int,
        estimatedValueUsd: Double,
        scannedWeight: Double,
        expectedWeight: Double,
        karatSummaries: List<KaratSummary>,
        selectedKarat: String?,
        onKaratToggle: (String) -> Unit
    ) {
        val colors = MiraTheme.colors

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.25f))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(86.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val sweep = (accuracyPercent.coerceIn(0, 100) / 100f) * 360f
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawArc(
                                color = Color.Gray.copy(alpha = 0.2f),
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = if (accuracyPercent >= 95) Color(0xFF10B981) else Color(0xFFB45309),
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "$accuracyPercent%",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.goldPrimary
                            )
                            Text(
                                text = if (isArabic) "مطابقة" else "Matched",
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = colors.textSecondary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "المتوقع" else "Expected",
                                value = expectedCount.toString(),
                                valueColor = colors.textPrimary
                            )
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "المطابق" else "Matched",
                                value = matchedCount.toString(),
                                valueColor = Color(0xFF10B981)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "المفقود" else "Missing",
                                value = missingCount.toString(),
                                valueColor = Color(0xFFEF4444)
                            )
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "زائد/مخالف" else "Extra",
                                value = unregisteredCount.toString(),
                                valueColor = Color(0xFFF59E0B)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.Start) {
                        val mins = elapsedSeconds / 60
                        val secs = elapsedSeconds % 60
                        Text(
                            text = String.format(Locale.US, "%02d:%02d", mins, secs),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "$tagRate tag/s",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (isArabic) "القيمة التقديرية" else "Est. Value",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                        Text(
                            text = String.format(Locale.US, "$%,.0f", estimatedValueUsd),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF10B981)
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = if (isArabic) "الوزن المقروء / المتوقع" else "Scanned / Expected Wt",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                        Text(
                            text = String.format(Locale.US, "%.2fg / %.2fg", scannedWeight, expectedWeight),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.goldPrimary
                        )
                    }
                }

                if (karatSummaries.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (k in karatSummaries) {
                            val isSelected = selectedKarat.equals(k.karat, ignoreCase = true)
                            val labelNum = k.karat.replace("K", "")
                            Surface(
                                modifier = Modifier.clickable { onKaratToggle(k.karat) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) colors.goldPrimary.copy(alpha = 0.22f)
                                else colors.backgroundTop.copy(alpha = 0.6f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) colors.goldPrimary else colors.textSecondary.copy(alpha = 0.2f)
                                )
                            ) {
                                Text(
                                    text = if (isArabic) {
                                        "عيار $labelNum  ${k.matchedCount}/${k.expectedCount} (${String.format(Locale.US, "%.1fg", k.scannedWeight)})"
                                    } else {
                                        "${k.karat}  ${k.matchedCount}/${k.expectedCount} (${String.format(Locale.US, "%.1fg", k.scannedWeight)})"
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.goldPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun MiniStatTile(
        modifier: Modifier = Modifier,
        label: String,
        value: String,
        valueColor: Color
    ) {
        val colors = MiraTheme.colors
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(10.dp),
            color = colors.backgroundTop.copy(alpha = 0.55f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = valueColor
                )
            }
        }
    }

    @Composable
    private fun InventoryFilterTabsRow(
        isArabic: Boolean,
        selectedTab: AuditFilterTab,
        allCount: Int,
        matchedCount: Int,
        missingCount: Int,
        unregisteredCount: Int,
        onSelectTab: (AuditFilterTab) -> Unit
    ) {
        val colors = MiraTheme.colors
        val tabs = listOf(
            Triple(AuditFilterTab.ALL, if (isArabic) "الكل ($allCount)" else "All ($allCount)", colors.goldPrimary),
            Triple(AuditFilterTab.MATCHED, if (isArabic) "مطابق ($matchedCount)" else "Matched ($matchedCount)", Color(0xFF10B981)),
            Triple(AuditFilterTab.MISSING, if (isArabic) "مفقود ($missingCount)" else "Missing ($missingCount)", Color(0xFFEF4444)),
            Triple(AuditFilterTab.UNREGISTERED, if (isArabic) "غير مسجل ($unregisteredCount)" else "Extra ($unregisteredCount)", Color(0xFFF59E0B))
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for ((tab, title, accent) in tabs) {
                val active = selectedTab == tab
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectTab(tab) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (active) accent.copy(alpha = 0.16f) else Color.Transparent,
                    border = BorderStroke(
                        1.dp,
                        if (active) accent else colors.textSecondary.copy(alpha = 0.16f)
                    )
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) accent else colors.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    @Composable
    private fun InventoryAuditItemCard(
        isArabic: Boolean,
        item: AuditDisplayItem
    ) {
        val colors = MiraTheme.colors
        val (statusText, statusColor) = when (item.auditStatus) {
            ItemAuditStatus.MATCHED -> (if (isArabic) "مطابق" else "Matched") to Color(0xFF10B981)
            ItemAuditStatus.MISSING -> (if (isArabic) "مفقود" else "Missing") to Color(0xFFEF4444)
            ItemAuditStatus.UNREGISTERED -> (if (isArabic) "غير مسجل" else "Unregistered") to Color(0xFFF59E0B)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.3f))
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = colors.goldPrimary.copy(alpha = 0.18f)
                        ) {
                            val kNum = item.karat.replace("K", "")
                            Text(
                                text = if (isArabic && kNum != "—") "عيار $kNum" else item.karat,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.goldPrimary
                            )
                        }
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = statusColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = statusText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (item.weight > 0.0) {
                            Text(
                                text = String.format(Locale.US, "%.2fg", item.weight),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.goldPrimary
                            )
                        }
                        if (item.priceUsd > 0.0) {
                            Text(
                                text = String.format(Locale.US, "$%,.0f", item.priceUsd),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF10B981)
                            )
                        }
                        Text(
                            text = item.epc.ifEmpty { item.serialNo },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    if (item.auditStatus != ItemAuditStatus.MISSING) {
                        Text(
                            text = "${item.rssi}dBm • ${item.readCount}x",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary
                        )
                    } else {
                        Text(
                            text = if (isArabic) "لم يُقرأ في الجلسة" else "Not scanned",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFEF4444)
                        )
                    }
                }

                if (item.tidVerified) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isArabic) "فحص TID ✓" else "TID Verified ✓",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.goldPrimary
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun InventoryBottomControlBar(
        isArabic: Boolean,
        isScanning: Boolean,
        isFinalizing: Boolean,
        onResetClick: () -> Unit,
        onApproveClick: () -> Unit,
        onToggleScanClick: () -> Unit,
        onPowerSettingsClick: () -> Unit
    ) {
        val colors = MiraTheme.colors

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.cardSurface,
            shadowElevation = 10.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onToggleScanClick,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isScanning) Color(0xFFDC2626) else colors.goldPrimary,
                        contentColor = if (isScanning) Color.White else Color(0xFF0A0F1D)
                    )
                ) {
                    Icon(
                        imageVector = if (isScanning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isScanning) {
                            if (isArabic) "إيقاف" else "Stop"
                        } else {
                            if (isArabic) "بدء" else "Start"
                        },
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Button(
                    onClick = onApproveClick,
                    enabled = !isFinalizing,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF047857),
                        contentColor = Color.White
                    )
                ) {
                    if (isFinalizing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Rounded.CloudDone, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isArabic) "اعتماد" else "Approve",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                OutlinedButton(
                    onClick = onResetClick,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(20.dp))
                }

                OutlinedButton(
                    onClick = onPowerSettingsClick,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    @Composable
    private fun AuditApprovalResultDialog(
        isArabic: Boolean,
        composeDir: LayoutDirection,
        report: ReconciledAuditReport,
        onExportCsv: () -> Unit,
        onExportPdf: () -> Unit,
        onDismiss: () -> Unit
    ) {
        val colors = MiraTheme.colors

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                    border = BorderStroke(1.5.dp, colors.goldPrimary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF059669)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = if (isArabic) "تم اعتماد تقرير الجرد" else "Inventory Report Approved",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.goldPrimary,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = if (isArabic) "رقم الجلسة: #${report.sessionId}" else "Session ID: #${report.sessionId}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = if (isArabic) "نسبة المطابقة: ${report.accuracyPercent}%"
                            else "Match Accuracy: ${report.accuracyPercent}%",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF10B981)
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = if (isArabic) {
                                "المتوقع: ${report.expectedCount}  |  المطابق: ${report.matchedCount}  |  المفقود: ${report.missingCount}"
                            } else {
                                "Expected: ${report.expectedCount}  |  Matched: ${report.matchedCount}  |  Missing: ${report.missingCount}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Text(
                            text = String.format(
                                Locale.US,
                                if (isArabic) "الوزن المقروء: %.2fg من %.2fg" else "Scanned Weight: %.2fg / %.2fg",
                                report.scannedWeight,
                                report.expectedWeight
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        val riskBg = if (report.isHighRisk) Color(0xFFEF4444).copy(alpha = 0.14f)
                        else Color(0xFF10B981).copy(alpha = 0.14f)
                        val riskFg = if (report.isHighRisk) Color(0xFFEF4444) else Color(0xFF10B981)

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = riskBg,
                            border = BorderStroke(1.dp, riskFg.copy(alpha = 0.4f))
                        ) {
                            Text(
                                text = if (isArabic) report.riskTitleAr else report.riskTitleEn,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = riskFg,
                                textAlign = TextAlign.Center
                            )
                        }

                        if (report.screenshotFilePath != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = if (isArabic) "📸 تم توثيق الجلسة بلقطة شاشة وحفظ التفاصيل"
                                else "📸 Session verified with screenshot & full item log",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = colors.backgroundTop.copy(alpha = 0.5f),
                            border = BorderStroke(1.dp, colors.textSecondary.copy(alpha = 0.2f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (isArabic) "تصدير وطباعة التقرير التفصيلي"
                                        else "Export & Print Detailed Report",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.goldPrimary
                                    )
                                    Text(
                                        text = "#${report.sessionId}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = onExportPdf,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp),
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.goldPrimary,
                                            contentColor = Color(0xFF0A0F1D)
                                        )
                                    ) {
                                        Icon(
                                            Icons.Rounded.Print,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (isArabic) "PDF / طباعة" else "PDF / Print",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = onExportCsv,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(46.dp),
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 10.dp),
                                        border = BorderStroke(1.dp, colors.goldPrimary)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Download,
                                            contentDescription = null,
                                            tint = colors.goldPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "CSV",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = colors.goldPrimary
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Button(
                            onClick = onDismiss,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.goldPrimary,
                                contentColor = Color(0xFF0A0F1D)
                            )
                        ) {
                            Text(
                                text = if (isArabic) "تم" else "Done",
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Risk Evaluation, Cache Extraction & Utilities
    // ═══════════════════════════════════════════════════════════════════

    private fun evaluateAuditRisk(
        expected: Int,
        matched: Int,
        missing: Int,
        unregistered: Int
    ): Triple<String, String, Boolean> {
        if (expected == 0) {
            return Triple("no_expected_items", "لا توجد قطع مسجلة للفرع", false)
        }
        val missingRatio = missing.toDouble() / expected.toDouble()
        return when {
            missing == 0 && unregistered == 0 ->
                Triple("verified_clean", "مطابقة تامة 100% — المخزون سليم", false)
            missingRatio > 0.25 ->
                Triple("security_breach_possible", "تنبيه: عجز مرتفع يتطلب مراجعة فورية", true)
            missing > 0 ->
                Triple("minor_variance", "يوجد فارق جرد ($missing قطعة غير مقروءة)", true)
            else ->
                Triple("unregistered_detected", "تم رصد بطاقات غير مسجلة في الفرع", true)
        }
    }

    private fun translateRiskStatus(
        riskCode: String,
        missingCount: Int,
        expectedCount: Int
    ): Triple<String, String, Boolean> {
        return when (riskCode.lowercase(Locale.US)) {
            "verified_clean" ->
                Triple("مطابقة تامة 100% — المخزون سليم", "100% Verified Clean", false)
            "security_breach_possible" ->
                Triple("تنبيه: عجز مرتفع يتطلب مراجعة أمنية", "Alert: High Variance — Review Required", true)
            "minor_variance" ->
                Triple("فارق جرد جزئي ($missingCount من $expectedCount مفقود)", "Partial Variance ($missingCount missing)", true)
            "unregistered_detected" ->
                Triple("تنبيه: بطاقات غير مسجلة بالفرع", "Alert: Unregistered Tags Found", true)
            else -> evaluateAuditRisk(expectedCount, expectedCount - missingCount, missingCount, 0)
        }
    }

    private fun parseCatalogJsonObject(obj: JSONObject, branchId: Int): CatalogJewelryItem? {
        val deletedAt = safeJsonString(obj, "deleted_at")
        if (deletedAt.isNotEmpty()) return null

        val itemBranch = obj.optInt("branch_id", branchId)
        if (itemBranch > 0 && itemBranch != branchId) return null

        val status = safeJsonString(obj, "vault_status", "status").ifEmpty { "in_stock" }.lowercase(Locale.US)
        if (status == "sold" || status == "exited" || status == "deleted") return null

        val id = obj.optInt("id", obj.optInt("item_id", 0))
        val epc = safeJsonString(obj, "rfid_epc", "epc_final", "epc")
        val tid = safeJsonString(obj, "tag_tid", "tid")
        val serial = safeJsonString(obj, "serial_number", "serial")
        val gtin = safeJsonString(obj, "gtin13", "gtin", "barcode")
        val title = safeJsonString(obj, "item_title", "title")
            .ifEmpty { if (isArabicUiState) "قطعة مجوهرات #$id" else "Jewelry Item #$id" }
        val karat = safeJsonString(obj, "gold_karat", "karat").ifEmpty { "21K" }

        val weight = listOf("gross_weight_grams", "net_weight_grams", "weight", "gross_weight")
            .map { obj.optDouble(it, 0.0) }
            .firstOrNull { !it.isNaN() && it > 0.0 } ?: 0.0

        var priceUsd = listOf("retail_price_usd", "retail_price", "price_usd")
            .map { obj.optDouble(it, 0.0) }
            .firstOrNull { !it.isNaN() && it > 0.0 } ?: 0.0
        if (priceUsd <= 0.0 && weight > 0.0) {
            priceUsd = estimateItemUsdPrice(karat, weight)
        }
        val location = safeJsonString(obj, "current_location", "location", "zone")

        return CatalogJewelryItem(
            itemId = id,
            epc = epc,
            tid = tid,
            serialNo = serial,
            gtin = gtin,
            title = title,
            karat = karat,
            weight = weight,
            priceUsd = priceUsd,
            location = location,
            status = status
        )
    }

    private fun extractBranchItemsFromCache(
        cache: MiraLocalItemCache,
        branchId: Int
    ): List<CatalogJewelryItem> {
        val result = ArrayList<CatalogJewelryItem>()
        try {
            val rawItems = cache.getAllItems(branchId)
            for (obj in rawItems) {
                parseCatalogJsonObject(obj, branchId)?.let { result.add(it) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "extractBranchItemsFromCache error", e)
        }
        return result
    }

    private fun invokeSyncManagerRefresh(syncManager: MiraItemSyncManager, branchId: Int) {
        try {
            val latch = CountDownLatch(1)
            syncManager.syncAllItems(branchId, object : MiraItemSyncManager.SyncCallback {
                override fun onSyncComplete(itemCount: Int) {
                    latch.countDown()
                }

                override fun onSyncError(error: String) {
                    Log.w(TAG, "syncAllItems warning: $error")
                    latch.countDown()
                }
            })
            latch.await(12, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.w(TAG, "invokeSyncManagerRefresh warning: ${e.message}")
        }
    }

    private fun estimateItemUsdPrice(karat: String, weight: Double): Double {
        val pm = priceManager ?: return 0.0
        val kNum = karat.uppercase(Locale.US).replace("K", "").toIntOrNull() ?: 21
        return try {
            val ratePerGram = pm.getGoldPricePerGram(kNum)
            if (ratePerGram > 0.0) ratePerGram * weight else 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    private fun normalizeKaratLabel(raw: String): String {
        val clean = raw.trim().uppercase(Locale.US)
        return when {
            clean.contains("24") -> "24K"
            clean.contains("22") -> "22K"
            clean.contains("21") -> "21K"
            clean.contains("18") -> "18K"
            clean.contains("14") -> "14K"
            clean.isEmpty() -> "21K"
            clean.endsWith("K") -> clean
            else -> "${clean}K"
        }
    }

    private fun getActiveBranchId(): Int {
        return try {
            branchesManager?.activeBranchId ?: 1
        } catch (_: Exception) {
            1
        }
    }

    private fun getSafeAppContext(): Context? {
        return try {
            context?.applicationContext
        } catch (_: Exception) {
            null
        }
    }

    private fun isFragmentAlive(): Boolean {
        return isAdded && !isRemoving && !isDetached &&
            activity != null && !requireActivity().isFinishing && !requireActivity().isDestroyed
    }

    private fun safeRun(r: Runnable) {
        try {
            activity?.runOnUiThread {
                if (isFragmentAlive()) {
                    r.run()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun showToast(msg: String) {
        PosUIManager.toast(context, msg)
    }

    private fun playAlertSound(id: Int) {
        try {
            (activity as? UHFMainActivity)?.playSound(id)
        } catch (_: Exception) {
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Public API — تُستدعى من UHFMainActivity
    // ═══════════════════════════════════════════════════════════════════

    fun isCurrentlyScanning(): Boolean = isScanningState

    fun isScanning(): Boolean = isScanningState

    fun stopScanning() {
        stopInventoryScan()
    }

    fun getScannedCount(): Int = scannedMetricsByKey.size

    fun showArchiveReportsPublic() {
        try {
            val appCtx = getSafeAppContext() ?: return
            val dir = File(appCtx.cacheDir, "audit_reports")
            val files = dir.listFiles()
                ?.filter { it.isFile && (it.extension == "pdf" || it.extension == "csv") }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()

            if (files.isEmpty()) {
                showToast(if (isArabicUiState) "📂 لا توجد تقارير محفوظة بعد" else "📂 No archived reports yet")
                return
            }

            val latest = files.first()
            val mime = if (latest.extension == "pdf") "application/pdf" else "text/csv"
            shareGeneratedFile(
                ctx = appCtx,
                file = latest,
                mimeType = mime,
                chooserTitle = if (isArabicUiState)
                    "مشاركة آخر تقرير (${files.size} إجمالي)"
                else
                    "Share latest report (${files.size} total)"
            )
        } catch (e: Exception) {
            Log.e(TAG, "showArchiveReportsPublic error", e)
            showToast(if (isArabicUiState) "⚠️ تعذر فتح الأرشيف" else "⚠️ Failed to open archive")
        }
    }

    fun showInventoryScannerSettings() {
        openInventoryPowerDialog()
    }

    fun showInventorySessionSettings() {
        try {
            val appCtx = getSafeAppContext() ?: return
            val s = MiraReaderSettings.getInstance(appCtx)
            val rfLinkLabel = MiraReaderSettings.RFLINK_LABELS.getOrNull(s.rfLink) ?: "?"
            val currentPower = readControlledInventoryPower(appCtx)
            val summary = if (isArabicUiState) {
                buildString {
                    appendLine("📊 إعدادات جلسة المسح الحالية:")
                    appendLine("• Session: S${s.session}   |   Target: ${if (s.target == 0) "A" else "B"}")
                    appendLine("• Q: ${s.qValue} (${if (s.qMode == 0) "ثابت" else "ديناميكي"})")
                    appendLine("• Miller: ${s.miller}   |   LinkFreq: ${s.linkFreq}")
                    appendLine("• RFLink: $rfLinkLabel")
                    append("• القدرة المعتمدة للجرد: $currentPower dBm")
                }
            } else {
                buildString {
                    appendLine("📊 Session Settings:")
                    appendLine("• Session: S${s.session}   |   Target: ${if (s.target == 0) "A" else "B"}")
                    appendLine("• Q: ${s.qValue} (${if (s.qMode == 0) "fixed" else "dynamic"})")
                    appendLine("• Miller: ${s.miller}   |   LinkFreq: ${s.linkFreq}")
                    appendLine("• RFLink: $rfLinkLabel")
                    append("• Audit Power: $currentPower dBm")
                }
            }
            showToast(summary)
        } catch (e: Exception) {
            Log.e(TAG, "showInventorySessionSettings error", e)
            showToast(if (isArabicUiState) "⚠️ تعذر عرض إعدادات الجلسة" else "⚠️ Failed to show session settings")
        }
    }
}
