package com.example.uhf.fragment

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.LayoutInflater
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// ═══════════════════════════════════════════════════════════════════════════════
//  نظام الألوان الفاخر لمنظومة الذهب MIRA ID™
// ═══════════════════════════════════════════════════════════════════════════════
private val GoldBgDeep        = Color(0xFF060A12)
private val GoldCardGlass     = Color(0xFF0E1624)
private val GoldCardElevated  = Color(0xFF152034)
private val GoldBorderSubtle  = Color(0xFF23324D)
private val GoldPrimary       = Color(0xFFF59E0B)
private val GoldSoft          = Color(0xFFFBBF24)
private val GoldCyanAccent    = Color(0xFF38BDF8)
private val GoldEmeraldOk     = Color(0xFF10B981)
private val GoldCrimsonErr    = Color(0xFFEF4444)
private val GoldPurpleSession = Color(0xFFA855F7)
private val GoldTextPrimary   = Color(0xFFF8FAFC)
private val GoldTextSecondary = Color(0xFF94A3B8)

class MiraInventoryFragment : Fragment() {

    companion object {
        private const val TAG = "MiraInventoryPro"
        private const val STATE_IDLE = 0
        private const val STATE_SCANNING = 1
        private const val UI_REFRESH_MS = 140L
        private const val TRIGGER_DEBOUNCE_MS = 350L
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

    // الأقفال والعدادات الذرية عالية السرعة (Zero-Allocation Path)
    private val stateLock = Any()
    private val scanState = AtomicInteger(STATE_IDLE)
    private val snapshotDirty = AtomicBoolean(false)
    private val totalReads = AtomicLong(0L)
    private val lastFeedbackMs = AtomicLong(0L)
    private val lastTriggerToggleMs = AtomicLong(0L)
    private val completionAlertShown = AtomicBoolean(false)

    private val tagIndexMap = ConcurrentHashMap<String, FastTagEntry>()
    private val orderedTagKeys = ArrayList<String>()

    private val serverCatalogList = ArrayList<ServerCatalogItem>()
    private val serverByEpc = ConcurrentHashMap<String, ServerCatalogItem>()
    private val serverByTid = ConcurrentHashMap<String, ServerCatalogItem>()

    @Volatile private var startTimeMs = 0L
    @Volatile private var lastElapsedMs = 0L
    @Volatile private var workTimeLimitSec = 0L
    @Volatile private var activeLocation = "showroom"
    @Volatile private var activeBranchId = 1
    @Volatile private var lastServerSyncSource = "Loading..."
    @Volatile private var serverSyncInProgress = false

    // حالات واجهة Compose التفاعلية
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

    // حالات النوافذ المنبثقة (Dialogs)
    private val showCompletionDialog = mutableStateOf<CompletionData?>(null)
    private val showComparisonDialog = mutableStateOf(false)
    private val showReportDialog = mutableStateOf(false)
    private val showSessionsDialog = mutableStateOf(false)
    private val showApprovalDialog = mutableStateOf(false)
    private val selectedTagForDetail = mutableStateOf<FastTagRow?>(null)
    private val isSubmittingToServer = mutableStateOf(false)

    // الجسور والأدوات
    private var apiClient: MiraApiClient? = null
    private var localCache: MiraLocalItemCache? = null
    private var mainActivity: UHFMainActivity? = null
    private var rootComposeView: ComposeView? = null
    private var listenerRegistered = false
    private val hiddenNavViews = ArrayList<View>()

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

    // ═══════════════════════════════════════════════════════════════════════════
    //  دورة حياة الـ Fragment
    // ═══════════════════════════════════════════════════════════════════════════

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
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MiraGoldInventoryScreen()
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        hideActivityBottomNavigation()
    }

