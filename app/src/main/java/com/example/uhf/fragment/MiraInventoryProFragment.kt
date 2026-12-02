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
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Base64
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontFamily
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
import com.example.uhf.manager.*
import com.example.uhf.tools.DeviceDetector
import com.example.uhf.tools.MiraLanguageHelper
import com.example.uhf.tools.SessionManager
import com.example.uhf.ui.theme.MiraJewelryTheme
import com.example.uhf.ui.theme.MiraTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * MiraInventoryProFragment v6.0 — Autonomous Hardware Isolation & Full-Screen Edition
 * • سيطرة حصرية ومستقلة تماماً على قارئ RFID مع تفعيل EPC+TID عند الدخول واستعادة الحالة الأصلية عند الخروج
 * • إخفاء شريط القائمة السفلي للتطبيق (Host Bottom Navigation) طوال فترة الجرد واستعادته تلقائياً
 * • نافذة إعدادات متكاملة (EPC+TID / Power 5-33dBm / Session S0-S3 / Target / Q / RFLink)
 * • تحييد إطار البداية المبتور (3008) + مطابقة مزدوجة O(1) + رادار تتبع صوتي وبصري (Geiger Locator)
 */
class MiraInventoryProFragment : MiraBaseFragment() {

    companion object {
        private const val TAG = "MiraInventoryPro"
        private const val PREFS_DRAFT = "MIRA_INV_PRO_DRAFT_V6"
        private const val KEY_EPC_TID_MODE = "inv_epc_tid_dual_mode"

        private const val KEYCODE_RFID_TRIGGER_1 = 139
        private const val KEYCODE_RFID_TRIGGER_2 = 280
        private const val KEYCODE_RFID_TRIGGER_3 = 293
        private const val KEYCODE_RFID_TRIGGER_4 = 294

        private const val UI_SNAPSHOT_INTERVAL_MS = 260L
        private const val AUTO_SAVE_DRAFT_INTERVAL_MS = 15_000L
        private const val BEEP_COOLDOWN_MS = 105L
        private const val TRIGGER_DEBOUNCE_MS = 180L
        private const val DEFAULT_INVENTORY_POWER_DBM = 27

        private val HEX_CLEAN_REGEX = Regex("[^0-9A-Fa-f]")
        private val TID_HEX_REGEX = Regex("^[0-9A-F]{12,32}$")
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
        @Volatile var epc: String,
        @Volatile var tid: String,
        @Volatile var rssi: Int,
        @Volatile var readCount: Int,
        @Volatile var tidVerified: Boolean,
        val firstSeenMs: Long,
        @Volatile var lastSeenMs: Long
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

    private data class SavedHostReaderSnapshot(
        val powerDbm: Int,
        val session: Int,
        val target: Int,
        val qValue: Int,
        val qMode: Int,
        val rfLink: Int
    )

    // ═══════════════════════════════════════════════════════════════════
    //  Executors (Serialized Hardware Thread + Background Worker)
    // ═══════════════════════════════════════════════════════════════════
    private val sdkExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MIRA-INV-SDK").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
        }
    }

    private val workerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MIRA-INV-WORKER").apply {
            priority = Thread.NORM_PRIORITY
            isDaemon = true
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val reconcileDirty = AtomicBoolean(false)
    private val isRecomputing = AtomicBoolean(false)
    private val readsInLastSecond = AtomicInteger(0)
    private val lastBeepTimestampMs = AtomicLong(0L)
    private val lastDraftSaveMs = AtomicLong(0L)

    @Volatile private var lastTriggerToggleMs: Long = 0L
    @Volatile private var isInventoryOwnerActive: Boolean = false
    @Volatile private var denseSessionConfigured: Boolean = false
    @Volatile private var savedHostSnapshot: SavedHostReaderSnapshot? = null

    // Radar state for locating missing items
    @Volatile private var radarTargetEpc: String = ""
    @Volatile private var radarTargetTid: String = ""
    @Volatile private var radarTargetTitle: String = ""
    @Volatile private var radarLastRssi: Int = -95
    @Volatile private var radarLastSeenMs: Long = 0L

    private var sessionManager: SessionManager? = null
    private var branchesManager: MiraBranchesManager? = null
    private var priceManager: MiraPriceManager? = null
    private var apiClient: MiraApiClient? = null
    private var rfidManager: RFIDManager? = null
    private var rfidListener: MiraIRFIDReader.OnTagReadListener? = null
    private var backPressedCallback: OnBackPressedCallback? = null

    // Weak references to hidden host bottom navigation views (Zero Activity Leak)
    private val hiddenHostNavViews = ArrayList<Pair<WeakReference<View>, Int>>()

    // O(1) Lookups
    private val catalogByCode = ConcurrentHashMap<String, CatalogJewelryItem>()
    private val allCatalogItems = ConcurrentHashMap<String, CatalogJewelryItem>()
    private val scannedMetricsByKey = ConcurrentHashMap<String, LiveTagMetric>()
    private val unregisteredAliasMap = ConcurrentHashMap<String, String>()

    @Volatile private var currentSessionUuid: String = UUID.randomUUID().toString()
    @Volatile private var activeServerSessionId: Long = 0L
    @Volatile private var auditStartedAtMs: Long = System.currentTimeMillis()
    @Volatile private var accumulatedElapsedMs: Long = 0L
    @Volatile private var currentScanSegmentStartMs: Long = 0L

    // ═══════════════════════════════════════════════════════════════════
    //  Reactive Compose UI States
    // ═══════════════════════════════════════════════════════════════════
    private var isArabicUiState by mutableStateOf(true)
    private var branchNameState by mutableStateOf("")
    private var branchIdState by mutableIntStateOf(1)
    private var isScanningState by mutableStateOf(false)
    private var isSyncingCatalogState by mutableStateOf(false)
    private var isFinalizingState by mutableStateOf(false)
    private var hasRfidHardwareState by mutableStateOf(true)
    private var isRfidReadyState by mutableStateOf(false)

    // Controlled Reader Settings States
    private var activePowerDbmState by mutableIntStateOf(DEFAULT_INVENTORY_POWER_DBM)
    private var epcTidDualModeState by mutableStateOf(true)
    private var readerSessionState by mutableIntStateOf(1)
    private var readerTargetState by mutableIntStateOf(0)
    private var readerQValueState by mutableIntStateOf(4)
    private var readerQModeState by mutableIntStateOf(1)
    private var readerRfLinkState by mutableIntStateOf(0)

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

    // Radar UI state
    private var radarActiveState by mutableStateOf(false)
    private var radarTitleState by mutableStateOf("")
    private var radarSignalPctState by mutableIntStateOf(0)
    private var radarRssiState by mutableIntStateOf(-95)

    // Dialogs
    private var showAdvancedSettingsDialogState by mutableStateOf(false)
    private var selectedItemDetailState by mutableStateOf<AuditDisplayItem?>(null)
    private var approvedReportDialogState by mutableStateOf<ReconciledAuditReport?>(null)
    private var showResetConfirmDialogState by mutableStateOf(false)
    private var showExitConfirmDialogState by mutableStateOf(false)
    private var restoreDraftJsonState by mutableStateOf<JSONObject?>(null)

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
        val appCtx = ctx.applicationContext
        val arabic = resolveIsArabic(ctx)
        isArabicUiState = arabic
        loadInventoryReaderPreferences(appCtx)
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

        val appCtx = requireContext().applicationContext
        isArabicUiState = resolveIsArabic(appCtx)
        sessionManager = SessionManager(appCtx)
        branchesManager = MiraBranchesManager.getInstance(appCtx)
        priceManager = MiraPriceManager.getInstance(appCtx)
        apiClient = MiraApiClient.getInstance(appCtx)

        branchIdState = getActiveBranchId()
        branchNameState = branchesManager?.activeBranchDisplayName?.takeIf { it.isNotBlank() }
            ?: if (isArabicUiState) "المعرض الرئيسي" else "Main Branch"
        loadInventoryReaderPreferences(appCtx)

        hasRfidHardwareState = runCatching { DeviceDetector.isRfidHardwareSupported() }.getOrDefault(true)

        setupRfidManager(appCtx)
        setupBackHandler()

        // إقلاع فوري من الكاش المحلي (< 20ms) مع جلب تلقائي فقط إذا كان الكاش فارغاً بالكامل
        loadCatalogFromLocalCache(checkDraftRestore = true, syncIfEmpty = true)
    }

    override fun onResume() {
        super.onResume()
        try {
            isArabicUiState = resolveIsArabic(context)
            hideHostBottomNavigation()

            val newBranchId = getActiveBranchId()
            if (newBranchId != branchIdState && !isScanningState) {
                branchIdState = newBranchId
                branchNameState = branchesManager?.activeBranchDisplayName?.takeIf { it.isNotBlank() }
                    ?: if (isArabicUiState) "المعرض الرئيسي" else "Main Branch"
                loadCatalogFromLocalCache(checkDraftRestore = false, syncIfEmpty = true)
            }

            (activity as? UHFMainActivity)?.setActiveInventoryFragment(this)
            acquireExclusiveReaderOwnership()
            startLoops()
        } catch (e: Exception) {
            Log.e(TAG, "onResume error", e)
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            if (isScanningState) {
                stopInventoryScan()
            } else {
                scheduleDraftAutoSave(force = true)
            }
            stopLoops()
            releaseExclusiveReaderOwnership(unregisterListener = false)
            restoreHostBottomNavigation()
            (activity as? UHFMainActivity)?.setActiveInventoryFragment(null)
        } catch (e: Exception) {
            Log.e(TAG, "onPause error", e)
        }
    }

    override fun onDestroyView() {
        try {
            if (currentScanSegmentStartMs > 0L) {
                accumulatedElapsedMs += (System.currentTimeMillis() - currentScanSegmentStartMs)
                currentScanSegmentStartMs = 0L
            }
            isScanningState = false
            stopLoops()
            restoreHostBottomNavigation()

            backPressedCallback?.let {
                it.isEnabled = false
                it.remove()
            }
            backPressedCallback = null

            releaseExclusiveReaderOwnership(unregisterListener = true)
            reconcileDirty.set(false)
            mainHandler.removeCallbacksAndMessages(null)
        } catch (e: Exception) {
            Log.e(TAG, "onDestroyView error", e)
        }
        super.onDestroyView()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!sdkExecutor.isShutdown) sdkExecutor.shutdown()
        if (!workerExecutor.isShutdown) workerExecutor.shutdown()
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Host Bottom Navigation Hiding & Restoration (Zero-Leak)
    // ═══════════════════════════════════════════════════════════════════

    private fun hideHostBottomNavigation() {
        val act = activity ?: return
        if (hiddenHostNavViews.isNotEmpty()) {
            for ((ref, _) in hiddenHostNavViews) {
                ref.get()?.visibility = View.GONE
            }
            return
        }

        // 1. محاولة استدعاء أي دالة مخصصة في UHFMainActivity إن وُجدت
        runCatching {
            val hideMethod = act.javaClass.methods.firstOrNull {
                (it.name == "hideBottomNavigation" || it.name == "hideBottomNav") && it.parameterTypes.isEmpty()
            }
            hideMethod?.invoke(act)
        }

        // 2. البحث الآمن في شجرة واجهة الـ Activity خارج حاوية شاشة الجرد
        val contentRoot = act.findViewById<ViewGroup>(android.R.id.content) ?: return
        val ownFragmentRoot = view
        collectAndHideNavViews(contentRoot, ownFragmentRoot)
    }

    private fun collectAndHideNavViews(node: View, ownFragmentRoot: View?) {
        if (ownFragmentRoot != null && (node === ownFragmentRoot || isDescendantOf(node, ownFragmentRoot))) {
            return
        }

        val className = node.javaClass.name
        val resName = runCatching {
            if (node.id != View.NO_ID) node.resources.getResourceEntryName(node.id).lowercase(Locale.US) else ""
        }.getOrDefault("")

        val isBottomNavWidget = className.contains("BottomNavigationView") ||
            className.contains("NavigationBarView") ||
            resName == "bottom_nav" ||
            resName == "bottom_navigation" ||
            resName == "bottom_navigation_view" ||
            resName == "nav_view" ||
            resName == "bottom_bar" ||
            resName == "bottombar" ||
            resName == "tab_bar"

        if (isBottomNavWidget && node.visibility != View.GONE) {
            hiddenHostNavViews.add(WeakReference(node) to node.visibility)
            node.visibility = View.GONE
            return
        }

        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                collectAndHideNavViews(node.getChildAt(i), ownFragmentRoot)
            }
        }
    }
    private fun isDescendantOf(child: View, ancestor: View): Boolean {
        var current: android.view.ViewParent? = child.parent
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }
    private fun restoreHostBottomNavigation() {
        val act = activity
        if (act != null) {
            runCatching {
                val showMethod = act.javaClass.methods.firstOrNull {
                    (it.name == "showBottomNavigation" || it.name == "showBottomNav") && it.parameterTypes.isEmpty()
                }
                showMethod?.invoke(act)
            }
        }

        for ((ref, originalVis) in hiddenHostNavViews) {
            ref.get()?.visibility = originalVis
        }
        hiddenHostNavViews.clear()
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Exclusive Reader Ownership & Independent RF Configuration
    // ═══════════════════════════════════════════════════════════════════

    private fun loadInventoryReaderPreferences(appCtx: Context) {
        try {
            val settings = MiraReaderSettings.getInstance(appCtx)
            activePowerDbmState = settings.inventoryPowerDbm.takeIf { it > 0 } ?: DEFAULT_INVENTORY_POWER_DBM
            readerSessionState = settings.session.coerceIn(0, 3)
            readerTargetState = settings.target.coerceIn(0, 1)
            readerQValueState = settings.qValue.coerceIn(0, 15)
            readerQModeState = settings.qMode.coerceIn(0, 1)
            readerRfLinkState = settings.rfLink.coerceAtLeast(0)

            val prefs = appCtx.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
            epcTidDualModeState = prefs.getBoolean(KEY_EPC_TID_MODE, true)
        } catch (e: Exception) {
            Log.w(TAG, "loadInventoryReaderPreferences warning: ${e.message}")
        }
    }

    private fun acquireExclusiveReaderOwnership() {
        isInventoryOwnerActive = true
        if (!hasRfidHardwareState) return
        val manager = rfidManager ?: return
        val appCtx = getSafeAppContext() ?: return

        loadInventoryReaderPreferences(appCtx)
        val targetPower = activePowerDbmState
        val targetEpcTid = epcTidDualModeState
        val targetSession = readerSessionState
        val targetTarget = readerTargetState
        val targetQVal = readerQValueState
        val targetQMode = readerQModeState
        val targetRfLink = readerRfLinkState

        manager.ensureReady(object : RFIDManager.ReadyCallback {
            override fun onReady(reader: MiraIRFIDReader) {
                safeRun { isRfidReadyState = true }
                if (sdkExecutor.isShutdown) return

                sdkExecutor.execute {
                    runCatching {
                        // 1. إيقاف أي مسح عالق من شاشة سابقة فوراً
                        if (manager.isScanning) {
                            runCatching { manager.stopScan() }
                        }

                        // 2. حفظ إعدادات القارئ السابقة مرة واحدة لاستعادتها عند الخروج
                        val settings = MiraReaderSettings.getInstance(appCtx)
                        if (savedHostSnapshot == null) {
                            savedHostSnapshot = SavedHostReaderSnapshot(
                                powerDbm = settings.powerDbm.takeIf { it > 0 } ?: targetPower,
                                session = settings.session,
                                target = settings.target,
                                qValue = settings.qValue,
                                qMode = settings.qMode,
                                rfLink = settings.rfLink
                            )
                        }

                        // 3. تطبيق إعدادات الجرد الحصرية على القارئ
                        settings.session = targetSession
                        settings.target = targetTarget
                        settings.qValue = targetQVal
                        settings.qMode = targetQMode
                        settings.rfLink = targetRfLink

                        manager.configureDenseJewelrySession()
                        denseSessionConfigured = true

                        applyHardwareParametersInternal(
                            manager = manager,
                            powerDbm = targetPower,
                            epcTidDual = targetEpcTid,
                            session = targetSession,
                            target = targetTarget,
                            qValue = targetQVal,
                            qMode = targetQMode,
                            rfLink = targetRfLink
                        )
                    }
                }
            }

            override fun onError(reason: String) {
                Log.w(TAG, "acquireExclusiveReaderOwnership warning: $reason")
            }
        })
    }

    private fun releaseExclusiveReaderOwnership(unregisterListener: Boolean) {
        isInventoryOwnerActive = false
        val manager = rfidManager
        val listener = rfidListener
        if (unregisterListener && listener != null) {
            manager?.removeListener(listener)
            rfidListener = null
        }

        val wasDense = denseSessionConfigured
        val snapshot = savedHostSnapshot
        denseSessionConfigured = false
        savedHostSnapshot = null
        val appCtx = getSafeAppContext()

        if (manager != null && !sdkExecutor.isShutdown) {
            sdkExecutor.execute {
                runCatching {
                    if (manager.isScanning) {
                        runCatching { manager.stopScan() }
                    }
                    if (wasDense) {
                        runCatching { manager.clearDenseJewelrySession() }
                    }
                    // إعادة القارئ لوضع EPC القياسي
                    invokeHardwareMethodOnTargets(
                        listOfNotNull(manager, BaseTabFragmentActivity.getSharedReader()),
                        listOf("setEPCMode", "disableEpcAndTid", "setSingleEpcMode")
                    )
                    if (snapshot != null) {
                        if (appCtx != null) {
                            val s = MiraReaderSettings.getInstance(appCtx)
                            s.powerDbm = snapshot.powerDbm
                            s.session = snapshot.session
                            s.target = snapshot.target
                            s.qValue = snapshot.qValue
                            s.qMode = snapshot.qMode
                            s.rfLink = snapshot.rfLink
                        }
                        manager.setPower(snapshot.powerDbm)
                        BaseTabFragmentActivity.getSharedReader()?.setPower(snapshot.powerDbm)
                    }
                }
            }
        }
    }

    private fun applyAndPersistInventorySettings(
        newPower: Int,
        epcTidDual: Boolean,
        session: Int,
        target: Int,
        qValue: Int,
        qMode: Int,
        rfLink: Int
    ) {
        val clampedPower = newPower.coerceIn(5, 33)
        val clampedSession = session.coerceIn(0, 3)
        val clampedTarget = target.coerceIn(0, 1)
        val clampedQ = qValue.coerceIn(0, 15)
        val clampedQMode = qMode.coerceIn(0, 1)
        val clampedRfLink = rfLink.coerceAtLeast(0)

        activePowerDbmState = clampedPower
        epcTidDualModeState = epcTidDual
        readerSessionState = clampedSession
        readerTargetState = clampedTarget
        readerQValueState = clampedQ
        readerQModeState = clampedQMode
        readerRfLinkState = clampedRfLink

        val appCtx = getSafeAppContext() ?: return
        try {
            val settings = MiraReaderSettings.getInstance(appCtx)
            settings.inventoryPowerDbm = clampedPower
            settings.session = clampedSession
            settings.target = clampedTarget
            settings.qValue = clampedQ
            settings.qMode = clampedQMode
            settings.rfLink = clampedRfLink

            appCtx.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_EPC_TID_MODE, epcTidDual)
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "applyAndPersistInventorySettings warning: ${e.message}")
        }

        val manager = rfidManager ?: return
        if (!sdkExecutor.isShutdown) {
            sdkExecutor.execute {
                runCatching {
                    val wasRunning = manager.isScanning
                    if (wasRunning) {
                        runCatching { manager.stopScan() }
                    }
                    if (!denseSessionConfigured) {
                        manager.configureDenseJewelrySession()
                        denseSessionConfigured = true
                    }
                    applyHardwareParametersInternal(
                        manager = manager,
                        powerDbm = clampedPower,
                        epcTidDual = epcTidDual,
                        session = clampedSession,
                        target = clampedTarget,
                        qValue = clampedQ,
                        qMode = clampedQMode,
                        rfLink = clampedRfLink
                    )
                    if (wasRunning && isScanningState) {
                        manager.startScan(object : RFIDManager.ReadyCallback {
                            override fun onReady(reader: MiraIRFIDReader) {}
                            override fun onError(reason: String) {}
                        })
                    }
                }
            }
        }
    }

    private fun applyHardwareParametersInternal(
        manager: RFIDManager,
        powerDbm: Int,
        epcTidDual: Boolean,
        session: Int,
        target: Int,
        qValue: Int,
        qMode: Int,
        rfLink: Int
    ) {
        val shared = BaseTabFragmentActivity.getSharedReader()
        val targets = listOfNotNull(manager, shared)

        manager.setPower(powerDbm)
        shared?.setPower(powerDbm)

        // تفعيل أو تعطيل قراءة EPC + TID المزدوجة على شريحة UHF
        if (epcTidDual) {
            invokeHardwareMethodOnTargets(
                targets,
                listOf("setEPCAndTIDMode", "enableEpcAndTid", "setDualBankMode", "setEpcTidMode")
            )
            invokeHardwareBooleanMethodOnTargets(
                targets,
                listOf("setEpcTidMode", "setReadTid", "enableTid"),
                true
            )
        } else {
            invokeHardwareMethodOnTargets(
                targets,
                listOf("setEPCMode", "disableEpcAndTid", "setSingleEpcMode")
            )
            invokeHardwareBooleanMethodOnTargets(
                targets,
                listOf("setEpcTidMode", "setReadTid", "enableTid"),
                false
            )
        }

        // تطبيق معاملات Gen2 (Session / Target / Q / RFLink)
        invokeHardwareIntMethodOnTargets(targets, listOf("setSession"), session)
        invokeHardwareIntMethodOnTargets(targets, listOf("setTarget"), target)
        invokeHardwareIntMethodOnTargets(targets, listOf("setQValue", "setQ"), qValue)
        invokeHardwareIntMethodOnTargets(targets, listOf("setQMode"), qMode)
        invokeHardwareIntMethodOnTargets(targets, listOf("setRFLink", "setRfLink"), rfLink)
        invokeHardwareMethodOnTargets(targets, listOf("applySettings", "applyReaderSettings"))
    }

    private fun invokeHardwareMethodOnTargets(targets: List<Any>, methodNames: List<String>) {
        for (target in targets) {
            for (name in methodNames) {
                try {
                    val m = target.javaClass.methods.firstOrNull {
                        it.name == name && it.parameterTypes.isEmpty()
                    }
                    if (m != null) {
                        m.invoke(target)
                        break
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun invokeHardwareBooleanMethodOnTargets(targets: List<Any>, methodNames: List<String>, value: Boolean) {
        for (target in targets) {
            for (name in methodNames) {
                try {
                    val m = target.javaClass.methods.firstOrNull {
                        it.name == name && it.parameterTypes.size == 1 &&
                            (it.parameterTypes[0] == Boolean::class.javaPrimitiveType || it.parameterTypes[0] == Boolean::class.java)
                    }
                    if (m != null) {
                        m.invoke(target, value)
                        break
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun invokeHardwareIntMethodOnTargets(targets: List<Any>, methodNames: List<String>, value: Int) {
        for (target in targets) {
            for (name in methodNames) {
                try {
                    val m = target.javaClass.methods.firstOrNull {
                        it.name == name && it.parameterTypes.size == 1 &&
                            (it.parameterTypes[0] == Int::class.javaPrimitiveType || it.parameterTypes[0] == Int::class.java)
                    }
                    if (m != null) {
                        m.invoke(target, value)
                        break
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  RFID Listener Setup & Hardware Trigger
    // ═══════════════════════════════════════════════════════════════════

    private fun setupRfidManager(appCtx: Context) {
        rfidManager = RFIDManager.getInstance(appCtx)
        rfidManager?.let { manager ->
            isRfidReadyState = manager.isReady
            val listener = object : MiraIRFIDReader.OnTagReadListener {
                override fun onTagRead(epc: String, rssi: Int) {
                    if (isInventoryOwnerActive && isScanningState && !isFinalizingState) {
                        onTagScanned(epc, rssi)
                    }
                }

                override fun onScanStarted() {
                    if (isInventoryOwnerActive) {
                        safeRun { isScanningState = true }
                    }
                }

                override fun onScanStopped() {
                    if (isInventoryOwnerActive) {
                        safeRun {
                            isScanningState = false
                            requestRecomputeImmediate(sortItems = true)
                        }
                    }
                }

                override fun onConnectionChanged(connected: Boolean) {
                    if (isInventoryOwnerActive) {
                        safeRun { isRfidReadyState = connected }
                    }
                }

                override fun onError(error: String) {
                    if (isInventoryOwnerActive) {
                        Log.e(TAG, "RFID Error: $error")
                    }
                }
            }
            rfidListener = listener
            manager.addListener(listener)
        }
    }

    override fun myOnKeyDwon(keyCode: Int, event: KeyEvent): Boolean {
        if (!isInventoryOwnerActive) return false

        val isTrigger = keyCode == KEYCODE_RFID_TRIGGER_1 ||
            keyCode == KEYCODE_RFID_TRIGGER_2 ||
            keyCode == KEYCODE_RFID_TRIGGER_3 ||
            keyCode == KEYCODE_RFID_TRIGGER_4

        if (!isTrigger) return false

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (approvedReportDialogState != null || showAdvancedSettingsDialogState || isFinalizingState) {
                return false
            }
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
        if (!isInventoryOwnerActive || isScanningState || isFinalizingState || sdkExecutor.isShutdown) return

        val appCtx = getSafeAppContext()
        if (appCtx != null) {
            loadInventoryReaderPreferences(appCtx)
        }
        val controlledPower = activePowerDbmState
        val controlledEpcTid = epcTidDualModeState
        val controlledSession = readerSessionState
        val controlledTarget = readerTargetState
        val controlledQVal = readerQValueState
        val controlledQMode = readerQModeState
        val controlledRfLink = readerRfLinkState

        currentScanSegmentStartMs = System.currentTimeMillis()
        isScanningState = true

        sdkExecutor.execute {
            try {
                if (manager.isScanning) {
                    runCatching { manager.stopScan() }
                }
                if (!denseSessionConfigured) {
                    manager.configureDenseJewelrySession()
                    denseSessionConfigured = true
                }
                applyHardwareParametersInternal(
                    manager = manager,
                    powerDbm = controlledPower,
                    epcTidDual = controlledEpcTid,
                    session = controlledSession,
                    target = controlledTarget,
                    qValue = controlledQVal,
                    qMode = controlledQMode,
                    rfLink = controlledRfLink
                )

                manager.startScan(object : RFIDManager.ReadyCallback {
                    override fun onReady(reader: MiraIRFIDReader) {
                        safeRun {
                            isRfidReadyState = true
                            isScanningState = true
                            playThrottledBeep(isAlert = false)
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
            scheduleDraftAutoSave(force = true)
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
    //  Zero-Lag O(1) Dual-Identity Ingestion (EPC + TID + Anti-3008)
    // ═══════════════════════════════════════════════════════════════════

    private fun normalizeHexIdentifier(raw: String): String {
        val trimmed = raw.trim().uppercase(Locale.US)
        if (trimmed.isEmpty()) return ""
        return if (trimmed.contains(":") || trimmed.contains(" ")) {
            trimmed.replace(HEX_CLEAN_REGEX, "")
        } else {
            trimmed
        }
    }

    private fun normalizeRssi(rawRssi: Int): Int {
        if (rawRssi == 0) return -60
        var r = rawRssi
        if (r < -120) r /= 10
        if (r > 0) r = -r
        return r.coerceIn(-105, -20)
    }

    private fun findCatalogItem(cleanEpc: String, cleanTid: String): CatalogJewelryItem? {
        if (cleanEpc.isNotEmpty()) {
            catalogByCode[cleanEpc]?.let { return it }
        }
        if (cleanTid.isNotEmpty()) {
            catalogByCode[cleanTid]?.let { return it }
            if (cleanTid.length >= 24) {
                catalogByCode[cleanTid.substring(0, 24)]?.let { return it }
            }
        }
        return null
    }

    fun onTagScanned(rawPayload: String?, rssi: Int = -55) {
        if (rawPayload.isNullOrBlank() || isFinalizingState) return

        var epcPart = rawPayload.trim()
        var tidPart = ""
        var parsedRssi = rssi

        if (epcPart.contains("|")) {
            val parts = epcPart.split("|")
            epcPart = parts[0].trim()
            if (parts.size > 1) {
                val p1 = parts[1].trim().uppercase(Locale.US).replace(HEX_CLEAN_REGEX, "")
                if (TID_HEX_REGEX.matches(p1)) {
                    tidPart = p1
                    if (parts.size > 2) {
                        parsedRssi = parts[2].trim().toIntOrNull() ?: rssi
                    }
                } else {
                    parsedRssi = parts[1].trim().toIntOrNull() ?: rssi
                }
            }
        } else if (epcPart.contains("TID:", ignoreCase = true)) {
            val segments = epcPart.split(",", ";")
            for (seg in segments) {
                val s = seg.trim()
                when {
                    s.startsWith("EPC:", ignoreCase = true) -> epcPart = s.substring(4).trim()
                    s.startsWith("TID:", ignoreCase = true) -> tidPart = s.substring(4).trim()
                    s.startsWith("RSSI:", ignoreCase = true) -> parsedRssi = s.substring(5).trim().toIntOrNull() ?: rssi
                }
            }
        }

        var cleanEpc = normalizeHexIdentifier(epcPart)
        val cleanTid = tidPart.trim().uppercase(Locale.US).replace(HEX_CLEAN_REGEX, "")
        val safeRssi = normalizeRssi(parsedRssi)

        // استبعاد كلمة التحكم المبتورة (3008) كـ EPC مع السماح بمطابقتها عبر TID
        if (cleanEpc == "3008") {
            cleanEpc = ""
        }

        if (cleanEpc.isEmpty() && cleanTid.isEmpty()) return

        val now = System.currentTimeMillis()
        readsInLastSecond.incrementAndGet()

        if (radarTargetEpc.isNotEmpty() || radarTargetTid.isNotEmpty()) {
            val epcHit = radarTargetEpc.isNotEmpty() && cleanEpc.isNotEmpty() && radarTargetEpc == cleanEpc
            val tidHit = radarTargetTid.isNotEmpty() && (
                (cleanTid.isNotEmpty() && (radarTargetTid == cleanTid || radarTargetTid.take(24) == cleanTid.take(24))) ||
                    (cleanEpc.isNotEmpty() && radarTargetTid == cleanEpc)
                )
            if (epcHit || tidHit) {
                radarLastRssi = safeRssi
                radarLastSeenMs = now
                playGeigerProximityBeep(safeRssi)
            }
        }

        val catalogItem = findCatalogItem(cleanEpc, cleanTid)
        val canonicalKey: String = if (catalogItem != null) {
            buildCanonicalItemKey(catalogItem)
        } else {
            val existingAlias = (if (cleanEpc.isNotEmpty()) unregisteredAliasMap[cleanEpc] else null)
                ?: (if (cleanTid.isNotEmpty()) unregisteredAliasMap[cleanTid] else null)
                ?: (if (cleanTid.length >= 24) unregisteredAliasMap[cleanTid.substring(0, 24)] else null)

            if (existingAlias != null) {
                existingAlias
            } else {
                val chosen = cleanEpc.ifEmpty { cleanTid }
                if (cleanEpc.isNotEmpty()) unregisteredAliasMap.putIfAbsent(cleanEpc, chosen)
                if (cleanTid.isNotEmpty()) {
                    unregisteredAliasMap.putIfAbsent(cleanTid, chosen)
                    if (cleanTid.length >= 24) {
                        unregisteredAliasMap.putIfAbsent(cleanTid.substring(0, 24), chosen)
                    }
                }
                chosen
            }
        }

        val existing = scannedMetricsByKey[canonicalKey]
        if (existing == null) {
            val resolvedEpc = catalogItem?.epc?.ifEmpty { catalogItem.serialNo.ifEmpty { cleanEpc } } ?: cleanEpc
            val resolvedTid = catalogItem?.tid?.ifEmpty { cleanTid } ?: cleanTid
            val newMetric = LiveTagMetric(
                epc = resolvedEpc,
                tid = resolvedTid,
                rssi = safeRssi,
                readCount = 1,
                tidVerified = (catalogItem != null && catalogItem.tid.isNotEmpty()) || cleanTid.isNotEmpty(),
                firstSeenMs = now,
                lastSeenMs = now
            )
            val prev = scannedMetricsByKey.putIfAbsent(canonicalKey, newMetric)
            if (prev == null) {
                playThrottledBeep(isAlert = catalogItem == null)
                reconcileDirty.set(true)
            } else {
                mergeMetricUpdate(prev, cleanEpc, cleanTid, safeRssi, now)
            }
        } else {
            mergeMetricUpdate(existing, cleanEpc, cleanTid, safeRssi, now)
        }
    }

    private fun mergeMetricUpdate(
        target: LiveTagMetric,
        cleanEpc: String,
        cleanTid: String,
        safeRssi: Int,
        now: Long
    ) {
        target.readCount += 1
        if (safeRssi > target.rssi) {
            target.rssi = safeRssi
        }
        target.lastSeenMs = now

        var upgraded = false
        if (target.epc.isEmpty() && cleanEpc.isNotEmpty()) {
            target.epc = cleanEpc
            upgraded = true
        }
        if (target.tid.isEmpty() && cleanTid.isNotEmpty()) {
            target.tid = cleanTid
            target.tidVerified = true
            upgraded = true
        }

        if (upgraded || target.readCount % 25 == 0) {
            reconcileDirty.set(true)
        }
    }

    fun onBarcodeScanned(rawCode: String?) {
        if (rawCode.isNullOrBlank()) return
        onTagScanned(rawCode.trim(), -40)
        requestRecomputeImmediate(sortItems = !isScanningState)
    }

    private fun startRadarForItem(item: AuditDisplayItem) {
        val normEpc = normalizeHexIdentifier(item.epc)
        radarTargetEpc = if (normEpc == "3008") "" else normEpc
        radarTargetTid = item.tid.trim().uppercase(Locale.US).replace(HEX_CLEAN_REGEX, "")
        radarTargetTitle = item.title
        radarLastRssi = -95
        radarLastSeenMs = 0L

        radarActiveState = true
        radarTitleState = item.title
        radarSignalPctState = 0
        radarRssiState = -95

        if (!isScanningState) {
            startInventoryScan()
        }
    }

    private fun stopRadarMode() {
        radarTargetEpc = ""
        radarTargetTid = ""
        radarTargetTitle = ""
        radarActiveState = false
        radarSignalPctState = 0
    }

    private fun playGeigerProximityBeep(rssi: Int) {
        val clamped = min(-30, max(-85, rssi))
        val intervalMs = 45L + ((-30 - clamped) * 6L)
        val now = System.currentTimeMillis()
        val last = lastBeepTimestampMs.get()
        if (now - last >= intervalMs && lastBeepTimestampMs.compareAndSet(last, now)) {
            playAlertSound(1)
            vibratePulse(25L)
        }
    }

    private fun playThrottledBeep(isAlert: Boolean) {
        val now = System.currentTimeMillis()
        val last = lastBeepTimestampMs.get()
        if (now - last >= BEEP_COOLDOWN_MS && lastBeepTimestampMs.compareAndSet(last, now)) {
            playAlertSound(if (isAlert) 2 else 1)
            vibratePulse(if (isAlert) 65L else 25L)
        }
    }

    private fun buildCanonicalItemKey(item: CatalogJewelryItem): String {
        val normEpc = normalizeHexIdentifier(item.epc)
        val base = when {
            normEpc.isNotEmpty() && normEpc != "3008" -> normEpc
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
    //  100% Instant Local SQLite Boot + Safe Remote Sync
    // ═══════════════════════════════════════════════════════════════════

    private fun loadCatalogFromLocalCache(checkDraftRestore: Boolean, syncIfEmpty: Boolean) {
        val appCtx = getSafeAppContext() ?: return
        val targetBranchId = getActiveBranchId()
        if (workerExecutor.isShutdown) return

        workerExecutor.execute {
            try {
                val cache = MiraLocalItemCache.getInstance(appCtx)
                var cachedList = extractBranchItemsFromCache(cache, targetBranchId)
                if (cachedList.isEmpty() && targetBranchId != 0) {
                    cachedList = extractBranchItemsFromCache(cache, 0)
                }
                applyCatalogItems(cachedList)

                if (checkDraftRestore && scannedMetricsByKey.isEmpty()) {
                    checkPendingDraftSnapshot()
                }

                if (cachedList.isEmpty() && syncIfEmpty) {
                    safeRun { syncBranchCatalogWithServer(silent = true) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "loadCatalogFromLocalCache error", e)
            }
        }
    }

    private fun syncBranchCatalogWithServer(silent: Boolean) {
        val appCtx = getSafeAppContext() ?: return
        val targetBranchId = getActiveBranchId()
        if (isSyncingCatalogState || workerExecutor.isShutdown) return

        safeRun { isSyncingCatalogState = true }

        workerExecutor.execute {
            try {
                flushPendingAuditsQueue()

                val cache = MiraLocalItemCache.getInstance(appCtx)
                val mergedByKey = LinkedHashMap<String, CatalogJewelryItem>()

                for (item in extractBranchItemsFromCache(cache, targetBranchId)) {
                    val k = buildCanonicalItemKey(item)
                    if (k.isNotEmpty()) mergedByKey[k] = item
                }

                val client = apiClient ?: MiraApiClient.getInstance(appCtx)
                if (client != null) {
                    val remoteItems = fetchBranchCatalogSafely(client, cache, targetBranchId)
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
                            if (isArabicUiState) "✅ تم تحديث المخزون (${allCatalogItems.size} قطعة)"
                            else "✅ Catalog updated (${allCatalogItems.size} items)"
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "syncBranchCatalogWithServer error", e)
                safeRun {
                    isSyncingCatalogState = false
                    if (!silent) {
                        showToast(
                            if (isArabicUiState) "⚠️ تعذر الاتصال بالسيرفر، يستمر العمل محلياً"
                            else "⚠️ Server unreachable, continuing offline"
                        )
                    }
                }
            }
        }
    }

    private fun fetchBranchCatalogSafely(
        client: MiraApiClient,
        cache: MiraLocalItemCache,
        branchId: Int
    ): List<CatalogJewelryItem> {
        val merged = LinkedHashMap<String, CatalogJewelryItem>()
        val rawBatch = JSONArray()
        val seenIds = HashSet<String>()
        var page = 1

        while (page <= 25) {
            val endpoint = "/branches/$branchId/inventory/items?page=$page&per_page=200"
            val resp = runCatching { client.getWithAuth(endpoint) }.getOrNull()
            if (resp == null || !resp.isSuccess || resp.data == null) break

            val arr = extractItemsArrayFromRoot(resp.data) ?: break
            if (arr.length() == 0) break

            var addedInPage = 0
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (!obj.has("branch_id") || obj.isNull("branch_id") || obj.optInt("branch_id", 0) <= 0) {
                    obj.put("branch_id", branchId)
                }

                val dedup = "${obj.optInt("id", 0)}_${safeJsonString(obj, "rfid_epc", "serial_number", "gtin13")}"
                if (seenIds.add(dedup)) {
                    addedInPage++
                    rawBatch.put(obj)
                }

                val parsed = parseCatalogJsonObject(obj, branchId) ?: continue
                val key = buildCanonicalItemKey(parsed)
                if (key.isNotEmpty()) {
                    merged[key] = parsed
                }
            }

            if (addedInPage == 0) break

            val metaObj = resp.data.optJSONObject("meta")
                ?: resp.data.optJSONObject("pagination")
                ?: resp.data
            val lastPage = metaObj.optInt("last_page", metaObj.optInt("total_pages", -1))
            val totalRows = metaObj.optInt("total", metaObj.optInt("total_items", -1))

            if (lastPage > 0 && page >= lastPage) break
            if (totalRows > 0 && seenIds.size >= totalRows) break
            page++
        }

        if (rawBatch.length() > 0) {
            runCatching { cache.cacheAllItems(rawBatch) }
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
        val nextAll = ConcurrentHashMap<String, CatalogJewelryItem>(max(16, items.size * 2))
        val nextByCode = ConcurrentHashMap<String, CatalogJewelryItem>(max(16, items.size * 4))

        for (item in items) {
            val primaryKey = buildCanonicalItemKey(item)
            nextAll[primaryKey] = item

            val uEpc = normalizeHexIdentifier(item.epc)
            if (uEpc.isNotEmpty() && uEpc != "3008") {
                nextByCode[uEpc] = item
            }
            if (item.tid.isNotEmpty()) {
                val uTid = item.tid.trim().uppercase(Locale.US).replace(HEX_CLEAN_REGEX, "")
                if (uTid.isNotEmpty()) {
                    nextByCode[uTid] = item
                    if (uTid.length >= 24) {
                        nextByCode.putIfAbsent(uTid.substring(0, 24), item)
                    }
                }
            }
            if (item.serialNo.isNotEmpty()) nextByCode[item.serialNo.trim().uppercase(Locale.US)] = item
            if (item.gtin.isNotEmpty()) nextByCode[item.gtin.trim().uppercase(Locale.US)] = item
        }

        allCatalogItems.clear()
        allCatalogItems.putAll(nextAll)

        catalogByCode.clear()
        catalogByCode.putAll(nextByCode)

        requestRecomputeImmediate(sortItems = !isScanningState)
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Crash-Safe Session Snapshot (Auto-Save Every 15s & Restore)
    // ═══════════════════════════════════════════════════════════════════

    private fun scheduleDraftAutoSave(force: Boolean) {
        val appCtx = getSafeAppContext() ?: return
        if (scannedMetricsByKey.isEmpty() || workerExecutor.isShutdown) return

        val now = System.currentTimeMillis()
        val last = lastDraftSaveMs.get()
        if (!force && (now - last) < AUTO_SAVE_DRAFT_INTERVAL_MS) return
        if (!lastDraftSaveMs.compareAndSet(last, now)) return

        val branchIdSnapshot = branchIdState
        val elapsedSnapshot = getCurrentElapsedSeconds() * 1000L
        val entriesSnapshot = scannedMetricsByKey.entries.map { (k, m) ->
            Triple(k, m.epc, m.tid) to Triple(m.rssi, m.readCount, m.tidVerified)
        }

        workerExecutor.execute {
            try {
                val arr = JSONArray()
                for ((ids, stats) in entriesSnapshot) {
                    arr.put(JSONObject().apply {
                        put("key", ids.first)
                        put("epc", ids.second)
                        put("tid", ids.third)
                        put("rssi", stats.first)
                        put("reads", stats.second)
                        put("tid_ok", stats.third)
                    })
                }
                val root = JSONObject().apply {
                    put("branch_id", branchIdSnapshot)
                    put("saved_at", System.currentTimeMillis())
                    put("elapsed_ms", elapsedSnapshot)
                    put("items", arr)
                }
                appCtx.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
                    .edit()
                    .putString("draft_branch_$branchIdSnapshot", root.toString())
                    .apply()
            } catch (_: Exception) {
            }
        }
    }

    private fun clearSessionDraftSnapshot() {
        getSafeAppContext()?.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
            ?.edit()
            ?.remove("draft_branch_$branchIdState")
            ?.apply()
    }

    private fun checkPendingDraftSnapshot() {
        val appCtx = getSafeAppContext() ?: return
        val raw = appCtx.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
            .getString("draft_branch_$branchIdState", null) ?: return
        try {
            val root = JSONObject(raw)
            val savedAt = root.optLong("saved_at", 0L)
            if (System.currentTimeMillis() - savedAt > 24 * 3600 * 1000L) {
                clearSessionDraftSnapshot()
                return
            }
            val arr = root.optJSONArray("items") ?: return
            if (arr.length() > 0) {
                safeRun { restoreDraftJsonState = root }
            }
        } catch (_: Exception) {
        }
    }

    private fun restoreDraftFromJson(root: JSONObject) {
        val arr = root.optJSONArray("items") ?: return
        scannedMetricsByKey.clear()
        unregisteredAliasMap.clear()
        accumulatedElapsedMs = root.optLong("elapsed_ms", 0L)
        elapsedSecondsState = accumulatedElapsedMs / 1000L
        val now = System.currentTimeMillis()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val key = o.optString("key", "").trim().uppercase(Locale.US)
            if (key.isEmpty()) continue
            val epcVal = o.optString("epc", key)
            val tidVal = o.optString("tid", "")
            scannedMetricsByKey[key] = LiveTagMetric(
                epc = epcVal,
                tid = tidVal,
                rssi = normalizeRssi(o.optInt("rssi", -55)),
                readCount = max(1, o.optInt("reads", 1)),
                tidVerified = o.optBoolean("tid_ok", false),
                firstSeenMs = now,
                lastSeenMs = now
            )
            if (epcVal.isNotEmpty()) unregisteredAliasMap[epcVal] = key
            if (tidVal.isNotEmpty()) {
                unregisteredAliasMap[tidVal] = key
                if (tidVal.length >= 24) unregisteredAliasMap[tidVal.substring(0, 24)] = key
            }
        }
        requestRecomputeImmediate(sortItems = true)
        showToast(if (isArabicUiState) "✅ تم استرجاع جلسة الجرد السابقة" else "✅ Previous session restored")
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Fast Reconciliation Engine (Non-Blocking UI)
    // ═══════════════════════════════════════════════════════════════════

    private fun recomputeReconciliationState(sortItems: Boolean) {
        val catalogSnapshot = ArrayList(allCatalogItems.values)
        val scannedSnapshot = HashMap(scannedMetricsByKey)

        var matchedCount = 0
        var missingCount = 0
        var expectedWeight = 0.0
        var scannedWeight = 0.0
        var matchedValueUsd = 0.0
        var totalExpectedValueUsd = 0.0

        val matchedScannedKeys = HashSet<String>(max(16, catalogSnapshot.size * 2))
        val matchedList = ArrayList<AuditDisplayItem>(catalogSnapshot.size)
        val missingList = ArrayList<AuditDisplayItem>(catalogSnapshot.size)
        val karatMap = LinkedHashMap<String, MutableKaratAcc>()

        for (item in catalogSnapshot) {
            val key = buildCanonicalItemKey(item)
            val uEpc = normalizeHexIdentifier(item.epc)
            val uTid = item.tid.trim().uppercase(Locale.US).replace(HEX_CLEAN_REGEX, "")
            val uTid24 = if (uTid.length >= 24) uTid.substring(0, 24) else ""
            val uSerial = item.serialNo.trim().uppercase(Locale.US)
            val uGtin = item.gtin.trim().uppercase(Locale.US)

            var matchedKey: String? = null
            var metric: LiveTagMetric? = scannedSnapshot[key]?.also { matchedKey = key }
            if (metric == null && uEpc.isNotEmpty() && uEpc != "3008") {
                metric = scannedSnapshot[uEpc]?.also { matchedKey = uEpc }
            }
            if (metric == null && uTid.isNotEmpty()) {
                metric = scannedSnapshot[uTid]?.also { matchedKey = uTid }
            }
            if (metric == null && uTid24.isNotEmpty()) {
                metric = scannedSnapshot[uTid24]?.also { matchedKey = uTid24 }
            }
            if (metric == null && uSerial.isNotEmpty()) {
                metric = scannedSnapshot[uSerial]?.also { matchedKey = uSerial }
            }
            if (metric == null && uGtin.isNotEmpty()) {
                metric = scannedSnapshot[uGtin]?.also { matchedKey = uGtin }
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

                if (matchedKey != null) matchedScannedKeys.add(matchedKey!!)
                if (key.isNotEmpty()) matchedScannedKeys.add(key)
                if (uEpc.isNotEmpty()) matchedScannedKeys.add(uEpc)
                if (uTid.isNotEmpty()) matchedScannedKeys.add(uTid)
                if (uTid24.isNotEmpty()) matchedScannedKeys.add(uTid24)
                if (uSerial.isNotEmpty()) matchedScannedKeys.add(uSerial)

                matchedList.add(
                    AuditDisplayItem(
                        key = key,
                        itemId = item.itemId,
                        epc = item.epc,
                        tid = item.tid.ifEmpty { metric!!.tid },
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
            val upperTid = metric.tid.trim().uppercase(Locale.US)
            val upperTid24 = if (upperTid.length >= 24) upperTid.substring(0, 24) else ""

            val alreadyMatched = matchedScannedKeys.contains(upperKey) ||
                (upperEpc.isNotEmpty() && matchedScannedKeys.contains(upperEpc)) ||
                (upperTid.isNotEmpty() && matchedScannedKeys.contains(upperTid)) ||
                (upperTid24.isNotEmpty() && matchedScannedKeys.contains(upperTid24))

            if (!alreadyMatched) {
                unregisteredCount += 1
                unregList.add(
                    AuditDisplayItem(
                        key = "UNREG_$upperKey",
                        itemId = 0,
                        epc = metric.epc.ifEmpty { if (upperTid.isEmpty()) upperKey else "" },
                        tid = metric.tid,
                        serialNo = "",
                        title = if (isArabicUiState) "بطاقة غير مسجلة في الفرع" else "Unregistered Tag",
                        karat = "—",
                        weight = 0.0,
                        priceUsd = 0.0,
                        auditStatus = ItemAuditStatus.UNREGISTERED,
                        rssi = metric.rssi,
                        readCount = metric.readCount,
                        tidVerified = metric.tidVerified,
                        location = "",
                        lastSeenMs = metric.lastSeenMs
                    )
                )
            }
        }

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
    //  Approval Flow: Screenshot + Server & Offline Persistence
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
        val appCtx = getSafeAppContext()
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
                            encodeAndSaveScreenshot(appCtx, bitmap, onCaptured)
                        } else {
                            runCatching { rootView.draw(Canvas(bitmap)) }
                            encodeAndSaveScreenshot(appCtx, bitmap, onCaptured)
                        }
                    },
                    mainHandler
                )
            } else {
                rootView.draw(Canvas(bitmap))
                encodeAndSaveScreenshot(appCtx, bitmap, onCaptured)
            }
        } catch (e: Exception) {
            Log.e(TAG, "captureAuditScreenshot error", e)
            onCaptured(null, null)
        }
    }

    private fun encodeAndSaveScreenshot(
        appCtx: Context?,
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
        val appCtx = getSafeAppContext()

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

        workerExecutor.execute {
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

            clearSessionDraftSnapshot()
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

            if (appCtx != null) {
                runCatching { generateDetailedPdfFile(appCtx, report) }
            }

            safeRun {
                isFinalizingState = false
                approvedReportDialogState = report
                playAlertSound(1)

                getSafeAppContext()?.let { ctx ->
                    ctx.sendBroadcast(
                        Intent("com.example.uhf.REFRESH_INVENTORY").apply {
                            setPackage(ctx.packageName)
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
                            if (isArabicUiState) "📥 تم الاعتماد محلياً ($reason)"
                            else "📥 Saved locally ($reason)"
                        } else {
                            if (isArabicUiState) "📥 تم الاعتماد محلياً وسيُرفع تلقائياً عند توفر الشبكة"
                            else "📥 Approved locally; will auto-sync when online"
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
        val sessionId = payload.optLong("session_id", 0L)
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
            return ServerSyncOutcome(false, sessionId, null, "Offline")
        }

        val cleanBase = baseUrl.trimEnd('/')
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

    private fun invokeAnyClientFinalizeMethod(client: MiraApiClient, payload: JSONObject): JSONObject? {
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
                    it.name == name && it.parameterTypes.size == 1 && it.parameterTypes[0] == JSONObject::class.java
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
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun resolveServerBaseUrl(client: MiraApiClient?): String {
        runCatching {
            if (client != null) {
                val m = client.javaClass.methods.firstOrNull {
                    (it.name == "getBaseUrl" || it.name == "getServerUrl") && it.parameterTypes.isEmpty()
                }
                val fromMethod = m?.invoke(client) as? String
                if (!fromMethod.isNullOrBlank()) return fromMethod
            }
            val sm = sessionManager ?: return ""
            val m = sm.javaClass.methods.firstOrNull {
                (it.name == "getBaseUrl" || it.name == "getServerUrl" || it.name == "getApiUrl") && it.parameterTypes.isEmpty()
            }
            val v = m?.invoke(sm) as? String
            if (!v.isNullOrBlank()) return v
        }
        return ""
    }

    private fun resolveAuthToken(client: MiraApiClient?): String {
        runCatching {
            val sm = sessionManager
            if (sm != null) {
                val m = sm.javaClass.methods.firstOrNull {
                    (it.name == "getToken" || it.name == "getAuthToken" || it.name == "getAccessToken") && it.parameterTypes.isEmpty()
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
        }
        return ""
    }

    private fun executeAuthenticatedPost(urlStr: String, token: String, body: JSONObject): Pair<Int, JSONObject?> {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 7000
                readTimeout = 10000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) {
                    val bearer = if (token.startsWith("Bearer ", true)) token else "Bearer $token"
                    setRequestProperty("Authorization", bearer)
                }
            }
            OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(body.toString()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawText = stream?.let { BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { r -> r.readText() } }.orEmpty()
            code to runCatching { JSONObject(rawText) }.getOrNull()
        } catch (_: Exception) {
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
        runCatching {
            val ctx = getSafeAppContext() ?: return
            val dir = File(ctx.filesDir, "pending_audits").apply { mkdirs() }
            File(dir, "pending_${System.currentTimeMillis()}.json").writeText(payload.toString(), StandardCharsets.UTF_8)
        }
    }

    private fun flushPendingAuditsQueue() {
        runCatching {
            val ctx = getSafeAppContext() ?: return
            val dir = File(ctx.filesDir, "pending_audits")
            val files = dir.listFiles()?.filter { it.isFile && it.extension == "json" } ?: return
            for (file in files) {
                val payload = runCatching { JSONObject(file.readText(StandardCharsets.UTF_8)) }.getOrNull()
                if (payload == null) {
                    file.delete()
                    continue
                }
                if (syncAuditSessionWithServer(payload).success) {
                    file.delete()
                }
            }
        }
    }

    private fun resetAuditSession() {
        stopInventoryScan()
        stopRadarMode()
        clearSessionDraftSnapshot()
        scannedMetricsByKey.clear()
        unregisteredAliasMap.clear()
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
    //  Arabic-Capable PDF (StaticLayout RTL), CSV & Plain-Text Share
    // ═══════════════════════════════════════════════════════════════════

    private fun exportAndSharePdfReport(report: ReconciledAuditReport) {
        val appCtx = getSafeAppContext() ?: return
        if (workerExecutor.isShutdown) return
        workerExecutor.execute {
            try {
                val pdfFile = generateDetailedPdfFile(appCtx, report)
                safeRun {
                    shareGeneratedFile(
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
        val appCtx = getSafeAppContext() ?: return
        if (workerExecutor.isShutdown) return
        workerExecutor.execute {
            try {
                val csvFile = generateDetailedCsvFile(appCtx, report)
                safeRun {
                    shareGeneratedFile(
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

    private fun sharePlainTextReport(report: ReconciledAuditReport) {
        if (!isFragmentAlive()) return
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val text = buildString {
            appendLine("══════════════════════════════════════")
            appendLine("منظومة الذهب الدولية • MIRA ID™")
            appendLine("تقرير الجرد الفعلي والمطابقة الفورية")
            appendLine("══════════════════════════════════════")
            appendLine("رقم الجلسة   : #${report.sessionId}")
            appendLine("التاريخ والوقت : ${dateFmt.format(Date(report.approvedAtMs))}")
            appendLine("الفرع / الموقع : ${report.branchName} (#${report.branchId})")
            appendLine("قوة الإرسال    : ${activePowerDbmState} dBm")
            appendLine("آلية المطابقة  : ${if (epcTidDualModeState) "EPC + TID معاً" else "EPC فقط"}")
            appendLine("──────────────────────────────────────")
            appendLine("📌 الملخص التنفيذي:")
            appendLine("• إجمالي قطع السيرفر   : ${report.expectedCount} قطعة (${String.format(Locale.US, "%.2f", report.expectedWeight)} g)")
            appendLine("• المطابق فعلياً       : ${report.matchedCount} قطعة (${String.format(Locale.US, "%.2f", report.scannedWeight)} g)")
            appendLine("• الناقص / غير الممسوح : ${report.missingCount} قطعة (${String.format(Locale.US, "%.2f", report.missingWeight)} g)")
            appendLine("• الزائد / غير المسجل  : ${report.unregisteredCount} شريحة")
            appendLine("• نسبة دقة الجرد       : ${report.accuracyPercent}%")
            appendLine("• التقييم الأمني       : ${report.riskTitleAr}")
            if (report.missingItems.isNotEmpty()) {
                appendLine("──────────────────────────────────────")
                appendLine("❌ القطع الناقصة (${report.missingItems.size}):")
                report.missingItems.forEachIndexed { idx, item ->
                    appendLine("${idx + 1}. ${item.title} | ${item.karat} | ${String.format(Locale.US, "%.2fg", item.weight)}")
                }
            }
            if (report.unregisteredItems.isNotEmpty()) {
                appendLine("──────────────────────────────────────")
                appendLine("⚠️ شرائح غير مسجلة (${report.unregisteredItems.size}):")
                report.unregisteredItems.forEachIndexed { idx, u ->
                    val idStr = buildString {
                        if (u.epc.isNotEmpty()) append("EPC: ${u.epc}")
                        if (u.tid.isNotEmpty()) {
                            if (isNotEmpty()) append(" | ")
                            append("TID: ${u.tid}")
                        }
                    }
                    appendLine("${idx + 1}. $idStr (x${u.readCount})")
                }
            }
        }

        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "MIRA ID Audit #${report.sessionId}")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(sendIntent, if (isArabicUiState) "مشاركة التقرير النصي" else "Share Text Report"))
        } catch (e: Exception) {
            Log.e(TAG, "sharePlainTextReport error", e)
        }
    }

    private fun drawRtlParagraph(
        canvas: Canvas,
        text: String,
        paint: TextPaint,
        x: Float,
        y: Float,
        maxWidth: Int,
        alignment: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL
    ): Float {
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, max(10, maxWidth))
            .setAlignment(alignment)
            .setIncludePad(false)
            .build()
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        return layout.height.toFloat()
    }

    private fun generateDetailedPdfFile(appCtx: Context, report: ReconciledAuditReport): File {
        val doc = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 28f
        val contentWidth = (pageWidth - margin * 2).toInt()
        val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#0F172A")
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#B45309")
            textSize = 10.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val sectionPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#0F172A")
            textSize = 11.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#1E293B")
            textSize = 9.2f
        }
        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#334155")
            textSize = 8f
            typeface = Typeface.MONOSPACE
        }
        val headerBgPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#FEF3C7")
            style = Paint.Style.FILL
        }
        val tableHeaderPaint = Paint().apply {
            color = android.graphics.Color.parseColor("#1E293B")
            style = Paint.Style.FILL
        }
        val tableHeaderTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 9f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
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

        canvas.drawRoundRect(margin, y, pageWidth - margin, y + 74f, 8f, 8f, headerBgPaint)
        drawRtlParagraph(
            canvas,
            "MIRA ID™ — تقرير الجرد الفعلي والمطابقة | Inventory Audit Report",
            titlePaint,
            margin + 10f,
            y + 10f,
            contentWidth - 20,
            Layout.Alignment.ALIGN_CENTER
        )
        drawRtlParagraph(
            canvas,
            "الفرع: ${report.branchName} (#${report.branchId})  •  جلسة #${report.sessionId}",
            subTitlePaint,
            margin + 10f,
            y + 33f,
            contentWidth - 20,
            Layout.Alignment.ALIGN_CENTER
        )
        drawRtlParagraph(
            canvas,
            "المسؤول: ${report.auditorName}  •  التاريخ: ${dateFmt.format(Date(report.approvedAtMs))}",
            bodyPaint,
            margin + 10f,
            y + 51f,
            contentWidth - 20,
            Layout.Alignment.ALIGN_CENTER
        )
        y += 86f

        y += drawRtlParagraph(
            canvas,
            "1. ملخص الجرد والتقييم الأمني (Summary & Risk)",
            sectionPaint,
            margin,
            y,
            contentWidth
        ) + 6f

        y += drawRtlParagraph(
            canvas,
            "المتوقع: ${report.expectedCount}  |  المطابق: ${report.matchedCount}  |  المفقود: ${report.missingCount}  |  غير مسجل: ${report.unregisteredCount}  |  الدقة: ${report.accuracyPercent}%",
            bodyPaint,
            margin,
            y,
            contentWidth
        ) + 4f

        y += drawRtlParagraph(
            canvas,
            String.format(
                Locale.US,
                "الوزن المقروء: %.2fg  |  الوزن المتوقع: %.2fg  |  الفارق: %.2fg  |  القيمة المطابقة: $%,.2f",
                report.scannedWeight,
                report.expectedWeight,
                report.missingWeight,
                report.matchedValueUsd
            ),
            bodyPaint,
            margin,
            y,
            contentWidth
        ) + 4f

        y += drawRtlParagraph(
            canvas,
            "التقييم: ${report.riskTitleAr} (${report.riskCode})",
            subTitlePaint,
            margin,
            y,
            contentWidth
        ) + 10f

        canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
        y += 12f

        if (report.karatSummaries.isNotEmpty()) {
            ensureSpace(55f)
            y += drawRtlParagraph(canvas, "2. تفصيل العيارات (Karat Breakdown)", sectionPaint, margin, y, contentWidth) + 6f
            canvas.drawRect(margin, y, pageWidth - margin, y + 20f, tableHeaderPaint)
            drawRtlParagraph(
                canvas,
                "العيار   |   المتوقع   |   المطابق   |   المفقود   |   الوزن المقروء / المتوقع",
                tableHeaderTextPaint,
                margin + 8f,
                y + 4f,
                contentWidth - 16
            )
            y += 22f

            for (k in report.karatSummaries) {
                ensureSpace(22f)
                val rowTxt = String.format(
                    Locale.US,
                    "%s      |      %d      |      %d      |      %d      |      %.2fg / %.2fg",
                    k.karat, k.expectedCount, k.matchedCount, k.missingCount, k.scannedWeight, k.expectedWeight
                )
                y += drawRtlParagraph(canvas, rowTxt, bodyPaint, margin + 8f, y + 2f, contentWidth - 16) + 5f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
                y += 3f
            }
            y += 10f
        }

        if (report.missingItems.isNotEmpty()) {
            ensureSpace(55f)
            y += drawRtlParagraph(
                canvas,
                "3. القطع المفقودة / غير المقروءة (${report.missingItems.size})",
                sectionPaint,
                margin,
                y,
                contentWidth
            ) + 6f
            canvas.drawRect(margin, y, pageWidth - margin, y + 20f, tableHeaderPaint)
            drawRtlParagraph(
                canvas,
                "القطعة • العيار • الوزن • القيمة • الرمز",
                tableHeaderTextPaint,
                margin + 8f,
                y + 4f,
                contentWidth - 16
            )
            y += 22f

            for (item in report.missingItems) {
                ensureSpace(26f)
                val code = item.epc.ifEmpty { item.serialNo }
                val line = String.format(
                    Locale.US,
                    "❌ %s  (%s | %.2fg | $%.0f)  [%s]",
                    item.title, item.karat, item.weight, item.priceUsd, code
                )
                y += drawRtlParagraph(canvas, line, bodyPaint, margin + 6f, y + 2f, contentWidth - 12) + 5f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
                y += 3f
            }
            y += 10f
        }

        if (report.matchedItems.isNotEmpty()) {
            ensureSpace(55f)
            y += drawRtlParagraph(
                canvas,
                "4. القطع المطابقة (${report.matchedItems.size})",
                sectionPaint,
                margin,
                y,
                contentWidth
            ) + 6f
            canvas.drawRect(margin, y, pageWidth - margin, y + 20f, tableHeaderPaint)
            drawRtlParagraph(
                canvas,
                "القطعة • العيار • الوزن • الإشارة • القراءات",
                tableHeaderTextPaint,
                margin + 8f,
                y + 4f,
                contentWidth - 16
            )
            y += 22f

            for (item in report.matchedItems) {
                ensureSpace(24f)
                val line = String.format(
                    Locale.US,
                    "✓ %s  (%s | %.2fg | %ddBm | ×%d)",
                    item.title, item.karat, item.weight, item.rssi, item.readCount
                )
                y += drawRtlParagraph(canvas, line, bodyPaint, margin + 6f, y + 2f, contentWidth - 12) + 5f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
                y += 3f
            }
            y += 10f
        }

        if (report.unregisteredItems.isNotEmpty()) {
            ensureSpace(45f)
            y += drawRtlParagraph(
                canvas,
                "5. شرائح غير مسجلة بالفرع (${report.unregisteredItems.size})",
                sectionPaint,
                margin,
                y,
                contentWidth
            ) + 6f
            for (u in report.unregisteredItems) {
                ensureSpace(20f)
                val idLine = buildString {
                    if (u.epc.isNotEmpty()) append("EPC: ${u.epc}  |  ")
                    if (u.tid.isNotEmpty()) append("TID: ${u.tid}  |  ")
                    append("RSSI: ${u.rssi} dBm  |  Reads: ×${u.readCount}")
                }
                y += drawRtlParagraph(
                    canvas,
                    idLine,
                    codePaint,
                    margin + 6f,
                    y + 2f,
                    contentWidth - 12
                ) + 4f
            }
        }

        doc.finishPage(page)

        val outDir = File(appCtx.cacheDir, "audit_reports").apply { mkdirs() }
        val outFile = File(outDir, "MIRA_Audit_Session_${report.sessionId}.pdf")
        FileOutputStream(outFile).use { fos -> doc.writeTo(fos) }
        doc.close()
        return outFile
    }

    private fun generateDetailedCsvFile(appCtx: Context, report: ReconciledAuditReport): File {
        val outDir = File(appCtx.cacheDir, "audit_reports").apply { mkdirs() }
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

    private fun shareGeneratedFile(file: File, mimeType: String, chooserTitle: String) {
        val hostAct = activity ?: return
        if (!isFragmentAlive()) return
        try {
            val authority = "${hostAct.packageName}.fileprovider"
            val uri: Uri = FileProvider.getUriForFile(hostAct, authority, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, chooserTitle).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            hostAct.startActivity(chooser)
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
                    scheduleDraftAutoSave(force = false)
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
                if (radarActiveState) {
                    val fresh = (System.currentTimeMillis() - radarLastSeenMs) < 1200L
                    if (fresh && radarLastRssi < 0) {
                        radarSignalPctState = min(100, max(5, ((radarLastRssi + 85) * 100) / 55))
                        radarRssiState = radarLastRssi
                    } else {
                        radarSignalPctState = 0
                    }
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
        if (showAdvancedSettingsDialogState) {
            showAdvancedSettingsDialogState = false
            return
        }
        if (selectedItemDetailState != null) {
            selectedItemDetailState = null
            return
        }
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
        restoreHostBottomNavigation()
        val act = activity as? UHFMainActivity ?: return
        act.navigationManager?.goToDashboard()
        act.syncCurrentFragment()
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Jetpack Compose Screen & Dialogs (Native RTL & LTR)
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
                    item.tid.contains(q, ignoreCase = true) ||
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
                    epcTidDual = epcTidDualModeState,
                    isSyncing = isSyncingCatalogState,
                    onQuickPowerSelect = { dbm ->
                        applyAndPersistInventorySettings(
                            newPower = dbm,
                            epcTidDual = epcTidDualModeState,
                            session = readerSessionState,
                            target = readerTargetState,
                            qValue = readerQValueState,
                            qMode = readerQModeState,
                            rfLink = readerRfLinkState
                        )
                    },
                    onSyncClick = { syncBranchCatalogWithServer(silent = false) },
                    onRefreshClick = {
                        loadCatalogFromLocalCache(checkDraftRestore = false, syncIfEmpty = false)
                        requestRecomputeImmediate(sortItems = true)
                    },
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
                    },
                    onStatClick = { tab -> selectedFilterTabState = tab }
                )

                if (radarActiveState) {
                    GeigerRadarBanner(
                        isArabic = isAr,
                        title = radarTitleState,
                        signalPct = radarSignalPctState,
                        rssi = radarRssiState,
                        onClose = { stopRadarMode() }
                    )
                }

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
                            text = if (isAr) "بحث بالاسم، EPC، TID، أو الرقم التسلسلي..."
                            else "Search by name, EPC, TID, or serial...",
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
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                )

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = filteredItems,
                        key = { it.key },
                        contentType = { it.auditStatus }
                    ) { item ->
                        InventoryAuditItemCard(
                            isArabic = isAr,
                            item = item,
                            onClick = { selectedItemDetailState = item }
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
                    onPowerSettingsClick = { showAdvancedSettingsDialogState = true }
                )
            }
        }

        // نافذة الإعدادات المتكاملة الخاصة بشاشة الجرد
        if (showAdvancedSettingsDialogState) {
            InventoryAdvancedSettingsDialog(
                isArabic = isAr,
                composeDir = composeDir,
                currentPower = activePowerDbmState,
                currentEpcTid = epcTidDualModeState,
                currentSession = readerSessionState,
                currentTarget = readerTargetState,
                currentQValue = readerQValueState,
                currentQMode = readerQModeState,
                currentRfLink = readerRfLinkState,
                onApply = { pwr, epcTid, sess, tgt, qVal, qMod, link ->
                    showAdvancedSettingsDialogState = false
                    applyAndPersistInventorySettings(pwr, epcTid, sess, tgt, qVal, qMod, link)
                    showToast(
                        if (isAr) "✅ تم تطبيق إعدادات الجرد (${pwr}dBm • ${if (epcTid) "EPC+TID" else "EPC"} • S$sess)"
                        else "✅ Inventory RF applied (${pwr}dBm • ${if (epcTid) "EPC+TID" else "EPC"} • S$sess)"
                    )
                },
                onDismiss = { showAdvancedSettingsDialogState = false }
            )
        }

        selectedItemDetailState?.let { item ->
            ItemDetailRadarDialog(
                isArabic = isAr,
                composeDir = composeDir,
                item = item,
                onDismiss = { selectedItemDetailState = null },
                onStartRadar = {
                    selectedItemDetailState = null
                    startRadarForItem(item)
                }
            )
        }

        approvedReportDialogState?.let { report ->
            AuditApprovalResultDialog(
                isArabic = isAr,
                composeDir = composeDir,
                report = report,
                onExportCsv = { exportAndShareCsvReport(report) },
                onExportPdf = { exportAndSharePdfReport(report) },
                onShareText = { sharePlainTextReport(report) },
                onDismiss = { approvedReportDialogState = null }
            )
        }

        restoreDraftJsonState?.let { draftJson ->
            val count = draftJson.optJSONArray("items")?.length() ?: 0
            CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                AlertDialog(
                    onDismissRequest = {
                        clearSessionDraftSnapshot()
                        restoreDraftJsonState = null
                    },
                    containerColor = colors.cardSurface,
                    title = {
                        Text(
                            text = if (isAr) "🔄 استرجاع جلسة جرد سابقة" else "🔄 Restore Previous Audit",
                            fontWeight = FontWeight.Bold,
                            color = colors.goldPrimary
                        )
                    },
                    text = {
                        Text(
                            text = if (isAr) "توجد جلسة جرد محفوظة تحتوي على $count قطعة مقروءة. هل تريد استكمالها؟"
                            else "Found an auto-saved session with $count scanned items. Resume it?",
                            color = colors.textSecondary
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                restoreDraftJsonState = null
                                restoreDraftFromJson(draftJson)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.goldPrimary)
                        ) {
                            Text(if (isAr) "استكمال" else "Resume", color = Color(0xFF0A0F1D), fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            clearSessionDraftSnapshot()
                            restoreDraftJsonState = null
                        }) {
                            Text(if (isAr) "بدء جديد" else "Discard", color = colors.textSecondary)
                        }
                    }
                )
            }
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
    private fun InventoryAdvancedSettingsDialog(
        isArabic: Boolean,
        composeDir: LayoutDirection,
        currentPower: Int,
        currentEpcTid: Boolean,
        currentSession: Int,
        currentTarget: Int,
        currentQValue: Int,
        currentQMode: Int,
        currentRfLink: Int,
        onApply: (Int, Boolean, Int, Int, Int, Int, Int) -> Unit,
        onDismiss: () -> Unit
    ) {
        val colors = MiraTheme.colors
        var power by remember { mutableIntStateOf(currentPower) }
        var epcTid by remember { mutableStateOf(currentEpcTid) }
        var session by remember { mutableIntStateOf(currentSession) }
        var target by remember { mutableIntStateOf(currentTarget) }
        var qValue by remember { mutableIntStateOf(currentQValue) }
        var qMode by remember { mutableIntStateOf(currentQMode) }
        var rfLink by remember { mutableIntStateOf(currentRfLink) }

        val rfLinkLabels = remember {
            MiraReaderSettings.RFLINK_LABELS.takeIf { it.isNotEmpty() }
                ?: arrayOf("Profile 0", "Profile 1", "Profile 2", "Profile 3")
        }

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                    border = BorderStroke(1.5.dp, colors.goldPrimary.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isArabic) "⚙️ إعدادات القارئ المستقلة للجرد" else "⚙️ Exclusive Inventory RF Settings",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.goldPrimary
                            )
                            IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = colors.textSecondary)
                            }
                        }

                        // 1. وضع القراءة (EPC + TID vs EPC Only)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.backgroundTop.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.25f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isArabic) "قراءة مزدوجة EPC + TID" else "Dual-Bank EPC + TID Mode",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = if (isArabic) "منع التزييف ومطابقة الشريحة حتى لو بُتر الـ EPC"
                                        else "Anti-clone verification & fallback TID matching",
                                        fontSize = 11.sp,
                                        color = colors.textSecondary
                                    )
                                }
                                Switch(
                                    checked = epcTid,
                                    onCheckedChange = { epcTid = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFF0A0F1D),
                                        checkedTrackColor = colors.goldPrimary
                                    )
                                )
                            }
                        }

                        // 2. قدرة الإرسال (TX Power 5 - 33 dBm)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (isArabic) "قدرة الهوائي (TX Power)" else "Antenna TX Power",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "$power dBm",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    color = colors.goldPrimary
                                )
                            }
                            Slider(
                                value = power.toFloat(),
                                onValueChange = { power = it.roundToInt().coerceIn(5, 33) },
                                valueRange = 5f..33f,
                                steps = 27,
                                colors = SliderDefaults.colors(
                                    thumbColor = colors.goldPrimary,
                                    activeTrackColor = colors.goldPrimary
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(12 to "فاترينة 12", 20 to "طاولة 20", 27 to "معرض 27", 30 to "أقصى 30").forEach { (db, lbl) ->
                                    val sel = power == db
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { power = db },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (sel) colors.goldPrimary else colors.backgroundTop.copy(alpha = 0.6f),
                                        border = BorderStroke(1.dp, if (sel) colors.goldPrimary else colors.textSecondary.copy(alpha = 0.25f))
                                    ) {
                                        Text(
                                            text = if (isArabic) lbl else "${db}dBm",
                                            modifier = Modifier.padding(vertical = 6.dp),
                                            textAlign = TextAlign.Center,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sel) Color(0xFF0A0F1D) else colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }

                        // 3. Gen2 Session (S0 - S3) & Target (A / B)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1.3f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Gen2 Session",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    (0..3).forEach { sIdx ->
                                        val sel = session == sIdx
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { session = sIdx },
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (sel) colors.goldPrimary else colors.backgroundTop.copy(alpha = 0.6f)
                                        ) {
                                            Text(
                                                text = "S$sIdx",
                                                modifier = Modifier.padding(vertical = 7.dp),
                                                textAlign = TextAlign.Center,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (sel) Color(0xFF0A0F1D) else colors.textPrimary
                                            )
                                        }
                                    }
                                }
                            }

                            Column(modifier = Modifier.weight(0.7f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Target",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf(0 to "A", 1 to "B").forEach { (tIdx, tLbl) ->
                                        val sel = target == tIdx
                                        Surface(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { target = tIdx },
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (sel) colors.goldPrimary else colors.backgroundTop.copy(alpha = 0.6f)
                                        ) {
                                            Text(
                                                text = tLbl,
                                                modifier = Modifier.padding(vertical = 7.dp),
                                                textAlign = TextAlign.Center,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (sel) Color(0xFF0A0F1D) else colors.textPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Q-Mode & Q-Value
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (isArabic) "معامل التكدس (Q-Value): $qValue" else "Anti-Collision Q-Value: $qValue",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = colors.textPrimary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf(0 to (if (isArabic) "ثابت" else "Fixed"), 1 to (if (isArabic) "ديناميكي" else "Dynamic")).forEach { (mIdx, mLbl) ->
                                        val sel = qMode == mIdx
                                        Surface(
                                            modifier = Modifier.clickable { qMode = mIdx },
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (sel) Color(0xFF10B981) else colors.backgroundTop.copy(alpha = 0.6f)
                                        ) {
                                            Text(
                                                text = mLbl,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (sel) Color.White else colors.textSecondary
                                            )
                                        }
                                    }
                                }
                            }
                            Slider(
                                value = qValue.toFloat(),
                                onValueChange = { qValue = it.roundToInt().coerceIn(0, 15) },
                                valueRange = 0f..15f,
                                steps = 14,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFF10B981),
                                    activeTrackColor = Color(0xFF10B981)
                                )
                            )
                        }

                        // 5. RF Link Profile
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "RF Link Profile",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.textSecondary
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                rfLinkLabels.forEachIndexed { idx, label ->
                                    val sel = rfLink == idx
                                    Surface(
                                        modifier = Modifier.clickable { rfLink = idx },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (sel) colors.goldPrimary else colors.backgroundTop.copy(alpha = 0.6f),
                                        border = BorderStroke(1.dp, if (sel) colors.goldPrimary else colors.textSecondary.copy(alpha = 0.25f))
                                    ) {
                                        Text(
                                            text = label,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (sel) Color(0xFF0A0F1D) else colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        // أزرار الحفظ والاستعادة الافتراضية
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    power = 27
                                    epcTid = true
                                    session = 1
                                    target = 0
                                    qValue = 4
                                    qMode = 1
                                    rfLink = 0
                                },
                                modifier = Modifier.weight(0.9f)
                            ) {
                                Text(
                                    text = if (isArabic) "افتراضي" else "Default",
                                    fontSize = 12.sp,
                                    color = colors.textPrimary
                                )
                            }

                            Button(
                                onClick = { onApply(power, epcTid, session, target, qValue, qMode, rfLink) },
                                modifier = Modifier.weight(1.3f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.goldPrimary,
                                    contentColor = Color(0xFF0A0F1D)
                                )
                            ) {
                                Text(
                                    text = if (isArabic) "تطبيق وحفظ" else "Apply & Save",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun InventoryTopHeader(
        isArabic: Boolean,
        branchId: Int,
        branchName: String,
        powerDbm: Int,
        epcTidDual: Boolean,
        isSyncing: Boolean,
        onQuickPowerSelect: (Int) -> Unit,
        onSyncClick: () -> Unit,
        onRefreshClick: () -> Unit,
        onBackClick: () -> Unit
    ) {
        val colors = MiraTheme.colors

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
                    text = if (isArabic) "فرع #$branchId • $branchName • ${if (epcTidDual) "EPC+TID" else "EPC"}"
                    else "Branch #$branchId • $branchName • ${if (epcTidDual) "EPC+TID" else "EPC"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                QuickPowerBadge(label = "12dB", active = powerDbm <= 16) { onQuickPowerSelect(12) }
                QuickPowerBadge(label = "27dB", active = powerDbm > 16) { onQuickPowerSelect(27) }

                IconButton(onClick = onRefreshClick, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onSyncClick, enabled = !isSyncing, modifier = Modifier.size(34.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        tint = if (isSyncing) colors.goldPrimary else Color(0xFF0EA5E9),
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun QuickPowerBadge(label: String, active: Boolean, onClick: () -> Unit) {
        val colors = MiraTheme.colors
        Surface(
            modifier = Modifier.clickable { onClick() },
            shape = RoundedCornerShape(8.dp),
            color = if (active) colors.goldPrimary else colors.cardSurface,
            border = BorderStroke(1.dp, if (active) colors.goldPrimary else colors.textSecondary.copy(alpha = 0.25f))
        ) {
            Text(
                text = label,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = if (active) Color(0xFF0A0F1D) else colors.textSecondary
            )
        }
    }

    @Composable
    private fun GeigerRadarBanner(
        isArabic: Boolean,
        title: String,
        signalPct: Int,
        rssi: Int,
        onClose: () -> Unit
    ) {
        val animPct by animateFloatAsState(
            targetValue = (signalPct / 100f).coerceIn(0.04f, 1f),
            label = "radar_pct"
        )
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF2D1606)),
            border = BorderStroke(1.dp, Color(0xFFF59E0B))
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = (if (isArabic) "🎯 رادار التتبع: " else "🎯 Radar: ") + title,
                        color = Color(0xFFFDE68A),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (signalPct > 0) "$signalPct% ($rssi dBm)"
                        else (if (isArabic) "مرر القارئ للبحث..." else "Sweep to locate..."),
                        color = Color(0xFF10B981),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = Color(0xFFEF4444),
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { onClose() }
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF111827))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animPct)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(Color(0xFF10B981))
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
        onKaratToggle: (String) -> Unit,
        onStatClick: (AuditFilterTab) -> Unit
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
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(80.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val sweep = (accuracyPercent.coerceIn(0, 100) / 100f) * 360f
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawArc(
                                color = Color.Gray.copy(alpha = 0.2f),
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = if (accuracyPercent >= 95) Color(0xFF10B981) else Color(0xFFB45309),
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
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

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "المتوقع" else "Expected",
                                value = expectedCount.toString(),
                                valueColor = colors.textPrimary,
                                onClick = { onStatClick(AuditFilterTab.ALL) }
                            )
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "المطابق" else "Matched",
                                value = matchedCount.toString(),
                                valueColor = Color(0xFF10B981),
                                onClick = { onStatClick(AuditFilterTab.MATCHED) }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "المفقود" else "Missing",
                                value = missingCount.toString(),
                                valueColor = Color(0xFFEF4444),
                                onClick = { onStatClick(AuditFilterTab.MISSING) }
                            )
                            MiniStatTile(
                                modifier = Modifier.weight(1f),
                                label = if (isArabic) "زائد/مخالف" else "Extra",
                                value = unregisteredCount.toString(),
                                valueColor = Color(0xFFF59E0B),
                                onClick = { onStatClick(AuditFilterTab.UNREGISTERED) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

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
                    Spacer(modifier = Modifier.height(8.dp))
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
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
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
        valueColor: Color,
        onClick: () -> Unit
    ) {
        val colors = MiraTheme.colors
        Surface(
            modifier = modifier.clickable { onClick() },
            shape = RoundedCornerShape(10.dp),
            color = colors.backgroundTop.copy(alpha = 0.55f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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
                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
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
        item: AuditDisplayItem,
        onClick: () -> Unit
    ) {
        val colors = MiraTheme.colors
        val (statusText, statusColor) = when (item.auditStatus) {
            ItemAuditStatus.MATCHED -> (if (isArabic) "مطابق" else "Matched") to Color(0xFF10B981)
            ItemAuditStatus.MISSING -> (if (isArabic) "مفقود 🎯" else "Missing 🎯") to Color(0xFFEF4444)
            ItemAuditStatus.UNREGISTERED -> (if (isArabic) "غير مسجل" else "Unregistered") to Color(0xFFF59E0B)
        }

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() },
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.32f))
        ) {
            Column(modifier = Modifier.padding(11.dp)) {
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
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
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
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = statusColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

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
                        val primaryCode = item.epc.ifEmpty { item.tid.ifEmpty { item.serialNo } }
                        Text(
                            text = primaryCode,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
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
                            text = if (isArabic) "اضغط للتتبع" else "Tap to locate",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFEF4444)
                        )
                    }
                }

                if (item.tidVerified && item.tid.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isArabic) "فحص TID ✓  •  ${item.tid}" else "TID Verified ✓  •  ${item.tid}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.goldPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }

    @Composable
    private fun ItemDetailRadarDialog(
        isArabic: Boolean,
        composeDir: LayoutDirection,
        item: AuditDisplayItem,
        onDismiss: () -> Unit,
        onStartRadar: () -> Unit
    ) {
        val colors = MiraTheme.colors
        Dialog(onDismissRequest = onDismiss) {
            CompositionLocalProvider(LocalLayoutDirection provides composeDir) {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
                    border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.goldPrimary
                        )
                        DetailKeyValueRow(if (isArabic) "الرقم التسلسلي" else "Serial", item.serialNo.ifEmpty { "—" })
                        DetailKeyValueRow(
                            if (isArabic) "العيار والوزن" else "Karat & Weight",
                            "${item.karat} • ${String.format(Locale.US, "%.2fg", item.weight)}"
                        )
                        if (item.priceUsd > 0.0) {
                            DetailKeyValueRow(if (isArabic) "السعر" else "Price", String.format(Locale.US, "$%,.2f", item.priceUsd))
                        }
                        if (item.location.isNotEmpty()) {
                            DetailKeyValueRow(if (isArabic) "الموقع" else "Location", item.location)
                        }
                        if (item.epc.isNotEmpty()) DetailKeyValueRow("EPC", item.epc)
                        if (item.tid.isNotEmpty()) DetailKeyValueRow("TID", item.tid)

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (item.epc.isNotEmpty() || item.tid.isNotEmpty()) {
                                Button(
                                    onClick = onStartRadar,
                                    modifier = Modifier.weight(1.2f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.goldPrimary,
                                        contentColor = Color(0xFF0A0F1D)
                                    )
                                ) {
                                    Text(
                                        text = if (isArabic) "🎯 تتبع بالرادار" else "🎯 Radar Locate",
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 12.5.sp
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(0.8f)
                            ) {
                                Text(if (isArabic) "إغلاق" else "Close", color = colors.textPrimary)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun DetailKeyValueRow(label: String, value: String) {
        val colors = MiraTheme.colors
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "$label:", color = colors.textSecondary, fontSize = 12.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = value,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
        onShareText: () -> Unit,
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
                                        text = if (isArabic) "تصدير ومشاركة التقرير التفصيلي"
                                        else "Export & Share Detailed Report",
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
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = onExportPdf,
                                        modifier = Modifier
                                            .weight(1.2f)
                                            .height(44.dp),
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.goldPrimary,
                                            contentColor = Color(0xFF0A0F1D)
                                        )
                                    ) {
                                        Icon(
                                            Icons.Rounded.Print,
                                            contentDescription = null,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "PDF",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = onExportCsv,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp),
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        border = BorderStroke(1.dp, colors.goldPrimary)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Download,
                                            contentDescription = null,
                                            tint = colors.goldPrimary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "CSV",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = colors.goldPrimary
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = onShareText,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp),
                                        shape = RoundedCornerShape(50),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                        border = BorderStroke(1.dp, Color(0xFF10B981))
                                    ) {
                                        Icon(
                                            Icons.Rounded.Share,
                                            contentDescription = null,
                                            tint = Color(0xFF10B981),
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = if (isArabic) "نص" else "Text",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            color = Color(0xFF10B981)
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
        if (branchId > 0 && itemBranch > 0 && itemBranch != branchId) return null

        val status = safeJsonString(obj, "vault_status", "status").ifEmpty { "in_stock" }.lowercase(Locale.US)
        if (status in setOf("sold", "exited", "deleted", "scrapped")) return null

        val id = obj.optInt("id", obj.optInt("item_id", 0))
        val epc = safeJsonString(obj, "rfid_epc", "epc_final", "epc")
        val nestedBinding = obj.optJSONObject("rfid_binding") ?: obj.optJSONObject("tag")
        val tid = safeJsonString(obj, "tag_tid", "tid", "rfid_tid")
            .ifEmpty { nestedBinding?.let { safeJsonString(it, "tid", "tag_tid") } ?: "" }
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
        if (!isFragmentAlive()) return
        PosUIManager.toast(activity, msg)
    }

    private fun playAlertSound(id: Int) {
        try {
            (activity as? UHFMainActivity)?.playSound(id)
        } catch (_: Exception) {
        }
    }

    private fun vibratePulse(ms: Long) {
        try {
            val appCtx = getSafeAppContext() ?: return
            @Suppress("DEPRECATION")
            val v = appCtx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!v.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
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
        showAdvancedSettingsDialogState = true
    }

    fun showInventorySessionSettings() {
        showAdvancedSettingsDialogState = true
    }
}
