package com.example.uhf.fragment

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.fragment.app.Fragment
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.api.MiraApiClient
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraLocalItemCache
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Method
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * MiraInventoryFragment — محرك الجرد الذكي (Kotlin + Jetpack Compose)
 * • مصدر حقيقة موحد ومزامنة آمنة بين خيط القارئ والخلفية والواجهة
 * • تحديث مجدول للواجهة بدون تقطيع مع حفظ تلقائي واسترجاع صامت للمسودات
 * • رادار تتبع صوتي وبصري (Geiger Locator) + طباعة آمنة لمرة واحدة وتنظيف WebView
 */
class MiraInventoryFragment : Fragment() {

    companion object {
        private const val TAG = "MiraInventoryFragment"
        private const val PREFS_DRAFT = "MIRA_INVENTORY_SESSION_DRAFT"

        private const val FILTER_ALL = 0
        private const val FILTER_MATCHED = 1
        private const val FILTER_MISSING = 2
        private const val FILTER_SURPLUS = 3

        private const val STATE_IDLE = 0
        private const val STATE_SCANNING = 1
        private const val STATE_COMPLETED = 2

        const val STATUS_MATCHED = 1
        const val STATUS_MISSING = 2
        const val STATUS_SURPLUS = 3
        const val STATUS_INACTIVE = 4

        private const val UI_REFRESH_INTERVAL_MS = 250L
    }

    // ═══════════════════════════════════════════════════════
    //  لوحة ألوان MIRA Dark Glassmorphic
    // ═══════════════════════════════════════════════════════
    private val BgDeep = Color(0xFF070B14)
    private val CardGlass = Color(0xFF101827)
    private val CardElevated = Color(0xFF172236)
    private val BorderSubtle = Color(0xFF24324D)
    private val GoldPrimary = Color(0xFFF59E0B)
    private val GoldSoft = Color(0xFFFBBF24)
    private val CyanAccent = Color(0xFF38BDF8)
    private val EmeraldOk = Color(0xFF22C55E)
    private val CrimsonErr = Color(0xFFEF4444)
    private val TextPrimary = Color(0xFFF8FAFC)
    private val TextSecondary = Color(0xFF94A3B8)

    // ═══════════════════════════════════════════════════════
    //  حالة Compose التفاعلية
    // ═══════════════════════════════════════════════════════
    private var uiScanState by mutableIntStateOf(STATE_IDLE)
    private var uiExpectedCount by mutableIntStateOf(0)
    private var uiFoundCount by mutableIntStateOf(0)
    private var uiMissingCount by mutableIntStateOf(0)
    private var uiSurplusCount by mutableIntStateOf(0)
    private var uiUniqueScannedCount by mutableIntStateOf(0)
    private var uiExpectedWeight by mutableDoubleStateOf(0.0)
    private var uiFoundWeight by mutableDoubleStateOf(0.0)
    private var uiElapsedFormatted by mutableStateOf("00:00:00")
    private var uiBranchName by mutableStateOf("")
    private var uiLastScanTitle by mutableStateOf("—")
    private var uiLastScanRssi by mutableIntStateOf(0)
    private var uiReadsPerSec by mutableDoubleStateOf(0.0)
    private var uiCurrentFilter by mutableIntStateOf(FILTER_ALL)
    private var uiRfPower by mutableIntStateOf(30)

    private var uiRadarActive by mutableStateOf(false)
    private var uiRadarTitle by mutableStateOf("")
    private var uiRadarSignalPct by mutableIntStateOf(0)
    private var uiRadarRssi by mutableIntStateOf(-95)

    private val uiDisplayedItems = mutableStateListOf<InventoryItem>()
    private var uiSelectedItemForDialog by mutableStateOf<InventoryItem?>(null)

    // ═══════════════════════════════════════════════════════
    //  حالة المحرك والخيوط الخلفية (مصدر حقيقة موحد)
    // ═══════════════════════════════════════════════════════
    private val stateLock = Any()
    private val scanState = AtomicInteger(STATE_IDLE)
    private val snapshotDirty = AtomicBoolean(false)

    private var soundEnabled = true
    private var vibrateEnabled = true
    private var autoStopEnabled = false
    private var inventoryMode = "Full"

    private var expectedCount = 0
    private var scannedCount = 0
    private var foundCount = 0
    private var surplusCount = 0
    private var expectedTotalWeight = 0.0
    private var foundTotalWeight = 0.0

    @Volatile private var sessionId = 0L
    @Volatile private var startTime = 0L
    @Volatile private var activeBranchId = 1
    @Volatile private var activeBranchName = ""

    private val totalRawReads = AtomicLong(0L)
    private val lastFeedbackMs = AtomicLong(0L)
    private val activeServerLookups = AtomicInteger(0)

    @Volatile private var radarTargetEpc = ""
    @Volatile private var radarTargetTid = ""
    @Volatile private var radarTargetTitle = ""
    @Volatile private var radarLastRssi = -95
    @Volatile private var radarLastSeenMs = 0L

    private val expectedByKey = ConcurrentHashMap<String, ExpectedItem>()
    private val expectedItemsList = ArrayList<ExpectedItem>()
    private val scannedByAlias = ConcurrentHashMap<String, InventoryItem>()
    private val uniqueScannedMap = LinkedHashMap<String, InventoryItem>()
    private val serverLookupAttempted = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val pendingSyncQueue = ConcurrentLinkedQueue<PendingSyncTag>()

    private var apiClient: MiraApiClient? = null
    private var localCache: MiraLocalItemCache? = null
    private var branchesManager: MiraBranchesManager? = null