    override fun onResume() {
        super.onResume()
        hideActivityBottomNavigation()

        (activity as? UHFMainActivity)?.let { act ->
            mainActivity = act
            runCatching { act.setActiveRfidListener { payload -> onRfidScanned(payload) } }
            runCatching { act.setActiveInventoryBasicFragment(this) }
            listenerRegistered = true
        }

        isolateReaderHardwareState()
        applyRfPower(uiRfPower.intValue)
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
        restoreActivityBottomNavigation()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        stopRefreshLoop()
        stopDirectHardwarePolling()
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
        restoreActivityBottomNavigation()
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  إخفاء واستعادة شريط الملاحة السفلي
    // ═══════════════════════════════════════════════════════════════════════════

    private fun hideActivityBottomNavigation() {
        val decor = activity?.window?.decorView ?: return
        decor.post {
            if (!isAdded || activity == null) return@post
            findAndHideBottomNavRecursive(decor)
        }
    }

    private fun findAndHideBottomNavRecursive(v: View?) {
        if (v == null) return
        val clsName = v.javaClass.name.lowercase(Locale.US)
        val idName = runCatching {
            if (v.id != View.NO_ID) v.resources.getResourceEntryName(v.id).lowercase(Locale.US) else ""
        }.getOrDefault("")

        val isBottomNav = clsName.contains("bottomnavigationview") ||
                clsName.contains("navigationbarview") ||
                idName.contains("bottom_nav") ||
                idName.contains("bottomnav") ||
                idName.contains("bottom_bar") ||
                idName.contains("bottombar") ||
                idName == "nav_view"

        if (isBottomNav && v.visibility == View.VISIBLE) {
            v.visibility = View.GONE
            if (!hiddenNavViews.contains(v)) hiddenNavViews.add(v)
            return
        }

        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findAndHideBottomNavRecursive(v.getChildAt(i))
            }
        }
    }

    private fun restoreActivityBottomNavigation() {
        hiddenNavViews.forEach { v ->
            runCatching { v.visibility = View.VISIBLE }
        }
        hiddenNavViews.clear()
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  عزل وتصفير قارئ UHF بالكامل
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
        runCatching { mainActivity?.stopUHFScan() }
        val reader = uhfReaderInstance ?: return

        Thread({
            runCatching { mStopInventory?.invoke(reader) }
            if (mReadTagFromBuffer != null) {
                for (i in 0 until 150) {
                    val leftover = runCatching { mReadTagFromBuffer?.invoke(reader) }.getOrNull()
                    if (leftover == null) break
                }
            }
            runCatching {
                val setFilter = reader.javaClass.getMethod(
                    "setFilter", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType, String::class.java
                )
                setFilter.invoke(reader, 1, 0, 0, "")
                setFilter.invoke(reader, 2, 0, 0, "")
            }
            runCatching {
                reader.javaClass.getMethod("setEPCAndTIDMode").invoke(reader)
            }
        }, "MiraInv-Isolate").apply {
            isDaemon = true
            start()
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  التحكم بالمسح والزناد الفيزيائي (Public API لـ UHFMainActivity)
    // ═══════════════════════════════════════════════════════════════════════════

    fun isScanning(): Boolean = scanState.get() == STATE_SCANNING

    fun onHardwareTrigger() {
        val now = System.currentTimeMillis()
        val prev = lastTriggerToggleMs.get()
        if (now - prev < TRIGGER_DEBOUNCE_MS || !lastTriggerToggleMs.compareAndSet(prev, now)) return

        mainHandler.post {
            if (!isAdded) return@post
            if (isScanning()) stopInventory() else startInventory()
        }
    }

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
    //  معالجة قراءات الشرائح فائقة السرعة
    // ═══════════════════════════════════════════════════════════════════════════

    private fun onRfidScanned(rawPayload: String?) {
        if (!isScanning() || rawPayload.isNullOrBlank()) return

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
        if (isNewUnique || allowDup) {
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
    //  الميزات المتقدمة: الجلسات + لقطة الشاشة + الاعتماد + التقرير والإرسال
    // ═══════════════════════════════════════════════════════════════════════════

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

        runCatching {
            val bitmap = Bitmap.createBitmap(targetView.width, targetView.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            targetView.draw(canvas)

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
        val client = apiClient ?: return
        val arabic = isArabic()
        if (isSubmittingToServer.value) return
        isSubmittingToServer.value = true

        val snap = buildComparisonSnapshot()
        showToastSafe(
            if (arabic) "☁️ جاري رفع واعتماد الجرد على السيرفر..." else "☁️ Submitting audit to server...",
            Toast.LENGTH_SHORT
        )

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

                val resp = client.submitInventoryAuditReport(payload)
                val ok = resp != null && resp.isSuccess
                mainHandler.post {
                    isSubmittingToServer.value = false
                    if (ok) {
                        saveCurrentInventorySession(
                            sessionName = if (isApproved) "معتمد • ${SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date())}" else "",
                            approved = isApproved
                        )
                        showApprovalDialog.value = false
                        showToastSafe(
                            if (arabic) "✅ تم اعتماد ورفع الجرد للسيرفر بنجاح"
                            else "✅ Inventory audit approved & synced",
                            Toast.LENGTH_LONG
                        )
                    } else {
                        showToastSafe(
                            if (arabic) "⚠️ تعذر الحفظ على السيرفر: ${resp?.error ?: ""}"
                            else "⚠️ Server submit failed",
                            Toast.LENGTH_LONG
                        )
                    }
                }
            } catch (e: Throwable) {
                mainHandler.post {
                    isSubmittingToServer.value = false
                    showToastSafe(if (arabic) "خطأ أثناء الإرسال للسيرفر" else "Error submitting", Toast.LENGTH_SHORT)
                }
            }
        }, "MiraPro-AuditSubmit").apply {
            isDaemon = true
            start()
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  حلقة التحديث الفوري وإعدادات العتاد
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
            uhfReaderInstance = readerCls.getMethod("getInstance").invoke(null)
            if (uhfReaderInstance != null) {
                mSetPower = readerCls.getMethod("setPower", Int::class.javaPrimitiveType)
                mStartInventoryTag = readerCls.getMethod("startInventoryTag")
                mStopInventory = readerCls.getMethod("stopInventory")
                mReadTagFromBuffer = readerCls.getMethod("readTagFromBuffer")

                val tagInfoCls = Class.forName("com.rscja.deviceapi.entity.UHFTAGInfo")
                mTagGetEpc = tagInfoCls.getMethod("getEPC")
                mTagGetTid = tagInfoCls.getMethod("getTid")
                mTagGetRssi = tagInfoCls.getMethod("getRssi")
            }
        }.onFailure { uhfReaderInstance = null }
    }

    private fun applyRfPower(powerDbm: Int) {
        val clamped = powerDbm.coerceIn(5, 30)
        uiRfPower.intValue = clamped
        saveIntPref("inventory_power", clamped)

        val reader = uhfReaderInstance ?: return
        val setter = mSetPower ?: return
        Thread({ runCatching { setter.invoke(reader, clamped) } }, "MiraPro-Power").apply {
            isDaemon = true
            start()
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
                mStart.invoke(reader)
                while (directHardwarePolling && isScanning()) {
                    val tagInfo = mRead.invoke(reader)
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
                runCatching { mStopInventory?.invoke(reader) }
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
    //  الخطوة 2: واجهة Jetpack Compose العالمية الفاخرة + النوافذ التفاعلية
    // ═══════════════════════════════════════════════════════════════════════════
    @Composable
    private fun MiraGoldInventoryScreen() {
        val arabic = isArabic()
        val layoutDir = if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
        val scanning by uiIsScanning
        val rfPower by uiRfPower
        val singleMode by uiSingleMode
        val allowDuplicates by uiAllowDuplicates
        val soundEnabled by uiSoundEnabled
        val vibrateEnabled by uiVibrateEnabled
        val workTimeText by uiWorkTimeText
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

        // نبض حي لمؤشر المسح النشط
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

        CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = GoldBgDeep
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 1. الشريط العلوي الفاخر: الهوية + الموقع + أزرار القوة السريعة (10 / 20 / 30 dBm)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = GoldCardGlass,
                        border = BorderStroke(1.dp, GoldBorderSubtle)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .scale(pulseScale)
                                    .clip(CircleShape)
                                    .background(if (scanning) GoldEmeraldOk else GoldSoft)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (arabic) "جرد الذهب الذكي • MIRA ID™" else "Gold Audit • MIRA ID™",
                                    color = GoldTextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                Text(
                                    text = if (arabic) "فرع #$activeBranchId • ${getLocationLabel(location, true)}"
                                    else "Branch #$activeBranchId • ${getLocationLabel(location, false)}",
                                    color = GoldSoft,
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }

                            // أزرار القوة الفورية
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf(10, 20, 30).forEach { pwr ->
                                    val selected = when (pwr) {
                                        10 -> rfPower <= 15
                                        20 -> rfPower in 16..24
                                        else -> rfPower >= 25
                                    }
                                    Surface(
                                        modifier = Modifier.clickable { applyRfPower(pwr) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) GoldPrimary else GoldBgDeep,
                                        border = BorderStroke(1.dp, if (selected) GoldSoft else GoldBorderSubtle)
                                    ) {
                                        Text(
                                            text = "${pwr}dB",
                                            color = if (selected) GoldBgDeep else GoldTextSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. بطاقة التحكم والعتاد المدمجة (المدى + الوضع + الخيارات + الموقع)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = GoldCardGlass,
                        border = BorderStroke(1.dp, GoldBorderSubtle)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            // صف شريط تمرير الطاقة
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (arabic) "المدى:" else "Power:",
                                    color = GoldTextSecondary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Slider(
                                    value = rfPower.toFloat(),
                                    onValueChange = { applyRfPower(it.roundToInt()) },
                                    valueRange = 5f..30f,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(26.dp)
                                        .padding(horizontal = 6.dp),
                                    colors = SliderDefaults.colors(
                                        thumbColor = GoldSoft,
                                        activeTrackColor = GoldPrimary,
                                        inactiveTrackColor = GoldBorderSubtle
                                    )
                                )
                                Text(
                                    text = "$rfPower dBm",
                                    color = GoldSoft,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            // صف الأوضاع والمؤقت
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                CompactToggleChip(
                                    label = if (singleMode) "Single" else "Auto",
                                    active = true,
                                    accent = GoldCyanAccent,
                                    enabled = !scanning
                                ) { uiSingleMode.value = !singleMode }

                                CompactToggleChip(
                                    label = if (arabic) (if (!allowDuplicates) "بدون تكرار" else "بتكرار")
                                    else (if (!allowDuplicates) "Unique" else "Repeat"),
                                    active = !allowDuplicates,
                                    accent = GoldPrimary,
                                    enabled = !scanning
                                ) { uiAllowDuplicates.value = !allowDuplicates }

                                CompactToggleChip(
                                    label = if (arabic) "صوت" else "Sound",
                                    active = soundEnabled,
                                    accent = GoldEmeraldOk,
                                    enabled = true
                                ) {
                                    uiSoundEnabled.value = !soundEnabled
                                    saveBoolPref("inventory_sound", !soundEnabled)
                                }

                                CompactToggleChip(
                                    label = if (arabic) "اهتزاز" else "Vib",
                                    active = vibrateEnabled,
                                    accent = GoldEmeraldOk,
                                    enabled = true
                                ) {
                                    uiVibrateEnabled.value = !vibrateEnabled
                                    saveBoolPref("inventory_vibrate", !vibrateEnabled)
                                }

                                Spacer(Modifier.weight(1f))

                                // تبديل موقع الجرد (صالة العرض / الخزنة)
                                CompactToggleChip(
                                    label = getLocationLabel(location, arabic),
                                    active = true,
                                    accent = GoldPurpleSession,
                                    enabled = !scanning
                                ) {
                                    val nextLoc = if (location == "showroom") "vault" else "showroom"
                                    activeLocation = nextLoc
                                    uiLocation.value = nextLoc
                                    saveBoolPref("inventory_location_vault", nextLoc == "vault")
                                    context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                        ?.edit()?.putString("inventory_location", nextLoc)?.apply()
                                    loadServerCatalogFromApiAndCache(forceRemoteRefresh = true)
                                }
                            }
                        }
                    }

                    // 3. شريط الإجراءات الرئيسي + أدوات الجرد المتقدمة (الاعتماد، الجلسات، لقطة، التقرير)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val startBtnColor by animateColorAsState(
                            targetValue = if (scanning) GoldCrimsonErr else GoldEmeraldOk,
                            label = "scanBtnCol"
                        )
                        Button(
                            onClick = { if (scanning) stopInventory() else startInventory() },
                            modifier = Modifier
                                .weight(1.15f)
                                .height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = startBtnColor)
                        ) {
                            Text(
                                text = if (scanning) (if (arabic) "⏹ إيقاف" else "⏹ Stop")
                                else (if (arabic) "▶ بدء الجرد" else "▶ Start"),
                                color = if (scanning) Color.White else GoldBgDeep,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        OutlinedButton(
                            onClick = { clearScannedTags() },
                            modifier = Modifier
                                .weight(0.68f)
                                .height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            border = BorderStroke(1.dp, GoldPrimary),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = GoldCardGlass)
                        ) {
                            Text(
                                text = if (arabic) "مسح" else "Clear",
                                color = GoldSoft,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = {
                                if (isScanning()) stopInventory()
                                showComparisonDialog.value = true
                            },
                            modifier = Modifier
                                .weight(0.95f)
                                .height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldCyanAccent)
                        ) {
                            Text(
                                text = if (arabic) "المقارنة" else "Compare",
                                color = GoldBgDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = {
                                if (isScanning()) stopInventory()
                                showReportDialog.value = true
                            },
                            modifier = Modifier
                                .weight(0.95f)
                                .height(38.dp),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldSoft)
                        ) {
                            Text(
                                text = if (arabic) "📊 التقرير" else "📊 Report",
                                color = GoldBgDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // 4. شريط الإجراءات المتقدمة (حفظ/استرجاع جلسة • لقطة شاشة • اعتماد وإرسال للسيرفر)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        ProActionPill(
                            modifier = Modifier.weight(1f),
                            label = if (arabic) "💾 الجلسات (${uiSavedSessions.value.size})" else "💾 Sessions",
                            borderColor = GoldPurpleSession,
                            textColor = Color(0xFFD8B4FE)
                        ) {
                            if (isScanning()) stopInventory()
                            showSessionsDialog.value = true
                        }

                        ProActionPill(
                            modifier = Modifier.weight(0.9f),
                            label = if (arabic) "📸 لقطة" else "📸 Snapshot",
                            borderColor = GoldCyanAccent,
                            textColor = GoldCyanAccent
                        ) {
                            captureAndShareScreenshot()
                        }

                        ProActionPill(
                            modifier = Modifier.weight(1.15f),
                            label = if (arabic) "✅ اعتماد للسيرفر" else "✅ Approve & Sync",
                            borderColor = GoldEmeraldOk,
                            textColor = GoldEmeraldOk
                        ) {
                            if (isScanning()) stopInventory()
                            showApprovalDialog.value = true
                        }
                    }

                    // 5. لوحة المؤشرات الحية الفاخرة (KPIs + شريط التقدم + الوزن الفعلي)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = GoldCardElevated,
                        border = BorderStroke(1.dp, GoldBorderSubtle)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                KpiBadge("TAG", "$tagCount", GoldCrimsonErr)
                                KpiBadge("MATCH", "$matchedCount/$serverCount", GoldEmeraldOk)
                                KpiBadge(
                                    if (arabic) "الوزن" else "WT",
                                    String.format(Locale.US, "%.2fg", matchedWeight),
                                    GoldSoft
                                )
                                KpiBadge("ALL", "$allReads", GoldCyanAccent)
                                Text(
                                    text = String.format(Locale.US, "%.1fs • ⚡%d/s", elapsedSec, readsRate),
                                    color = GoldTextSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            // شريط التقدم البصري لاكتمال الجرد
                            LinearProgressIndicator(
                                progress = { progressRatio },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (progressRatio >= 1f) GoldEmeraldOk else GoldPrimary,
                                trackColor = GoldBgDeep
                            )
                        }
                    }

                    // 6. شريط البحث والفلترة الفورية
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
                            placeholder = {
                                Text(
                                    text = if (arabic) "بحث EPC / TID / قطعة..." else "Search EPC/TID...",
                                    fontSize = 10.5.sp,
                                    color = GoldTextSecondary
                                )
                            },
                            textStyle = LocalTextStyle.current.copy(
                                color = GoldTextPrimary,
                                fontSize = 11.sp
                            ),
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = GoldCardGlass,
                                unfocusedContainerColor = GoldCardGlass,
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = GoldBorderSubtle
                            )
                        )

                        // زر تبديل وضع المطابقة (EPC+TID / EPC / TID)
                        Surface(
                            modifier = Modifier
                                .height(46.dp)
                                .clickable {
                                    uiMatchMode.intValue = (matchMode + 1) % 3
                                    refreshSnapshotNow()
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = GoldCardGlass,
                            border = BorderStroke(1.dp, GoldBorderSubtle)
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
                                    color = GoldCyanAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }

                        // زر تبديل فلتر الحالة (الكل / مطابق / غير مسجل / ناقص)
                        Surface(
                            modifier = Modifier
                                .height(46.dp)
                                .clickable { uiFilterStatus.intValue = (filterStatus + 1) % 4 },
                            shape = RoundedCornerShape(12.dp),
                            color = GoldCardGlass,
                            border = BorderStroke(1.dp, GoldBorderSubtle)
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
                                        FILTER_MATCHED -> GoldEmeraldOk
                                        FILTER_UNREG -> GoldSoft
                                        FILTER_MISSING -> GoldCrimsonErr
                                        else -> GoldTextPrimary
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    // 7. قائمة الشرائح الفاخرة (LazyColumn عالية الأداء)
                    val queryLower = searchQuery.trim().lowercase(Locale.US)
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        contentPadding = PaddingValues(bottom = 20.dp)
                    ) {
                        if (filterStatus == FILTER_MISSING) {
                            val filteredMissing = missingItems.filter { m ->
                                matchesQuery(m.epc, m.tid, m.title, m.serialNumber, queryLower)
                            }
                            items(filteredMissing, key = { "miss_${it.internalIndex}_${it.epc}" }) { item ->
                                MissingItemCard(item, arabic)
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
                                ScannedTagCard(row, arabic) {
                                    selectedTagForDetail.value = row
                                }
                            }
                        }
                    }
                }
            }

            // ═══════════════════════════════════════════════════════════════════
            //  النوافذ المنبثقة المتقدمة (Dialogs)
            // ═══════════════════════════════════════════════════════════════════

            showCompletionDialog.value?.let { comp ->
                AlertDialog(
                    onDismissRequest = { showCompletionDialog.value = null },
                    containerColor = GoldCardElevated,
                    title = {
                        Text(
                            text = if (arabic) "✅ اكتمل الجرد المتوقع بنجاح" else "✅ Expected Inventory Complete",
                            color = GoldEmeraldOk,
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
                            color = GoldTextPrimary,
                            fontSize = 13.sp
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showCompletionDialog.value = null
                                showApprovalDialog.value = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = GoldEmeraldOk)
                        ) {
                            Text(
                                text = if (arabic) "✅ اعتماد للسيرفر" else "✅ Approve",
                                color = GoldBgDeep,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            showCompletionDialog.value = null
                            showReportDialog.value = true
                        }) {
                            Text(if (arabic) "📊 التقرير" else "📊 Report", color = GoldSoft)
                        }
                    }
                )
            }

            if (showComparisonDialog.value) {
                ServerComparisonDialog(arabic = arabic, onDismiss = { showComparisonDialog.value = false })
            }

            if (showReportDialog.value) {
                ProfessionalReportDialog(arabic = arabic, onDismiss = { showReportDialog.value = false })
            }

            if (showSessionsDialog.value) {
                SessionsManagerDialog(arabic = arabic, onDismiss = { showSessionsDialog.value = false })
            }

            if (showApprovalDialog.value) {
                ApprovalAndSubmitDialog(arabic = arabic, onDismiss = { showApprovalDialog.value = false })
            }

            selectedTagForDetail.value?.let { detailRow ->
                TagDetailDialog(row = detailRow, arabic = arabic, onDismiss = { selectedTagForDetail.value = null })
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════
    //  مكونات واجهة Compose الفرعية
    // ═══════════════════════════════════════════════════════════════════════════

    @Composable
    private fun CompactToggleChip(
        label: String,
        active: Boolean,
        accent: Color,
        enabled: Boolean,
        onClick: () -> Unit
    ) {
        Surface(
            modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
            shape = RoundedCornerShape(8.dp),
            color = if (active) accent.copy(alpha = 0.16f) else GoldBgDeep,
            border = BorderStroke(1.dp, if (active) accent else GoldBorderSubtle)
        ) {
            Text(
                text = label,
                color = if (active) accent else GoldTextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
            )
        }
    }

    @Composable
    private fun ProActionPill(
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
            color = GoldCardGlass,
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
    private fun KpiBadge(title: String, value: String, color: Color) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "$title:",
                color = GoldTextSecondary,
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
    private fun ScannedTagCard(row: FastTagRow, arabic: Boolean, onClick: () -> Unit) {
        val srv = row.serverItem
        val isMatched = srv != null
        val borderColor = if (isMatched) GoldEmeraldOk else GoldPrimary

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick),
            shape = RoundedCornerShape(14.dp),
            color = GoldCardGlass,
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
                        color = GoldTextPrimary,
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
                            color = GoldEmeraldOk,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            text = if (arabic) "⚠ غير مسجل في السيرفر" else "⚠ Unregistered Tag",
                            color = GoldSoft,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (row.tid.isNotEmpty()) {
                        Text(
                            text = "TID: ${row.tid}",
                            color = GoldTextSecondary,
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
                        color = GoldSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = if (row.rssi != 0) "${row.rssi} dBm" else "—",
                        color = GoldCyanAccent,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }

    @Composable
    private fun MissingItemCard(item: ServerCatalogItem, arabic: Boolean) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = GoldCardGlass,
            border = BorderStroke(1.dp, GoldCrimsonErr.copy(alpha = 0.8f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(
                    text = buildString {
                        append("❌ ${item.title}")
                        if (item.karat.isNotEmpty()) append(" • ${item.karat}")
                        if (item.grossWeight > 0) append(String.format(Locale.US, " (%.2fg)", item.grossWeight))
                    },
                    color = GoldCrimsonErr,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "EPC: ${item.epc}" + if (item.tid.isNotEmpty()) " | TID: ${item.tid}" else "",
                    color = GoldTextSecondary,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    @Composable
    private fun ServerComparisonDialog(arabic: Boolean, onDismiss: () -> Unit) {
        val snap = remember { buildComparisonSnapshot() }
        val accuracy = if (snap.serverTotal > 0) (snap.matchedRows.size * 100.0 / snap.serverTotal) else 0.0

        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.84f),
                shape = RoundedCornerShape(20.dp),
                color = GoldCardElevated,
                border = BorderStroke(1.dp, GoldPrimary)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = if (arabic) "⚖️ مقارنة الجرد الفورية مع السيرفر" else "⚖️ Server Comparison",
                        color = GoldSoft,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${if (arabic) "المصدر:" else "Source:"} $lastServerSyncSource • " +
                                String.format(Locale.US, "%.1f%%", accuracy),
                        color = GoldCyanAccent,
                        fontSize = 11.sp
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SummaryStatBox(Modifier.weight(1f), if (arabic) "مطابق" else "Matched", "${snap.matchedRows.size}", GoldEmeraldOk)
                        SummaryStatBox(Modifier.weight(1f), if (arabic) "ناقص" else "Missing", "${snap.missingServerItems.size}", GoldCrimsonErr)
                        SummaryStatBox(Modifier.weight(1f), if (arabic) "زائد" else "Extra", "${snap.extraRows.size}", GoldSoft)
                    }

                    Spacer(Modifier.height(10.dp))
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (snap.missingServerItems.isNotEmpty()) {
                            item {
                                Text(
                                    text = if (arabic) "❌ القطع الناقصة (${snap.missingServerItems.size}):" else "❌ Missing Items:",
                                    color = GoldCrimsonErr,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            items(snap.missingServerItems) { m ->
                                Text(
                                    text = "• ${m.title} (${String.format(Locale.US, "%.2fg", m.grossWeight)})\n  EPC: ${m.epc}",
                                    color = GoldTextPrimary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        if (snap.extraRows.isNotEmpty()) {
                            item {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = if (arabic) "⚠️ شرائح غير مسجلة (${snap.extraRows.size}):" else "⚠️ Unregistered Tags:",
                                    color = GoldSoft,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                            items(snap.extraRows) { ex ->
                                Text(
                                    text = "• EPC: ${ex.epc} (x${ex.count})",
                                    color = GoldTextSecondary,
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
                            border = BorderStroke(1.dp, GoldCyanAccent)
                        ) {
                            Text(if (arabic) "🔄 تحديث" else "🔄 Sync", color = GoldCyanAccent, fontSize = 11.sp)
                        }
                        Button(
                            onClick = { onDismiss(); showReportDialog.value = true },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldSoft)
                        ) {
                            Text(if (arabic) "📊 التقرير" else "📊 Report", color = GoldBgDeep, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = onDismiss) {
                            Text(if (arabic) "إغلاق" else "Close", color = GoldTextSecondary)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ProfessionalReportDialog(arabic: Boolean, onDismiss: () -> Unit) {
        val ctx = LocalContext.current
        val snap = remember { buildComparisonSnapshot() }
        val reportText = remember { generateFormattedProfessionalReport(snap, arabic) }

        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .fillMaxHeight(0.88f),
                shape = RoundedCornerShape(20.dp),
                color = GoldBgDeep,
                border = BorderStroke(1.dp, GoldSoft)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = if (arabic) "📊 التقرير الاحترافي المعتمد للجرد" else "📊 Professional Audit Report",
                        color = GoldSoft,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))

                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = GoldCardGlass,
                        border = BorderStroke(1.dp, GoldBorderSubtle)
                    ) {
                        Column(
                            modifier = Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(10.dp)
                        ) {
                            Text(
                                text = reportText,
                                color = GoldTextPrimary,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onDismiss()
                                showApprovalDialog.value = true
                            },
                            modifier = Modifier.weight(1.2f),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldEmeraldOk)
                        ) {
                            Text(
                                text = if (arabic) "✅ اعتماد للسيرفر" else "✅ Approve",
                                color = GoldBgDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = { shareReportText(ctx, reportText, arabic) },
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, GoldCyanAccent)
                        ) {
                            Text(if (arabic) "📤 مشاركة" else "📤 Share", color = GoldCyanAccent, fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("MIRA Report", reportText))
                                showToastSafe(if (arabic) "📋 تم نسخ التقرير" else "📋 Copied", Toast.LENGTH_SHORT)
                            },
                            modifier = Modifier.weight(0.8f),
                            border = BorderStroke(1.dp, GoldPrimary)
                        ) {
                            Text(if (arabic) "نسخ" else "Copy", color = GoldSoft, fontSize = 11.sp)
                        }
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                        Text(if (arabic) "إغلاق" else "Close", color = GoldTextSecondary)
                    }
                }
            }
        }
    }

    @Composable
    private fun SessionsManagerDialog(arabic: Boolean, onDismiss: () -> Unit) {
        val sessions by uiSavedSessions
        var newSessionName by remember { mutableStateOf("") }

        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.94f)
                    .fillMaxHeight(0.82f),
                shape = RoundedCornerShape(20.dp),
                color = GoldCardElevated,
                border = BorderStroke(1.dp, GoldPurpleSession)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (arabic) "💾 إدارة جلسات الجرد والنتائج المحفوظة" else "💾 Inventory Sessions",
                        color = Color(0xFFD8B4FE),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newSessionName,
                            onValueChange = { newSessionName = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = {
                                Text(
                                    if (arabic) "اسم الجلسة الجديدة (اختياري)..." else "Session name...",
                                    fontSize = 11.sp,
                                    color = GoldTextSecondary
                                )
                            },
                            textStyle = LocalTextStyle.current.copy(color = GoldTextPrimary, fontSize = 12.sp)
                        )
                        Button(
                            onClick = {
                                saveCurrentInventorySession(newSessionName, approved = false)
                                newSessionName = ""
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPurpleSession)
                        ) {
                            Text(if (arabic) "حفظ الآن" else "Save", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }

                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (sessions.isEmpty()) {
                            item {
                                Text(
                                    text = if (arabic) "لا توجد جلسات محفوظة بعد." else "No saved sessions yet.",
                                    color = GoldTextSecondary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        } else {
                            items(sessions, key = { it.id }) { sess ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = GoldCardGlass,
                                    border = BorderStroke(1.dp, if (sess.approved) GoldEmeraldOk else GoldBorderSubtle)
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
                                                color = GoldTextPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp
                                            )
                                            Text(
                                                text = "${sess.timestamp} • مطابق: ${sess.matchedCount} | ناقص: ${sess.missingCount} | ${String.format(Locale.US, "%.2fg", sess.matchedWeight)}",
                                                color = GoldTextSecondary,
                                                fontSize = 10.sp
                                            )
                                        }
                                        TextButton(onClick = { restoreInventorySession(sess) }) {
                                            Text(if (arabic) "استرجاع" else "Load", color = GoldCyanAccent, fontSize = 11.sp)
                                        }
                                        TextButton(onClick = { deleteSavedSession(sess.id) }) {
                                            Text("🗑", color = GoldCrimsonErr, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                        Text(if (arabic) "إغلاق" else "Close", color = GoldTextSecondary)
                    }
                }
            }
        }
    }

    @Composable
    private fun ApprovalAndSubmitDialog(arabic: Boolean, onDismiss: () -> Unit) {
        val snap = remember { buildComparisonSnapshot() }
        var auditorName by remember { mutableStateOf("") }
        var notes by remember { mutableStateOf("") }
        var approveOfficially by remember { mutableStateOf(true) }
        val submitting by isSubmittingToServer

        AlertDialog(
            onDismissRequest = { if (!submitting) onDismiss() },
            containerColor = GoldCardElevated,
            title = {
                Text(
                    text = if (arabic) "✅ اعتماد الجرد ورفعه للسيرفر" else "✅ Approve & Submit Audit",
                    color = GoldEmeraldOk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (arabic)
                            "ملخص الجرد: مطابق (${snap.matchedRows.size}) • ناقص (${snap.missingServerItems.size}) • زائد (${snap.extraRows.size})\nالوزن المطابق: ${String.format(Locale.US, "%.2f g", snap.matchedTotalWeight)}"
                        else
                            "Summary: Matched (${snap.matchedRows.size}) • Missing (${snap.missingServerItems.size}) • Extra (${snap.extraRows.size})",
                        color = GoldTextPrimary,
                        fontSize = 12.sp
                    )

                    OutlinedTextField(
                        value = auditorName,
                        onValueChange = { auditorName = it },
                        singleLine = true,
                        label = { Text(if (arabic) "اسم المراجع / أمين الصندوق" else "Auditor Name", fontSize = 11.sp) },
                        textStyle = LocalTextStyle.current.copy(color = GoldTextPrimary, fontSize = 12.sp)
                    )

                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text(if (arabic) "ملاحظات الاعتماد" else "Audit Notes", fontSize = 11.sp) },
                        textStyle = LocalTextStyle.current.copy(color = GoldTextPrimary, fontSize = 12.sp)
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = approveOfficially,
                            onCheckedChange = { approveOfficially = it },
                            colors = CheckboxDefaults.colors(checkedColor = GoldEmeraldOk)
                        )
                        Text(
                            text = if (arabic) "اعتماد النتيجة رسمياً وإغلاق دورة الجرد" else "Approve officially",
                            color = GoldSoft,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !submitting,
                    onClick = { submitInventoryAuditToServer(auditorName, notes, approveOfficially) },
                    colors = ButtonDefaults.buttonColors(containerColor = GoldEmeraldOk)
                ) {
                    Text(
                        text = if (submitting) (if (arabic) "جاري الرفع..." else "Sending...")
                        else (if (arabic) "☁️ رفع واعتماد الآن" else "☁️ Submit Now"),
                        color = GoldBgDeep,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(enabled = !submitting, onClick = onDismiss) {
                    Text(if (arabic) "إلغاء" else "Cancel", color = GoldTextSecondary)
                }
            }
        )
    }

    @Composable
    private fun TagDetailDialog(row: FastTagRow, arabic: Boolean, onDismiss: () -> Unit) {
        val srv = row.serverItem
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = GoldCardElevated,
            title = {
                Text(
                    text = srv?.title ?: (if (arabic) "تفاصيل شريحة RFID" else "RFID Tag Details"),
                    color = GoldSoft,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("EPC: ${row.epc}", color = GoldTextPrimary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    if (row.tid.isNotEmpty()) {
                        Text("TID: ${row.tid}", color = GoldTextSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                    Text(
                        text = "${if (arabic) "عدد القراءات:" else "Reads:"} x${row.count} | RSSI: ${row.rssi} dBm",
                        color = GoldCyanAccent,
                        fontSize = 11.sp
                    )
                    HorizontalDivider(color = GoldBorderSubtle, modifier = Modifier.padding(vertical = 4.dp))
                    if (srv != null) {
                        Text(
                            text = if (arabic) "✅ مسجلة ومطابقة في السيرفر" else "✅ Matched on Server",
                            color = GoldEmeraldOk,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        if (srv.karat.isNotEmpty()) Text("${if (arabic) "العيار:" else "Karat:"} ${srv.karat}", color = GoldTextPrimary, fontSize = 12.sp)
                        if (srv.grossWeight > 0) Text("${if (arabic) "الوزن القائم:" else "Weight:"} ${String.format(Locale.US, "%.2f g", srv.grossWeight)}", color = GoldSoft, fontSize = 12.sp)
                        if (srv.serialNumber.isNotEmpty()) Text("${if (arabic) "الرقم التسلسلي:" else "Serial:"} ${srv.serialNumber}", color = GoldTextSecondary, fontSize = 11.sp)
                    } else {
                        Text(
                            text = if (arabic) "⚠️ هذه الشريحة غير مسجلة في كتالوج الفرع" else "⚠️ Not registered in branch catalog",
                            color = GoldCrimsonErr,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismiss) {
                    Text(if (arabic) "إغلاق" else "Close", color = GoldSoft)
                }
            }
        )
    }

    @Composable
    private fun SummaryStatBox(modifier: Modifier, label: String, value: String, color: Color) {
        Surface(
            modifier = modifier,
            shape = RoundedCornerShape(10.dp),
            color = GoldBgDeep,
            border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(vertical = 6.dp)
            ) {
                Text(text = value, color = color, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                Text(text = label, color = GoldTextSecondary, fontSize = 10.sp)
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

    // ═══════════════════════════════════════════════════════════════════════════
    //  نماذج البيانات (Data Models)
    // ═══════════════════════════════════════════════════════════════════════════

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
