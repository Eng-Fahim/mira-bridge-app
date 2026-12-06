package com.example.uhf.fragment

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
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
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.example.uhf.R
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.api.MiraApiClient
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraLocalItemCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ═══════════════════════════════════════════════════════════════════════════════
//  نظام الثيم والخط المنسجم مع التطبيق (Cairo + Light/Dark + Gold Identity)
// ═══════════════════════════════════════════════════════════════════════════════
private val MiraCairoFont: FontFamily = runCatching {
    FontFamily(
        Font(R.font.cairo_regular, FontWeight.Normal),
        Font(R.font.cairo_semibold, FontWeight.SemiBold),
        Font(R.font.cairo_bold, FontWeight.Bold)
    )
}.getOrElse { FontFamily.SansSerif }

private data class MiraUiPalette(
    val isDark: Boolean,
    val bgDeep: Color,
    val cardGlass: Color,
    val cardElevated: Color,
    val borderSubtle: Color,
    val goldPrimary: Color,
    val goldSoft: Color,
    val cyanAccent: Color,
    val emeraldOk: Color,
    val crimsonErr: Color,
    val purpleSession: Color,
    val textPrimary: Color,
    val textSecondary: Color
)

private fun resolveAppPalette(ctx: Context): MiraUiPalette {
    val appThemePrefs = ctx.getSharedPreferences("app_theme", Context.MODE_PRIVATE)
    val savedAppMode = appThemePrefs.getInt("theme_mode", AppCompatDelegate.getDefaultNightMode())

    val bridgePrefs = ctx.getSharedPreferences("MIRA_BRIDGE_SETTINGS", Context.MODE_PRIVATE)
    val themePref = (bridgePrefs.getString("app_theme", "") ?: bridgePrefs.getString("theme_mode", "") ?: "")
        .lowercase(Locale.US)

    val sysDark = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    val isDark = when {
        savedAppMode == AppCompatDelegate.MODE_NIGHT_YES -> true
        savedAppMode == AppCompatDelegate.MODE_NIGHT_NO -> false
        themePref.contains("light") || themePref == "day" -> false
        themePref.contains("dark") || themePref == "night" -> true
        else -> sysDark
    }

    return if (isDark) {
        MiraUiPalette(
            isDark = true,
            bgDeep = Color(0xFF060A12),
            cardGlass = Color(0xFF0E1624),
            cardElevated = Color(0xFF152034),
            borderSubtle = Color(0xFF23324D),
            goldPrimary = Color(0xFFF59E0B),
            goldSoft = Color(0xFFFBBF24),
            cyanAccent = Color(0xFF38BDF8),
            emeraldOk = Color(0xFF10B981),
            crimsonErr = Color(0xFFEF4444),
            purpleSession = Color(0xFFA855F7),
            textPrimary = Color(0xFFF8FAFC),
            textSecondary = Color(0xFF94A3B8)
        )
    } else {
        MiraUiPalette(
            isDark = false,
            bgDeep = Color(0xFFF4F6FA),
            cardGlass = Color(0xFFFFFFFF),
            cardElevated = Color(0xFFF8FAFC),
            borderSubtle = Color(0xFFDBE3EF),
            goldPrimary = Color(0xFFD97706),
            goldSoft = Color(0xFFB45309),
            cyanAccent = Color(0xFF0284C7),
            emeraldOk = Color(0xFF059669),
            crimsonErr = Color(0xFFDC2626),
            purpleSession = Color(0xFF7E22CE),
            textPrimary = Color(0xFF0F172A),
            textSecondary = Color(0xFF475569)
        )
    }
}

class MiraInventoryFragment : Fragment() {

    companion object {
        private const val TAG = "MiraInventoryPro"
        private const val STATE_IDLE = 0
        private const val STATE_SCANNING = 1
        private const val UI_REFRESH_MS = 140L
        private const val TRIGGER_DEBOUNCE_MS = 320L
        private const val PREFS_NAME = "MIRA_BRIDGE_SETTINGS"
        private const val PREFS_SESSIONS = "MIRA_INVENTORY_SESSIONS_V2"

        const val MATCH_MODE_BOTH = 0
        const val MATCH_MODE_EPC = 1
        const val MATCH_MODE_TID = 2

        const val FILTER_ALL = 0
        const val FILTER_MATCHED = 1
        const val FILTER_UNREG = 2
        const val FILTER_MISSING = 3
    }

    private val stateLock = Any()
    private val uartLock = Any()
    private val scanState = AtomicInteger(STATE_IDLE)
    private val snapshotDirty = AtomicBoolean(false)
    private val totalReads = AtomicLong(0L)
    private val lastFeedbackMs = AtomicLong(0L)
    private val lastTriggerToggleMs = AtomicLong(0L)
    private val completionAlertShown = AtomicBoolean(false)