    private val ioExecutor = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "MiraInv-Worker").apply { isDaemon = true }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var timerRunnable: Runnable? = null
    private var uiRefreshRunnable: Runnable? = null
    private var batchSyncRunnable: Runnable? = null
    private var draftSaveRunnable: Runnable? = null

    private var activePrintWebView: WebView? = null
    private var printJobLaunched = false

    private var mainActivity: UHFMainActivity? = null
    private var listenerRegistered = false
    @Volatile private var directHardwarePolling = false
    private var directHardwareThread: Thread? = null
    private var uhfReaderInstance: Any? = null
    private var mSetPower: Method? = null
    private var mGetPower: Method? = null
    private var mStartInventoryTag: Method? = null
    private var mStopInventory: Method? = null
    private var mReadTagFromBuffer: Method? = null
    private var mTagGetEpc: Method? = null
    private var mTagGetTid: Method? = null
    private var mTagGetRssi: Method? = null

    // ═══════════════════════════════════════════════════════
    //  Lifecycle & Compose Root
    // ═══════════════════════════════════════════════════════

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val appCtx = requireContext().applicationContext
        apiClient = MiraApiClient.getInstance(appCtx)
        localCache = MiraLocalItemCache.getInstance(appCtx)
        branchesManager = MiraBranchesManager.getInstance(appCtx)
        activeBranchId = branchesManager?.getActiveBranchId() ?: 1

        initChainwayHardwareBridge()
        loadInventorySettings()
        resolveBranchLabel()
        loadExpectedInventoryAsync(checkDraftRestore = true)

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            isFocusableInTouchMode = true
            requestFocus()
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && isTriggerKey(keyCode)) {
                    onHardwareTrigger()
                    true
                } else {
                    false
                }
            }
            setContent {
                val arabic = isArabic()
                val direction = if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    MaterialTheme(
                        colorScheme = darkColorScheme(
                            primary = GoldPrimary,
                            secondary = CyanAccent,
                            background = BgDeep,
                            surface = CardGlass
                        )
                    ) {
                        InventoryScreenContent(arabic = arabic)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (activity as? UHFMainActivity)?.let { act ->
            mainActivity = act
            act.setActiveRfidListener { epc -> onRfidScanned(epc) }
            act.setActiveInventoryBasicFragment(this)
            listenerRegistered = true
        }
        syncCurrentPowerFromHardware()
        if (!isScanning()) {
            activeBranchId = branchesManager?.getActiveBranchId() ?: activeBranchId
            resolveBranchLabel()
            loadExpectedInventoryAsync(checkDraftRestore = false)
        }
    }

    override fun onPause() {
        super.onPause()
        if (mainActivity != null && listenerRegistered) {
            mainActivity?.setActiveRfidListener(null)
            listenerRegistered = false
        }
        if (isScanning()) {
            stopInventory()
        } else if (hasScannedItems()) {
            saveSessionDraftSnapshot()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        stopTimers()
        stopDirectHardwarePolling()
        handler.removeCallbacksAndMessages(null)
        mainActivity?.let { act ->
            if (listenerRegistered) {
                act.setActiveRfidListener(null)
                listenerRegistered = false
            }
            act.setActiveInventoryBasicFragment(null)
            if (isScanning()) {
                scanState.set(STATE_COMPLETED)
                try {
                    act.stopUHFScan()
                } catch (_: Exception) {
                }
            }
        }
        mainActivity = null
        destroyPrintWebView()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!ioExecutor.isShutdown) {
            ioExecutor.shutdown()
        }
    }

    private fun destroyPrintWebView() {
        try {
            activePrintWebView?.apply {
                stopLoading()
                webViewClient = WebViewClient()
                loadUrl("about:blank")
                removeAllViews()
                destroy()
            }
        } catch (_: Exception) {
        } finally {
            activePrintWebView = null
            printJobLaunched = false
        }
    }

    // ═══════════════════════════════════════════════════════
    //  واجهة Jetpack Compose الاحترافية
    // ═══════════════════════════════════════════════════════

    @Composable
    private fun InventoryScreenContent(arabic: Boolean) {
        val progressFraction by animateFloatAsState(
            targetValue = if (uiExpectedCount > 0) (uiFoundCount.toFloat() / uiExpectedCount.toFloat()).coerceIn(0f, 1f) else 0f,
            label = "inv_progress"
        )
        val accuracyPct = if (uiExpectedCount > 0) (uiFoundCount * 100.0 / uiExpectedCount) else 0.0

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = BgDeep
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                HeaderStatusBar(arabic = arabic)
                Spacer(modifier = Modifier.height(8.dp))
                KpiSummaryCard(arabic = arabic, progressFraction = progressFraction, accuracyPct = accuracyPct)
                Spacer(modifier = Modifier.height(8.dp))
                TelemetryAndPowerCard(arabic = arabic)

                if (uiRadarActive) {
                    Spacer(modifier = Modifier.height(8.dp))
                    GeigerRadarCard(arabic = arabic)
                }

                Spacer(modifier = Modifier.height(8.dp))
                FilterTabsRow(arabic = arabic)
                Spacer(modifier = Modifier.height(6.dp))

                Box(modifier = Modifier.weight(1f)) {
                    if (uiDisplayedItems.isEmpty()) {
                        EmptyInventoryPlaceholder(arabic = arabic)
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            items(
                                items = uiDisplayedItems,
                                key = { "${it.statusType}_${it.epc}_${it.tid}_${it.serial}" }
                            ) { item ->
                                InventoryItemRow(
                                    item = item,
                                    arabic = arabic,
                                    onClick = { uiSelectedItemForDialog = item }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                BottomActionControls(arabic = arabic)
            }
        }

        uiSelectedItemForDialog?.let { selected ->
            ItemDetailsDialog(
                item = selected,
                arabic = arabic,
                onDismiss = { uiSelectedItemForDialog = null },
                onStartRadar = {
                    uiSelectedItemForDialog = null
                    startRadarForItem(selected)
                }
            )
        }
    }

    @Composable
    private fun HeaderStatusBar(arabic: Boolean) {
        val statusText = when (uiScanState) {
            STATE_SCANNING -> if (arabic) "● جاري الجرد المباشر" else "● LIVE SCANNING"
            STATE_COMPLETED -> if (arabic) "● اكتمل الجرد" else "● COMPLETED"
            else -> if (arabic) "● جاهز للجرد" else "● READY"
        }
        val statusColor = when (uiScanState) {
            STATE_SCANNING -> CyanAccent
            STATE_COMPLETED -> EmeraldOk
            else -> GoldSoft
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardGlass)
                .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (arabic) "الجرد الفعلي الذكي • MIRA ID™" else "Smart RFID Audit • MIRA ID™",
                    color = TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "📍 $uiBranchName",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(statusColor.copy(alpha = 0.16f))
                        .border(1.dp, statusColor.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = statusText,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "⏱ $uiElapsedFormatted",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }

    @Composable
    private fun KpiSummaryCard(
        arabic: Boolean,
        progressFraction: Float,
        accuracyPct: Double
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.verticalGradient(listOf(CardElevated, CardGlass)))
                .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KpiBox(
                    modifier = Modifier.weight(1f),
                    value = uiExpectedCount.toString(),
                    label = if (arabic) "المتوقع" else "Expected",
                    accent = CyanAccent,
                    onClick = { switchFilter(FILTER_ALL) }
                )
                KpiBox(
                    modifier = Modifier.weight(1f),
                    value = uiFoundCount.toString(),
                    label = if (arabic) "الموجود ✓" else "Found ✓",
                    accent = EmeraldOk,
                    onClick = { switchFilter(FILTER_MATCHED) }
                )
                KpiBox(
                    modifier = Modifier.weight(1f),
                    value = uiMissingCount.toString(),
                    label = if (arabic) "المفقود ✗" else "Missing ✗",
                    accent = CrimsonErr,
                    onClick = { switchFilter(FILTER_MISSING) }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        if (arabic) "نسبة المطابقة: %.1f%%" else "Match Accuracy: %.1f%%",
                        accuracyPct
                    ),
                    color = if (accuracyPct >= 98.0) EmeraldOk else GoldSoft,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (uiLastScanRssi != 0) "$uiLastScanTitle ($uiLastScanRssi dBm)" else uiLastScanTitle,
                    color = TextSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(175.dp),
                    textAlign = TextAlign.End
                )
            }

            Spacer(modifier = Modifier.height(5.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0A0F1C))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(GoldPrimary, EmeraldOk)))
                )
            }
        }
    }

    @Composable
    private fun KpiBox(
        modifier: Modifier = Modifier,
        value: String,
        label: String,
        accent: Color,
        onClick: () -> Unit
    ) {
        Column(
            modifier = modifier
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF0B1220))
                .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .clickable { onClick() }
                .padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                color = accent,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = label,
                color = TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    @Composable
    private fun TelemetryAndPowerCard(arabic: Boolean) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardGlass)
                .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1.25f)) {
                Text(
                    text = String.format(
                        Locale.US,
                        "⚖️ %.2fg / %.2fg",
                        uiFoundWeight,
                        uiExpectedWeight
                    ),
                    color = GoldSoft,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = String.format(
                        Locale.US,
                        if (arabic) "⚡ %.0f قراءة/ث" else "⚡ %.0f reads/s",
                        uiReadsPerSec
                    ),
                    color = CyanAccent,
                    fontSize = 10.5.sp
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PowerChip(label = "10dB", selected = uiRfPower <= 15) { applyRfPower(10) }
                PowerChip(label = "20dB", selected = uiRfPower in 16..24) { applyRfPower(20) }
                PowerChip(label = "30dB", selected = uiRfPower >= 25) { applyRfPower(30) }
            }
        }
    }

    @Composable
    private fun PowerChip(label: String, selected: Boolean, onClick: () -> Unit) {
        val bg = if (selected) GoldPrimary else Color(0xFF0B1220)
        val fg = if (selected) Color(0xFF090D16) else TextSecondary
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(bg)
                .border(1.dp, if (selected) GoldSoft else BorderSubtle, RoundedCornerShape(8.dp))
                .clickable { onClick() }
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Text(
                text = label,
                color = fg,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    @Composable
    private fun GeigerRadarCard(arabic: Boolean) {
        val sigFraction by animateFloatAsState(
            targetValue = (uiRadarSignalPct / 100f).coerceIn(0.03f, 1f),
            label = "radar_bar"
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF2D1606))
                .border(1.dp, GoldPrimary, RoundedCornerShape(12.dp))
                .padding(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = (if (arabic) "🎯 تتبع رادار: " else "🎯 Radar: ") + uiRadarTitle,
                    color = Color(0xFFFDE68A),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (uiRadarSignalPct > 0) "$uiRadarSignalPct% ($uiRadarRssi dBm)"
                    else (if (arabic) "جاري البحث..." else "Searching..."),
                    color = EmeraldOk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "✕",
                    color = CrimsonErr,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { stopRadarMode() }
                        .padding(horizontal = 4.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF141B29))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(sigFraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(EmeraldOk)
                )
            }
        }
    }

    @Composable
    private fun FilterTabsRow(arabic: Boolean) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            FilterTabChip(
                modifier = Modifier.weight(1f),
                title = (if (arabic) "الكل " else "All ") + "(${uiUniqueScannedCount})",
                active = uiCurrentFilter == FILTER_ALL,
                accent = CyanAccent,
                onClick = { switchFilter(FILTER_ALL) }
            )
            FilterTabChip(
                modifier = Modifier.weight(1f),
                title = (if (arabic) "مطابق " else "OK ") + "(${uiFoundCount})",
                active = uiCurrentFilter == FILTER_MATCHED,
                accent = EmeraldOk,
                onClick = { switchFilter(FILTER_MATCHED) }
            )
            FilterTabChip(
                modifier = Modifier.weight(1f),
                title = (if (arabic) "مفقود " else "Miss ") + "(${uiMissingCount})",
                active = uiCurrentFilter == FILTER_MISSING,
                accent = CrimsonErr,
                onClick = { switchFilter(FILTER_MISSING) }
            )
            FilterTabChip(
                modifier = Modifier.weight(1f),
                title = (if (arabic) "تنبيه " else "Alert ") + "(${uiSurplusCount})",
                active = uiCurrentFilter == FILTER_SURPLUS,
                accent = GoldPrimary,
                onClick = { switchFilter(FILTER_SURPLUS) }
            )
        }
    }

    @Composable
    private fun FilterTabChip(
        modifier: Modifier = Modifier,
        title: String,
        active: Boolean,
        accent: Color,
        onClick: () -> Unit
    ) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (active) accent else CardGlass)
                .border(1.dp, if (active) accent else BorderSubtle, RoundedCornerShape(10.dp))
                .clickable { onClick() }
                .padding(vertical = 7.dp, horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = title,
                color = if (active) Color(0xFF080D19) else TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    @Composable
    private fun InventoryItemRow(
        item: InventoryItem,
        arabic: Boolean,
        onClick: () -> Unit
    ) {
        val (badgeChar, accentColor) = when (item.statusType) {
            STATUS_MATCHED -> "✓" to EmeraldOk
            STATUS_MISSING -> "✗" to CrimsonErr
            else -> "!" to GoldPrimary
        }

        val weightStr = if (item.weightGrams > 0.0) String.format(Locale.US, "%.2fg", item.weightGrams) else "—"
        val telemetryStr = when {
            item.statusType == STATUS_MISSING -> if (arabic) "مفقود • اضغط للتتبع" else "Missing • Tap to locate"
            item.rssi != 0 -> "×${item.readCount} • ${item.rssi} dBm"
            else -> "×${item.readCount}"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardGlass)
                .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.16f))
                    .border(1.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = badgeChar,
                    color = accentColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${item.serial} • ${item.karat} • $weightStr",
                        color = GoldSoft,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = telemetryStr,
                        color = if (item.statusType == STATUS_MISSING) CrimsonErr else TextSecondary,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }

    @Composable
    private fun EmptyInventoryPlaceholder(arabic: Boolean) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(CardGlass.copy(alpha = 0.6f))
                .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = "📡", fontSize = 32.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = when (uiCurrentFilter) {
                        FILTER_MISSING -> if (arabic) "لا توجد قطع مفقودة في هذا العرض" else "No missing items in this view"
                        FILTER_MATCHED -> if (arabic) "لم يتم مسح قطع مطابقة بعد" else "No matched items scanned yet"
                        FILTER_SURPLUS -> if (arabic) "لا توجد تنبيهات أو شرائح غير مدرجة" else "No alerts or unregistered tags"
                        else -> if (arabic) "اضغط «بدء الجرد» أو اسحب زناد القارئ" else "Tap Start Audit or pull reader trigger"
                    },
                    color = TextSecondary,
                    fontSize = 12.5.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    @Composable
    private fun BottomActionControls(arabic: Boolean) {
        val scanning = uiScanState == STATE_SCANNING
        val canReport = !scanning && (uiUniqueScannedCount > 0 || uiExpectedCount > 0)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { startInventory() },
                enabled = !scanning,
                modifier = Modifier
                    .weight(1.15f)
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldOk,
                    contentColor = Color(0xFF05130A),
                    disabledContainerColor = Color(0xFF1E293B),
                    disabledContentColor = TextSecondary
                )
            ) {
                Text(
                    text = if (scanning) (if (arabic) "● جاري المسح..." else "● SCANNING...")
                    else (if (arabic) "▶ بدء الجرد" else "▶ START"),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Button(
                onClick = { stopInventory() },
                enabled = scanning,
                modifier = Modifier
                    .weight(0.95f)
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CrimsonErr,
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFF1E293B),
                    disabledContentColor = TextSecondary
                )
            ) {
                Text(
                    text = if (arabic) "⏹ إيقاف" else "⏹ STOP",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            OutlinedButton(
                onClick = { showReportOptionsDialog() },
                enabled = canReport,
                modifier = Modifier
                    .weight(0.9f)
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, if (canReport) GoldPrimary else BorderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = GoldSoft,
                    disabledContentColor = TextSecondary
                )
            ) {
                Text(
                    text = if (arabic) "📊 تقرير" else "📊 REPORT",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    @Composable
    private fun ItemDetailsDialog(
        item: InventoryItem,
        arabic: Boolean,
        onDismiss: () -> Unit,
        onStartRadar: () -> Unit
    ) {
        val statusLabel = when (item.statusType) {
            STATUS_MATCHED -> if (arabic) "✅ موجود ومطابق بالمخزون" else "✅ Matched in Stock"
            STATUS_MISSING -> if (arabic) "❌ مفقود (لم يُقرأ في الجلسة)" else "❌ Missing (Not Scanned)"
            STATUS_INACTIVE -> if (arabic) "⚠️ قطعة مباعة أو مخرجة" else "⚠️ Sold / Exited Item"
            else -> if (arabic) "❗ شريحة غير مدرجة بالمخزون" else "❗ Unregistered Tag"
        }

        androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = CardElevated,
            title = {
                Text(
                    text = item.title,
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(text = statusLabel, color = GoldSoft, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    DetailLine(if (arabic) "الرقم التسلسلي" else "Serial", item.serial)
                    if (item.gtin13.isNotEmpty()) DetailLine("GTIN-13", item.gtin13)
                    DetailLine(
                        if (arabic) "العيار والوزن" else "Karat & Weight",
                        "${item.karat} | ${if (item.weightGrams > 0) String.format(Locale.US, "%.3f g", item.weightGrams) else "—"}"
                    )
                    if (item.priceUsd > 0.0) {
                        val localPart = if (item.priceLocal > 0.0) String.format(Locale.US, " (%.0f %s)", item.priceLocal, item.currencySymbol) else ""
                        DetailLine(if (arabic) "السعر" else "Price", String.format(Locale.US, "$%.2f%s", item.priceUsd, localPart))
                    }
                    DetailLine(if (arabic) "الموقع" else "Location", item.location)
                    if (item.readCount > 0) {
                        DetailLine(
                            if (arabic) "القراءات" else "Reads",
                            "${item.readCount}${if (item.rssi != 0) " (${item.rssi} dBm)" else ""}"
                        )
                    }
                    if (item.epc.isNotEmpty()) DetailLine("EPC", item.epc)
                    if (item.tid.isNotEmpty()) DetailLine("TID", item.tid)
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = Color(0xFF070B14))
                ) {
                    Text(text = if (arabic) "إغلاق" else "Close", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = if (item.epc.isNotEmpty() || item.tid.isNotEmpty()) {
                {
                    OutlinedButton(
                        onClick = onStartRadar,
                        border = BorderStroke(1.dp, GoldPrimary)
                    ) {
                        Text(
                            text = if (arabic) "🎯 تتبع بالرادار" else "🎯 Radar Locate",
                            color = GoldSoft,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else null
        )
    }

    @Composable
    private fun DetailLine(label: String, value: String) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "$label:", color = TextSecondary, fontSize = 11.5.sp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = value,
                color = TextPrimary,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    // ═══════════════════════════════════════════════════════
    //  التحكم بقارئ Chainway C72 UHF
    // ═══════════════════════════════════════════════════════

    private fun initChainwayHardwareBridge() {
        try {
            val readerCls = Class.forName("com.rscja.deviceapi.RFIDWithUHFUART")
            val getInst = readerCls.getMethod("getInstance")
            uhfReaderInstance = getInst.invoke(null)
            uhfReaderInstance?.let {
                mSetPower = readerCls.getMethod("setPower", Int::class.javaPrimitiveType)
                mGetPower = readerCls.getMethod("getPower")
                mStartInventoryTag = readerCls.getMethod("startInventoryTag")
                mStopInventory = readerCls.getMethod("stopInventory")
                mReadTagFromBuffer = readerCls.getMethod("readTagFromBuffer")

                val tagInfoCls = Class.forName("com.rscja.deviceapi.entity.UHFTAGInfo")
                mTagGetEpc = tagInfoCls.getMethod("getEPC")
                mTagGetTid = tagInfoCls.getMethod("getTid")
                mTagGetRssi = tagInfoCls.getMethod("getRssi")
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Direct Chainway reflection unavailable, using Activity bridge: ${t.message}")
            uhfReaderInstance = null
        }
    }

    private fun syncCurrentPowerFromHardware() {
        val reader = uhfReaderInstance ?: return
        val getter = mGetPower ?: return
        try {
            val res = getter.invoke(reader) as? Int ?: return
            if (res in 5..30) {
                uiRfPower = res
            }
        } catch (_: Throwable) {
        }
    }

    private fun applyRfPower(powerDbm: Int) {
        uiRfPower = powerDbm
        val arabic = isArabic()
        val reader = uhfReaderInstance ?: return
        val setter = mSetPower ?: return
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            try {
                val ok = setter.invoke(reader, powerDbm)
                if (ok == true) {
                    showToastSafe(
                        if (arabic) "📡 تم ضبط قوة القارئ إلى $powerDbm dBm"
                        else "📡 Reader RF power set to $powerDbm dBm",
                        Toast.LENGTH_SHORT
                    )
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun startDirectHardwarePolling() {
        val reader = uhfReaderInstance ?: return
        val startM = mStartInventoryTag ?: return
        val readM = mReadTagFromBuffer ?: return
        if (directHardwarePolling) return

        directHardwarePolling = true
        directHardwareThread = Thread({
            try {
                startM.invoke(reader)
                while (directHardwarePolling && isScanning()) {
                    val tagInfo = readM.invoke(reader)
                    if (tagInfo != null) {
                        val epc = (mTagGetEpc?.invoke(tagInfo) as? String).orEmpty()
                        val tid = (mTagGetTid?.invoke(tagInfo) as? String).orEmpty()
                        val rssiStr = (mTagGetRssi?.invoke(tagInfo) as? String).orEmpty()
                        onTagPacketReceived(epc, tid, parseRssiSafe(rssiStr))
                    } else {
                        Thread.sleep(8)
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Direct hardware polling stopped: ${t.message}")
            } finally {
                directHardwarePolling = false
                try {
                    mStopInventory?.invoke(reader)
                } catch (_: Throwable) {
                }
            }
        }, "MiraInv-DirectUHF").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopDirectHardwarePolling() {
        directHardwarePolling = false
        directHardwareThread?.interrupt()
        directHardwareThread = null
    }

    // ═══════════════════════════════════════════════════════
    //  دعم زر الزناد الفيزيائي
    // ═══════════════════════════════════════════════════════

    private fun isTriggerKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_F9 ||
            keyCode == KeyEvent.KEYCODE_F4 ||
            keyCode == KeyEvent.KEYCODE_BUTTON_R1 ||
            keyCode == KeyEvent.KEYCODE_CAMERA ||
            keyCode == 139 ||
            keyCode == 280 ||
            keyCode == 293 ||
            keyCode == 294
    }

    fun onHardwareTrigger() {
        if (isScanning()) stopInventory() else startInventory()
    }

    // ═══════════════════════════════════════════════════════
    //  معالجة القراءات الفورية O(1)
    // ═══════════════════════════════════════════════════════

    private fun onRfidScanned(rawPayload: String?) {
        if (!isScanning() || rawPayload.isNullOrBlank()) return

        var epcPart = rawPayload.trim()
        var tidPart = ""
        var parsedRssi = 0

        if (epcPart.contains("|")) {
            val parts = epcPart.split("|")
            epcPart = parts[0].trim()
            if (parts.size > 1) {
                val p1 = parts[1].trim()
                if (p1.matches(Regex("^[0-9A-Fa-f]{12,32}$"))) {
                    tidPart = p1
                    if (parts.size > 2) parsedRssi = parseRssiSafe(parts[2])
                } else {
                    parsedRssi = parseRssiSafe(p1)
                }
            }
        } else if (epcPart.contains(",")) {
            val parts = epcPart.split(",")
            epcPart = parts[0].trim()
            if (parts.size > 1) parsedRssi = parseRssiSafe(parts[1])
        }

        onTagPacketReceived(epcPart, tidPart, parsedRssi)
    }

    private fun onTagPacketReceived(rawEpc: String?, rawTid: String?, rssiVal: Int) {
        if (!isScanning()) return

        val cleanEpc = rawEpc?.trim()?.uppercase(Locale.US).orEmpty()
        val cleanTid = rawTid?.trim()?.uppercase(Locale.US).orEmpty()
        if (cleanEpc.isEmpty() && cleanTid.isEmpty()) return

        totalRawReads.incrementAndGet()

        val isRadarTracking = radarTargetEpc.isNotEmpty() || radarTargetTid.isNotEmpty()
        if (isRadarTracking) {
            val isRadarMatch = (radarTargetEpc.isNotEmpty() && radarTargetEpc == cleanEpc) ||
                (radarTargetTid.isNotEmpty() && (radarTargetTid == cleanTid || radarTargetTid == cleanEpc))
            if (isRadarMatch) {
                radarLastRssi = if (rssiVal != 0) rssiVal else -55
                radarLastSeenMs = System.currentTimeMillis()
                playGeigerProximityBeep(radarLastRssi)
            }
        }

        val existing = (if (cleanEpc.isNotEmpty()) scannedByAlias[cleanEpc] else null)
            ?: (if (cleanTid.isNotEmpty()) scannedByAlias[cleanTid] else null)

        if (existing != null) {
            existing.readCount++
            if (rssiVal != 0) existing.rssi = rssiVal
            existing.lastSeenMs = System.currentTimeMillis()
            if (cleanTid.isNotEmpty() && existing.tid.isEmpty()) {
                existing.tid = cleanTid
                scannedByAlias[cleanTid] = existing
            }
            snapshotDirty.set(true)
            return
        }

        processNewScannedTagFast(cleanEpc, cleanTid, rssiVal, isRestore = false, allowFeedback = !isRadarTracking)
    }

    private fun processNewScannedTagFast(
        cleanEpc: String,
        cleanTid: String,
        rssiVal: Int,
        isRestore: Boolean,
        allowFeedback: Boolean
    ) {
        val arabic = isArabic()
        val defaultLoc = activeBranchName.ifEmpty { if (arabic) "المعرض الرئيسي" else "Main Showroom" }

        val matched = findExpectedItem(cleanEpc, cleanTid)
        val newItem: InventoryItem
        var shouldStopAuto = false

        synchronized(stateLock) {
            if (matched != null) {
                val firstTimeFound = !matched.found
                matched.found = true
                matched.readCount++
                if (rssiVal != 0) matched.lastRssi = rssiVal

                newItem = InventoryItem(
                    epc = matched.epc.ifEmpty { cleanEpc },
                    tid = matched.tid.ifEmpty { cleanTid },
                    serial = matched.serial,
                    gtin13 = matched.gtin13,
                    title = matched.title,
                    karat = matched.karat,
                    weightGrams = matched.weightGrams,
                    statusType = STATUS_MATCHED,
                    location = matched.location.ifEmpty { defaultLoc },
                    priceUsd = matched.priceUsd,
                    priceLocal = matched.priceLocal,
                    currencySymbol = matched.currencySymbol,
                    rssi = rssiVal
                )

                val canonicalKey = newItem.epc.ifEmpty { newItem.tid.ifEmpty { newItem.serial } }
                if (!uniqueScannedMap.containsKey(canonicalKey)) {
                    uniqueScannedMap[canonicalKey] = newItem
                    scannedCount++
                }
                if (firstTimeFound) {
                    foundCount++
                    foundTotalWeight += matched.weightGrams
                }

                if (cleanEpc.isNotEmpty()) scannedByAlias[cleanEpc] = newItem
                if (cleanTid.isNotEmpty()) scannedByAlias[cleanTid] = newItem
                if (matched.epc.isNotEmpty()) scannedByAlias[matched.epc] = newItem
                if (matched.tid.isNotEmpty()) scannedByAlias[matched.tid] = newItem

                if (!isRestore && allowFeedback) {
                    playThrottledFeedback("scan")
                }
            } else {
                val lookupKey = cleanEpc.ifEmpty { cleanTid }
                val anyCached = localCache?.let { cache ->
                    (if (cleanEpc.isNotEmpty()) cache.findItemComprehensive(cleanEpc) else null)
                        ?: (if (cleanTid.isNotEmpty()) cache.findItemComprehensive(cleanTid) else null)
                }

                if (anyCached != null) {
                    val st = anyCached.optString("vault_status", anyCached.optString("status", "")).lowercase(Locale.US)
                    val title = extractTitle(anyCached, lookupKey)
                    val karat = extractKarat(anyCached)
                    val w = extractWeight(anyCached)
                    val serial = extractSerial(anyCached, lookupKey)
                    val epc = anyCached.optString("rfid_epc", cleanEpc).trim().uppercase(Locale.US)
                    val tid = anyCached.optString("tag_tid", cleanTid).trim().uppercase(Locale.US)

                    val isInactive = st in setOf("sold", "exited", "deleted", "scrapped")
                    val statusType = if (isInactive) STATUS_INACTIVE else STATUS_SURPLUS

                    newItem = InventoryItem(
                        epc = epc.ifEmpty { cleanEpc },
                        tid = tid.ifEmpty { cleanTid },
                        serial = serial,
                        gtin13 = anyCached.optString("gtin13", ""),
                        title = title + if (isInactive) (if (arabic) " [مباع/مخرج]" else " [Sold/Exited]") else (if (arabic) " [فرع آخر]" else " [Other Branch]"),
                        karat = karat,
                        weightGrams = w,
                        statusType = statusType,
                        location = anyCached.optString("current_location", defaultLoc),
                        priceUsd = anyCached.optDouble("retail_price_usd", anyCached.optDouble("retail_price", 0.0)),
                        priceLocal = anyCached.optDouble("retail_price_local", 0.0),
                        currencySymbol = anyCached.optString("currency_symbol", "﷼"),
                        rssi = rssiVal
                    )
                } else {
                    newItem = InventoryItem(
                        epc = cleanEpc,
                        tid = cleanTid,
                        serial = lookupKey,
                        gtin13 = "",
                        title = if (arabic) "شريحة غير مدرجة بالمخزون" else "Unregistered Tag",
                        karat = "—",
                        weightGrams = 0.0,
                        statusType = STATUS_SURPLUS,
                        location = defaultLoc,
                        priceUsd = 0.0,
                        priceLocal = 0.0,
                        currencySymbol = "﷼",
                        rssi = rssiVal
                    )
                    if (!isRestore) {
                        triggerBackgroundTagResolve(lookupKey)
                    }
                }

                if (!uniqueScannedMap.containsKey(lookupKey)) {
                    uniqueScannedMap[lookupKey] = newItem
                    scannedCount++
                    surplusCount++
                }
                if (cleanEpc.isNotEmpty()) scannedByAlias[cleanEpc] = newItem
                if (cleanTid.isNotEmpty()) scannedByAlias[cleanTid] = newItem

                if (!isRestore && allowFeedback) {
                    playThrottledFeedback("alert")
                }
            }

            if (!isRestore) {
                val syncCode = newItem.epc.ifEmpty { newItem.tid }
                if (syncCode.isNotEmpty()) {
                    pendingSyncQueue.offer(PendingSyncTag(syncCode, rssiVal))
                }
            }

            if (!isRestore && autoStopEnabled && expectedCount > 0 && foundCount >= expectedCount && surplusCount == 0 && radarTargetEpc.isEmpty()) {
                shouldStopAuto = true
            }
        }

        snapshotDirty.set(true)
        if (shouldStopAuto) {
            runOnUiSafe { stopInventory() }
        }
    }

    private fun findExpectedItem(epc: String, tid: String): ExpectedItem? {
        if (epc.isNotEmpty()) {
            expectedByKey[epc]?.let { return it }
        }
        if (tid.isNotEmpty()) {
            expectedByKey[tid]?.let { return it }
            if (tid.length >= 24) {
                expectedByKey[tid.substring(0, 24)]?.let { return it }
            }
        }
        return null
    }

    private fun triggerBackgroundTagResolve(tagId: String) {
        val client = apiClient ?: return
        if (ioExecutor.isShutdown || tagId.isEmpty()) return
        if (!serverLookupAttempted.add(tagId)) return
        if (activeServerLookups.get() >= 4) return

        activeServerLookups.incrementAndGet()
        ioExecutor.execute {
            try {
                val resp = client.authorize(tagId, "inventory", null)
                if (resp != null && resp.isSuccess && resp.data != null) {
                    val dataObj = resp.data.optJSONObject("data") ?: resp.data
                    val item = dataObj.optJSONObject("item")
                    if (item != null) {
                        localCache?.cacheItem(tagId, item)
                        val arabic = isArabic()
                        val title = extractTitle(item, tagId)
                        val karat = extractKarat(item)
                        val w = extractWeight(item)
                        val serial = extractSerial(item, tagId)
                        val st = item.optString("status", item.optString("vault_status", "in_stock")).lowercase(Locale.US)
                        val inactive = st in setOf("sold", "exited", "deleted", "scrapped")

                        synchronized(stateLock) {
                            scannedByAlias[tagId]?.let { target ->
                                target.title = title + if (inactive) (if (arabic) " [مباع/مخرج]" else " [Sold]") else ""
                                target.karat = karat
                                target.weightGrams = w
                                target.serial = serial
                                target.gtin13 = item.optString("gtin13", target.gtin13)
                                target.priceUsd = item.optDouble("retail_price_usd", item.optDouble("retail_price", 0.0))
                                target.priceLocal = item.optDouble("retail_price_local", 0.0)
                                if (!inactive && target.statusType == STATUS_SURPLUS) {
                                    target.statusType = STATUS_MATCHED
                                    surplusCount = max(0, surplusCount - 1)
                                    foundCount++
                                    foundTotalWeight += w
                                }
                            }
                        }
                        snapshotDirty.set(true)
                    }
                }
            } catch (_: Exception) {
            } finally {
                activeServerLookups.decrementAndGet()
            }
        }
    }

    // ═══════════════════════════════════════════════════════
    //  بدء وإيقاف جلسة الجرد
    // ═══════════════════════════════════════════════════════

    private fun startInventory() {
        val arabic = isArabic()
        if (mainActivity == null && uhfReaderInstance == null) {
            showToastSafe(if (arabic) "⚠️ القارئ غير متصل" else "⚠️ Reader not available", Toast.LENGTH_LONG)
            return
        }

        if (!scanState.compareAndSet(STATE_IDLE, STATE_SCANNING) &&
            !scanState.compareAndSet(STATE_COMPLETED, STATE_SCANNING)
        ) {
            return
        }

        activeBranchId = branchesManager?.getActiveBranchId() ?: activeBranchId
        resolveBranchLabel()

        synchronized(stateLock) {
            startTime = System.currentTimeMillis()
            totalRawReads.set(0L)
            scannedByAlias.clear()
            uniqueScannedMap.clear()
            serverLookupAttempted.clear()
            pendingSyncQueue.clear()

            scannedCount = 0
            foundCount = 0
            surplusCount = 0
            foundTotalWeight = 0.0

            for (ei in expectedItemsList) {
                ei.found = false
                ei.readCount = 0
                ei.lastRssi = 0
            }
        }

        if (expectedItemsList.isEmpty()) {
            rebuildExpectedIndexFromCache()
        }

        uiScanState = STATE_SCANNING
        playInventorySound("start")
        startSessionOnServer()
        startTimers()
        refreshComposeSnapshot()

        var startedViaActivity = false
        mainActivity?.let { act ->
            try {
                startedViaActivity = act.startInventoryUHFScan()
                if (!startedViaActivity) {
                    act.startUHFScan()
                    startedViaActivity = true
                }
            } catch (e: Exception) {
                Log.w(TAG, "Activity startUHFScan fallback to direct hardware: ${e.message}")
            }
        }

        if (!startedViaActivity) {
            startDirectHardwarePolling()
        }

        showToastSafe(
            if (arabic) "🟢 بدأ الجرد — مرر القارئ على القطع أو اسحب الزناد"
            else "🟢 Inventory started — sweep reader over items",
            Toast.LENGTH_SHORT
        )
    }

    fun stopInventory() {
        if (!scanState.compareAndSet(STATE_SCANNING, STATE_COMPLETED)) {
            return
        }
        val arabic = isArabic()

        stopDirectHardwarePolling()
        playInventorySound("complete")

        try {
            mainActivity?.stopUHFScan()
        } catch (_: Exception) {
        }

        uiScanState = STATE_COMPLETED
        stopTimers()
        saveSessionDraftSnapshot()
        flushPendingSyncTags()
        closeSessionOnServer()
        refreshComposeSnapshot()

        val (fnd, exp, missingNow) = synchronized(stateLock) {
            Triple(foundCount, expectedCount, computeActualMissingCountLocked())
        }

        if (missingNow > 0) {
            showToastSafe(
                if (arabic) "⚠️ اكتمل الجرد: تم العثور على $fnd من $exp (مفقود: $missingNow)"
                else "⚠️ Completed: Found $fnd/$exp (Missing: $missingNow)",
                Toast.LENGTH_LONG
            )
        } else {
            showToastSafe(
                if (arabic) "✅ جرد مطابق 100%: جميع القطع موجودة ($fnd/$exp)"
                else "✅ 100% Matched: All $fnd/$exp items found",
                Toast.LENGTH_LONG
            )
        }
    }

    fun isScanning(): Boolean = scanState.get() == STATE_SCANNING

    private fun hasScannedItems(): Boolean = synchronized(stateLock) { uniqueScannedMap.isNotEmpty() }

    // ═══════════════════════════════════════════════════════
    //  فهرسة المخزون المتوقع O(1)
    // ═══════════════════════════════════════════════════════

    private fun loadExpectedInventoryAsync(checkDraftRestore: Boolean) {
        if (ioExecutor.isShutdown) return
        ioExecutor.execute {
            rebuildExpectedIndexFromCache()
            val shouldPromptDraft = checkDraftRestore && !isScanning() && !hasScannedItems()
            runOnUiSafe {
                refreshComposeSnapshot()
                if (shouldPromptDraft) {
                    promptRestoreDraftIfExists()
                }
            }
        }
    }

    private fun rebuildExpectedIndexFromCache() {
        val cache = localCache ?: return
        var rawItems = cache.getAllItems(activeBranchId)
        if (rawItems.isNullOrEmpty()) {
            rawItems = cache.getAllItems(0)
        }
        if (rawItems == null) return

        val newMap = ConcurrentHashMap<String, ExpectedItem>()
        val newList = ArrayList<ExpectedItem>()
        val seenUniqueIds = HashSet<String>()
        var weightSum = 0.0

        for (obj in rawItems) {
            if (obj == null) continue
            val itemBranch = obj.optInt("branch_id", activeBranchId)
            if (activeBranchId > 0 && itemBranch > 0 && itemBranch != activeBranchId) continue

            val st = obj.optString("vault_status", obj.optString("status", "in_stock")).lowercase(Locale.US)
            if (st in setOf("sold", "exited", "deleted", "scrapped")) continue

            val epc = obj.optString("rfid_epc", obj.optString("epc", "")).trim().uppercase(Locale.US)
            val tid = obj.optString("tag_tid", obj.optString("tid", "")).trim().uppercase(Locale.US)
            val serial = extractSerial(obj, epc.ifEmpty { tid })
            val gtin13 = obj.optString("gtin13", obj.optString("gtin", "")).trim()
            val title = extractTitle(obj, serial)
            val karat = extractKarat(obj)
            val weight = extractWeight(obj)
            val loc = obj.optString("current_location", obj.optString("location", activeBranchName))
            val priceUsd = obj.optDouble("retail_price_usd", obj.optDouble("retail_price", 0.0))
            val priceLocal = obj.optDouble("retail_price_local", 0.0)
            val sym = obj.optString("currency_symbol", "﷼")

            val uniqueKey = epc.ifEmpty { tid.ifEmpty { serial } }
            if (uniqueKey.isEmpty() || !seenUniqueIds.add(uniqueKey)) continue

            val ei = ExpectedItem(epc, tid, serial, gtin13, title, karat, weight, loc, priceUsd, priceLocal, sym)
            newList.add(ei)
            weightSum += weight

            if (epc.isNotEmpty()) newMap[epc] = ei
            if (tid.isNotEmpty()) {
                newMap[tid] = ei
                if (tid.length >= 24) {
                    newMap.putIfAbsent(tid.substring(0, 24), ei)
                }
            }
            if (serial.isNotEmpty()) newMap[serial.uppercase(Locale.US)] = ei
        }

        synchronized(stateLock) {
            expectedByKey.clear()
            expectedByKey.putAll(newMap)
            expectedItemsList.clear()
            expectedItemsList.addAll(newList)
            expectedCount = newList.size
            expectedTotalWeight = weightSum
        }
        snapshotDirty.set(true)
    }

    private fun computeActualMissingCountLocked(): Int {
        var missing = 0
        for (ei in expectedItemsList) {
            if (!ei.found) missing++
        }
        return missing
    }

    // ═══════════════════════════════════════════════════════
    //  حفظ واسترجاع مسودة الجلسة
    // ═══════════════════════════════════════════════════════

    private fun saveSessionDraftSnapshot() {
        val ctx = context ?: return
        try {
            val snapshot = getOrderedScannedItems()
            if (snapshot.isEmpty()) return

            val arr = JSONArray()
            for (item in snapshot) {
                arr.put(JSONObject().apply {
                    put("epc", item.epc)
                    put("tid", item.tid)
                    put("serial", item.serial)
                    put("read_count", item.readCount)
                    put("rssi", item.rssi)
                })
            }

            val root = JSONObject().apply {
                put("branch_id", activeBranchId)
                put("session_id", sessionId)
                put("saved_at", System.currentTimeMillis())
                put("items", arr)
            }

            ctx.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
                .edit()
                .putString("draft_branch_$activeBranchId", root.toString())
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun clearSessionDraftSnapshot() {
        context?.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
            ?.edit()
            ?.remove("draft_branch_$activeBranchId")
            ?.apply()
    }

    private fun promptRestoreDraftIfExists() {
        val ctx = context ?: return
        if (!isAdded) return
        val raw = ctx.getSharedPreferences(PREFS_DRAFT, Context.MODE_PRIVATE)
            .getString("draft_branch_$activeBranchId", null) ?: return

        try {
            val root = JSONObject(raw)
            val savedAt = root.optLong("saved_at", 0L)
            if (System.currentTimeMillis() - savedAt > 24 * 3600 * 1000L) {
                clearSessionDraftSnapshot()
                return
            }
            val arr = root.optJSONArray("items") ?: return
            if (arr.length() == 0) return

            val arabic = isArabic()
            val timeStr = SimpleDateFormat("HH:mm", Locale.US).format(Date(savedAt))
            AlertDialog.Builder(ctx)
                .setTitle(if (arabic) "🔄 استرجاع جلسة جرد سابقة" else "🔄 Restore Previous Inventory")
                .setMessage(
                    if (arabic) "توجد جلسة جرد محفوظة تلقائياً الساعة $timeStr تحتوي على ${arr.length()} قطعة. هل تريد استرجاعها؟"
                    else "Found an auto-saved session at $timeStr with ${arr.length()} items. Restore it?"
                )
                .setPositiveButton(if (arabic) "استرجاع" else "Restore") { _, _ -> restoreDraftFromJson(root) }
                .setNegativeButton(if (arabic) "بدء جديد" else "Discard") { _, _ -> clearSessionDraftSnapshot() }
                .show()
        } catch (_: Exception) {
        }
    }

    private fun restoreDraftFromJson(root: JSONObject) {
        val arr = root.optJSONArray("items") ?: return
        sessionId = root.optLong("session_id", 0L)

        synchronized(stateLock) {
            scannedByAlias.clear()
            uniqueScannedMap.clear()
            scannedCount = 0
            foundCount = 0
            surplusCount = 0
            foundTotalWeight = 0.0

            for (ei in expectedItemsList) {
                ei.found = false
                ei.readCount = 0
                ei.lastRssi = 0
            }
        }

        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            processNewScannedTagFast(
                cleanEpc = o.optString("epc", ""),
                cleanTid = o.optString("tid", ""),
                rssiVal = o.optInt("rssi", 0),
                isRestore = true,
                allowFeedback = false
            )
        }

        scanState.set(STATE_COMPLETED)
        uiScanState = STATE_COMPLETED
        refreshComposeSnapshot()
    }

    // ═══════════════════════════════════════════════════════
    //  مزامنة حالة Compose & الرادار
    // ═══════════════════════════════════════════════════════

    private fun switchFilter(filter: Int) {
        uiCurrentFilter = filter
        refreshComposeSnapshot()
    }

    private fun refreshComposeSnapshot() {
        snapshotDirty.set(false)

        val snapshot = synchronized(stateLock) {
            val missingNow = computeActualMissingCountLocked()
            val ordered = ArrayList<InventoryItem>(uniqueScannedMap.size)
            val vals = ArrayList(uniqueScannedMap.values)
            for (i in vals.indices.reversed()) {
                ordered.add(vals[i])
            }

            val nextList = ArrayList<InventoryItem>()
            if (uiCurrentFilter == FILTER_MISSING) {
                for (ei in expectedItemsList) {
                    if (!ei.found) {
                        nextList.add(
                            InventoryItem(
                                epc = ei.epc,
                                tid = ei.tid,
                                serial = ei.serial,
                                gtin13 = ei.gtin13,
                                title = ei.title,
                                karat = ei.karat,
                                weightGrams = ei.weightGrams,
                                statusType = STATUS_MISSING,
                                location = ei.location,
                                priceUsd = ei.priceUsd,
                                priceLocal = ei.priceLocal,
                                currencySymbol = ei.currencySymbol,
                                rssi = 0
                            )
                        )
                    }
                }
            } else {
                for (item in ordered) {
                    when (uiCurrentFilter) {
                        FILTER_ALL -> nextList.add(item)
                        FILTER_MATCHED -> if (item.statusType == STATUS_MATCHED) nextList.add(item)
                        FILTER_SURPLUS -> if (item.statusType == STATUS_SURPLUS || item.statusType == STATUS_INACTIVE) nextList.add(item)
                    }
                }
            }

            SnapshotData(
                expected = expectedCount,
                found = foundCount,
                missing = missingNow,
                surplus = surplusCount,
                uniqueCount = ordered.size,
                expectedWeight = expectedTotalWeight,
                foundWeight = foundTotalWeight,
                latestItem = ordered.firstOrNull(),
                displayedItems = nextList
            )
        }

        uiExpectedCount = snapshot.expected
        uiFoundCount = snapshot.found
        uiMissingCount = snapshot.missing
        uiSurplusCount = snapshot.surplus
        uiUniqueScannedCount = snapshot.uniqueCount
        uiExpectedWeight = snapshot.expectedWeight
        uiFoundWeight = snapshot.foundWeight
        uiBranchName = activeBranchName

        if (isScanning()) {
            val elapsedMs = max(1000L, System.currentTimeMillis() - startTime)
            uiReadsPerSec = totalRawReads.get() * 1000.0 / elapsedMs
        } else {
            uiReadsPerSec = 0.0
        }

        snapshot.latestItem?.let { latest ->
            uiLastScanTitle = "${latest.title} (${latest.serial})"
            uiLastScanRssi = latest.rssi
        }

        if (radarTargetEpc.isNotEmpty() || radarTargetTid.isNotEmpty()) {
            uiRadarActive = true
            uiRadarTitle = radarTargetTitle
            val fresh = (System.currentTimeMillis() - radarLastSeenMs) < 1200L
            if (fresh && radarLastRssi < 0) {
                uiRadarSignalPct = min(100, max(5, ((radarLastRssi + 85) * 100) / 55))
                uiRadarRssi = radarLastRssi
            } else {
                uiRadarSignalPct = 0
            }
        } else {
            uiRadarActive = false
        }

        uiDisplayedItems.clear()
        uiDisplayedItems.addAll(snapshot.displayedItems)
    }

    private data class SnapshotData(
        val expected: Int,
        val found: Int,
        val missing: Int,
        val surplus: Int,
        val uniqueCount: Int,
        val expectedWeight: Double,
        val foundWeight: Double,
        val latestItem: InventoryItem?,
        val displayedItems: List<InventoryItem>
    )

    private fun getOrderedScannedItems(): List<InventoryItem> {
        return synchronized(stateLock) {
            val result = ArrayList<InventoryItem>(uniqueScannedMap.size)
            val vals = ArrayList(uniqueScannedMap.values)
            for (i in vals.indices.reversed()) {
                result.add(vals[i])
            }
            result
        }
    }

    private fun startRadarForItem(item: InventoryItem) {
        radarTargetEpc = item.epc
        radarTargetTid = item.tid
        radarTargetTitle = item.title
        radarLastRssi = -95
        radarLastSeenMs = 0L
        if (!isScanning()) {
            startInventory()
        }
        refreshComposeSnapshot()
    }

    private fun stopRadarMode() {
        radarTargetEpc = ""
        radarTargetTid = ""
        radarTargetTitle = ""
        uiRadarActive = false
    }

    private fun playGeigerProximityBeep(rssi: Int) {
        val clamped = min(-30, max(-85, rssi))
        val intervalMs = 75L + ((-30 - clamped) * 5L)
        val now = System.currentTimeMillis()
        val prev = lastFeedbackMs.get()
        if (now - prev >= intervalMs && lastFeedbackMs.compareAndSet(prev, now)) {
            playInventorySound("scan")
        }
    }

    // ═══════════════════════════════════════════════════════
    //  المزامنة مع السيرفر
    // ═══════════════════════════════════════════════════════

    private fun startSessionOnServer() {
        val client = apiClient ?: return
        if (ioExecutor.isShutdown) return
        val locLabel = activeBranchName
        val bId = activeBranchId
        val mode = inventoryMode.lowercase(Locale.US)

        ioExecutor.execute {
            try {
                val body = JSONObject().apply {
                    put("location", locLabel)
                    put("type", mode)
                    put("branch_id", bId)
                }
                val resp = client.postWithAuth("/inventory/start-session", body)
                if (resp != null && resp.isSuccess && resp.data != null) {
                    val dataObj = resp.data.optJSONObject("data") ?: resp.data
                    val srvSessionId = dataObj.optLong("session_id", dataObj.optLong("id", 0L))
                    val srvExpected = dataObj.optInt("expected_count", 0)
                    if (srvSessionId > 0L) sessionId = srvSessionId
                    synchronized(stateLock) {
                        if (srvExpected > 0 && expectedItemsList.isEmpty()) {
                            expectedCount = srvExpected
                        }
                    }
                } else if (sessionId <= 0L) {
                    sessionId = System.currentTimeMillis() / 1000L
                }
            } catch (e: Exception) {
                Log.w(TAG, "startSessionOnServer warning: ${e.message}")
                if (sessionId <= 0L) sessionId = System.currentTimeMillis() / 1000L
            }
            snapshotDirty.set(true)
            runOnUiSafe { refreshComposeSnapshot() }
        }
    }

    private fun flushPendingSyncTags() {
        val client = apiClient ?: return
        val sid = sessionId.toInt()
        if (sid <= 0 || ioExecutor.isShutdown) return
        ioExecutor.execute {
            var sent = 0
            while (sent < 100) {
                val item = pendingSyncQueue.poll() ?: break
                try {
                    client.scanInventoryItem(sid, item.epc, item.rssi.toString())
                    sent++
                } catch (_: Exception) {
                    pendingSyncQueue.offer(item)
                    break
                }
            }
        }
    }

    private fun closeSessionOnServer() {
        val client = apiClient ?: return
        if (ioExecutor.isShutdown) return
        val currentSid = sessionId
        val (exp, scn, fnd, mis) = synchronized(stateLock) {
            listOf(expectedCount, scannedCount, foundCount, computeActualMissingCountLocked())
        }

        ioExecutor.execute {
            try {
                val body = JSONObject().apply {
                    put("session_id", currentSid)
                    put("branch_id", activeBranchId)
                    put("expected_count", exp)
                    put("scanned_count", scn)
                    put("matched_count", fnd)
                    put("missing_count", mis)
                }
                client.closeInventorySession(body)
            } catch (e: Exception) {
                Log.w(TAG, "closeSessionOnServer warning: ${e.message}")
            }
        }
    }

    // ═══════════════════════════════════════════════════════
    //  تقرير الطباعة والمشاركة (100% Offline)
    // ═══════════════════════════════════════════════════════

    private fun showReportOptionsDialog() {
        val ctx = context ?: return
        if (!isAdded) return
        val arabic = isArabic()
        val options = if (arabic) {
            arrayOf("🖨️ طباعة تقرير الجرد والمفقودات", "📤 مشاركة ملخص الجرد نصياً")
        } else {
            arrayOf("🖨️ Print Audit & Missing Report", "📤 Share Audit Summary")
        }

        AlertDialog.Builder(ctx)
            .setTitle(if (arabic) "تصدير نتيجة الجرد" else "Export Inventory Audit")
            .setItems(options) { _, which ->
                if (which == 0) generatePrintableReport() else shareAuditTextSummary()
            }
            .show()
    }

    private fun shareAuditTextSummary() {
        val arabic = isArabic()
        val (exp, fnd, finalMissing, foundWt, expectedWt, missingList) = synchronized(stateLock) {
            val missItems = ArrayList<ExpectedItem>()
            for (ei in expectedItemsList) {
                if (!ei.found) missItems.add(ei)
            }
            DataSummary(
                expectedCount,
                foundCount,
                missItems.size,
                foundTotalWeight,
                expectedTotalWeight,
                missItems
            )
        }
        val acc = if (exp > 0) (fnd * 100.0 / exp) else 0.0

        val sb = StringBuilder()
        sb.append(if (arabic) "📊 *تقرير جرد MIRA ID™*\n" else "📊 *MIRA ID™ Inventory Audit*\n")
        sb.append("📍 ").append(activeBranchName).append("\n")
        sb.append("📅 ").append(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())).append("\n\n")
        sb.append(
            String.format(
                Locale.US,
                if (arabic) "• المتوقع: %d | الموجود: %d | المفقود: %d\n• الدقة: %.1f%%\n• الوزن المجرد: %.2fg / %.2fg\n"
                else "• Expected: %d | Found: %d | Missing: %d\n• Accuracy: %.1f%%\n• Weight: %.2fg / %.2fg\n",
                exp, fnd, finalMissing, acc, foundWt, expectedWt
            )
        )

        if (missingList.isNotEmpty()) {
            sb.append(if (arabic) "\n🚨 *القطع المفقودة:*\n" else "\n🚨 *Missing Items:*\n")
            for (ei in missingList) {
                sb.append("- ").append(ei.title).append(" (").append(ei.serial).append(" | ").append(ei.karat).append(")\n")
            }
        }

        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(sendIntent, if (arabic) "مشاركة التقرير" else "Share Report"))
        clearSessionDraftSnapshot()
    }

    private data class DataSummary(
        val expected: Int,
        val found: Int,
        val missing: Int,
        val foundWeight: Double,
        val expectedWeight: Double,
        val missingItems: List<ExpectedItem>
    )

    private fun generatePrintableReport() {
        val ctx = context ?: return
        if (!isAdded) return
        destroyPrintWebView()

        val arabic = isArabic()
        val reportHtml = buildReportHtml()

        val webView = WebView(ctx).apply {
            settings.javaScriptEnabled = false
        }
        activePrintWebView = webView
        printJobLaunched = false

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (printJobLaunched) return
                val c = context ?: return
                if (!isAdded) return
                printJobLaunched = true
                val printManager = c.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                if (printManager != null) {
                    val printAdapter = view.createPrintDocumentAdapter("MIRA_Inventory_Report")
                    printManager.print("MIRA Inventory Report", printAdapter, PrintAttributes.Builder().build())
                    clearSessionDraftSnapshot()
                }
                handler.postDelayed({ destroyPrintWebView() }, 2500L)
            }
        }

        webView.loadDataWithBaseURL(null, reportHtml, "text/html", "UTF-8", null)

        showToastSafe(
            if (arabic) "🖨️ جاري فتح نافذة الطباعة..." else "🖨️ Opening print dialog...",
            Toast.LENGTH_SHORT
        )
    }

    private fun buildReportHtml(): String {
        val arabic = isArabic()
        val dir = if (arabic) "rtl" else "ltr"
        val align = if (arabic) "right" else "left"

        val (expCount, fndCount, foundWt, missingItems) = synchronized(stateLock) {
            val missList = ArrayList<ExpectedItem>()
            for (ei in expectedItemsList) {
                if (!ei.found) missList.add(ei)
            }
            QuadSummary(expectedCount, foundCount, foundTotalWeight, missList)
        }

        val missingRows = StringBuilder()
        var mIdx = 1
        for (ei in missingItems) {
            missingRows.append(
                String.format(
                    Locale.US,
                    "<tr style='background:#FEF2F2;'><td>%d</td><td style='color:#DC2626;font-weight:700;'>❌ %s</td><td style='text-align:%s;'>%s</td><td style='text-align:%s;'>%s</td><td>%s</td><td>%.2fg</td></tr>",
                    mIdx++, if (arabic) "مفقود" else "Missing", align, ei.serial, align, ei.title, ei.karat, ei.weightGrams
                )
            )
        }

        val scannedRows = StringBuilder()
        val scanned = getOrderedScannedItems()
        var sIdx = 1
        for (i in scanned.indices.reversed()) {
            val item = scanned[i]
            val ok = item.statusType == STATUS_MATCHED
            val color = if (ok) "#16A34A" else "#D97706"
            val badge = if (ok) (if (arabic) "✅ مطابق" else "✅ Matched") else (if (arabic) "⚠️ تنبيه" else "⚠️ Alert")
            val wStr = if (item.weightGrams > 0) String.format(Locale.US, "%.2fg", item.weightGrams) else "-"
            scannedRows.append(
                String.format(
                    Locale.US,
                    "<tr><td>%d</td><td style='color:%s;font-weight:700;'>%s (×%d)</td><td style='text-align:%s;'>%s</td><td style='text-align:%s;'>%s</td><td>%s</td><td>%s</td></tr>",
                    sIdx++, color, badge, item.readCount, align, item.serial, align, item.title, item.karat, wStr
                )
            )
        }

        val finalMissing = missingItems.size
        val accuracyVal = if (expCount > 0) (fndCount * 100.0 / expCount) else 0.0
        val accuracyColor = when {
            accuracyVal >= 98.0 -> "#16A34A"
            accuracyVal >= 90.0 -> "#D97706"
            else -> "#DC2626"
        }

        val missingSection = if (missingRows.isNotEmpty()) {
            "<h2 style='color:#DC2626;font-size:15px;margin-top:20px;'>" +
                (if (arabic) "🚨 قائمة القطع المفقودة / غير المقروءة ($finalMissing)" else "🚨 Missing / Unscanned Items ($finalMissing)") +
                "</h2><table><tr><th>#</th><th>${if (arabic) "الحالة" else "Status"}</th><th>${if (arabic) "الرقم التسلسلي" else "Serial"}</th><th>${if (arabic) "القطعة" else "Item"}</th><th>${if (arabic) "العيار" else "Karat"}</th><th>${if (arabic) "الوزن" else "Weight"}</th></tr>$missingRows</table>"
        } else {
            "<div style='background:#F0FDF4;border:1px solid #86EFAC;color:#166534;padding:10px;border-radius:8px;text-align:center;font-weight:700;margin-top:16px;'>" +
                (if (arabic) "✅ لا توجد أي قطع مفقودة — الجرد مطابق بنسبة 100%" else "✅ Zero Missing Items — 100% Inventory Match") +
                "</div>"
        }

        return """
            <!DOCTYPE html><html dir='$dir'><head><meta charset='UTF-8'>
            <style>
            body{font-family:'Cairo','Tahoma','Segoe UI',sans-serif;color:#111827;padding:18px;direction:$dir;background:#fff}
            .header{text-align:center;border-bottom:3px solid #1E3A8A;padding-bottom:12px;margin-bottom:16px}
            .header h1{color:#1E3A8A;font-size:21px;margin:4px 0}
            .sub{color:#4B5563;font-size:12px}
            .summary{display:flex;justify-content:space-between;gap:6px;margin:14px 0}
            .card{flex:1;text-align:center;padding:10px 4px;background:#F8FAFC;border-radius:8px;border:1px solid #E2E8F0}
            .card .val{font-size:20px;font-weight:700}
            .card .lbl{font-size:10px;color:#64748B;margin-top:2px}
            table{width:100%;border-collapse:collapse;margin-top:8px;font-size:11px}
            th{background:#1E3A8A;color:#fff;padding:7px;text-align:center}
            td{padding:6px;border-bottom:1px solid #E5E7EB;text-align:center}
            .footer{text-align:center;margin-top:22px;padding-top:10px;border-top:1px solid #E5E7EB;color:#6B7280;font-size:10px}
            </style></head><body>
            <div class='header'>
            <div style='font-weight:700;color:#1E3A8A;letter-spacing:2px;font-size:12px;'>MIRA ID™ ENTERPRISE RFID</div>
            <h1>${if (arabic) "📊 تقرير الجرد الفعلي والمطابقة" else "📊 Physical RFID Inventory Audit Report"}</h1>
            <div class='sub'>${SimpleDateFormat("yyyy-MM-dd | HH:mm:ss", Locale.US).format(Date())} • $activeBranchName</div>
            </div>
            <div class='summary'>
            <div class='card'><div class='val'>$expCount</div><div class='lbl'>${if (arabic) "المتوقع" else "Expected"}</div></div>
            <div class='card'><div class='val' style='color:#16A34A;'>$fndCount</div><div class='lbl'>${if (arabic) "الموجود" else "Found"}</div></div>
            <div class='card'><div class='val' style='color:#DC2626;'>$finalMissing</div><div class='lbl'>${if (arabic) "المفقود" else "Missing"}</div></div>
            <div class='card'><div class='val' style='color:$accuracyColor;'>${String.format(Locale.US, "%.1f%%", accuracyVal)}</div><div class='lbl'>${if (arabic) "الدقة" else "Accuracy"}</div></div>
            <div class='card'><div class='val' style='color:#D97706;font-size:15px;'>${String.format(Locale.US, "%.2fg", foundWt)}</div><div class='lbl'>${if (arabic) "الوزن المجرد" else "Weight"}</div></div>
            </div>
            $missingSection
            <h2 style='color:#1E3A8A;font-size:15px;margin-top:20px;'>${if (arabic) "📋 تفاصيل القطع الممسوحة (${scanned.size})" else "📋 Scanned Items Details (${scanned.size})"}</h2>
            <table><tr><th>#</th><th>${if (arabic) "الحالة" else "Status"}</th><th>${if (arabic) "الرقم التسلسلي" else "Serial"}</th><th>${if (arabic) "القطعة" else "Item"}</th><th>${if (arabic) "العيار" else "Karat"}</th><th>${if (arabic) "الوزن" else "Weight"}</th></tr>
            $scannedRows</table>
            <div class='footer'><strong>MIRA Technology © 2026</strong> • ${if (arabic) "مدة الجرد: " else "Duration: "}$uiElapsedFormatted</div>
            </body></html>
        """.trimIndent()
    }

    private data class QuadSummary(
        val expected: Int,
        val found: Int,
        val foundWeight: Double,
        val missingItems: List<ExpectedItem>
    )

    // ═══════════════════════════════════════════════════════
    //  المؤقتات والأدوات المساعدة
    // ═══════════════════════════════════════════════════════

    private fun startTimers() {
        stopTimers()
        timerRunnable = object : Runnable {
            override fun run() {
                if (!isAdded) return
                val elapsed = System.currentTimeMillis() - startTime
                val s = (elapsed / 1000) % 60
                val m = (elapsed / (1000 * 60)) % 60
                val h = (elapsed / (1000 * 60 * 60)) % 24
                uiElapsedFormatted = String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
                handler.postDelayed(this, 1000)
            }
        }.also { handler.post(it) }

        uiRefreshRunnable = object : Runnable {
            override fun run() {
                if (!isAdded || !isScanning()) return
                if (snapshotDirty.get() || radarTargetEpc.isNotEmpty() || radarTargetTid.isNotEmpty()) {
                    refreshComposeSnapshot()
                }
                handler.postDelayed(this, UI_REFRESH_INTERVAL_MS)
            }
        }.also { handler.postDelayed(it, UI_REFRESH_INTERVAL_MS) }

        batchSyncRunnable = object : Runnable {
            override fun run() {
                if (!isAdded || !isScanning()) return
                flushPendingSyncTags()
                handler.postDelayed(this, 2500)
            }
        }.also { handler.postDelayed(this, 2500) }

        draftSaveRunnable = object : Runnable {
            override fun run() {
                if (!isAdded || !isScanning()) return
                saveSessionDraftSnapshot()
                handler.postDelayed(this, 3000)
            }
        }.also { handler.postDelayed(this, 3000) }
    }

    private fun stopTimers() {
        timerRunnable?.let { handler.removeCallbacks(it) }
        uiRefreshRunnable?.let { handler.removeCallbacks(it) }
        batchSyncRunnable?.let { handler.removeCallbacks(it) }
        draftSaveRunnable?.let { handler.removeCallbacks(it) }
        timerRunnable = null
        uiRefreshRunnable = null
        batchSyncRunnable = null
        draftSaveRunnable = null
    }

    private fun extractTitle(obj: JSONObject, fallback: String): String {
        return obj.optString("item_title", obj.optString("title", "")).trim().ifEmpty { fallback }
    }

    private fun extractKarat(obj: JSONObject): String {
        return obj.optString("gold_karat", obj.optString("karat", "—")).trim().ifEmpty { "—" }
    }

    private fun extractWeight(obj: JSONObject): Double {
        val w = obj.optDouble(
            "gross_weight_grams",
            obj.optDouble("net_weight_grams", obj.optDouble("weight", obj.optDouble("gross_weight", 0.0)))
        )
        return max(0.0, w)
    }

    private fun extractSerial(obj: JSONObject, fallback: String): String {
        return obj.optString("serial_number", obj.optString("mira_id", obj.optString("serial", ""))).trim().ifEmpty { fallback }
    }

    private fun parseRssiSafe(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        return try {
            raw.replace(Regex("[^0-9.-]"), "").toDouble().roundToInt()
        } catch (_: Exception) {
            0
        }
    }

    private fun resolveBranchLabel() {
        val arabic = isArabic()
        val name = branchesManager?.getActiveBranchDisplayName()?.trim().orEmpty()
        activeBranchName = name.ifEmpty { if (arabic) "المعرض الرئيسي" else "Main Showroom" }
        uiBranchName = activeBranchName
    }

    private fun isArabic(): Boolean {
        return AppCompatDelegate.getApplicationLocales().toLanguageTags().contains("ar") ||
            Locale.getDefault().language == "ar"
    }

    private fun runOnUiSafe(block: () -> Unit) {
        val act = activity ?: return
        if (isAdded) {
            act.runOnUiThread {
                if (isAdded) block()
            }
        }
    }

    private fun showToastSafe(msg: String, duration: Int) {
        runOnUiSafe {
            context?.let { Toast.makeText(it, msg, duration).show() }
        }
    }

    // ═══════════════════════════════════════════════════════
    //  Models & Settings
    // ═══════════════════════════════════════════════════════

    private class ExpectedItem(
        val epc: String,
        val tid: String,
        val serial: String,
        val gtin13: String,
        val title: String,
        val karat: String,
        val weightGrams: Double,
        val location: String,
        val priceUsd: Double,
        val priceLocal: Double,
        val currencySymbol: String
    ) {
        var found: Boolean = false
        var readCount: Int = 0
        var lastRssi: Int = 0
    }

    private class PendingSyncTag(val epc: String, val rssi: Int)

    class InventoryItem(
        val epc: String,
        var tid: String,
        var serial: String,
        var gtin13: String,
        var title: String,
        var karat: String,
        var weightGrams: Double,
        var statusType: Int,
        var location: String,
        var priceUsd: Double,
        var priceLocal: Double,
        val currencySymbol: String,
        @Volatile var rssi: Int
    ) {
        @Volatile var readCount: Int = 1
        @Volatile var lastSeenMs: Long = System.currentTimeMillis()
    }

    private fun loadInventorySettings() {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences("MIRA_BRIDGE_SETTINGS", Context.MODE_PRIVATE)
        soundEnabled = prefs.getString("inventory_sound", "true") == "true"
        vibrateEnabled = prefs.getString("inventory_vibrate", "true") == "true"
        autoStopEnabled = prefs.getString("inventory_auto_stop", "false") == "true"
        inventoryMode = prefs.getString("inventory_mode", "Full") ?: "Full"
    }

    private fun playThrottledFeedback(type: String) {
        val now = System.currentTimeMillis()
        val prev = lastFeedbackMs.get()
        if (now - prev < 95L) return
        if (lastFeedbackMs.compareAndSet(prev, now)) {
            playInventorySound(type)
        }
    }

    private fun playInventorySound(type: String) {
        if (soundEnabled) {
            (activity as? UHFMainActivity)?.let { act ->
                when (type) {
                    "start", "scan" -> safePlaySound(act, 1)
                    "complete" -> {
                        safePlaySound(act, 1)
                        safePlaySound(act, 1)
                    }
                    "alert" -> safePlaySound(act, 2)
                }
            }
        }

        if (vibrateEnabled) {
            try {
                @Suppress("DEPRECATION")
                val vibrator = context?.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (vibrator != null && vibrator.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        when (type) {
                            "start" -> vibrator.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
                            "complete" -> vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 80, 70, 80, 70, 200), -1))
                            "scan" -> vibrator.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
                            "alert" -> vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 50, 60), -1))
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        when (type) {
                            "start" -> vibrator.vibrate(140)
                            "complete" -> vibrator.vibrate(longArrayOf(0, 80, 70, 80, 70, 200), -1)
                            "scan" -> vibrator.vibrate(30)
                            "alert" -> vibrator.vibrate(longArrayOf(0, 60, 50, 60), -1)
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun safePlaySound(activity: UHFMainActivity, soundId: Int) {
        try {
            activity.playSound(soundId)
        } catch (_: Exception) {
        }
    }
}