    private val hardwareExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MiraPro-UART-Queue").apply { isDaemon = true }
    }

    private val tagIndexMap = ConcurrentHashMap<String, FastTagEntry>()
    private val orderedTagKeys = ArrayList<String>()

    private val serverCatalogList = ArrayList<ServerCatalogItem>()
    private val serverByEpc = ConcurrentHashMap<String, ServerCatalogItem>()
    private val serverByTid = ConcurrentHashMap<String, ServerCatalogItem>()

    @Volatile private var startTimeMs = 0L
    @Volatile private var lastElapsedMs = 0L
    @Volatile private var lastManualStopMs = 0L
    @Volatile private var workTimeLimitSec = 0L
    @Volatile private var activeLocation = "showroom"
    @Volatile private var activeBranchId = 1
    @Volatile private var lastServerSyncSource = "Loading..."
    @Volatile private var serverSyncInProgress = false

    private val uiIsScanning = mutableStateOf(false)
    private val uiRfPower = mutableIntStateOf(30)
    private val uiSingleMode = mutableStateOf(false)
    private val uiAllowDuplicates = mutableStateOf(true)
    private val uiSoundEnabled = mutableStateOf(true)
    private val uiVibrateEnabled = mutableStateOf(true)
    private val uiWorkTimeText = mutableStateOf("0")
    private val uiMatchMode = mutableIntStateOf(MATCH_MODE_BOTH)
    private val uiFilterStatus = mutableIntStateOf(FILTER_ALL)
    private val uiSearchQuery = mutableStateOf("")
    private val uiLocation = mutableStateOf("showroom")
    private val uiHardwareReady = mutableStateOf(false)

    private val uiTagCount = mutableIntStateOf(0)
    private val uiAllReads = mutableLongStateOf(0L)
    private val uiServerCount = mutableIntStateOf(0)
    private val uiElapsedSec = mutableDoubleStateOf(0.0)
    private val uiReadsRate = mutableLongStateOf(0L)
    private val uiMatchedCount = mutableIntStateOf(0)
    private val uiMissingCount = mutableIntStateOf(0)
    private val uiMatchedWeight = mutableDoubleStateOf(0.0)

    private val uiScannedRows = mutableStateOf<List<FastTagRow>>(emptyList())
    private val uiMissingItems = mutableStateOf<List<ServerCatalogItem>>(emptyList())
    private val uiSavedSessions = mutableStateOf<List<SavedInventorySession>>(emptyList())

    private val showCompletionDialog = mutableStateOf<CompletionData?>(null)
    private val showComparisonDialog = mutableStateOf(false)
    private val showReportDialog = mutableStateOf(false)
    private val showSessionsDialog = mutableStateOf(false)
    private val showApprovalDialog = mutableStateOf(false)
    private val selectedTagForDetail = mutableStateOf<FastTagRow?>(null)
    private val isSubmittingToServer = mutableStateOf(false)

    private var apiClient: MiraApiClient? = null
    private var localCache: MiraLocalItemCache? = null
    private var mainActivity: UHFMainActivity? = null
    private var rootComposeView: ComposeView? = null
    private var listenerRegistered = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var refreshRunnable: Runnable? = null

    @Volatile private var directHardwarePolling = false
    private var directHardwareThread: Thread? = null
    private var uhfReaderInstance: Any? = null
    private var mSetPower: Method? = null
    private var mStartInventoryTag: Method? = null
    private var mStopInventory: Method? = null
    private var mReadTagFromBuffer: Method? = null
    private var mTagGetEpc: Method? = null
    private var mTagGetTid: Method? = null
    private var mTagGetRssi: Method? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val ctx = requireContext()
        val appCtx = ctx.applicationContext

        apiClient = MiraApiClient.getInstance(appCtx)
        localCache = MiraLocalItemCache.getInstance(appCtx)
        loadPreferences(appCtx)
        loadSavedSessionsFromDisk(appCtx)
        initChainwayHardwareBridge()
        resetAndIsolateReaderAndState(resetPowerToMax = true)
        loadServerCatalogFromApiAndCache(forceRemoteRefresh = false)

        return ComposeView(ctx).apply {
            rootComposeView = this
            isFocusable = true
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (isChainwayTriggerKey(keyCode, event)) {
                    if (event?.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        onHardwareTrigger()
                    }
                    true
                } else {
                    false
                }
            }
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MiraGoldInventoryScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (activity as? UHFMainActivity)?.let { act ->
            mainActivity = act
            runCatching { act.setActiveRfidListener { payload -> onRfidScanned(payload) } }
            runCatching { act.setActiveInventoryBasicFragment(this) }
            listenerRegistered = true
        }
        if (uhfReaderInstance == null) {
            initChainwayHardwareBridge()
        }
        isolateReaderHardwareState()
        applyRfPower(uiRfPower.intValue)
        rootComposeView?.post {
            rootComposeView?.isFocusableInTouchMode = true
            rootComposeView?.requestFocus()
        }
    }

    override fun onPause() {
        super.onPause()
        if (mainActivity != null && listenerRegistered) {
            runCatching { mainActivity?.setActiveRfidListener(null) }
            listenerRegistered = false
        }
        if (isScanning()) {
            stopInventory()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        stopRefreshLoop()
        stopDirectHardwarePolling()
        runCatching { hardwareExecutor.shutdownNow() }
        mainHandler.removeCallbacksAndMessages(null)
        rootComposeView = null

        mainActivity?.let { act ->
            if (listenerRegistered) {
                runCatching { act.setActiveRfidListener(null) }
                listenerRegistered = false
            }
            runCatching { act.setActiveInventoryBasicFragment(null) }
            if (isScanning()) {
                scanState.set(STATE_IDLE)
                uiIsScanning.value = false
                runCatching { act.stopUHFScan() }
            }
        }
        mainActivity = null
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  دعم زناد Chainway C72 بكافة الصيغ وأكواد المفاتيح
    // ═══════════════════════════════════════════════════════════════════════════

    private fun isChainwayTriggerKey(keyCode: Int, event: KeyEvent?): Boolean {
        val scanCode = event?.scanCode ?: 0
        return keyCode == 293 ||
                keyCode == 294 ||
                keyCode == 139 ||
                keyCode == 280 ||
                keyCode == KeyEvent.KEYCODE_F4 ||
                keyCode == KeyEvent.KEYCODE_F1 ||
                keyCode == KeyEvent.KEYCODE_F3 ||
                keyCode == KeyEvent.KEYCODE_BUTTON_R1 ||
                scanCode == 293 ||
                scanCode == 294 ||
                scanCode == 139 ||
                scanCode == 280
    }

    fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isChainwayTriggerKey(keyCode, event)) {
            if (event == null || event.repeatCount == 0) {
                onHardwareTrigger()
            }
            return true
        }
        return false
    }

    // توافق مع كلاسات Chainway SDK التقليدية (BaseTabFragmentActivity)
    fun myOnKeyDwon() {
        onHardwareTrigger()
    }

    fun onHardwareTrigger() {
        val now = System.currentTimeMillis()
        val prev = lastTriggerToggleMs.get()
        if (now - prev < TRIGGER_DEBOUNCE_MS || !lastTriggerToggleMs.compareAndSet(prev, now)) return

        mainHandler.post {
            if (!isAdded) return@post
            if (isScanning()) stopInventory() else startInventory()
        }
    }

    private fun adoptExternalTriggerScanIfEligible(): Boolean {
        if (isScanning()) return true
        if (System.currentTimeMillis() - lastManualStopMs < 900L) return false
        if (!scanState.compareAndSet(STATE_IDLE, STATE_SCANNING)) return isScanning()

        workTimeLimitSec = uiWorkTimeText.value.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        startTimeMs = System.currentTimeMillis()
        mainHandler.post {
            if (!isAdded) return@post
            uiIsScanning.value = true
            startRefreshLoop()
        }
        return true
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  عزل وتصفير قارئ UHF والتحكم التسلسلي بالمسح (UART Thread-Safe)
    // ═══════════════════════════════════════════════════════════════════════════

    private fun resetAndIsolateReaderAndState(resetPowerToMax: Boolean) {
        scanState.set(STATE_IDLE)
        uiIsScanning.value = false
        stopDirectHardwarePolling()
        stopRefreshLoop()

        synchronized(stateLock) {
            tagIndexMap.clear()
            orderedTagKeys.clear()
        }
        totalReads.set(0L)
        lastElapsedMs = 0L
        completionAlertShown.set(false)
        uiSingleMode.value = false

        if (resetPowerToMax) {
            uiRfPower.intValue = 30
            saveIntPref("inventory_power", 30)
        }
        isolateReaderHardwareState()
    }

    private fun isolateReaderHardwareState() {
        if (isScanning()) return
        runCatching { mainActivity?.stopUHFScan() }
        val reader = uhfReaderInstance ?: return

        hardwareExecutor.execute {
            synchronized(uartLock) {
                if (isScanning()) return@execute
                runCatching { mStopInventory?.invoke(reader) }
                if (mReadTagFromBuffer != null) {
                    for (i in 0 until 100) {
                        if (isScanning()) return@execute
                        val leftover = runCatching { mReadTagFromBuffer?.invoke(reader) }.getOrNull()
                        if (leftover == null) break
                    }
                }
                if (isScanning()) return@execute
                runCatching {
                    val setFilter = reader.javaClass.getMethod(
                        "setFilter", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType, String::class.java
                    )
                    setFilter.invoke(reader, 1, 0, 0, "")
                    setFilter.invoke(reader, 2, 0, 0, "")
                }
                if (isScanning()) return@execute
                runCatching {
                    reader.javaClass.getMethod("setEPCAndTIDMode").invoke(reader)
                }
            }
        }
    }

    fun isScanning(): Boolean = scanState.get() == STATE_SCANNING

    fun startInventory() {
        val arabic = isArabic()
        if (mainActivity == null && uhfReaderInstance == null) {
            showToastSafe(if (arabic) "⚠️ القارئ غير متصل" else "⚠️ Reader not available", Toast.LENGTH_SHORT)
            return
        }
        if (!scanState.compareAndSet(STATE_IDLE, STATE_SCANNING)) return

        runCatching { mainActivity?.stopUHFScan() }

        workTimeLimitSec = uiWorkTimeText.value.trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        startTimeMs = System.currentTimeMillis()
        applyRfPower(uiRfPower.intValue)

        uiIsScanning.value = true
        playFeedback("start")
        startRefreshLoop()

        if (uhfReaderInstance != null && mStartInventoryTag != null && mReadTagFromBuffer != null) {
            startDirectHardwarePolling()
        } else {
            mainActivity?.let { act ->
                runCatching {
                    if (uiSingleMode.value) act.startUHFScan() else invokeActivityInventoryStart(act)
                }.onFailure { Log.w(TAG, "Activity scan error: ${it.message}") }
            }
        }
    }

    private fun invokeActivityInventoryStart(act: UHFMainActivity): Boolean {
        return runCatching {
            val m = act.javaClass.getMethod("startInventoryUHFScan")
            val res = m.invoke(act)
            if (res is Boolean && !res) act.startUHFScan()
            true
        }.getOrElse {
            runCatching { act.startUHFScan(); true }.getOrDefault(false)
        }
    }

    fun stopInventory() {
        if (!scanState.compareAndSet(STATE_SCANNING, STATE_IDLE)) return
        lastManualStopMs = System.currentTimeMillis()

        if (startTimeMs > 0L) {
            lastElapsedMs = max(0L, System.currentTimeMillis() - startTimeMs)
        }
        stopDirectHardwarePolling()
        stopRefreshLoop()
        runCatching { mainActivity?.stopUHFScan() }

        uiIsScanning.value = false
        playFeedback("stop")
        refreshSnapshotNow()
    }

    private fun clearScannedTags() {
        if (isScanning()) stopInventory()
        synchronized(stateLock) {
            tagIndexMap.clear()
            orderedTagKeys.clear()
        }
        totalReads.set(0L)
        lastElapsedMs = 0L
        completionAlertShown.set(false)

        uiTagCount.intValue = 0
        uiAllReads.longValue = 0L
        uiElapsedSec.doubleValue = 0.0
        uiReadsRate.longValue = 0L
        refreshSnapshotNow()
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  معالجة قراءات الشرائح فائقة السرعة (مع التفعيل التلقائي للزناد)
    // ═══════════════════════════════════════════════════════════════════════════

    private fun onRfidScanned(rawPayload: String?) {
        if (rawPayload.isNullOrBlank()) return
        if (!isScanning() && !adoptExternalTriggerScanIfEligible()) return

        var epcPart = rawPayload.trim()
        var tidPart = ""
        var rssiVal = 0

        if (epcPart.contains("|")) {
            val parts = epcPart.split("|")
            epcPart = parts[0].trim()
            if (parts.size > 1) {
                val p1 = parts[1].trim()
                if (p1.matches(Regex("^[0-9A-Fa-f]{12,32}$"))) {
                    tidPart = p1
                    if (parts.size > 2) rssiVal = parseRssiSafe(parts[2])
                } else {
                    rssiVal = parseRssiSafe(p1)
                }
            }
        } else if (epcPart.contains(",")) {
            val parts = epcPart.split(",")
            epcPart = parts[0].trim()
            if (parts.size > 1) rssiVal = parseRssiSafe(parts[1])
        }

        recordTagRead(epcPart, tidPart, rssiVal)
    }

    private fun recordTagRead(rawEpc: String?, rawTid: String?, rssiVal: Int) {
        if (!isScanning()) return
        val cleanEpc = rawEpc?.trim()?.uppercase(Locale.US) ?: ""
        val cleanTid = rawTid?.trim()?.uppercase(Locale.US) ?: ""
        if (cleanEpc.isEmpty() && cleanTid.isEmpty()) return

        val matchedItem = findMatchingServerItem(cleanEpc, cleanTid)
        val finalKey = if (matchedItem != null && matchedItem.epc.isNotEmpty()) {
            matchedItem.epc
        } else {
            cleanEpc.ifEmpty { cleanTid }
        }

        var isNewUnique = false
        var currentMatchedTotal = 0
        var expectedServerTotal = 0
        val allowDup = uiAllowDuplicates.value

        synchronized(stateLock) {
            val existing = tagIndexMap[finalKey]
            if (existing != null) {
                if (!allowDup) {
                    if (rssiVal != 0 && existing.rssi == 0) existing.rssi = rssiVal
                    if (cleanTid.isNotEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid
                    if (matchedItem != null && existing.serverItem == null) existing.serverItem = matchedItem
                    return
                }
                existing.count++
                if (rssiVal != 0) existing.rssi = rssiVal
                if (cleanTid.isNotEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid
                if (matchedItem != null && existing.serverItem == null) existing.serverItem = matchedItem
            } else {
                isNewUnique = true
                val entry = FastTagEntry(
                    key = finalKey,
                    epc = cleanEpc.ifEmpty { finalKey },
                    tid = cleanTid,
                    count = 1,
                    rssi = rssiVal,
                    serverItem = matchedItem
                )
                tagIndexMap[finalKey] = entry
                orderedTagKeys.add(finalKey)
            }

            totalReads.incrementAndGet()
            expectedServerTotal = serverCatalogList.size
            if (expectedServerTotal > 0) {
                val matchedIds = HashSet<Int>()
                for (e in tagIndexMap.values) {
                    e.serverItem?.let { matchedIds.add(it.internalIndex) }
                }
                currentMatchedTotal = matchedIds.size
            }
        }

        snapshotDirty.set(true)
        if (isNewUnique) {
            playThrottledScanBeep()
        }

        if (uiSingleMode.value) {
            mainHandler.post { if (isScanning()) stopInventory() }
            return
        }

        if (isNewUnique && expectedServerTotal > 0 &&
            currentMatchedTotal >= expectedServerTotal &&
            completionAlertShown.compareAndSet(false, true)
        ) {
            val fMatched = currentMatchedTotal
            val fExpected = expectedServerTotal
            mainHandler.post {
                if (isScanning()) stopInventory()
                playFeedback("complete")
                showCompletionDialog.value = CompletionData(
                    matched = fMatched,
                    expected = fExpected,
                    elapsedSec = lastElapsedMs / 1000.0
                )
            }
        }
    }

    private fun findMatchingServerItem(epc: String, tid: String): ServerCatalogItem? {
        return when (uiMatchMode.intValue) {
            MATCH_MODE_EPC -> if (epc.isNotEmpty()) serverByEpc[epc] else null
            MATCH_MODE_TID -> if (tid.isNotEmpty()) serverByTid[tid] else null
            else -> {
                val found = if (epc.isNotEmpty()) serverByEpc[epc] else null
                found ?: if (tid.isNotEmpty()) serverByTid[tid] else null
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  الانتقال المباشر إلى الرادار لتتبع أي قطعة ناقصة
    // ═══════════════════════════════════════════════════════════════════════════

    private fun openRadarForTag(epc: String) {
        val ctx = context ?: return
        val arabic = isArabic()
        val cleanEpc = epc.trim().uppercase(Locale.US)
        if (cleanEpc.isEmpty()) return

        if (isScanning()) stopInventory()

        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("MIRA Radar EPC", cleanEpc))
        }

        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("radar_target_epc", cleanEpc)
            .putString("target_epc", cleanEpc)
            .apply()

        var navigated = false
        mainActivity?.let { act ->
            val methods = arrayOf("openRadarWithEpc", "navigateToRadar", "openTagLocator", "locateTag")
            for (mName in methods) {
                val ok = runCatching {
                    val m = act.javaClass.getMethod(mName, String::class.java)
                    m.invoke(act, cleanEpc)
                    true
                }.getOrDefault(false)
                if (ok) {
                    navigated = true
                    break
                }
            }
            if (!navigated) {
                navigated = runCatching {
                    val navCls = Class.forName("com.example.uhf.manager.NavigationManager")
                    val radarTag = runCatching { navCls.getField("TAG_RADAR").get(null)?.toString() }.getOrDefault("radar")
                    val navMethod = act.javaClass.methods.firstOrNull {
                        (it.name.contains("navigate", ignoreCase = true) || it.name.contains("switch", ignoreCase = true)) &&
                                it.parameterTypes.size == 1 && it.parameterTypes[0] == String::class.java
                    }
                    if (navMethod != null) {
                        navMethod.invoke(act, radarTag)
                        true
                    } else false
                }.getOrDefault(false)
            }
        }

        showToastSafe(
            if (navigated) {
                if (arabic) "📡 جاري تتبع الشريحة بالرادار: $cleanEpc" else "📡 Locating via Radar: $cleanEpc"
            } else {
                if (arabic) "📡 تم نسخ الشريحة ($cleanEpc) — افتح الرادار للتتبع" else "📡 EPC copied ($cleanEpc) — open Radar"
            },
            Toast.LENGTH_SHORT
        )
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  مزامنة كتالوج السيرفر الكامل
    // ═══════════════════════════════════════════════════════════════════════════

    private fun loadServerCatalogFromApiAndCache(forceRemoteRefresh: Boolean) {
        if (serverSyncInProgress) return
        serverSyncInProgress = true

        Thread({
            val loadedList = ArrayList<ServerCatalogItem>()
            var sourceUsed = lastServerSyncSource

            try {
                apiClient?.let { client ->
                    var resp = client.getInventoryExpectedCatalog(activeBranchId, activeLocation)
                    var arr = if (resp != null && resp.isSuccess && resp.data != null) extractCatalogArray(resp.data) else null

                    if (arr == null || arr.length() == 0) {
                        resp = client.getBranchItemsListWithLongTimeout(activeBranchId)
                        arr = if (resp != null && resp.isSuccess && resp.data != null) extractCatalogArray(resp.data) else null
                    }

                    if (arr == null || arr.length() == 0) {
                        resp = client.getWithAuthLongTimeout("/items?branch_id=$activeBranchId&per_page=500")
                        arr = if (resp != null && resp.isSuccess && resp.data != null) extractCatalogArray(resp.data) else null
                    }

                    if (arr == null || arr.length() == 0) {
                        resp = client.getWithAuthLongTimeout("/items?per_page=500")
                        arr = if (resp != null && resp.isSuccess && resp.data != null) extractCatalogArray(resp.data) else null
                    }

                    if (arr != null && arr.length() > 0) {
                        parseCatalogArrayUnique(arr, loadedList)
                        if (loadedList.isNotEmpty()) sourceUsed = "API (Branch #$activeBranchId)"
                    }
                }

                if (loadedList.isEmpty()) {
                    localCache?.getAllItems(0)?.takeIf { it.isNotEmpty() }?.let { cached ->
                        val cacheArr = JSONArray()
                        cached.forEach { if (it != null) cacheArr.put(it) }
                        parseCatalogArrayUnique(cacheArr, loadedList)
                        if (loadedList.isNotEmpty()) sourceUsed = "Local Cache"
                    }
                }

                synchronized(stateLock) {
                    if (loadedList.isNotEmpty()) {
                        serverCatalogList.clear()
                        serverByEpc.clear()
                        serverByTid.clear()
                        serverCatalogList.addAll(loadedList)
                        for (item in serverCatalogList) {
                            if (item.epc.isNotEmpty()) serverByEpc[item.epc] = item
                            if (item.tid.isNotEmpty()) serverByTid[item.tid] = item
                        }
                    }
                    for (entry in tagIndexMap.values) {
                        entry.serverItem = findMatchingServerItem(entry.epc, entry.tid)
                    }
                }
            } catch (ex: Throwable) {
                Log.w(TAG, "Server catalog sync error: ${ex.message}")
            } finally {
                lastServerSyncSource = sourceUsed
                serverSyncInProgress = false
                mainHandler.post {
                    if (!isAdded) return@post
                    val srvCount = synchronized(stateLock) { serverCatalogList.size }
                    uiServerCount.intValue = srvCount
                    refreshSnapshotNow()
                    if (forceRemoteRefresh) {
                        showToastSafe(
                            if (isArabic()) "✅ تمت مزامنة السيرفر ($srvCount قطعة)"
                            else "✅ Server synced ($srvCount items)",
                            Toast.LENGTH_SHORT
                        )
                    }
                }
            }
        }, "MiraPro-CatalogSync").apply {
            isDaemon = true
            start()
        }
    }

    private fun extractCatalogArray(root: JSONObject?): JSONArray? {
        if (root == null) return null
        val keys = arrayOf("items", "catalog", "products", "jewelry_items", "expected_items", "data")
        for (k in keys) root.optJSONArray(k)?.let { return it }
        root.optJSONObject("data")?.let { nested ->
            for (k in keys) nested.optJSONArray(k)?.let { return it }
        }
        return null
    }

    private fun parseCatalogArrayUnique(arr: JSONArray, outList: MutableList<ServerCatalogItem>) {
        val seenKeys = HashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val dbId = obj.optInt("id", i + 1)
            val title = firstNonEmpty(obj, "item_title", "title", "name", "product_name")
            val category = firstNonEmpty(obj, "jewelry_category", "category", "item_type")
            val karat = firstNonEmpty(obj, "gold_karat", "karat", "purity_code", "purity")
            val serial = firstNonEmpty(obj, "serial_number", "serial_no", "gtin13", "barcode")
            val epc = firstNonEmpty(obj, "rfid_epc", "epc", "tag_epc", "epc_code").uppercase(Locale.US)
            val tid = firstNonEmpty(obj, "tag_tid", "tid", "tid_code").uppercase(Locale.US)
            val grossWeight = obj.optDouble(
                "gross_weight_grams",
                obj.optDouble("gross_weight", obj.optDouble("net_weight_grams", 0.0))
            )
            val retailUsd = obj.optDouble("retail_price_usd", obj.optDouble("retail_price", 0.0))

            if (epc.isEmpty() && tid.isEmpty()) continue
            val dedup = if (epc.isNotEmpty()) "E:$epc" else "T:$tid"
            if (!seenKeys.add(dedup)) continue

            outList.add(
                ServerCatalogItem(
                    internalIndex = outList.size,
                    dbId = dbId,
                    title = title.ifEmpty { serial.ifEmpty { epc } },
                    category = category,
                    karat = karat,
                    serialNumber = serial,
                    epc = epc,
                    tid = tid,
                    grossWeight = grossWeight,
                    retailPriceUsd = retailUsd
                )
            )
        }
    }

    private fun firstNonEmpty(obj: JSONObject?, vararg keys: String): String {
        if (obj == null) return ""
        for (k in keys) {
            val v = obj.optString(k, "")
            if (v.isNotBlank() && !"null".equals(v.trim(), ignoreCase = true)) return v.trim()
        }
        return ""
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  تصدير تقرير PDF الرسمي (A4) + الجلسات + لقطة الشاشة + الاعتماد
    // ═══════════════════════════════════════════════════════════════════════════

    private fun exportAndSharePdfReport(ctx: Context, snap: ComparisonSnapshot, arabic: Boolean) {
        val elapsedSec = (if (isScanning()) max(0L, System.currentTimeMillis() - startTimeMs) else lastElapsedMs) / 1000.0
        val accuracy = if (snap.serverTotal > 0) (snap.matchedRows.size * 100.0 / snap.serverTotal) else 0.0
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

        runCatching {
            val pdf = PdfDocument()
            val pageW = 595
            val pageH = 842
            var pageNum = 1
            var pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
            var page = pdf.startPage(pageInfo)
            var canvas = page.canvas

            val headerBgPaint = Paint().apply { color = android.graphics.Color.parseColor("#0A192F") }
            val goldPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#D4AF37")
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
            }
            val subHeaderPaint = Paint().apply {
                color = android.graphics.Color.WHITE
                textSize = 11f
                isAntiAlias = true
            }
            val sectionPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#0F172A")
                textSize = 12.5f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
            }
            val bodyPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#1E293B")
                textSize = 10f
                isAntiAlias = true
            }
            val mutedPaint = Paint().apply {
                color = android.graphics.Color.parseColor("#475569")
                textSize = 9.5f
                isAntiAlias = true
            }
            val linePaint = Paint().apply {
                color = android.graphics.Color.parseColor("#CBD5E1")
                strokeWidth = 1f
            }

            fun newPageIfNeeded(currentY: Float, needed: Float = 36f): Float {
                if (currentY + needed <= pageH - 42f) return currentY
                pdf.finishPage(page)
                pageNum++
                pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
                page = pdf.startPage(pageInfo)
                canvas = page.canvas
                canvas.drawText("MIRA ID™ Gold Inventory Audit Report — Page $pageNum", 36f, 34f, mutedPaint)
                canvas.drawLine(36f, 40f, pageW - 36f, 40f, linePaint)
                return 58f
            }

            canvas.drawRect(0f, 0f, pageW.toFloat(), 82f, headerBgPaint)
            canvas.drawText("MIRA ID™ • JEWELRY ENTERPRISE", 36f, 34f, goldPaint)
            canvas.drawText(
                if (arabic) "Official Gold RFID Inventory Audit Report | تقرير جرد الذهب الرسمي"
                else "Official Gold RFID Inventory Audit Report",
                36f, 56f, subHeaderPaint
            )

            var y = 104f
            canvas.drawText("Date & Time : $timestamp   |   Branch: #$activeBranchId ($activeLocation)", 36f, y, bodyPaint)
            y += 16f
            canvas.drawText("Data Source : $lastServerSyncSource   |   RF Power: ${uiRfPower.intValue} dBm   |   Duration: ${String.format(Locale.US, "%.1fs", elapsedSec)}", 36f, y, mutedPaint)
            y += 14f
            canvas.drawLine(36f, y, pageW - 36f, y, linePaint)
            y += 20f

            canvas.drawText(if (arabic) "Executive Summary / الملخص التنفيذي:" else "Executive Summary:", 36f, y, sectionPaint)
            y += 18f
            canvas.drawText(
                String.format(Locale.US, "• Server Expected : %d items (%.2f g)     • Matched : %d items (%.2f g)", snap.serverTotal, snap.serverTotalWeight, snap.matchedRows.size, snap.matchedTotalWeight),
                42f, y, bodyPaint
            )
            y += 16f
            canvas.drawText(
                String.format(Locale.US, "• Missing Items   : %d items (%.2f g)     • Unregistered : %d tags     • Accuracy: %.1f%%", snap.missingServerItems.size, snap.missingTotalWeight, snap.extraRows.size, accuracy),
                42f, y, bodyPaint
            )
            y += 16f
            canvas.drawLine(36f, y, pageW - 36f, y, linePaint)
            y += 22f

            canvas.drawText("1. Matched Items (${snap.matchedRows.size})", 36f, y, sectionPaint)
            y += 16f
            snap.matchedRows.forEachIndexed { idx, row ->
                y = newPageIfNeeded(y, 28f)
                val s = row.serverItem
                val title = s?.title ?: row.epc
                val karat = s?.karat?.takeIf { it.isNotEmpty() } ?: "-"
                val wt = if ((s?.grossWeight ?: 0.0) > 0.0) String.format(Locale.US, "%.2fg", s!!.grossWeight) else "-"
                canvas.drawText("${idx + 1}. $title  |  Karat: $karat  |  Wt: $wt  |  Reads: x${row.count}", 42f, y, bodyPaint)
                y += 13f
                canvas.drawText("    EPC: ${row.epc}" + if (row.tid.isNotEmpty()) "   TID: ${row.tid}" else "", 42f, y, mutedPaint)
                y += 15f
            }

            y = newPageIfNeeded(y, 40f)
            y += 6f
            canvas.drawText("2. Missing Items (${snap.missingServerItems.size})", 36f, y, sectionPaint)
            y += 16f
            snap.missingServerItems.forEachIndexed { idx, m ->
                y = newPageIfNeeded(y, 28f)
                val wt = if (m.grossWeight > 0.0) String.format(Locale.US, "%.2fg", m.grossWeight) else "-"
                canvas.drawText("${idx + 1}. ${m.title}  |  Karat: ${m.karat.ifEmpty { "-" }}  |  Wt: $wt", 42f, y, bodyPaint)
                y += 13f
                canvas.drawText("    EPC: ${m.epc}", 42f, y, mutedPaint)
                y += 15f
            }

            if (snap.extraRows.isNotEmpty()) {
                y = newPageIfNeeded(y, 40f)
                y += 6f
                canvas.drawText("3. Unregistered Tags (${snap.extraRows.size})", 36f, y, sectionPaint)
                y += 16f
                snap.extraRows.forEachIndexed { idx, ex ->
                    y = newPageIfNeeded(y, 20f)
                    canvas.drawText("${idx + 1}. EPC: ${ex.epc}  (Reads: x${ex.count})", 42f, y, bodyPaint)
                    y += 15f
                }
            }

            pdf.finishPage(page)

            val outDir = File(ctx.cacheDir, "mira_reports").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val pdfFile = File(outDir, "MIRA_Gold_Audit_$stamp.pdf")
            FileOutputStream(pdfFile).use { fos -> pdf.writeTo(fos) }
            pdf.close()

            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", pdfFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, if (arabic) "تقرير جرد الذهب PDF - MIRA ID™" else "MIRA ID™ Gold Audit PDF")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(
                Intent.createChooser(
                    shareIntent,
                    if (arabic) "مشاركة أو طباعة تقرير PDF" else "Share / Print PDF Report"
                )
            )
        }.onFailure {
            Log.e(TAG, "PDF export error: ${it.message}")
            showToastSafe(
                if (arabic) "⚠️ تعذر إنشاء ملف PDF" else "⚠️ PDF export failed",
                Toast.LENGTH_SHORT
            )
        }
    }

    private fun buildComparisonSnapshot(): ComparisonSnapshot {
        val snap = ComparisonSnapshot()
        synchronized(stateLock) {
            snap.serverTotal = serverCatalogList.size
            snap.scannedUniqueTotal = orderedTagKeys.size
            snap.totalReadsCount = totalReads.get()

            val matchedServerIndices = HashSet<Int>()
            for (i in orderedTagKeys.indices.reversed()) {
                val k = orderedTagKeys[i]
                val e = tagIndexMap[k] ?: continue
                val srv = findMatchingServerItem(e.epc, e.tid)
                e.serverItem = srv
                val row = FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, srv)
                if (srv != null) {
                    snap.matchedRows.add(row)
                    matchedServerIndices.add(srv.internalIndex)
                    snap.matchedTotalWeight += srv.grossWeight
                    snap.matchedTotalValueUsd += srv.retailPriceUsd
                } else {
                    snap.extraRows.add(row)
                }
            }

            for (srv in serverCatalogList) {
                snap.serverTotalWeight += srv.grossWeight
                if (!matchedServerIndices.contains(srv.internalIndex)) {
                    snap.missingServerItems.add(srv)
                    snap.missingTotalWeight += srv.grossWeight
                }
            }
        }
        return snap
    }

    private fun saveCurrentInventorySession(sessionName: String, approved: Boolean = false) {
        val ctx = context ?: return
        val arabic = isArabic()
        val snap = buildComparisonSnapshot()
        if (snap.scannedUniqueTotal == 0 && snap.serverTotal == 0) {
            showToastSafe(if (arabic) "⚠️ لا توجد بيانات لحفظها" else "⚠️ Nothing to save", Toast.LENGTH_SHORT)
            return
        }

        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val finalTitle = sessionName.trim().ifEmpty {
            (if (arabic) "جلسة جرد " else "Audit Session ") + nowStr
        }

        val tagsJson = JSONArray()
        synchronized(stateLock) {
            for (k in orderedTagKeys) {
                val e = tagIndexMap[k] ?: continue
                tagsJson.put(JSONObject().apply {
                    put("key", e.key)
                    put("epc", e.epc)
                    put("tid", e.tid)
                    put("count", e.count)
                    put("rssi", e.rssi)
                })
            }
        }

        val sessionObj = JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("title", finalTitle)
            put("timestamp", nowStr)
            put("branch_id", activeBranchId)
            put("location", activeLocation)
            put("approved", approved)
            put("matched_count", snap.matchedRows.size)
            put("missing_count", snap.missingServerItems.size)
            put("extra_count", snap.extraRows.size)
            put("matched_weight", snap.matchedTotalWeight)
            put("elapsed_ms", lastElapsedMs)
            put("tags", tagsJson)
        }

        val prefs = ctx.getSharedPreferences(PREFS_SESSIONS, Context.MODE_PRIVATE)
        val existingArr = runCatching { JSONArray(prefs.getString("sessions_list", "[]")) }.getOrDefault(JSONArray())
        val newArr = JSONArray().apply { put(sessionObj) }
        for (i in 0 until min(existingArr.length(), 24)) {
            newArr.put(existingArr.optJSONObject(i))
        }
        prefs.edit().putString("sessions_list", newArr.toString()).apply()
        loadSavedSessionsFromDisk(ctx)

        showToastSafe(
            if (arabic) "✅ تم حفظ الجلسة: $finalTitle" else "✅ Session saved: $finalTitle",
            Toast.LENGTH_SHORT
        )
    }

    private fun loadSavedSessionsFromDisk(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS_SESSIONS, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(prefs.getString("sessions_list", "[]")) }.getOrDefault(JSONArray())
        val list = ArrayList<SavedInventorySession>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                SavedInventorySession(
                    id = o.optString("id"),
                    title = o.optString("title"),
                    timestamp = o.optString("timestamp"),
                    branchId = o.optInt("branch_id", 1),
                    location = o.optString("location", "showroom"),
                    approved = o.optBoolean("approved", false),
                    matchedCount = o.optInt("matched_count", 0),
                    missingCount = o.optInt("missing_count", 0),
                    extraCount = o.optInt("extra_count", 0),
                    matchedWeight = o.optDouble("matched_weight", 0.0),
                    elapsedMs = o.optLong("elapsed_ms", 0L),
                    rawJson = o.toString()
                )
            )
        }
        uiSavedSessions.value = list
    }

    private fun restoreInventorySession(session: SavedInventorySession) {
        if (isScanning()) stopInventory()
        val arabic = isArabic()
        runCatching {
            val obj = JSONObject(session.rawJson)
            val tags = obj.optJSONArray("tags") ?: JSONArray()
            synchronized(stateLock) {
                tagIndexMap.clear()
                orderedTagKeys.clear()
                var readsSum = 0L
                for (i in 0 until tags.length()) {
                    val t = tags.optJSONObject(i) ?: continue
                    val key = t.optString("key")
                    val epc = t.optString("epc")
                    val tid = t.optString("tid")
                    val cnt = t.optInt("count", 1)
                    val rssi = t.optInt("rssi", 0)
                    if (key.isEmpty()) continue
                    val srv = findMatchingServerItem(epc, tid)
                    tagIndexMap[key] = FastTagEntry(key, epc, tid, cnt, rssi, srv)
                    orderedTagKeys.add(key)
                    readsSum += cnt
                }
                totalReads.set(readsSum)
            }
            lastElapsedMs = session.elapsedMs
            uiElapsedSec.doubleValue = lastElapsedMs / 1000.0
            refreshSnapshotNow()
            showSessionsDialog.value = false
            showToastSafe(
                if (arabic) "📂 تم استرجاع الجلسة: ${session.title}" else "📂 Session restored",
                Toast.LENGTH_SHORT
            )
        }
    }

    private fun deleteSavedSession(sessionId: String) {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(PREFS_SESSIONS, Context.MODE_PRIVATE)
        val arr = runCatching { JSONArray(prefs.getString("sessions_list", "[]")) }.getOrDefault(JSONArray())
        val updated = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != sessionId) updated.put(o)
        }
        prefs.edit().putString("sessions_list", updated.toString()).apply()
        loadSavedSessionsFromDisk(ctx)
    }

    private fun captureAndShareScreenshot() {
        val ctx = context ?: return
        val targetView = rootComposeView ?: view ?: return
        val arabic = isArabic()

        if (targetView.width <= 0 || targetView.height <= 0) {
            showToastSafe(if (arabic) "تعذر التقاط الشاشة حالياً" else "Cannot capture screen", Toast.LENGTH_SHORT)
            return
        }

        val bitmap = Bitmap.createBitmap(targetView.width, targetView.height, Bitmap.Config.ARGB_8888)
        val hostActivity = activity as? Activity
        val window = hostActivity?.window

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && window != null) {
            val loc = IntArray(2)
            targetView.getLocationInWindow(loc)
            val rect = Rect(loc[0], loc[1], loc[0] + targetView.width, loc[1] + targetView.height)
            runCatching {
                PixelCopy.request(window, rect, bitmap, { copyResult ->
                    if (copyResult == PixelCopy.SUCCESS) {
                        saveAndShareBitmap(ctx, bitmap, arabic)
                    } else {
                        runCatching { targetView.draw(Canvas(bitmap)) }
                        saveAndShareBitmap(ctx, bitmap, arabic)
                    }
                }, mainHandler)
            }.onFailure {
                runCatching { targetView.draw(Canvas(bitmap)) }
                saveAndShareBitmap(ctx, bitmap, arabic)
            }
        } else {
            runCatching { targetView.draw(Canvas(bitmap)) }
            saveAndShareBitmap(ctx, bitmap, arabic)
        }
    }

    private fun saveAndShareBitmap(ctx: Context, bitmap: Bitmap, arabic: Boolean) {
        runCatching {
            val snapDir = File(ctx.cacheDir, "mira_snapshots").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val outFile = File(snapDir, "MIRA_Inventory_$stamp.png")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            bitmap.recycle()

            val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(
                    Intent.EXTRA_SUBJECT,
                    if (arabic) "لقطة جرد الذهب - MIRA ID™" else "MIRA ID™ Gold Inventory Snapshot"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(
                Intent.createChooser(
                    shareIntent,
                    if (arabic) "حفظ أو مشاركة لقطة الجرد" else "Save / Share Snapshot"
                )
            )
        }.onFailure {
            Log.e(TAG, "Screenshot error: ${it.message}")
            showToastSafe(
                if (arabic) "⚠️ تعذر حفظ اللقطة: تأكد من إعداد FileProvider" else "⚠️ Snapshot failed",
                Toast.LENGTH_SHORT
            )
        }
    }

    private fun submitInventoryAuditToServer(
        auditorName: String = "",
        auditNotes: String = "",
        isApproved: Boolean = false
    ) {
        val client = apiClient
        val arabic = isArabic()
        if (isSubmittingToServer.value) return
        isSubmittingToServer.value = true

        val snap = buildComparisonSnapshot()

        Thread({
            try {
                val payload = JSONObject().apply {
                    put("branch_id", activeBranchId)
                    put("location", activeLocation)
                    put("rf_power", uiRfPower.intValue)
                    put("status", if (isApproved) "approved" else "draft")
                    put("is_approved", isApproved)
                    if (auditorName.isNotBlank()) put("auditor_name", auditorName.trim())
                    if (auditNotes.isNotBlank()) put("notes", auditNotes.trim())
                    put("expected_count", snap.serverTotal)
                    put("matched_count", snap.matchedRows.size)
                    put("missing_count", snap.missingServerItems.size)
                    put("extra_count", snap.extraRows.size)
                    put("matched_weight_grams", snap.matchedTotalWeight)
                    put("missing_weight_grams", snap.missingTotalWeight)
                    put("total_reads", snap.totalReadsCount)

                    val scannedArr = JSONArray()
                    for (r in snap.matchedRows) {
                        scannedArr.put(JSONObject().apply {
                            put("epc", r.epc)
                            put("tid", r.tid)
                            put("count", r.count)
                            put("rssi", r.rssi)
                            put("matched", true)
                        })
                    }
                    for (r in snap.extraRows) {
                        scannedArr.put(JSONObject().apply {
                            put("epc", r.epc)
                            put("tid", r.tid)
                            put("count", r.count)
                            put("rssi", r.rssi)
                            put("matched", false)
                        })
                    }
                    put("scanned_tags", scannedArr)
                }

                var resp = client?.submitInventoryAuditReport(payload)
                val notMigratedMsg = resp?.error?.contains("لم تُنقل", ignoreCase = true) == true ||
                        resp?.error?.contains("not", ignoreCase = true) == true
                if ((resp == null || !resp.isSuccess) && notMigratedMsg && client != null) {
                    resp = runCatching {
                        val m = client.javaClass.getMethod("postWithAuth", String::class.java, JSONObject::class.java)
                        @Suppress("UNCHECKED_CAST")
                        m.invoke(client, "/inventory/audits", payload) as? com.example.uhf.api.MiraApiClient.ApiResponse
                    }.getOrNull() ?: resp
                }

                val ok = resp != null && resp.isSuccess
                mainHandler.post {
                    isSubmittingToServer.value = false
                    val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())
                    val label = if (isApproved) {
                        (if (arabic) "معتمد" else "Approved") + " • $stamp"
                    } else {
                        (if (arabic) "مسودة" else "Draft") + " • $stamp"
                    }
                    saveCurrentInventorySession(sessionName = label, approved = isApproved)
                    showApprovalDialog.value = false

                    if (ok) {
                        showToastSafe(
                            if (arabic) "✅ تم اعتماد ورفع الجرد للسيرفر بنجاح"
                            else "✅ Inventory audit approved & synced",
                            Toast.LENGTH_LONG
                        )
                    } else {
                        showToastSafe(
                            if (arabic) "💾 تم الاعتماد وحفظ الجلسة محلياً"
                            else "💾 Saved locally",
                            Toast.LENGTH_LONG
                        )
                    }
                }
            } catch (e: Throwable) {
                mainHandler.post {
                    isSubmittingToServer.value = false
                    saveCurrentInventorySession(
                        sessionName = (if (arabic) "اعتماد محلي " else "Local Audit ") +
                                SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date()),
                        approved = isApproved
                    )
                    showApprovalDialog.value = false
                    showToastSafe(
                        if (arabic) "💾 تم حفظ الجلسة محلياً؛ تعذر الاتصال المباشر"
                        else "💾 Saved locally; network error",
                        Toast.LENGTH_SHORT
                    )
                }
            }
        }, "MiraPro-AuditSubmit").apply {
            isDaemon = true
            start()
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  حلقة التحديث الفوري وإعدادات العتاد المحصّنة ضد التداخل
    // ═══════════════════════════════════════════════════════════════════════════

    private fun startRefreshLoop() {
        stopRefreshLoop()
        refreshRunnable = object : Runnable {
            override fun run() {
                if (!isAdded || !isScanning()) return
                val elapsedMs = max(0L, System.currentTimeMillis() - startTimeMs)
                lastElapsedMs = elapsedMs
                val elapsedSec = elapsedMs / 1000.0
                val readsNow = totalReads.get()
                val rate = if (elapsedMs > 200L) (readsNow * 1000.0 / elapsedMs).roundToLong() else 0L

                uiElapsedSec.doubleValue = elapsedSec
                uiReadsRate.longValue = rate

                if (workTimeLimitSec > 0L && elapsedSec >= workTimeLimitSec) {
                    stopInventory()
                    return
                }

                if (snapshotDirty.getAndSet(false)) {
                    refreshSnapshotNow()
                }
                mainHandler.postDelayed(this, UI_REFRESH_MS)
            }
        }
        mainHandler.postDelayed(refreshRunnable!!, UI_REFRESH_MS)
    }

    private fun stopRefreshLoop() {
        refreshRunnable?.let { mainHandler.removeCallbacks(it) }
        refreshRunnable = null
    }

    private fun refreshSnapshotNow() {
        val scannedSnapshot: List<FastTagRow>
        val missingSnapshot: List<ServerCatalogItem>
        val uniqueCount: Int
        val srvCount: Int
        val matchedCount: Int
        val missingCount: Int
        val matchedWeight: Double
        val allCount = totalReads.get()

        synchronized(stateLock) {
            uniqueCount = orderedTagKeys.size
            srvCount = serverCatalogList.size
            val tempRows = ArrayList<FastTagRow>(uniqueCount)
            val matchedServerIndices = HashSet<Int>()
            var weightSum = 0.0

            for (i in orderedTagKeys.indices.reversed()) {
                val k = orderedTagKeys[i]
                val e = tagIndexMap[k] ?: continue
                val srv = findMatchingServerItem(e.epc, e.tid)
                e.serverItem = srv
                if (srv != null) {
                    if (matchedServerIndices.add(srv.internalIndex)) {
                        weightSum += srv.grossWeight
                    }
                }
                tempRows.add(FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, srv))
            }

            val tempMissing = ArrayList<ServerCatalogItem>()
            for (srv in serverCatalogList) {
                if (!matchedServerIndices.contains(srv.internalIndex)) {
                    tempMissing.add(srv)
                }
            }

            scannedSnapshot = tempRows
            missingSnapshot = tempMissing
            matchedCount = matchedServerIndices.size
            missingCount = tempMissing.size
            matchedWeight = weightSum
        }

        mainHandler.post {
            if (!isAdded) return@post
            uiTagCount.intValue = uniqueCount
            uiAllReads.longValue = allCount
            uiServerCount.intValue = srvCount
            uiMatchedCount.intValue = matchedCount
            uiMissingCount.intValue = missingCount
            uiMatchedWeight.doubleValue = matchedWeight
            uiScannedRows.value = scannedSnapshot
            uiMissingItems.value = missingSnapshot
        }
    }

    private fun initChainwayHardwareBridge() {
        runCatching {
            val readerCls = Class.forName("com.rscja.deviceapi.RFIDWithUHFUART")
            val inst = readerCls.getMethod("getInstance").invoke(null)
            if (inst != null) {
                mSetPower = runCatching { readerCls.getMethod("setPower", Int::class.javaPrimitiveType) }.getOrNull()
                mStartInventoryTag = runCatching { readerCls.getMethod("startInventoryTag") }.getOrNull()
                mStopInventory = runCatching { readerCls.getMethod("stopInventory") }.getOrNull()
                mReadTagFromBuffer = runCatching { readerCls.getMethod("readTagFromBuffer") }.getOrNull()

                val tagInfoCls = Class.forName("com.rscja.deviceapi.entity.UHFTAGInfo")
                mTagGetEpc = runCatching { tagInfoCls.getMethod("getEPC") }.getOrNull()
                mTagGetTid = runCatching { tagInfoCls.getMethod("getTid") }.getOrNull()
                    ?: runCatching { tagInfoCls.getMethod("getTID") }.getOrNull()
                mTagGetRssi = runCatching { tagInfoCls.getMethod("getRssi") }.getOrNull()

                uhfReaderInstance = inst
                uiHardwareReady.value = true
            }
        }.onFailure {
            Log.w(TAG, "Chainway UHF bridge init warning: ${it.message}")
            uhfReaderInstance = null
            uiHardwareReady.value = false
        }
    }

    private fun applyRfPower(powerDbm: Int) {
        val clamped = powerDbm.coerceIn(5, 30)
        uiRfPower.intValue = clamped
        saveIntPref("inventory_power", clamped)

        val reader = uhfReaderInstance ?: return
        val setter = mSetPower ?: return
        hardwareExecutor.execute {
            synchronized(uartLock) {
                val wasScanning = isScanning()
                if (wasScanning) {
                    runCatching { mStopInventory?.invoke(reader) }
                    Thread.sleep(30L)
                }
                runCatching { setter.invoke(reader, clamped) }
                if (wasScanning && isScanning()) {
                    Thread.sleep(20L)
                    runCatching { mStartInventoryTag?.invoke(reader) }
                }
            }
        }
    }

    private fun startDirectHardwarePolling() {
        val reader = uhfReaderInstance ?: return
        val mStart = mStartInventoryTag ?: return
        val mRead = mReadTagFromBuffer ?: return
        if (directHardwarePolling) return

        directHardwarePolling = true
        directHardwareThread = Thread({
            try {
                var started: Any?
                synchronized(uartLock) {
                    started = mStart.invoke(reader)
                    if (started is Boolean && !(started as Boolean)) {
                        runCatching { mStopInventory?.invoke(reader) }
                        runCatching { reader.javaClass.getMethod("free").invoke(reader) }
                        Thread.sleep(90L)
                        runCatching { reader.javaClass.getMethod("init").invoke(reader) }
                        Thread.sleep(50L)
                        runCatching { mSetPower?.invoke(reader, uiRfPower.intValue) }
                        runCatching { reader.javaClass.getMethod("setEPCAndTIDMode").invoke(reader) }
                        started = mStart.invoke(reader)
                    }
                }
                if (started is Boolean && !(started as Boolean)) {
                    mainHandler.post {
                        mainActivity?.let { act ->
                            runCatching {
                                if (uiSingleMode.value) act.startUHFScan() else invokeActivityInventoryStart(act)
                            }
                        }
                    }
                    return@Thread
                }

                while (directHardwarePolling && isScanning()) {
                    val tagInfo = synchronized(uartLock) { mRead.invoke(reader) }
                    if (tagInfo != null) {
                        val epc = invokeStringMethod(mTagGetEpc, tagInfo)
                        val tid = invokeStringMethod(mTagGetTid, tagInfo)
                        val rssiStr = invokeStringMethod(mTagGetRssi, tagInfo)
                        recordTagRead(epc, tid, parseRssiSafe(rssiStr))
                    } else {
                        Thread.sleep(5L)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                directHardwarePolling = false
                synchronized(uartLock) {
                    runCatching { mStopInventory?.invoke(reader) }
                }
            }
        }, "MiraPro-Poller").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopDirectHardwarePolling() {
        directHardwarePolling = false
        directHardwareThread?.interrupt()
        directHardwareThread = null
    }

    private fun invokeStringMethod(m: Method?, target: Any?): String {
        if (m == null || target == null) return ""
        return runCatching { m.invoke(target)?.toString() ?: "" }.getOrDefault("")
    }

    private fun parseRssiSafe(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        return runCatching {
            val cleaned = raw.replace(Regex("[^0-9.-]"), "")
            if (cleaned.isEmpty()) 0 else cleaned.toDouble().roundToInt()
        }.getOrDefault(0)
    }

    private fun loadPreferences(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        uiSoundEnabled.value = "true" == prefs.getString("inventory_sound", "true")
        uiVibrateEnabled.value = "true" == prefs.getString("inventory_vibrate", "true")
        uiRfPower.intValue = 30
        val loc = prefs.getString("inventory_location", "showroom") ?: "showroom"
        activeLocation = loc.trim().ifEmpty { "showroom" }
        uiLocation.value = activeLocation
        activeBranchId = runCatching { MiraBranchesManager.getInstance(ctx).activeBranchId }.getOrDefault(1)
    }

    private fun saveBoolPref(key: String, value: Boolean) {
        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putString(key, if (value) "true" else "false")?.apply()
    }

    private fun saveIntPref(key: String, value: Int) {
        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit()?.putInt(key, value)?.apply()
    }

    private fun playThrottledScanBeep() {
        val now = System.currentTimeMillis()
        val prev = lastFeedbackMs.get()
        if (now - prev >= 90L && lastFeedbackMs.compareAndSet(prev, now)) {
            playFeedback("scan")
        }
    }

    private fun playFeedback(type: String) {
        if (uiSoundEnabled.value) {
            runCatching { mainActivity?.playSound(if ("stop" == type) 2 else 1) }
        }
        if (uiVibrateEnabled.value) {
            val ctx = context ?: return
            runCatching {
                val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (vib != null && vib.hasVibrator()) {
                    val ms = when (type) {
                        "complete" -> 260L
                        "scan" -> 25L
                        else -> 110L
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vib.vibrate(ms)
                    }
                }
            }
        }
    }

    private fun isArabic(): Boolean {
        val appLangs = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        if (appLangs.contains("ar")) return true
        return "ar".equals(Locale.getDefault().language, ignoreCase = true)
    }

    private fun showToastSafe(msg: String, duration: Int) {
        if (!isAdded) return
        mainHandler.post {
            if (isAdded && context != null) {
                Toast.makeText(context, msg, duration).show()
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  واجهة Jetpack Compose الملتزمة بثيم وخط التطبيق وبلا فراغ سفلي
    // ═══════════════════════════════════════════════════════════════════════════

    @Composable
    private fun MiraGoldInventoryScreen() {
        val ctx = LocalContext.current
        val palette = remember(ctx, AppCompatDelegate.getDefaultNightMode()) { resolveAppPalette(ctx) }
        val focusManager = LocalFocusManager.current
        val arabic = isArabic()
        val layoutDir = if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr

        val scanning by uiIsScanning
        val rfPower by uiRfPower
        val singleMode by uiSingleMode
        val allowDuplicates by uiAllowDuplicates
        val soundEnabled by uiSoundEnabled
        val vibrateEnabled by uiVibrateEnabled
        val matchMode by uiMatchMode
        val filterStatus by uiFilterStatus
        val searchQuery by uiSearchQuery
        val location by uiLocation

        val tagCount by uiTagCount
        val allReads by uiAllReads
        val serverCount by uiServerCount
        val elapsedSec by uiElapsedSec
        val readsRate by uiReadsRate
        val matchedCount by uiMatchedCount
        val missingCount by uiMissingCount
        val matchedWeight by uiMatchedWeight

        val scannedRows by uiScannedRows
        val missingItems by uiMissingItems

        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
        val pulseScale by infiniteTransition.animateFloat(
            initialValue = 1f,
            targetValue = if (scanning) 1.35f else 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(650, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dotScale"
        )

        val progressRatio = if (serverCount > 0) (matchedCount.toFloat() / serverCount.toFloat()).coerceIn(0f, 1f) else 0f

        val baseTypography = remember { Typography() }
        val miraTypography = remember {
            Typography(
                displayLarge = baseTypography.displayLarge.copy(fontFamily = MiraCairoFont),
                displayMedium = baseTypography.displayMedium.copy(fontFamily = MiraCairoFont),
                displaySmall = baseTypography.displaySmall.copy(fontFamily = MiraCairoFont),
                headlineLarge = baseTypography.headlineLarge.copy(fontFamily = MiraCairoFont),
                headlineMedium = baseTypography.headlineMedium.copy(fontFamily = MiraCairoFont),
                headlineSmall = baseTypography.headlineSmall.copy(fontFamily = MiraCairoFont),
                titleLarge = baseTypography.titleLarge.copy(fontFamily = MiraCairoFont),
                titleMedium = baseTypography.titleMedium.copy(fontFamily = MiraCairoFont),
                titleSmall = baseTypography.titleSmall.copy(fontFamily = MiraCairoFont),
                bodyLarge = baseTypography.bodyLarge.copy(fontFamily = MiraCairoFont),
                bodyMedium = baseTypography.bodyMedium.copy(fontFamily = MiraCairoFont),
                bodySmall = baseTypography.bodySmall.copy(fontFamily = MiraCairoFont),
                labelLarge = baseTypography.labelLarge.copy(fontFamily = MiraCairoFont),
                labelMedium = baseTypography.labelMedium.copy(fontFamily = MiraCairoFont),
                labelSmall = baseTypography.labelSmall.copy(fontFamily = MiraCairoFont)
            )
        }

        val colorScheme = if (palette.isDark) {
            darkColorScheme(
                primary = palette.goldPrimary,
                onPrimary = palette.bgDeep,
                secondary = palette.cyanAccent,
                background = palette.bgDeep,
                surface = palette.cardGlass,
                onBackground = palette.textPrimary,
                onSurface = palette.textPrimary,
                outline = palette.borderSubtle
            )
        } else {
            lightColorScheme(
                primary = palette.goldPrimary,
                onPrimary = Color.White,
                secondary = palette.cyanAccent,
                background = palette.bgDeep,
                surface = palette.cardGlass,
                onBackground = palette.textPrimary,
                onSurface = palette.textPrimary,
                outline = palette.borderSubtle
            )
        }

        CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
            MaterialTheme(colorScheme = colorScheme, typography = miraTypography) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                    color = palette.bgDeep
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        // 1. الشريط العلوي: الهوية + الموقع + أزرار القوة السريعة
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.cardGlass,
                            border = BorderStroke(1.dp, palette.borderSubtle)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .scale(pulseScale)
                                        .clip(CircleShape)
                                        .background(if (scanning) palette.emeraldOk else palette.goldSoft)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (arabic) "جرد الذهب الذكي • MIRA ID™" else "Gold Audit • MIRA ID™",
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = if (arabic) "فرع #$activeBranchId • ${getLocationLabel(location, true)}"
                                        else "Branch #$activeBranchId • ${getLocationLabel(location, false)}",
                                        color = palette.goldSoft,
                                        fontSize = 10.sp,
                                        maxLines = 1
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    listOf(10, 20, 30).forEach { pwr ->
                                        val selected = when (pwr) {
                                            10 -> rfPower <= 15
                                            20 -> rfPower in 16..24
                                            else -> rfPower >= 25
                                        }
                                        Surface(
                                            modifier = Modifier.clickable { applyRfPower(pwr) },
                                            shape = RoundedCornerShape(9.dp),
                                            color = if (selected) palette.goldPrimary else palette.bgDeep,
                                            border = BorderStroke(1.dp, if (selected) palette.goldSoft else palette.borderSubtle)
                                        ) {
                                            Text(
                                                text = "${pwr}dB",
                                                color = if (selected) palette.bgDeep else palette.textSecondary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 2. بطاقة التحكم والعتاد المدمجة (إرسال الأمر عند رفع الإصبع لمنع إغراق UART)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.cardGlass,
                            border = BorderStroke(1.dp, palette.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (arabic) "المدى:" else "Power:",
                                        color = palette.textSecondary,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Slider(
                                        value = rfPower.toFloat(),
                                        onValueChange = { uiRfPower.intValue = it.roundToInt().coerceIn(5, 30) },
                                        onValueChangeFinished = { applyRfPower(uiRfPower.intValue) },
                                        valueRange = 5f..30f,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(24.dp)
                                            .padding(horizontal = 6.dp),
                                        colors = SliderDefaults.colors(
                                            thumbColor = palette.goldSoft,
                                            activeTrackColor = palette.goldPrimary,
                                            inactiveTrackColor = palette.borderSubtle
                                        )
                                    )
                                    Text(
                                        text = "$rfPower dBm",
                                        color = palette.goldSoft,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    CompactToggleChip(
                                        palette = palette,
                                        label = if (singleMode) "Single" else "Auto",
                                        active = true,
                                        accent = palette.cyanAccent,
                                        enabled = !scanning
                                    ) { uiSingleMode.value = !singleMode }

                                    CompactToggleChip(
                                        palette = palette,
                                        label = if (arabic) (if (!allowDuplicates) "بدون تكرار" else "بتكرار")
                                        else (if (!allowDuplicates) "Unique" else "Repeat"),
                                        active = !allowDuplicates,
                                        accent = palette.goldPrimary,
                                        enabled = !scanning
                                    ) { uiAllowDuplicates.value = !allowDuplicates }

                                    CompactToggleChip(
                                        palette = palette,
                                        label = if (arabic) "صوت" else "Sound",
                                        active = soundEnabled,
                                        accent = palette.emeraldOk,
                                        enabled = true
                                    ) {
                                        uiSoundEnabled.value = !soundEnabled
                                        saveBoolPref("inventory_sound", !soundEnabled)
                                    }

                                    CompactToggleChip(
                                        palette = palette,
                                        label = if (arabic) "اهتزاز" else "Vib",
                                        active = vibrateEnabled,
                                        accent = palette.emeraldOk,
                                        enabled = true
                                    ) {
                                        uiVibrateEnabled.value = !vibrateEnabled
                                        saveBoolPref("inventory_vibrate", !vibrateEnabled)
                                    }

                                    Spacer(Modifier.weight(1f))

                                    CompactToggleChip(
                                        palette = palette,
                                        label = getLocationLabel(location, arabic),
                                        active = true,
                                        accent = palette.purpleSession,
                                        enabled = !scanning
                                    ) {
                                        val nextLoc = if (location == "showroom") "vault" else "showroom"
                                        activeLocation = nextLoc
                                        uiLocation.value = nextLoc
                                        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                            .edit().putString("inventory_location", nextLoc).apply()
                                        loadServerCatalogFromApiAndCache(forceRemoteRefresh = true)
                                    }
                                }
                            }
                        }

                        // 3. شريط الإجراءات الرئيسي
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val startBtnColor by animateColorAsState(
                                targetValue = if (scanning) palette.crimsonErr else palette.emeraldOk,
                                label = "scanBtnCol"
                            )
                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (scanning) stopInventory() else startInventory()
                                },
                                modifier = Modifier
                                    .weight(1.15f)
                                    .height(36.dp),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = startBtnColor)
                            ) {
                                Text(
                                    text = if (scanning) (if (arabic) "⏹ إيقاف" else "⏹ Stop")
                                    else (if (arabic) "▶ بدء الجرد" else "▶ Start"),
                                    color = if (scanning) Color.White else palette.bgDeep,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            OutlinedButton(
                                onClick = { focusManager.clearFocus(); clearScannedTags() },
                                modifier = Modifier
                                    .weight(0.68f)
                                    .height(36.dp),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                border = BorderStroke(1.dp, palette.goldPrimary),
                                colors = ButtonDefaults.outlinedButtonColors(containerColor = palette.cardGlass)
                            ) {
                                Text(
                                    text = if (arabic) "مسح" else "Clear",
                                    color = palette.goldSoft,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (isScanning()) stopInventory()
                                    showComparisonDialog.value = true
                                },
                                modifier = Modifier
                                    .weight(0.95f)
                                    .height(36.dp),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.cyanAccent)
                            ) {
                                Text(
                                    text = if (arabic) "المقارنة" else "Compare",
                                    color = palette.bgDeep,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Button(
                                onClick = {
                                    focusManager.clearFocus()
                                    if (isScanning()) stopInventory()
                                    showReportDialog.value = true
                                },
                                modifier = Modifier
                                    .weight(0.95f)
                                    .height(36.dp),
                                shape = RoundedCornerShape(11.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.goldSoft)
                            ) {
                                Text(
                                    text = if (arabic) "📊 التقرير" else "📊 Report",
                                    color = palette.bgDeep,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // 4. شريط الإجراءات المتقدمة (الجلسات • لقطة • اعتماد)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            ProActionPill(
                                palette = palette,
                                modifier = Modifier.weight(1f),
                                label = if (arabic) "💾 الجلسات (${uiSavedSessions.value.size})" else "💾 Sessions",
                                borderColor = palette.purpleSession,
                                textColor = palette.purpleSession
                            ) {
                                focusManager.clearFocus()
                                if (isScanning()) stopInventory()
                                showSessionsDialog.value = true
                            }

                            ProActionPill(
                                palette = palette,
                                modifier = Modifier.weight(0.9f),
                                label = if (arabic) "📸 لقطة" else "📸 Snapshot",
                                borderColor = palette.cyanAccent,
                                textColor = palette.cyanAccent
                            ) {
                                focusManager.clearFocus()
                                captureAndShareScreenshot()
                            }

                            ProActionPill(
                                palette = palette,
                                modifier = Modifier.weight(1.15f),
                                label = if (arabic) "✅ اعتماد للسيرفر" else "✅ Approve & Sync",
                                borderColor = palette.emeraldOk,
                                textColor = palette.emeraldOk
                            ) {
                                focusManager.clearFocus()
                                if (isScanning()) stopInventory()
                                showApprovalDialog.value = true
                            }
                        }

                        // 5. لوحة المؤشرات الحية وشريط التقدم
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.cardElevated,
                            border = BorderStroke(1.dp, palette.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    KpiBadge(palette, "TAG", "$tagCount", palette.crimsonErr)
                                    KpiBadge(palette, "MATCH", "$matchedCount/$serverCount", palette.emeraldOk)
                                    KpiBadge(
                                        palette,
                                        if (arabic) "الوزن" else "WT",
                                        String.format(Locale.US, "%.2fg", matchedWeight),
                                        palette.goldSoft
                                    )
                                    KpiBadge(palette, "ALL", "$allReads", palette.cyanAccent)
                                    Text(
                                        text = String.format(Locale.US, "%.1fs • ⚡%d/s", elapsedSec, readsRate),
                                        color = palette.textSecondary,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }

                                LinearProgressIndicator(
                                    progress = { progressRatio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = if (progressRatio >= 1f) palette.emeraldOk else palette.goldPrimary,
                                    trackColor = palette.bgDeep
                                )
                            }
                        }

                        // 6. شريط البحث والفلترة
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { uiSearchQuery.value = it },
                                modifier = Modifier
                                    .weight(1.2f)
                                    .height(46.dp),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                                placeholder = {
                                    Text(
                                        text = if (arabic) "بحث EPC / TID / قطعة..." else "Search EPC/TID...",
                                        fontSize = 10.5.sp,
                                        color = palette.textSecondary
                                    )
                                },
                                textStyle = LocalTextStyle.current.copy(
                                    color = palette.textPrimary,
                                    fontSize = 11.sp,
                                    fontFamily = MiraCairoFont
                                ),
                                shape = RoundedCornerShape(11.dp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = palette.cardGlass,
                                    unfocusedContainerColor = palette.cardGlass,
                                    focusedBorderColor = palette.goldPrimary,
                                    unfocusedBorderColor = palette.borderSubtle
                                )
                            )

                            Surface(
                                modifier = Modifier
                                    .height(46.dp)
                                    .clickable {
                                        focusManager.clearFocus()
                                        uiMatchMode.intValue = (matchMode + 1) % 3
                                        refreshSnapshotNow()
                                    },
                                shape = RoundedCornerShape(11.dp),
                                color = palette.cardGlass,
                                border = BorderStroke(1.dp, palette.borderSubtle)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = when (matchMode) {
                                            MATCH_MODE_EPC -> "EPC"
                                            MATCH_MODE_TID -> "TID"
                                            else -> "EPC+TID"
                                        },
                                        color = palette.cyanAccent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            Surface(
                                modifier = Modifier
                                    .height(46.dp)
                                    .clickable {
                                        focusManager.clearFocus()
                                        uiFilterStatus.intValue = (filterStatus + 1) % 4
                                    },
                                shape = RoundedCornerShape(11.dp),
                                color = palette.cardGlass,
                                border = BorderStroke(1.dp, palette.borderSubtle)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = when (filterStatus) {
                                            FILTER_MATCHED -> if (arabic) "مطابق ($matchedCount)" else "Matched"
                                            FILTER_UNREG -> if (arabic) "زائد" else "Extra"
                                            FILTER_MISSING -> if (arabic) "ناقص ($missingCount)" else "Missing"
                                            else -> if (arabic) "الكل" else "All"
                                        },
                                        color = when (filterStatus) {
                                            FILTER_MATCHED -> palette.emeraldOk
                                            FILTER_UNREG -> palette.goldSoft
                                            FILTER_MISSING -> palette.crimsonErr
                                            else -> palette.textPrimary
                                        },
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        // 7. قائمة الشرائح تملأ كامل المساحة المتبقية دون فراغ سفلي
                        val queryLower = searchQuery.trim().lowercase(Locale.US)
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            contentPadding = PaddingValues(bottom = 4.dp)
                        ) {
                            if (filterStatus == FILTER_MISSING) {
                                val filteredMissing = missingItems.filter { m ->
                                    matchesQuery(m.epc, m.tid, m.title, m.serialNumber, queryLower)
                                }
                                items(filteredMissing, key = { "miss_${it.internalIndex}_${it.epc}" }) { item ->
                                    MissingItemCard(palette, item, arabic)
                                }
                            } else {
                                val filteredRows = scannedRows.filter { row ->
                                    val isMatched = row.serverItem != null
                                    if (filterStatus == FILTER_MATCHED && !isMatched) return@filter false
                                    if (filterStatus == FILTER_UNREG && isMatched) return@filter false
                                    matchesQuery(
                                        row.epc,
                                        row.tid,
                                        row.serverItem?.title ?: "",
                                        row.serverItem?.serialNumber ?: "",
                                        queryLower
                                    )
                                }
                                items(filteredRows, key = { it.key }) { row ->
                                    ScannedTagCard(palette, row, arabic) {
                                        focusManager.clearFocus()
                                        selectedTagForDetail.value = row
                                    }
                                }
                            }
                        }
                    }
                }

                showCompletionDialog.value?.let { comp ->
                    AlertDialog(
                        onDismissRequest = { showCompletionDialog.value = null },
                        containerColor = palette.cardElevated,
                        title = {
                            Text(
                                text = if (arabic) "✅ اكتمل الجرد المتوقع بنجاح" else "✅ Expected Inventory Complete",
                                color = palette.emeraldOk,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        },
                        text = {
                            Text(
                                text = if (arabic)
                                    "تمت قراءة ومطابقة جميع القطع المسجلة في السيرفر بنجاح!\n\n" +
                                    "• القطع المتوقعة: ${comp.expected}\n" +
                                    "• المطابقة فعلياً: ${comp.matched} / ${comp.expected}\n" +
                                    "• زمن الجرد: ${String.format(Locale.US, "%.1f", comp.elapsedSec)} ثانية"
                                else
                                    "All expected server items have been scanned and matched!\n\n" +
                                    "• Expected: ${comp.expected}\n" +
                                    "• Matched: ${comp.matched} / ${comp.expected}\n" +
                                    "• Time: ${String.format(Locale.US, "%.1f", comp.elapsedSec)}s",
                                color = palette.textPrimary,
                                fontSize = 13.sp
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showCompletionDialog.value = null
                                    showApprovalDialog.value = true
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = palette.emeraldOk)
                            ) {
                                Text(
                                    text = if (arabic) "✅ اعتماد للسيرفر" else "✅ Approve",
                                    color = palette.bgDeep,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                showCompletionDialog.value = null
                                showReportDialog.value = true
                            }) {
                                Text(if (arabic) "📊 التقرير" else "📊 Report", color = palette.goldSoft)
                            }
                        }
                    )
                }

                if (showComparisonDialog.value) {
                    ServerComparisonDialog(palette = palette, arabic = arabic, onDismiss = { showComparisonDialog.value = false })
                }

                if (showReportDialog.value) {
                    ProfessionalReportDialog(palette = palette, arabic = arabic, onDismiss = { showReportDialog.value = false })
                }

                if (showSessionsDialog.value) {
                    SessionsManagerDialog(palette = palette, arabic = arabic, onDismiss = { showSessionsDialog.value = false })
                }

                if (showApprovalDialog.value) {
                    ApprovalAndSubmitDialog(palette = palette, arabic = arabic, onDismiss = { showApprovalDialog.value = false })
                }

                selectedTagForDetail.value?.let { detailRow ->
                    TagDetailDialog(palette = palette, row = detailRow, arabic = arabic, onDismiss = { selectedTagForDetail.value = null })
                }
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  مكونات الواجهة الفرعية
    // ═══════════════════════════════════════════════════════════════════════════

    @Composable
    private fun CompactToggleChip(
        palette: MiraUiPalette,
        label: String,
        active: Boolean,
        accent: Color,
        enabled: Boolean,
        onClick: () -> Unit
    ) {
        Surface(
            modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
            shape = RoundedCornerShape(8.dp),
            color = if (active) accent.copy(alpha = 0.16f) else palette.bgDeep,
            border = BorderStroke(1.dp, if (active) accent else palette.borderSubtle)
        ) {
            Text(
                text = label,
                color = if (active) accent else palette.textSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
            )
        }
    }

    @Composable
    private fun ProActionPill(
        palette: MiraUiPalette,
        modifier: Modifier = Modifier,
        label: String,
        borderColor: Color,
        textColor: Color,
        onClick: () -> Unit
    ) {
        Surface(
            modifier = modifier
                .height(32.dp)
                .clickable(onClick = onClick),
            shape = RoundedCornerShape(10.dp),
            color = palette.cardGlass,
            border = BorderStroke(1.dp, borderColor.copy(alpha = 0.65f))
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                Text(
                    text = label,
                    color = textColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @Composable
    private fun KpiBadge(palette: MiraUiPalette, title: String, value: String, color: Color) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "$title:",
                color = palette.textSecondary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Spacer(Modifier.width(3.dp))
            Text(
                text = value,
                color = color,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    @Composable
    private fun ScannedTagCard(palette: MiraUiPalette, row: FastTagRow, arabic: Boolean, onClick: () -> Unit) {
        val srv = row.serverItem
        val isMatched = srv != null
        val borderColor = if (isMatched) palette.emeraldOk else palette.goldPrimary

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            shape = RoundedCornerShape(13.dp),
            color = palette.cardGlass,
            border = BorderStroke(1.dp, borderColor.copy(alpha = 0.75f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isMatched) srv!!.title else "EPC: ${row.epc}",
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isMatched) {
                        Text(
                            text = buildString {
                                append("✓ ")
                                if (srv!!.karat.isNotEmpty()) append("${srv.karat} • ")
                                if (srv.grossWeight > 0) append(String.format(Locale.US, "%.2fg • ", srv.grossWeight))
                                append("EPC: ${row.epc}")
                            },
                            color = palette.emeraldOk,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = if (arabic) "⚠ غير مسجل في السيرفر" else "⚠ Unregistered Tag",
                            color = palette.goldSoft,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (row.tid.isNotEmpty()) {
                        Text(
                            text = "TID: ${row.tid}",
                            color = palette.textSecondary,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "x${row.count}",
                        color = palette.goldSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = if (row.rssi != 0) "${row.rssi} dBm" else "—",
                        color = palette.cyanAccent,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }

    @Composable
    private fun MissingItemCard(palette: MiraUiPalette, item: ServerCatalogItem, arabic: Boolean) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(13.dp),
            color = palette.cardGlass,
            border = BorderStroke(1.dp, palette.crimsonErr.copy(alpha = 0.8f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append("❌ ${item.title}")
                            if (item.karat.isNotEmpty()) append(" • ${item.karat}")
                            if (item.grossWeight > 0) append(String.format(Locale.US, " (%.2fg)", item.grossWeight))
                        },
                        color = palette.crimsonErr,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "EPC: ${item.epc}" + if (item.tid.isNotEmpty()) " | TID: ${item.tid}" else "",
                        color = palette.textSecondary,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (item.epc.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        modifier = Modifier.clickable { openRadarForTag(item.epc) },
                        shape = RoundedCornerShape(9.dp),
                        color = palette.cyanAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, palette.cyanAccent)
                    ) {
                        Text(
                            text = if (arabic) "📡 رادار" else "📡 Radar",
                            color = palette.cyanAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun ServerComparisonDialog(palette: MiraUiPalette, arabic: Boolean, onDismiss: () -> Unit) {
        val snap = remember { buildComparisonSnapshot() }
        val accuracy = if (snap.serverTotal > 0) (snap.matchedRows.size * 100.0 / snap.serverTotal) else 0.0

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.84f)
                    .imePadding(),
                shape = RoundedCornerShape(20.dp),
                color = palette.cardElevated,
                border = BorderStroke(1.dp, palette.goldPrimary)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = if (arabic) "⚖️ مقارنة الجرد الفورية مع السيرفر" else "⚖️ Server Comparison",
                        color = palette.goldSoft,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${if (arabic) "المصدر:" else "Source:"} $lastServerSyncSource • " +
                                String.format(Locale.US, "%.1f%%", accuracy),
                        color = palette.cyanAccent,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SummaryStatBox(palette, Modifier.weight(1f), if (arabic) "مطابق" else "Matched", "${snap.matchedRows.size}", palette.emeraldOk)
                        SummaryStatBox(palette, Modifier.weight(1f), if (arabic) "ناقص" else "Missing", "${snap.missingServerItems.size}", palette.crimsonErr)
                        SummaryStatBox(palette, Modifier.weight(1f), if (arabic) "زائد" else "Extra", "${snap.extraRows.size}", palette.goldSoft)
                    }

                    Spacer(Modifier.height(10.dp))
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (snap.missingServerItems.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (arabic) "❌ القطع الناقصة (${snap.missingServerItems.size}):" else "❌ Missing Items:",
                                    color = palette.crimsonErr,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            items(snap.missingServerItems) { m ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "• ${m.title} (${String.format(Locale.US, "%.2fg", m.grossWeight)})\n  EPC: ${m.epc}",
                                        color = palette.textPrimary,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (m.epc.isNotEmpty()) {
                                        TextButton(onClick = { onDismiss(); openRadarForTag(m.epc) }) {
                                            Text(if (arabic) "📡 رادار" else "📡 Radar", color = palette.cyanAccent, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (snap.extraRows.isNotEmpty()) {
                            item {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = if (arabic) "⚠️ شرائح غير مسجلة (${snap.extraRows.size}):" else "⚠️ Unregistered Tags:",
                                    color = palette.goldSoft,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            items(snap.extraRows) { ex ->
                                Text(
                                    text = "• EPC: ${ex.epc} (x${ex.count})",
                                    color = palette.textSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { loadServerCatalogFromApiAndCache(forceRemoteRefresh = true); onDismiss() },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, palette.cyanAccent)
                        ) {
                            Text(if (arabic) "🔄 تحديث" else "🔄 Sync", color = palette.cyanAccent, fontSize = 11.sp)
                        }
                        Button(
                            onClick = { onDismiss(); showReportDialog.value = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.goldSoft)
                        ) {
                            Text(if (arabic) "📊 التقرير" else "📊 Report", color = palette.bgDeep, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = onDismiss) {
                            Text(if (arabic) "إغلاق" else "Close", color = palette.textSecondary)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ProfessionalReportDialog(palette: MiraUiPalette, arabic: Boolean, onDismiss: () -> Unit) {
        val ctx = LocalContext.current
        val snap = remember { buildComparisonSnapshot() }
        val reportText = remember { generateFormattedProfessionalReport(snap, arabic) }

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.88f)
                    .imePadding(),
                shape = RoundedCornerShape(20.dp),
                color = palette.bgDeep,
                border = BorderStroke(1.dp, palette.goldSoft)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = if (arabic) "📊 التقرير الاحترافي المعتمد للجرد" else "📊 Professional Audit Report",
                        color = palette.goldSoft,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = palette.cardGlass,
                        border = BorderStroke(1.dp, palette.borderSubtle)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            Text(
                                text = reportText,
                                color = palette.textPrimary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { exportAndSharePdfReport(ctx, snap, arabic) },
                            modifier = Modifier.weight(1.1f),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.goldPrimary)
                        ) {
                            Text(
                                text = "📄 PDF",
                                color = palette.bgDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Button(
                            onClick = {
                                onDismiss()
                                showApprovalDialog.value = true
                            },
                            modifier = Modifier.weight(1.15f),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.emeraldOk)
                        ) {
                            Text(
                                text = if (arabic) "✅ اعتماد" else "✅ Approve",
                                color = palette.bgDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = { shareReportText(ctx, reportText, arabic) },
                            modifier = Modifier.weight(0.95f),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            border = BorderStroke(1.dp, palette.cyanAccent)
                        ) {
                            Text(if (arabic) "📤 مشاركة" else "📤 Share", color = palette.cyanAccent, fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("MIRA Report", reportText))
                                showToastSafe(if (arabic) "📋 تم نسخ التقرير" else "📋 Copied", Toast.LENGTH_SHORT)
                            },
                            modifier = Modifier.weight(0.75f),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            border = BorderStroke(1.dp, palette.goldPrimary)
                        ) {
                            Text(if (arabic) "نسخ" else "Copy", color = palette.goldSoft, fontSize = 11.sp)
                        }
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                        Text(if (arabic) "إغلاق" else "Close", color = palette.textSecondary)
                    }
                }
            }
        }
    }

    @Composable
    private fun SessionsManagerDialog(palette: MiraUiPalette, arabic: Boolean, onDismiss: () -> Unit) {
        val sessions by uiSavedSessions
        val focusManager = LocalFocusManager.current
        var newSessionName by remember { mutableStateOf("") }

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.84f)
                    .imePadding(),
                shape = RoundedCornerShape(20.dp),
                color = palette.cardElevated,
                border = BorderStroke(1.dp, palette.purpleSession)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (arabic) "💾 إدارة جلسات الجرد والنتائج المحفوظة" else "💾 Inventory Sessions",
                        color = palette.purpleSession,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newSessionName,
                            onValueChange = { newSessionName = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            placeholder = {
                                Text(
                                    if (arabic) "اسم الجلسة الجديدة (اختياري)..." else "Session name...",
                                    fontSize = 11.sp,
                                    color = palette.textSecondary
                                )
                            },
                            textStyle = LocalTextStyle.current.copy(color = palette.textPrimary, fontSize = 12.sp)
                        )
                        Button(
                            onClick = {
                                focusManager.clearFocus()
                                saveCurrentInventorySession(newSessionName, approved = false)
                                newSessionName = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.purpleSession)
                        ) {
                            Text(if (arabic) "حفظ الآن" else "Save", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }

                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sessions.isEmpty()) {
                            item {
                                Text(
                                    text = if (arabic) "لا توجد جلسات محفوظة بعد." else "No saved sessions yet.",
                                    color = palette.textSecondary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        } else {
                            items(sessions, key = { it.id }) { sess ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = palette.cardGlass,
                                    border = BorderStroke(1.dp, if (sess.approved) palette.emeraldOk else palette.borderSubtle)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = (if (sess.approved) "✅ " else "📁 ") + sess.title,
                                                color = palette.textPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                            Text(
                                                text = "${sess.timestamp} • مطابق: ${sess.matchedCount} | ناقص: ${sess.missingCount} | ${String.format(Locale.US, "%.2fg", sess.matchedWeight)}",
                                                color = palette.textSecondary,
                                                fontSize = 10.sp
                                            )
                                        }
                                        TextButton(onClick = { restoreInventorySession(sess) }) {
                                            Text(if (arabic) "استرجاع" else "Load", color = palette.cyanAccent, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { deleteSavedSession(sess.id) }) {
                                            Text("🗑", color = palette.crimsonErr, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                        Text(if (arabic) "إغلاق" else "Close", color = palette.textSecondary)
                    }
                }
            }
        }
    }

    @Composable
    private fun ApprovalAndSubmitDialog(palette: MiraUiPalette, arabic: Boolean, onDismiss: () -> Unit) {
        val snap = remember { buildComparisonSnapshot() }
        val focusManager = LocalFocusManager.current
        var auditorName by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        var approveOfficially by remember { mutableStateOf(true) }
        val submitting by isSubmittingToServer

        Dialog(
            onDismissRequest = { if (!submitting) onDismiss() },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.92f)
                    .imePadding(),
                shape = RoundedCornerShape(20.dp),
                color = palette.cardElevated,
                border = BorderStroke(1.dp, palette.emeraldOk)
            ) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (arabic) "✅ اعتماد الجرد ورفعه للسيرفر" else "✅ Approve & Submit Audit",
                        color = palette.emeraldOk,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )

                    Text(
                        text = if (arabic)
                            "ملخص الجرد: مطابق (${snap.matchedRows.size}) • ناقص (${snap.missingServerItems.size}) • زائد (${snap.extraRows.size})\nالوزن المطابق: ${String.format(Locale.US, "%.2f g", snap.matchedTotalWeight)}"
                        else
                            "Summary: Matched (${snap.matchedRows.size}) • Missing (${snap.missingServerItems.size}) • Extra (${snap.extraRows.size})",
                        color = palette.textPrimary,
                        fontSize = 12.sp
                    )

                    OutlinedTextField(
                        value = auditorName,
                        onValueChange = { auditorName = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        label = { Text(if (arabic) "اسم المراجع / أمين الصندوق" else "Auditor Name", fontSize = 11.sp) },
                        textStyle = LocalTextStyle.current.copy(color = palette.textPrimary, fontSize = 12.sp)
                    )

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        label = { Text(if (arabic) "ملاحظات الاعتماد" else "Audit Notes", fontSize = 11.sp) },
                        textStyle = LocalTextStyle.current.copy(color = palette.textPrimary, fontSize = 12.sp)
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = approveOfficially,
                            onCheckedChange = { approveOfficially = it },
                            colors = CheckboxDefaults.colors(checkedColor = palette.emeraldOk)
                        )
                        Text(
                            text = if (arabic) "اعتماد النتيجة رسمياً وحفظ الجلسة" else "Approve officially",
                            color = palette.goldSoft,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(enabled = !submitting, onClick = onDismiss) {
                            Text(if (arabic) "إغلاق" else "Close", color = palette.textSecondary)
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            enabled = !submitting,
                            onClick = {
                                focusManager.clearFocus()
                                submitInventoryAuditToServer(auditorName, notes, approveOfficially)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.emeraldOk)
                        ) {
                            Text(
                                text = if (submitting) (if (arabic) "جاري الرفع..." else "Sending...")
                                else (if (arabic) "☁️ رفع واعتماد الآن" else "☁️ Submit Now"),
                                color = palette.bgDeep,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun TagDetailDialog(palette: MiraUiPalette, row: FastTagRow, arabic: Boolean, onDismiss: () -> Unit) {
        val srv = row.serverItem
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = palette.cardElevated,
            title = {
                Text(
                    text = srv?.title ?: (if (arabic) "تفاصيل شريحة RFID" else "RFID Tag Details"),
                    color = palette.goldSoft,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("EPC: ${row.epc}", color = palette.textPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    if (row.tid.isNotEmpty()) {
                        Text("TID: ${row.tid}", color = palette.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                    Text(
                        text = "${if (arabic) "عدد القراءات:" else "Reads:"} x${row.count} | RSSI: ${row.rssi} dBm",
                        color = palette.cyanAccent,
                        fontSize = 11.sp
                    )
                    HorizontalDivider(color = palette.borderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                    if (srv != null) {
                        Text(
                            text = if (arabic) "✅ مسجلة ومطابقة في السيرفر" else "✅ Matched on Server",
                            color = palette.emeraldOk,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        if (srv.karat.isNotEmpty()) Text("${if (arabic) "العيار:" else "Karat:"} ${srv.karat}", color = palette.textPrimary, fontSize = 12.sp)
                        if (srv.grossWeight > 0) Text("${if (arabic) "الوزن القائم:" else "Weight:"} ${String.format(Locale.US, "%.2f g", srv.grossWeight)}", color = palette.goldSoft, fontSize = 12.sp)
                        if (srv.serialNumber.isNotEmpty()) Text("${if (arabic) "الرقم التسلسلي:" else "Serial:"} ${srv.serialNumber}", color = palette.textSecondary, fontSize = 11.sp)
                    } else {
                        Text(
                            text = if (arabic) "⚠️ هذه الشريحة غير مسجلة في كتالوج الفرع" else "⚠️ Not registered in branch catalog",
                            color = palette.crimsonErr,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(if (arabic) "إغلاق" else "Close", color = palette.goldSoft)
                }
            }
        )
    }

    @Composable
    private fun SummaryStatBox(palette: MiraUiPalette, modifier: Modifier, label: String, value: String, color: Color) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(10.dp),
            color = palette.bgDeep,
            border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(vertical = 6.dp)
            ) {
                Text(text = value, color = color, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                Text(text = label, color = palette.textSecondary, fontSize = 10.sp)
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  دوال التقرير والمشاركة والنماذج المساعدة
    // ═══════════════════════════════════════════════════════════════════════════

    private fun getLocationLabel(loc: String, arabic: Boolean): String {
        return if (loc == "vault") {
            if (arabic) "الخزنة" else "Vault"
        } else {
            if (arabic) "صالة العرض" else "Showroom"
        }
    }

    private fun matchesQuery(epc: String?, tid: String?, title: String?, sn: String?, q: String): Boolean {
        if (q.isEmpty()) return true
        return (epc?.lowercase(Locale.US)?.contains(q) == true) ||
                (tid?.lowercase(Locale.US)?.contains(q) == true) ||
                (title?.lowercase(Locale.US)?.contains(q) == true) ||
                (sn?.lowercase(Locale.US)?.contains(q) == true)
    }

    private fun getMatchModeLabel(arabic: Boolean): String {
        return when (uiMatchMode.intValue) {
            MATCH_MODE_EPC -> if (arabic) "EPC فقط" else "EPC Only"
            MATCH_MODE_TID -> if (arabic) "TID فقط" else "TID Only"
            else -> if (arabic) "EPC + TID معاً" else "EPC + TID"
        }
    }

    private fun generateFormattedProfessionalReport(snap: ComparisonSnapshot, arabic: Boolean): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val elapsedSec = (if (isScanning()) max(0L, System.currentTimeMillis() - startTimeMs) else lastElapsedMs) / 1000.0
        val accuracy = if (snap.serverTotal > 0) (snap.matchedRows.size * 100.0 / snap.serverTotal) else 0.0

        return buildString {
            append("══════════════════════════════════════\n")
            append(
                if (arabic) "   منظومة الذهب الدولية • MIRA ID™\n   تقرير الجرد الرسمي والمطابقة الفورية\n"
                else "   MIRA ID™ • Jewelry Enterprise\n   Official RFID Inventory Audit Report\n"
            )
            append("══════════════════════════════════════\n")
            append(if (arabic) "التاريخ والوقت : " else "Date & Time    : ").append(timestamp).append("\n")
            append(if (arabic) "الفرع / الموقع : " else "Branch / Loc   : ")
                .append("Branch #$activeBranchId ($activeLocation)\n")
            append(if (arabic) "مصدر البيانات  : " else "Data Source    : ").append(lastServerSyncSource).append("\n")
            append(if (arabic) "قوة الإرسال    : " else "RF Power       : ").append(uiRfPower.intValue).append(" dBm\n")
            append(if (arabic) "آلية المطابقة  : " else "Match Filter   : ").append(getMatchModeLabel(arabic)).append("\n")
            append(if (arabic) "زمن الجرد      : " else "Scan Duration  : ")
                .append(String.format(Locale.US, "%.1f s\n", elapsedSec))
            append("──────────────────────────────────────\n")
            append(if (arabic) "📌 الملخص التنفيذي (KPIs):\n" else "📌 Executive Summary:\n")
            append(String.format(Locale.US, if (arabic) "• إجمالي قطع السيرفر   : %d قطعة (%.2f g)\n" else "• Server Expected      : %d items (%.2f g)\n", snap.serverTotal, snap.serverTotalWeight))
            append(String.format(Locale.US, if (arabic) "• المطابق فعلياً       : %d قطعة (%.2f g)\n" else "• Matched Items        : %d items (%.2f g)\n", snap.matchedRows.size, snap.matchedTotalWeight))
            append(String.format(Locale.US, if (arabic) "• الناقص / غير الممسوح : %d قطعة (%.2f g)\n" else "• Missing Items        : %d items (%.2f g)\n", snap.missingServerItems.size, snap.missingTotalWeight))
            append(String.format(Locale.US, if (arabic) "• الزائد / غير المسجل  : %d شريحة\n" else "• Unregistered Tags    : %d tags\n", snap.extraRows.size))
            append(String.format(Locale.US, if (arabic) "• نسبة دقة الجرد       : %.1f%%\n" else "• Audit Accuracy       : %.1f%%\n", accuracy))
            append("══════════════════════════════════════\n\n")

            append(if (arabic) "✅ أولاً: القطع المطابقة للسيرفر (${snap.matchedRows.size})\n" else "✅ 1. Matched Items (${snap.matchedRows.size})\n")
            append("──────────────────────────────────────\n")
            snap.matchedRows.forEachIndexed { i, row ->
                val s = row.serverItem
                append("${i + 1}. ${s?.title ?: row.epc}")
                if (s != null) {
                    if (s.karat.isNotEmpty()) append(" | ${s.karat}")
                    if (s.grossWeight > 0) append(String.format(Locale.US, " | %.2fg", s.grossWeight))
                }
                append("\n   EPC: ${row.epc} (x${row.count})\n")
            }

            append("\n").append(if (arabic) "❌ ثانياً: القطع الناقصة (${snap.missingServerItems.size})\n" else "❌ 2. Missing Items (${snap.missingServerItems.size})\n")
            append("──────────────────────────────────────\n")
            snap.missingServerItems.forEachIndexed { i, m ->
                append("${i + 1}. ${m.title}")
                if (m.karat.isNotEmpty()) append(" | ${m.karat}")
                if (m.grossWeight > 0) append(String.format(Locale.US, " | %.2fg", m.grossWeight))
                append("\n   EPC: ${m.epc}\n")
            }

            append("\n").append(if (arabic) "⚠️ ثالثاً: شرائح غير مسجلة (${snap.extraRows.size})\n" else "⚠️ 3. Unregistered Tags (${snap.extraRows.size})\n")
            append("──────────────────────────────────────\n")
            snap.extraRows.forEachIndexed { i, ex ->
                append("${i + 1}. EPC: ${ex.epc} (x${ex.count})\n")
            }
        }
    }

    private fun shareReportText(ctx: Context, reportText: String, arabic: Boolean) {
        runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, if (arabic) "تقرير الجرد الرسمي - منظومة الذهب الدولية" else "MIRA UHF Inventory Report")
                putExtra(Intent.EXTRA_TEXT, reportText)
            }
            ctx.startActivity(Intent.createChooser(sendIntent, if (arabic) "مشاركة التقرير عبر" else "Share Report"))
        }.onFailure {
            showToastSafe(if (arabic) "تعذر فتح نافذة المشاركة" else "Unable to share", Toast.LENGTH_SHORT)
        }
    }

    private data class ServerCatalogItem(
        val internalIndex: Int,
        val dbId: Int,
        val title: String,
        val category: String,
        val karat: String,
        val serialNumber: String,
        val epc: String,
        val tid: String,
        val grossWeight: Double,
        val retailPriceUsd: Double
    )

    private class FastTagEntry(
        val key: String,
        val epc: String,
        var tid: String,
        var count: Int,
        var rssi: Int,
        var serverItem: ServerCatalogItem?
    )

    private data class FastTagRow(
        val key: String,
        val epc: String,
        val tid: String,
        val count: Int,
        val rssi: Int,
        val serverItem: ServerCatalogItem?
    )

    private data class CompletionData(
        val matched: Int,
        val expected: Int,
        val elapsedSec: Double
    )

    private data class SavedInventorySession(
        val id: String,
        val title: String,
        val timestamp: String,
        val branchId: Int,
        val location: String,
        val approved: Boolean,
        val matchedCount: Int,
        val missingCount: Int,
        val extraCount: Int,
        val matchedWeight: Double,
        val elapsedMs: Long,
        val rawJson: String
    )

    private class ComparisonSnapshot {
        var serverTotal = 0
        var scannedUniqueTotal = 0
        var totalReadsCount = 0L
        var serverTotalWeight = 0.0
        var matchedTotalWeight = 0.0
        var missingTotalWeight = 0.0
        var matchedTotalValueUsd = 0.0
        val matchedRows = ArrayList<FastTagRow>()
        val missingServerItems = ArrayList<ServerCatalogItem>()
        val extraRows = ArrayList<FastTagRow>()
    }
}
