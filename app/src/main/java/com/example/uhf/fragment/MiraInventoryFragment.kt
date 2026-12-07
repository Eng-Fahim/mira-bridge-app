package com.example.uhf.fragment

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FactCheck
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.fragment.app.Fragment
import com.example.uhf.R
import com.example.uhf.activity.BaseTabFragmentActivity
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.api.MiraApiClient
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.model.InventoryItem
import com.example.uhf.navigation.NavigationManager
import com.example.uhf.ui.theme.MiraJewelryTheme
import com.example.uhf.ui.theme.MiraTheme
import com.example.uhf.utils.MiraFileLogger
import com.example.uhf.utils.RFIDCodeUtils
import com.example.uhf.utils.SoundManager
import com.rscja.deviceapi.RFIDWithUHFUART
import com.rscja.deviceapi.entity.UHFTAGInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class AuditTagStatus {
    MATCHED,
    UNCATALOGUED,
    MISSING
}

enum class AuditMainTab {
    SCANNED,
    REMAINING
}

enum class AuditScanStatusFilter {
    ALL,
    MATCHED,
    UNCATALOGUED
}

enum class AuditScanMode(val labelAr: String) {
    CONTINUOUS("مستمر (Continuous)"),
    SINGLE("مفرد (Single)")
}

enum class AuditReadMode(val label: String) {
    EPC("EPC"),
    BOTH("BOTH"),
    TID("TID")
}

private enum class AuditSoundEvent {
    MATCHED,
    DUPLICATE,
    UNCATALOGUED
}

data class TagReadDiagnostic(
    val epc: String,
    val rssi: Int,
    val readCount: Int,
    val firstSeen: Long,
    val lastSeen: Long,
    val txPower: Int
)

data class JewelryAuditRow(
    val epc: String,
    val tagCode: String,
    val title: String,
    val karat: String,
    val weight: Double,
    val readCount: Int,
    val rssi: Int,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val txPower: Int,
    val lastSeen: String,
    val status: AuditTagStatus
) {
    fun toDiagnostic(): TagReadDiagnostic = TagReadDiagnostic(
        epc = epc,
        rssi = rssi,
        readCount = readCount,
        firstSeen = firstSeenMs,
        lastSeen = lastSeenMs,
        txPower = txPower
    )
}

data class SavedAuditSessionSummary(
    val sessionCode: String,
    val closedAt: String,
    val branchName: String,
    val matchedCount: Int,
    val expectedCount: Int,
    val uncataloguedCount: Int,
    val missingCount: Int,
    val scannedWeightGrams: Double
)

data class JewelryAuditUiState(
    val entityName: String = "ميرا تكنولوجي للحلول الذكية المتكاملة • MIRA ID™",
    val branchName: String = "الفرع الرئيسي - صنعاء",
    val branchId: Int = 0,
    val catalogSourceLabel: String = "بانتظار السيرفر",
    val sessionCode: String = "",
    val sessionOpenedAt: String = "",
    val isSessionClosed: Boolean = false,
    val closedAt: String? = null,
    val isConnected: Boolean = false,
    val isScanning: Boolean = false,
    val isLoadingCatalog: Boolean = false,
    val isSubmittingAudit: Boolean = false,
    val savedSessionsCount: Int = 0,
    val recentSessions: List<SavedAuditSessionSummary> = emptyList(),
    val powerDbm: Float = 30f,
    val scanMode: AuditScanMode = AuditScanMode.CONTINUOUS,
    val readMode: AuditReadMode = AuditReadMode.EPC,
    val allowDuplicates: Boolean = true,
    val soundEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val activeMainTab: AuditMainTab = AuditMainTab.SCANNED,
    val scanStatusFilter: AuditScanStatusFilter = AuditScanStatusFilter.ALL,
    val searchQuery: String = "",
    val expectedCount: Int = 0,
    val matchedCount: Int = 0,
    val uncataloguedCount: Int = 0,
    val missingCount: Int = 0,
    val matchPct: Int = 0,
    val totalTagReads: Int = 0,
    val scannedWeightGrams: Double = 0.0,
    val expectedWeightGrams: Double = 0.0,
    val readsPerSecond: Int = 0,
    val elapsedSeconds: Long = 0L,
    val messageText: String? = null,
    val isMessageError: Boolean = false,
    val latestScannedRow: JewelryAuditRow? = null,
    val rows: List<JewelryAuditRow> = emptyList(),
    val remainingRows: List<JewelryAuditRow> = emptyList()
)

class MiraInventoryFragment : Fragment() {

    companion object {
        private const val TAG = "MiraAuditStandalone"
        private const val PREFS_NAME = "mira_audit_standalone_v2_prefs"
        private const val KEY_POWER_DBM = "audit_power_dbm"
        private const val KEY_SCAN_MODE = "audit_scan_mode"
        private const val KEY_READ_MODE = "audit_read_mode"
        private const val KEY_ALLOW_DUP = "audit_allow_duplicates"
        private const val KEY_SOUND = "audit_sound_enabled"
        private const val KEY_VIBRATE = "audit_vibration_enabled"
        private const val KEY_SAVED_SESSIONS = "saved_audit_sessions_v1"
        private const val UI_LIST_REFRESH_MS = 90L
        private const val AUDIO_MIN_GAP_MS = 65L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeFormatter = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val fullDateFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val sessionCodeFormatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
    private val fragmentScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val catalogByKey = ConcurrentHashMap<String, InventoryItem>()
    private val catalogCanonicalItems = LinkedHashMap<String, InventoryItem>()
    private val rowsMap = ConcurrentHashMap<String, JewelryAuditRow>()
    private val diagnosticsMap = ConcurrentHashMap<String, TagReadDiagnostic>()
    private val seenInSessionSet = ConcurrentHashMap.newKeySet<String>()

    private val uiState = mutableStateOf(JewelryAuditUiState())

    // ═══════════════════════════════════════════════════════════════════════
    // محرك المسح المستقل بالكامل داخل شاشة الجرد (Chainway C72 Direct UART)
    // ═══════════════════════════════════════════════════════════════════════
    private val isAuditScanning = AtomicBoolean(false)
    private val isHardwareInventoryRunning = AtomicBoolean(false)
    private val listRefreshPending = AtomicBoolean(false)
    private val hardwareLock = Any()

    @Volatile
    private var standaloneUartReader: RFIDWithUHFUART? = null
    private var auditScanExecutor: ExecutorService? = null

    private var sessionStartMs = 0L
    private var elapsedAccumulatedMs = 0L
    private var readsThisSecond = 0
    private var lastListRefreshMs = 0L
    private var lastAudioTriggerMs = 0L
    private var latestRowSnapshot: JewelryAuditRow? = null

    private var apiClient: MiraApiClient? = null
    private var branchesManager: MiraBranchesManager? = null
    private var soundManager: SoundManager? = null

    private var soundPool: SoundPool? = null
    private val soundPoolIds = HashMap<AuditSoundEvent, Int>()
    private var toneGenerator: ToneGenerator? = null

    private val throttledListRunnable = Runnable {
        listRefreshPending.set(false)
        if (!isAdded || activity?.isFinishing == true || view == null) return@Runnable
        lastListRefreshMs = SystemClock.elapsedRealtime()
        refreshListAndStats()
    }

    private val statsTicker = object : Runnable {
        override fun run() {
            if (!isAdded || view == null) return
            if (isAuditScanning.get()) {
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

    private fun postToMainIfAlive(block: () -> Unit) {
        mainHandler.post {
            if (!isAdded || activity?.isFinishing == true || view == null) return@post
            block()
        }
    }

    private fun scheduleListRefresh(immediate: Boolean = false) {
        if (immediate || !isAuditScanning.get()) {
            mainHandler.removeCallbacks(throttledListRunnable)
            listRefreshPending.set(false)
            lastListRefreshMs = SystemClock.elapsedRealtime()
            refreshListAndStats()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastListRefreshMs
        if (elapsed >= UI_LIST_REFRESH_MS) {
            mainHandler.removeCallbacks(throttledListRunnable)
            listRefreshPending.set(false)
            lastListRefreshMs = now
            refreshListAndStats()
        } else if (listRefreshPending.compareAndSet(false, true)) {
            mainHandler.postDelayed(throttledListRunnable, UI_LIST_REFRESH_MS - elapsed)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        ensureActiveSessionInitialized()
        loadSavedReaderSettings()
        loadSavedSessionsFromStorage()
        initAudioEngine()
        bindDependencies()
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MiraJewelryTheme {
                    JewelrySmartAuditScreen(
                        state = uiState.value,
                        onToggleScan = {
                            if (isAuditScanning.get()) stopScanning() else startScanning()
                        },
                        onOpenNewSession = { openNewAuditSession() },
                        onReset = { resetSession() },
                        onRefreshCatalog = { loadCatalog(force = true) },
                        onCloseAndSaveAudit = { closeAndSaveAuditSession() },
                        onPrintReport = { printOfficialAuditReport() },
                        onShareReport = { shareAuditSummary() },
                        onLocateItem = { epc -> openLocatorForEpc(epc) },
                        onMainTabChange = { tab ->
                            uiState.value = uiState.value.copy(activeMainTab = tab)
                            scheduleListRefresh(immediate = true)
                        },
                        onScanStatusFilterChange = { filter ->
                            uiState.value = uiState.value.copy(scanStatusFilter = filter)
                            scheduleListRefresh(immediate = true)
                        },
                        onSearchChange = { query ->
                            uiState.value = uiState.value.copy(searchQuery = query)
                            scheduleListRefresh(immediate = true)
                        },
                        onPowerChange = { dbm ->
                            updateReaderSettings(powerDbm = dbm)
                        },
                        onScanModeChange = { mode ->
                            updateReaderSettings(scanMode = mode)
                        },
                        onReadModeChange = { mode ->
                            updateReaderSettings(readMode = mode)
                        },
                        onDuplicatesChange = { allow ->
                            updateReaderSettings(allowDuplicates = allow)
                        },
                        onSoundChange = { enabled ->
                            updateReaderSettings(soundEnabled = enabled)
                        },
                        onVibrationChange = { enabled ->
                            updateReaderSettings(vibrationEnabled = enabled)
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
        ensureStandaloneHardwareReady(applyFullConfig = true)
        mainHandler.removeCallbacks(statsTicker)
        mainHandler.postDelayed(statsTicker, 1000L)
        if (catalogCanonicalItems.isEmpty() && !uiState.value.isLoadingCatalog) {
            loadCatalog(force = false)
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(statsTicker)
        mainHandler.removeCallbacks(throttledListRunnable)
        listRefreshPending.set(false)
        if (isAuditScanning.get()) stopScanning()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        mainHandler.removeCallbacks(statsTicker)
        mainHandler.removeCallbacks(throttledListRunnable)
        listRefreshPending.set(false)
        stopScanning()
        shutdownAuditExecutor()
        releaseAudioEngine()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        fragmentScope.cancel()
    }

    // ==================== واجهة الاستدعاء من UHFMainActivity ====================

    fun startScanning(): Boolean {
        if (uiState.value.isSessionClosed) {
            uiState.value = uiState.value.copy(
                messageText = "الجلسة الحالية مغلقة ومعتمدة (${uiState.value.sessionCode}) — افتح جلسة جديدة للبدء",
                isMessageError = true
            )
            return false
        }

        if (isAuditScanning.get()) {
            return true
        }

        val hw = ensureStandaloneHardwareReady(applyFullConfig = true)
        if (hw == null) {
            uiState.value = uiState.value.copy(
                isScanning = false,
                isConnected = false,
                messageText = "القارئ غير متصل — تحقق من جهاز Chainway C72",
                isMessageError = true
            )
            return false
        }

        seenInSessionSet.clear()
        lastAudioTriggerMs = 0L
        isAuditScanning.set(true)
        sessionStartMs = SystemClock.elapsedRealtime()
        readsThisSecond = 0

        uiState.value = uiState.value.copy(
            isScanning = true,
            isConnected = true,
            messageText = null,
            isMessageError = false
        )

        ensureAuditExecutor().execute {
            runStandaloneScanEngine(hw)
        }
        return true
    }

    fun stopScanning() {
        val wasActive = isAuditScanning.getAndSet(false) || uiState.value.isScanning
        mainHandler.removeCallbacks(throttledListRunnable)
        listRefreshPending.set(false)
        synchronized(hardwareLock) {
            if (isHardwareInventoryRunning.getAndSet(false)) {
                runCatching { standaloneUartReader?.stopInventory() }
            }
        }
        if (wasActive) {
            postToMainIfAlive {
                applyStoppedState()
                refreshListAndStats()
            }
        } else {
            uiState.value = uiState.value.copy(isScanning = false, readsPerSecond = 0)
        }
    }

    fun isScanning(): Boolean = isAuditScanning.get() || uiState.value.isScanning

    fun getScannedCount(): Int = uiState.value.matchedCount + uiState.value.uncataloguedCount

    // ==================== المحرك المستقل للعتاد وإعدادات قارئ الجرد فقط ====================

    private fun ensureAuditExecutor(): ExecutorService {
        val current = auditScanExecutor
        if (current != null && !current.isShutdown && !current.isTerminated) {
            return current
        }
        return Executors.newSingleThreadExecutor { r ->
            Thread(r, "MiraAudit-IsolatedScanLoop").apply {
                isDaemon = true
                priority = Thread.MAX_PRIORITY
            }
        }.also { auditScanExecutor = it }
    }

    private fun shutdownAuditExecutor() {
        runCatching {
            auditScanExecutor?.shutdownNow()
            auditScanExecutor = null
        }
    }

    private fun ensureStandaloneHardwareReady(applyFullConfig: Boolean): RFIDWithUHFUART? {
        val ctx = context?.applicationContext ?: return null
        synchronized(hardwareLock) {
            var hw = standaloneUartReader
                ?: BaseTabFragmentActivity.getSharedReader()
                ?: (findFieldRecursive(activity as? UHFMainActivity, "mReader") as? RFIDWithUHFUART)
                ?: runCatching { RFIDWithUHFUART.getInstance() }.getOrNull()

            if (hw == null) {
                postToMainIfAlive { uiState.value = uiState.value.copy(isConnected = false) }
                return null
            }

            val alreadyAlive = runCatching {
                val ver = hw.getVersion()
                !ver.isNullOrBlank()
            }.getOrDefault(false)

            if (!alreadyAlive) {
                val initOk = runCatching { hw.init(ctx) }.getOrDefault(false)
                if (!initOk) {
                    postToMainIfAlive { uiState.value = uiState.value.copy(isConnected = false) }
                    return null
                }
                runCatching { BaseTabFragmentActivity.publishSharedReader(hw) }
            }

            standaloneUartReader = hw

            if (applyFullConfig) {
                applyStandaloneSettingsToHardware(hw, restartInventoryIfNeeded = false)
            }

            postToMainIfAlive { uiState.value = uiState.value.copy(isConnected = true) }
            return hw
        }
    }

    private fun applyStandaloneSettingsToHardware(
        hw: RFIDWithUHFUART,
        restartInventoryIfNeeded: Boolean
    ) {
        val st = uiState.value
        val targetPower = st.powerDbm.toInt().coerceIn(5, 30)

        synchronized(hardwareLock) {
            val wasRunning = isHardwareInventoryRunning.get()
            if (restartInventoryIfNeeded && wasRunning) {
                runCatching { hw.stopInventory() }
                isHardwareInventoryRunning.set(false)
            }

            val powerOk = runCatching { hw.setPower(targetPower) }.getOrDefault(false)

            // ضبط Gen2 للقراءة المتواصلة السريعة والتكرار دون إخماد للشريحة
            runCatching {
                val gen2 = hw.getGen2()
                if (gen2 != null) {
                    gen2.querySession = 0
                    gen2.queryTarget = 0
                    gen2.startQ = 4
                    gen2.minQ = 0
                    gen2.maxQ = 15
                    hw.setGen2(gen2)
                }
            }

            if (!isHardwareInventoryRunning.get()) {
                runCatching {
                    when (st.readMode) {
                        AuditReadMode.EPC -> hw.setEPCMode()
                        AuditReadMode.TID, AuditReadMode.BOTH -> hw.setEPCAndTIDMode()
                    }
                }
            }

            MiraFileLogger.log(
                TAG,
                "⚡ Standalone Audit Hardware Config → power=${targetPower}dBm (ok=$powerOk), readMode=${st.readMode.label}, scanMode=${st.scanMode.name}, allowDup=${st.allowDuplicates}"
            )

            if (restartInventoryIfNeeded && wasRunning && isAuditScanning.get() && st.scanMode == AuditScanMode.CONTINUOUS) {
                val restarted = runCatching { hw.startInventoryTag() }.getOrDefault(false)
                isHardwareInventoryRunning.set(restarted)
            }
        }
    }

    private fun runStandaloneScanEngine(hw: RFIDWithUHFUART) {
        var lastAppliedScanMode = uiState.value.scanMode

        try {
            if (lastAppliedScanMode == AuditScanMode.CONTINUOUS) {
                val started = synchronized(hardwareLock) {
                    runCatching { hw.stopInventory() }
                    val ok = runCatching { hw.startInventoryTag() }.getOrDefault(false)
                    isHardwareInventoryRunning.set(ok)
                    ok
                }
                if (!started) {
                    isAuditScanning.set(false)
                    postToMainIfAlive {
                        applyStoppedState()
                        uiState.value = uiState.value.copy(
                            messageText = "تعذر بدء الجرد المستمر على قارئ Chainway C72",
                            isMessageError = true
                        )
                    }
                    return
                }
            }

            while (isAuditScanning.get() && !Thread.currentThread().isInterrupted) {
                val currentScanMode = uiState.value.scanMode

                if (currentScanMode != lastAppliedScanMode) {
                    synchronized(hardwareLock) {
                        if (isHardwareInventoryRunning.getAndSet(false)) {
                            runCatching { hw.stopInventory() }
                        }
                        if (currentScanMode == AuditScanMode.CONTINUOUS && isAuditScanning.get()) {
                            val ok = runCatching { hw.startInventoryTag() }.getOrDefault(false)
                            isHardwareInventoryRunning.set(ok)
                        }
                    }
                    lastAppliedScanMode = currentScanMode
                }

                if (currentScanMode == AuditScanMode.SINGLE) {
                    val singleTag = synchronized(hardwareLock) {
                        runCatching { hw.inventorySingleTag() }.getOrNull()
                    }
                    if (singleTag != null && !singleTag.epc.isNullOrBlank()) {
                        dispatchRawTagFromHardware(singleTag)
                        stopScanning()
                        break
                    }
                    Thread.sleep(20L)
                } else {
                    var readAny = false
                    while (isAuditScanning.get() && uiState.value.scanMode == AuditScanMode.CONTINUOUS) {
                        val tag = runCatching { hw.readTagFromBuffer() }.getOrNull() ?: break
                        readAny = true
                        dispatchRawTagFromHardware(tag)
                    }
                    if (!readAny) {
                        Thread.sleep(3L)
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            MiraFileLogger.logError(TAG, "Standalone scan loop error", e)
            isAuditScanning.set(false)
            postToMainIfAlive {
                applyStoppedState()
                uiState.value = uiState.value.copy(
                    messageText = e.message ?: "خطأ أثناء القراءة",
                    isMessageError = true
                )
            }
        } finally {
            synchronized(hardwareLock) {
                if (isHardwareInventoryRunning.getAndSet(false)) {
                    runCatching { hw.stopInventory() }
                }
            }
        }
    }

    private fun parseHardwareRssi(rawRssi: String?): Int {
        if (rawRssi.isNullOrBlank()) return Int.MIN_VALUE
        val cleaned = rawRssi
            .replace("dBm", "", ignoreCase = true)
            .replace("dB", "", ignoreCase = true)
            .replace(",", ".")
            .trim()
        val numStr = Regex("-?\\d+(?:\\.\\d+)?").find(cleaned)?.value ?: return Int.MIN_VALUE
        val parsedDouble = numStr.toDoubleOrNull() ?: return Int.MIN_VALUE
        val rounded = Math.round(parsedDouble).toInt()
        return if (rounded > 0) -rounded else rounded
    }

    private fun dispatchRawTagFromHardware(tag: UHFTAGInfo) {
        if (!isAuditScanning.get() || uiState.value.isSessionClosed) return

        val rawEpc = tag.epc?.trim().orEmpty()
        val rawTid = runCatching { tag.tid?.trim().orEmpty() }.getOrDefault("")
        val primaryRaw = when (uiState.value.readMode) {
            AuditReadMode.TID -> rawTid.ifEmpty { rawEpc }
            AuditReadMode.EPC, AuditReadMode.BOTH -> rawEpc.ifEmpty { rawTid }
        }
        if (primaryRaw.isEmpty()) return

        val rssi = parseHardwareRssi(tag.rssi)
        val normalizedPrimary = normalizeTagIdentifier(primaryRaw)
        val lookupKeys = buildLookupKeys(rawEpc, rawTid, normalizedPrimary)
        val matchedCatalog = findCatalogMatch(lookupKeys)

        val canonicalId = matchedCatalog?.epc?.takeIf { it.isNotBlank() }
            ?: normalizedPrimary.ifEmpty { primaryRaw.uppercase(Locale.US) }
        if (canonicalId.isEmpty()) return

        val allowDup = uiState.value.allowDuplicates
        val isFirstScanInSession = seenInSessionSet.add(canonicalId)
        if (!allowDup && !isFirstScanInSession) {
            return
        }

        val displayCode = if (rawTid.isNotEmpty() && uiState.value.readMode != AuditReadMode.EPC) {
            "${normalizedPrimary.ifEmpty { rawEpc.uppercase(Locale.US) }} • TID:${rawTid.uppercase(Locale.US)}"
        } else {
            normalizedPrimary.ifEmpty { primaryRaw.uppercase(Locale.US) }
        }

        postToMainIfAlive {
            if (isAuditScanning.get() && !uiState.value.isSessionClosed) {
                handleTagRead(
                    canonicalId = canonicalId,
                    displayTagCode = displayCode,
                    matchedCatalog = matchedCatalog,
                    rssi = rssi,
                    isRepeatRead = !isFirstScanInSession
                )
            }
        }
    }

    // ==================== إدارة جلسات الجرد والطباعة الرسمية ====================

    private fun notifyDashboardRefresh() {
        val ctx = context ?: return
        val pkg = ctx.packageName
        ctx.sendBroadcast(Intent("com.example.uhf.REFRESH_INVENTORY").setPackage(pkg))
        ctx.sendBroadcast(Intent("com.example.uhf.REFRESH_DASHBOARD").setPackage(pkg))
    }

    private fun ensureActiveSessionInitialized() {
        val requestedCode = arguments?.getString("session_code")?.trim().orEmpty()
        if (requestedCode.isNotEmpty() && uiState.value.sessionCode != requestedCode) {
            val raw = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ?.getString(KEY_SAVED_SESSIONS, "[]") ?: "[]"
            val arr = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optString("session_code") == requestedCode) {
                    rowsMap.clear()
                    diagnosticsMap.clear()
                    seenInSessionSet.clear()
                    val itemsArr = obj.optJSONArray("items") ?: JSONArray()
                    for (j in 0 until itemsArr.length()) {
                        val itObj = itemsArr.optJSONObject(j) ?: continue
                        val epc = itObj.optString("epc").trim()
                        if (epc.isEmpty()) continue
                        val st = runCatching {
                            AuditTagStatus.valueOf(itObj.optString("status", "MATCHED"))
                        }.getOrDefault(AuditTagStatus.MATCHED)
                        val rssiVal = itObj.optInt("rssi", Int.MIN_VALUE)
                        val firstMs = itObj.optLong("first_seen_ms", 0L)
                        val lastMs = itObj.optLong("last_seen_ms", 0L)
                        val txPwr = itObj.optInt("tx_power", uiState.value.powerDbm.toInt())
                        val row = JewelryAuditRow(
                            epc = epc,
                            tagCode = itObj.optString("tag_code", epc),
                            title = itObj.optString("title", "قطعة مجوهرات"),
                            karat = itObj.optString("karat", "—"),
                            weight = itObj.optDouble("weight_grams", 0.0),
                            readCount = itObj.optInt("read_count", 1),
                            rssi = rssiVal,
                            firstSeenMs = firstMs,
                            lastSeenMs = lastMs,
                            txPower = txPwr,
                            lastSeen = itObj.optString("last_seen", ""),
                            status = st
                        )
                        rowsMap[epc] = row
                        if (st != AuditTagStatus.MISSING) {
                            diagnosticsMap[epc] = row.toDiagnostic()
                            seenInSessionSet.add(epc)
                        }
                    }
                    latestRowSnapshot = rowsMap.values
                        .filter { it.status != AuditTagStatus.MISSING }
                        .maxByOrNull { it.lastSeenMs }
                    uiState.value = uiState.value.copy(
                        sessionCode = requestedCode,
                        sessionOpenedAt = obj.optString("opened_at", ""),
                        isSessionClosed = obj.optString("status") == "CLOSED",
                        closedAt = obj.optString("closed_at", "").takeIf { it.isNotBlank() },
                        latestScannedRow = latestRowSnapshot,
                        messageText = "تم تحميل الجلسة ($requestedCode)",
                        isMessageError = false
                    )
                    refreshListAndStats()
                    return
                }
            }
        }

        if (uiState.value.sessionCode.isBlank()) {
            val now = Date()
            uiState.value = uiState.value.copy(
                sessionCode = "AUD-${sessionCodeFormatter.format(now)}",
                sessionOpenedAt = fullDateFormatter.format(now),
                isSessionClosed = false,
                closedAt = null
            )
        }
    }

    private fun openNewAuditSession() {
        if (isAuditScanning.get()) stopScanning()
        val now = Date()
        val newCode = "AUD-${sessionCodeFormatter.format(now)}"
        val openedStr = fullDateFormatter.format(now)
        elapsedAccumulatedMs = 0L
        sessionStartMs = 0L
        readsThisSecond = 0
        lastAudioTriggerMs = 0L
        latestRowSnapshot = null
        seenInSessionSet.clear()
        diagnosticsMap.clear()
        rebuildMissingRows()
        uiState.value = uiState.value.copy(
            sessionCode = newCode,
            sessionOpenedAt = openedStr,
            isSessionClosed = false,
            closedAt = null,
            elapsedSeconds = 0L,
            readsPerSecond = 0,
            latestScannedRow = null,
            messageText = "تم فتح جلسة جرد جديدة ($newCode)",
            isMessageError = false
        )
        refreshListAndStats()
    }

    private fun loadSavedSessionsFromStorage() {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SAVED_SESSIONS, "[]") ?: "[]"
        val summaries = ArrayList<SavedAuditSessionSummary>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val sum = obj.optJSONObject("summary") ?: JSONObject()
                summaries.add(
                    SavedAuditSessionSummary(
                        sessionCode = obj.optString("session_code", "AUD"),
                        closedAt = obj.optString("closed_at", obj.optString("audited_at", "")),
                        branchName = obj.optString("branch_name", ""),
                        matchedCount = sum.optInt("matched_count", 0),
                        expectedCount = sum.optInt("expected_count", 0),
                        uncataloguedCount = sum.optInt("uncatalogued_count", 0),
                        missingCount = sum.optInt("missing_count", 0),
                        scannedWeightGrams = sum.optDouble("scanned_weight_grams", 0.0)
                    )
                )
            }
        }
        uiState.value = uiState.value.copy(
            savedSessionsCount = summaries.size,
            recentSessions = summaries.take(10)
        )
    }

    private fun persistSessionToStorage(payload: JSONObject) {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existingArr = runCatching {
            JSONArray(prefs.getString(KEY_SAVED_SESSIONS, "[]") ?: "[]")
        }.getOrDefault(JSONArray())

        val newList = JSONArray()
        newList.put(payload)
        for (i in 0 until existingArr.length()) {
            if (newList.length() >= 30) break
            val itemObj = existingArr.optJSONObject(i) ?: continue
            if (itemObj.optString("session_code") != payload.optString("session_code")) {
                newList.put(itemObj)
            }
        }
        prefs.edit().putString(KEY_SAVED_SESSIONS, newList.toString()).apply()
        loadSavedSessionsFromStorage()
    }

    private fun buildAuditPayload(closedTimestamp: String): JSONObject {
        val st = uiState.value
        val matchedArr = JSONArray()
        val uncataloguedArr = JSONArray()
        val missingArr = JSONArray()
        val allItemsArr = JSONArray()
        val diagnosticsArr = JSONArray()

        for (row in rowsMap.values) {
            val obj = JSONObject().apply {
                put("epc", row.epc)
                put("tag_code", row.tagCode)
                put("title", row.title)
                put("karat", row.karat)
                put("weight_grams", row.weight)
                put("read_count", row.readCount)
                put("rssi", if (row.rssi == Int.MIN_VALUE) JSONObject.NULL else row.rssi)
                put("first_seen_ms", row.firstSeenMs)
                put("last_seen_ms", row.lastSeenMs)
                put("tx_power", row.txPower)
                put("last_seen", row.lastSeen)
                put("status", row.status.name)
            }
            allItemsArr.put(obj)
            when (row.status) {
                AuditTagStatus.MATCHED -> matchedArr.put(obj)
                AuditTagStatus.UNCATALOGUED -> uncataloguedArr.put(obj)
                AuditTagStatus.MISSING -> missingArr.put(obj)
            }
        }

        for (diag in diagnosticsMap.values) {
            diagnosticsArr.put(JSONObject().apply {
                put("epc", diag.epc)
                put("rssi", if (diag.rssi == Int.MIN_VALUE) JSONObject.NULL else diag.rssi)
                put("readCount", diag.readCount)
                put("firstSeen", diag.firstSeen)
                put("lastSeen", diag.lastSeen)
                put("txPower", diag.txPower)
            })
        }

        val summary = JSONObject().apply {
            put("expected_count", st.expectedCount)
            put("matched_count", st.matchedCount)
            put("uncatalogued_count", st.uncataloguedCount)
            put("missing_count", st.missingCount)
            put("unique_epc_count", st.matchedCount + st.uncataloguedCount)
            put("total_tag_reads", st.totalTagReads)
            put("scanned_weight_grams", st.scannedWeightGrams)
            put("expected_weight_grams", st.expectedWeightGrams)
            put("elapsed_seconds", st.elapsedSeconds)
            put("tx_power_dbm", st.powerDbm.toInt())
        }

        return JSONObject().apply {
            put("entity_name", st.entityName)
            put("session_code", st.sessionCode)
            put("opened_at", st.sessionOpenedAt)
            put("closed_at", closedTimestamp)
            put("audited_at", closedTimestamp)
            put("status", "CLOSED")
            put("branch_id", st.branchId)
            put("branch_name", st.branchName)
            put("summary", summary)
            put("diagnostics", diagnosticsArr)
            put("items", allItemsArr)
            put("matched_items", matchedArr)
            put("uncatalogued_items", uncataloguedArr)
            put("missing_items", missingArr)
        }
    }

    private fun closeAndSaveAuditSession() {
        if (isAuditScanning.get()) stopScanning()
        if (uiState.value.isSubmittingAudit) return

        val closedAtStr = fullDateFormatter.format(Date())
        val payload = buildAuditPayload(closedAtStr)
        persistSessionToStorage(payload)
        notifyDashboardRefresh()

        uiState.value = uiState.value.copy(
            isSessionClosed = true,
            closedAt = closedAtStr,
            isSubmittingAudit = true,
            messageText = null,
            isMessageError = false
        )

        fragmentScope.launch(Dispatchers.IO) {
            var serverSent = false
            var serverMsg: String? = null
            val api = apiClient
            if (api != null) {
                runCatching {
                    val resp = api.submitInventoryAuditReport(payload)
                    if (resp != null) {
                        serverSent = resp.isSuccess
                        serverMsg = resp.message?.takeIf { it.isNotBlank() } ?: resp.error
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (!isAdded || view == null) return@withContext
                if (serverSent) {
                    notifyDashboardRefresh()
                }
                val code = uiState.value.sessionCode
                uiState.value = uiState.value.copy(
                    isSubmittingAudit = false,
                    messageText = if (serverSent) {
                        serverMsg ?: "تم إغلاق وحفظ الجلسة ($code) وإرسالها للسيرفر ($closedAtStr)"
                    } else {
                        "تم إغلاق وحفظ الجلسة ($code) محلياً ($closedAtStr)"
                    },
                    isMessageError = false
                )
            }
        }
    }

    private fun buildFormattedAuditReportText(): String {
        val st = uiState.value
        val diffWeight = st.scannedWeightGrams - st.expectedWeightGrams
        val allRows = rowsMap.values.sortedWith(
            compareBy<JewelryAuditRow> {
                when (it.status) {
                    AuditTagStatus.UNCATALOGUED -> 0
                    AuditTagStatus.MISSING -> 1
                    AuditTagStatus.MATCHED -> 2
                }
            }.thenBy { it.title }
        )

        return buildString {
            appendLine("==========================================")
            appendLine(st.entityName)
            appendLine("تقرير جرد الذهب والقطع الرسمي")
            appendLine("==========================================")
            appendLine("الجهة / الفرع : ${st.branchName}")
            appendLine("رقم الجلسة    : ${st.sessionCode}")
            appendLine("حالة الجلسة   : ${if (st.isSessionClosed) "مغلقة ومعتمدة" else "مفتوحة"}")
            appendLine("وقت الفتح     : ${st.sessionOpenedAt}")
            if (!st.closedAt.isNullOrBlank()) {
                appendLine("وقت الإغلاق   : ${st.closedAt}")
            }
            appendLine("------------------------------------------")
            appendLine("ملخص الجرد:")
            appendLine("• إجمالي القطع المتوقعة : ${st.expectedCount} (${String.format(Locale.US, "%.2f", st.expectedWeightGrams)}g)")
            appendLine("• القطع المطابقة        : ${st.matchedCount} (${String.format(Locale.US, "%.2f", st.scannedWeightGrams)}g)")
            appendLine("• قطع غير مسجلة        : ${st.uncataloguedCount}")
            appendLine("• قطع مفقودة           : ${st.missingCount}")
            appendLine("• الشرائح الفريدة       : ${st.matchedCount + st.uncataloguedCount} | أحداث القراءة: ${st.totalTagReads} (${st.elapsedSeconds}s)")
            appendLine("• فرق الوزن             : ${String.format(Locale.US, "%+.2f", diffWeight)}g")
            appendLine("------------------------------------------")
            appendLine("تفاصيل القطع (${allRows.size}):")
            allRows.forEachIndexed { idx, row ->
                val statusLabel = when (row.status) {
                    AuditTagStatus.MATCHED -> "مطابق"
                    AuditTagStatus.UNCATALOGUED -> "غير مسجل"
                    AuditTagStatus.MISSING -> "مفقود"
                }
                val rssiText = if (row.rssi == Int.MIN_VALUE) "N/A" else "${row.rssi} dBm"
                appendLine(
                    "${idx + 1}. [${statusLabel}] ${row.title} | عيار ${row.karat} | ${String.format(Locale.US, "%.2fg", row.weight)} | قراءات: ${row.readCount} | RSSI: $rssiText | TX: ${row.txPower}dBm"
                )
                appendLine("   EPC: ${row.epc}")
            }
            appendLine("==========================================")
            appendLine("التوقيع / الاعتماد: ______________________")
        }.trim()
    }

    private fun printOfficialAuditReport() {
        val act = activity
        if (!isAdded || act == null || act.isFinishing) {
            shareAuditSummary()
            return
        }
        val printManager = act.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            shareAuditSummary()
            return
        }

        val reportContent = buildFormattedAuditReportText()
        val jobName = "${uiState.value.entityName} - ${uiState.value.sessionCode}"

        runCatching {
            val adapter = object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes?,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback,
                    extras: Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback.onLayoutCancelled()
                        return
                    }
                    val info = PrintDocumentInfo.Builder("audit_${uiState.value.sessionCode}.pdf")
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN)
                        .build()
                    callback.onLayoutFinished(info, newAttributes != oldAttributes)
                }

                override fun onWrite(
                    pages: Array<out PageRange>?,
                    destination: ParcelFileDescriptor?,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback
                ) {
                    if (cancellationSignal?.isCanceled == true || destination == null) {
                        callback.onWriteCancelled()
                        return
                    }
                    try {
                        FileOutputStream(destination.fileDescriptor).use { out ->
                            out.write(reportContent.toByteArray(Charsets.UTF_8))
                            out.flush()
                        }
                        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: IOException) {
                        callback.onWriteFailed(e.message)
                    }
                }
            }
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
        }.onFailure {
            shareAuditSummary()
        }
    }

    private fun shareAuditSummary() {
        if (!isAdded) return
        val text = buildFormattedAuditReportText()
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "تقرير جرد • ${uiState.value.branchName} • ${uiState.value.sessionCode}")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(intent, "طباعة / مشاركة تقرير الجرد"))
        }.onFailure {
            uiState.value = uiState.value.copy(
                messageText = "تعذر فتح مشاركة التقرير",
                isMessageError = true
            )
        }
    }

    private fun copyTextToClipboard(label: String, value: String) {
        val ctx = context ?: return
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, value))
            uiState.value = uiState.value.copy(
                messageText = "تم نسخ الرمز: $value",
                isMessageError = false
            )
        }
    }

    private fun openLocatorForEpc(epc: String) {
        if (!isAdded || epc.isBlank()) return
        if (isAuditScanning.get()) stopScanning()
        val act = activity as? UHFMainActivity ?: return
        val args = Bundle().apply {
            putString("target_epc", epc)
            putString("epc", epc)
        }
        context?.getSharedPreferences("radar_prefs", Context.MODE_PRIVATE)?.edit()?.apply {
            putString("last_target_epc", epc)
            apply()
        }
        runCatching {
            val fragment = act.navigationManager?.createFragmentByTag(NavigationManager.TAG_RADAR)
                ?: MiraUHFRadarLocationFragment()
            fragment.arguments = args
            act.loadFragmentDirectly(fragment, NavigationManager.TAG_RADAR)
        }
    }

    // ==================== إعدادات قارئ الجرد المعزولة والصوت والاهتزاز ====================

    private fun loadSavedReaderSettings() {
        val ctx = context ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val power = prefs.getFloat(KEY_POWER_DBM, 30f).coerceIn(5f, 30f)
        val scanModeName = prefs.getString(KEY_SCAN_MODE, AuditScanMode.CONTINUOUS.name)
        val readModeName = prefs.getString(KEY_READ_MODE, AuditReadMode.EPC.name)
        val allowDup = prefs.getBoolean(KEY_ALLOW_DUP, true)
        val sound = prefs.getBoolean(KEY_SOUND, true)
        val vibrate = prefs.getBoolean(KEY_VIBRATE, true)

        val scanMode = runCatching { AuditScanMode.valueOf(scanModeName ?: "") }
            .getOrDefault(AuditScanMode.CONTINUOUS)
        val readMode = runCatching { AuditReadMode.valueOf(readModeName ?: "") }
            .getOrDefault(AuditReadMode.EPC)

        uiState.value = uiState.value.copy(
            powerDbm = power,
            scanMode = scanMode,
            readMode = readMode,
            allowDuplicates = allowDup,
            soundEnabled = sound,
            vibrationEnabled = vibrate
        )
    }

    private fun updateReaderSettings(
        powerDbm: Float = uiState.value.powerDbm,
        scanMode: AuditScanMode = uiState.value.scanMode,
        readMode: AuditReadMode = uiState.value.readMode,
        allowDuplicates: Boolean = uiState.value.allowDuplicates,
        soundEnabled: Boolean = uiState.value.soundEnabled,
        vibrationEnabled: Boolean = uiState.value.vibrationEnabled
    ) {
        val prevPower = uiState.value.powerDbm.toInt()
        val prevReadMode = uiState.value.readMode
        val safePower = powerDbm.coerceIn(5f, 30f)

        uiState.value = uiState.value.copy(
            powerDbm = safePower,
            scanMode = scanMode,
            readMode = readMode,
            allowDuplicates = allowDuplicates,
            soundEnabled = soundEnabled,
            vibrationEnabled = vibrationEnabled
        )

        context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.apply {
            putFloat(KEY_POWER_DBM, safePower)
            putString(KEY_SCAN_MODE, scanMode.name)
            putString(KEY_READ_MODE, readMode.name)
            putBoolean(KEY_ALLOW_DUP, allowDuplicates)
            putBoolean(KEY_SOUND, soundEnabled)
            putBoolean(KEY_VIBRATE, vibrationEnabled)
            apply()
        }

        val hw = ensureStandaloneHardwareReady(applyFullConfig = false) ?: return
        val hardwareParamChanged = (prevPower != safePower.toInt()) || (prevReadMode != readMode)
        val needsRestart = isAuditScanning.get() && hardwareParamChanged
        applyStandaloneSettingsToHardware(hw, restartInventoryIfNeeded = needsRestart)
    }

    private fun initAudioEngine() {
        val ctx = context ?: return
        runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            soundPool = SoundPool.Builder()
                .setMaxStreams(8)
                .setAudioAttributes(attrs)
                .build()

            val resMap = mapOf(
                AuditSoundEvent.MATCHED to listOf("beep_ok", "scan_success", "beep_success", "success"),
                AuditSoundEvent.DUPLICATE to listOf("beep_dup", "beep_repeat", "duplicate", "tick"),
                AuditSoundEvent.UNCATALOGUED to listOf("beep_error", "beep_fail", "error", "alert")
            )
            for ((event, candidates) in resMap) {
                val resId = candidates.firstNotNullOfOrNull { name ->
                    val id = ctx.resources.getIdentifier(name, "raw", ctx.packageName)
                    if (id != 0) id else null
                }
                if (resId != null) {
                    soundPoolIds[event] = soundPool?.load(ctx, resId, 1) ?: 0
                }
            }
        }
        runCatching {
            toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 95)
        }
    }

    private fun releaseAudioEngine() {
        runCatching {
            soundPool?.release()
            soundPool = null
            soundPoolIds.clear()
        }
        runCatching {
            toneGenerator?.release()
            toneGenerator = null
        }
    }

    private fun triggerFeedback(event: AuditSoundEvent) {
        val now = SystemClock.elapsedRealtime()
        if ((now - lastAudioTriggerMs) < AUDIO_MIN_GAP_MS) {
            return
        }
        lastAudioTriggerMs = now

        val st = uiState.value
        if (st.soundEnabled) {
            playProfessionalSound(event)
        }
        if (st.vibrationEnabled) {
            vibrateOnRead(event)
        }
    }

    private fun playProfessionalSound(event: AuditSoundEvent) {
        val sampleId = soundPoolIds[event] ?: 0
        if (sampleId > 0 && soundPool != null) {
            runCatching {
                val rate = when (event) {
                    AuditSoundEvent.MATCHED -> 1.15f
                    AuditSoundEvent.DUPLICATE -> 1.32f
                    AuditSoundEvent.UNCATALOGUED -> 0.85f
                }
                soundPool?.play(sampleId, 1.0f, 1.0f, 1, 0, rate)
                return
            }
        }

        runCatching {
            val tg = toneGenerator
            if (tg != null) {
                when (event) {
                    AuditSoundEvent.MATCHED -> tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 55)
                    AuditSoundEvent.DUPLICATE -> tg.startTone(ToneGenerator.TONE_PROP_BEEP, 30)
                    AuditSoundEvent.UNCATALOGUED -> tg.startTone(ToneGenerator.TONE_SUP_ERROR, 130)
                }
                return
            }
        }

        runCatching {
            val snd = soundManager ?: return
            val feedbackValue = when (event) {
                AuditSoundEvent.MATCHED -> SoundManager.FeedbackType.KNOWN_ITEM
                AuditSoundEvent.DUPLICATE -> SoundManager.FeedbackType.values().firstOrNull {
                    it.name.contains("DUP", ignoreCase = true) || it.name.contains("REPEAT", ignoreCase = true)
                } ?: SoundManager.FeedbackType.KNOWN_ITEM
                AuditSoundEvent.UNCATALOGUED -> SoundManager.FeedbackType.values().firstOrNull {
                    it.name.contains("UNKNOWN", ignoreCase = true) ||
                        it.name.contains("ALERT", ignoreCase = true) ||
                        it.name.contains("ERROR", ignoreCase = true)
                } ?: SoundManager.FeedbackType.KNOWN_ITEM
            }
            snd.playBeep(feedbackValue)
        }
    }

    private fun vibrateOnRead(event: AuditSoundEvent) {
        val ctx = context ?: return
        runCatching {
            val pattern = when (event) {
                AuditSoundEvent.MATCHED -> longArrayOf(0L, 35L)
                AuditSoundEvent.DUPLICATE -> longArrayOf(0L, 15L)
                AuditSoundEvent.UNCATALOGUED -> longArrayOf(0L, 60L, 35L, 60L)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(pattern, -1)
                }
            }
        }
    }

    // ==================== المطابقة الموحدة للرموز (EPC + TID + TAG/SERIAL/CODE) ====================

    private fun normalizeTagIdentifier(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val mapped = runCatching {
            RFIDCodeUtils.normalizeCodeToEpc(trimmed, emptyMap())
        }.getOrDefault(trimmed)
        val strippedPrefix = mapped.removePrefix("EAN13:").removePrefix("ean13:").trim()
        val normalized = runCatching {
            InventoryItem.normalizeEpc(strippedPrefix)
        }.getOrDefault(strippedPrefix.uppercase(Locale.US))
        return normalized.ifEmpty { trimmed.uppercase(Locale.US) }
    }

    private fun buildLookupKeys(vararg rawCodes: String): Set<String> {
        val keys = LinkedHashSet<String>()
        for (raw in rawCodes) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val upper = trimmed.uppercase(Locale.US)
            keys.add(upper)

            val noPrefix = upper.removePrefix("EAN13:").trim()
            if (noPrefix.isNotEmpty()) keys.add(noPrefix)

            val hexOnly = noPrefix.replace(Regex("[^0-9A-F]"), "")
            if (hexOnly.isNotEmpty()) {
                keys.add(hexOnly)
                val trimmedLeadingZeros = hexOnly.trimStart('0')
                if (trimmedLeadingZeros.isNotEmpty()) keys.add(trimmedLeadingZeros)
            }

            val norm = normalizeTagIdentifier(trimmed)
            if (norm.isNotEmpty()) {
                keys.add(norm)
                val normHex = norm.replace(Regex("[^0-9A-F]"), "")
                if (normHex.isNotEmpty()) keys.add(normHex)
            }
        }
        return keys
    }

    private fun findCatalogMatch(lookupKeys: Set<String>): InventoryItem? {
        for (k in lookupKeys) {
            catalogByKey[k]?.let { return it }
        }
        return null
    }

    // ==================== العمليات الداخلية ====================

    private fun findFieldRecursive(target: Any?, fieldName: String): Any? {
        var cls: Class<*>? = target?.javaClass
        while (cls != null && cls != Any::class.java) {
            val currentClass = cls
            val field = runCatching { currentClass.getDeclaredField(fieldName) }.getOrNull()
            if (field != null) {
                return runCatching {
                    field.isAccessible = true
                    field.get(target)
                }.getOrNull()
            }
            cls = currentClass.superclass
        }
        return null
    }

    private fun bindDependencies() {
        val ctx = context ?: return
        apiClient = runCatching { MiraApiClient.getInstance(ctx) }.getOrNull()

        val act = activity as? UHFMainActivity
        if (act != null) {
            (findFieldRecursive(act, "branchesManager") as? MiraBranchesManager)?.let {
                branchesManager = it
            }
            (findFieldRecursive(act, "soundManager") as? SoundManager)?.let {
                soundManager = it
            }
        }
        if (branchesManager == null) {
            branchesManager = runCatching { MiraBranchesManager.getInstance(ctx) }.getOrNull()
        }

        val argBranchId = arguments?.getInt("branch_id", 0) ?: 0
        val bId = if (argBranchId > 0) {
            argBranchId
        } else {
            runCatching { branchesManager?.activeBranchId }.getOrNull() ?: uiState.value.branchId
        }
        val bName = runCatching { branchesManager?.activeBranchName }.getOrNull()
            ?.takeIf { !it.isNullOrBlank() }
            ?: if (bId > 0) "الفرع #$bId" else "الفرع الرئيسي - صنعاء"

        uiState.value = uiState.value.copy(
            branchId = bId,
            branchName = bName
        )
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

    private fun handleTagRead(
        canonicalId: String,
        displayTagCode: String,
        matchedCatalog: InventoryItem?,
        rssi: Int,
        isRepeatRead: Boolean
    ) {
        readsThisSecond++
        val epochNow = System.currentTimeMillis()
        val nowStr = timeFormatter.format(Date(epochNow))
        val currentTxPower = uiState.value.powerDbm.toInt()
        val existing = rowsMap[canonicalId]

        val activeRow: JewelryAuditRow = if (existing != null) {
            val wasMissing = existing.status == AuditTagStatus.MISSING
            val becameMatched = wasMissing && matchedCatalog != null
            val resolvedTitle = matchedCatalog?.title?.ifBlank { existing.title } ?: existing.title
            val resolvedKarat = matchedCatalog?.karat?.ifBlank { existing.karat } ?: existing.karat
            val resolvedWeight = if ((matchedCatalog?.weight ?: 0.0) > 0.0) matchedCatalog!!.weight else existing.weight
            val resolvedTag = if (existing.tagCode.isBlank() || existing.tagCode == existing.epc) {
                displayTagCode
            } else {
                existing.tagCode
            }
            val firstSeen = if (wasMissing || existing.firstSeenMs == 0L) epochNow else existing.firstSeenMs

            val updatedRow = existing.copy(
                tagCode = resolvedTag,
                title = resolvedTitle,
                karat = resolvedKarat,
                weight = resolvedWeight,
                readCount = existing.readCount + 1,
                rssi = rssi,
                firstSeenMs = firstSeen,
                lastSeenMs = epochNow,
                txPower = currentTxPower,
                lastSeen = nowStr,
                status = if (becameMatched) AuditTagStatus.MATCHED else existing.status
            )
            rowsMap[canonicalId] = updatedRow
            diagnosticsMap[canonicalId] = updatedRow.toDiagnostic()

            when {
                becameMatched -> triggerFeedback(AuditSoundEvent.MATCHED)
                isRepeatRead && uiState.value.allowDuplicates -> triggerFeedback(AuditSoundEvent.DUPLICATE)
                existing.status == AuditTagStatus.MATCHED -> triggerFeedback(AuditSoundEvent.MATCHED)
                else -> triggerFeedback(AuditSoundEvent.UNCATALOGUED)
            }
            updatedRow
        } else if (matchedCatalog != null) {
            val newRow = JewelryAuditRow(
                epc = canonicalId,
                tagCode = displayTagCode,
                title = matchedCatalog.title.ifBlank { "قطعة مجوهرات" },
                karat = matchedCatalog.karat.ifBlank { "—" },
                weight = matchedCatalog.weight,
                readCount = 1,
                rssi = rssi,
                firstSeenMs = epochNow,
                lastSeenMs = epochNow,
                txPower = currentTxPower,
                lastSeen = nowStr,
                status = AuditTagStatus.MATCHED
            )
            rowsMap[canonicalId] = newRow
            diagnosticsMap[canonicalId] = newRow.toDiagnostic()
            triggerFeedback(AuditSoundEvent.MATCHED)
            newRow
        } else {
            val newRow = JewelryAuditRow(
                epc = canonicalId,
                tagCode = displayTagCode,
                title = "غير مسجل في السيرفر",
                karat = "—",
                weight = 0.0,
                readCount = 1,
                rssi = rssi,
                firstSeenMs = epochNow,
                lastSeenMs = epochNow,
                txPower = currentTxPower,
                lastSeen = nowStr,
                status = AuditTagStatus.UNCATALOGUED
            )
            rowsMap[canonicalId] = newRow
            diagnosticsMap[canonicalId] = newRow.toDiagnostic()
            triggerFeedback(AuditSoundEvent.UNCATALOGUED)
            newRow
        }

        latestRowSnapshot = activeRow
        uiState.value = uiState.value.copy(latestScannedRow = activeRow)
        scheduleListRefresh(immediate = false)
    }

    private fun resetSession() {
        if (isAuditScanning.get()) stopScanning()
        elapsedAccumulatedMs = 0L
        sessionStartMs = 0L
        readsThisSecond = 0
        lastAudioTriggerMs = 0L
        latestRowSnapshot = null
        seenInSessionSet.clear()
        diagnosticsMap.clear()
        rebuildMissingRows()
        uiState.value = uiState.value.copy(
            isSessionClosed = false,
            closedAt = null,
            elapsedSeconds = 0L,
            readsPerSecond = 0,
            latestScannedRow = null,
            messageText = "تم تصفير قراءات الجلسة الحالية بنجاح",
            isMessageError = false
        )
        refreshListAndStats()
    }

    private fun rebuildMissingRows() {
        rowsMap.clear()
        for ((canonicalId, item) in catalogCanonicalItems) {
            rowsMap[canonicalId] = JewelryAuditRow(
                epc = canonicalId,
                tagCode = item.serial.ifBlank { canonicalId },
                title = item.title.ifBlank { "قطعة مجوهرات" },
                karat = item.karat.ifBlank { "—" },
                weight = item.weight,
                readCount = 0,
                rssi = Int.MIN_VALUE,
                firstSeenMs = 0L,
                lastSeenMs = 0L,
                txPower = uiState.value.powerDbm.toInt(),
                lastSeen = "",
                status = AuditTagStatus.MISSING
            )
        }
    }

    private fun loadCatalog(force: Boolean) {
        val api = apiClient ?: return
        if (uiState.value.isLoadingCatalog) return
        if (!force && catalogCanonicalItems.isNotEmpty()) {
            refreshListAndStats()
            return
        }

        val branchId = uiState.value.branchId
        uiState.value = uiState.value.copy(isLoadingCatalog = true)

        fragmentScope.launch(Dispatchers.IO) {
            val loadedCanonical = LinkedHashMap<String, InventoryItem>()
            val loadedLookup = HashMap<String, InventoryItem>()
            var sourceUsed = "السيرفر"

            fun parseJsonArrayIntoCatalog(arr: JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val rawElem = arr.opt(i)
                    val obj = when (rawElem) {
                        is JSONObject -> rawElem.optJSONObject("item")
                            ?: rawElem.optJSONObject("jewelry_item")
                            ?: rawElem
                        else -> null
                    } ?: continue

                    val status = obj.optString("vault_status", obj.optString("status", "in_stock"))
                        .lowercase(Locale.US)
                    if (status in setOf("sold", "returned", "deleted", "transferred", "melted", "scrap")) {
                        continue
                    }

                    val rawEpc = listOf("rfid_epc", "epc", "tag_epc", "uid", "rfid")
                        .firstNotNullOfOrNull { key ->
                            obj.optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
                        }
                        .orEmpty()

                    val rawTagCode = listOf(
                        "tag_code", "tag_id", "rfid_tag", "serial_number",
                        "serial", "barcode", "gtin", "item_code", "code"
                    ).firstNotNullOfOrNull { key ->
                        obj.optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
                    }.orEmpty()

                    val primarySource = rawEpc.ifEmpty { rawTagCode }
                    if (primarySource.isEmpty()) continue

                    val canonicalId = normalizeTagIdentifier(primarySource)
                    if (canonicalId.isEmpty()) continue

                    val title = listOf("item_title", "title", "name", "item_name")
                        .firstNotNullOfOrNull { key ->
                            obj.optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
                        }
                        ?: "قطعة مجوهرات"
                    val karat = listOf("gold_karat", "karat", "purity_code", "purity")
                        .firstNotNullOfOrNull { key ->
                            obj.optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
                        }
                        ?: "—"
                    val weight = listOf("net_weight_grams", "gross_weight_grams", "weight_grams", "weight")
                        .firstNotNullOfOrNull { key ->
                            obj.optDouble(key, 0.0).takeIf { !it.isNaN() && it > 0.0 }
                        }
                        ?: 0.0

                    val item = InventoryItem(canonicalId, "", rawTagCode, title, karat).apply {
                        this.weight = weight
                    }
                    loadedCanonical[canonicalId] = item

                    for (k in buildLookupKeys(rawEpc, rawTagCode, canonicalId)) {
                        loadedLookup[k] = item
                    }
                }
            }

            runCatching {
                val expectedResp = api.getInventoryExpectedCatalog(branchId, null)
                val expectedArr = extractItemsArray(expectedResp?.data)
                if (expectedArr != null && expectedArr.length() > 0) {
                    parseJsonArrayIntoCatalog(expectedArr)
                    sourceUsed = "expected-catalog"
                }

                if (loadedCanonical.isEmpty()) {
                    val branchResp = api.getBranchItemsListWithLongTimeout(branchId)
                    val branchArr = extractItemsArray(branchResp?.data)
                    if (branchArr != null && branchArr.length() > 0) {
                        parseJsonArrayIntoCatalog(branchArr)
                        sourceUsed = "branch/items"
                    }
                }

                if (loadedCanonical.isEmpty()) {
                    val myBranchResp = api.getMyBranchInventoryItems(null)
                    val myBranchArr = extractItemsArray(myBranchResp?.data)
                    if (myBranchArr != null && myBranchArr.length() > 0) {
                        parseJsonArrayIntoCatalog(myBranchArr)
                        sourceUsed = "my-branch/items"
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (!isAdded || view == null) return@withContext
                if (loadedCanonical.isNotEmpty()) {
                    val scannedSnapshot = rowsMap.values
                        .filter { it.status != AuditTagStatus.MISSING }
                        .associateBy { it.epc }

                    catalogCanonicalItems.clear()
                    catalogCanonicalItems.putAll(loadedCanonical)
                    catalogByKey.clear()
                    catalogByKey.putAll(loadedLookup)
                    rebuildMissingRows()

                    for ((oldKey, oldRow) in scannedSnapshot) {
                        val cat = findCatalogMatch(buildLookupKeys(oldKey, oldRow.tagCode, oldRow.epc))
                        val targetId = cat?.epc ?: oldRow.epc
                        val merged = if (cat != null) {
                            oldRow.copy(
                                epc = targetId,
                                title = cat.title,
                                karat = cat.karat,
                                weight = cat.weight,
                                status = AuditTagStatus.MATCHED
                            )
                        } else {
                            oldRow.copy(status = AuditTagStatus.UNCATALOGUED)
                        }
                        rowsMap[targetId] = merged
                        diagnosticsMap[targetId] = merged.toDiagnostic()
                        seenInSessionSet.add(targetId)
                    }
                }
                uiState.value = uiState.value.copy(
                    isLoadingCatalog = false,
                    catalogSourceLabel = if (loadedCanonical.isNotEmpty()) {
                        "$sourceUsed (${loadedCanonical.size})"
                    } else {
                        "0 قطعة"
                    }
                )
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
        var scannedWeight = 0.0
        var expectedWeight = 0.0

        for (item in catalogCanonicalItems.values) {
            expectedWeight += item.weight
        }

        val scannedFiltered = ArrayList<JewelryAuditRow>()
        val remainingFiltered = ArrayList<JewelryAuditRow>()

        for (row in rowsMap.values) {
            totalReads += row.readCount
            when (row.status) {
                AuditTagStatus.MATCHED -> {
                    matched++
                    scannedWeight += row.weight
                }
                AuditTagStatus.UNCATALOGUED -> uncat++
                AuditTagStatus.MISSING -> missing++
            }

            val searchOk = q.isEmpty() ||
                row.title.lowercase(Locale.US).contains(q) ||
                row.epc.lowercase(Locale.US).contains(q) ||
                row.tagCode.lowercase(Locale.US).contains(q) ||
                row.karat.lowercase(Locale.US).contains(q)

            if (row.status == AuditTagStatus.MISSING) {
                if (searchOk) remainingFiltered.add(row)
            } else {
                val statusOk = when (st.scanStatusFilter) {
                    AuditScanStatusFilter.ALL -> true
                    AuditScanStatusFilter.MATCHED -> row.status == AuditTagStatus.MATCHED
                    AuditScanStatusFilter.UNCATALOGUED -> row.status == AuditTagStatus.UNCATALOGUED
                }
                if (statusOk && searchOk) {
                    scannedFiltered.add(row)
                }
            }
        }

        scannedFiltered.sortWith(
            compareBy<JewelryAuditRow> {
                when (it.status) {
                    AuditTagStatus.UNCATALOGUED -> 0
                    AuditTagStatus.MATCHED -> 1
                    AuditTagStatus.MISSING -> 2
                }
            }.thenByDescending { it.lastSeenMs }
        )
        remainingFiltered.sortBy { it.title }

        val denom = (matched + missing).coerceAtLeast(1)
        val pct = ((matched * 100) / denom).coerceIn(0, 100)

        uiState.value = st.copy(
            expectedCount = catalogCanonicalItems.size,
            matchedCount = matched,
            uncataloguedCount = uncat,
            missingCount = missing,
            matchPct = pct,
            totalTagReads = totalReads,
            scannedWeightGrams = scannedWeight,
            expectedWeightGrams = expectedWeight,
            latestScannedRow = latestRowSnapshot,
            rows = scannedFiltered,
            remainingRows = remainingFiltered
        )
    }
}

// ==================== الواجهة والهوية البصرية (مطابقة لأسلوب SmartAuditScreen) ====================

private val AccentEmerald = Color(0xFF10B981)
private val AccentAmber = Color(0xFFF59E0B)
private val AccentRose = Color(0xFFF43F5E)
private val AccentCyan = Color(0xFF22D3EE)

private val CairoFont = FontFamily(
    Font(R.font.cairo_regular, FontWeight.Normal),
    Font(R.font.cairo_bold, FontWeight.Bold)
)

@Composable
private fun JewelrySmartAuditScreen(
    state: JewelryAuditUiState,
    onToggleScan: () -> Unit,
    onOpenNewSession: () -> Unit,
    onReset: () -> Unit,
    onRefreshCatalog: () -> Unit,
    onCloseAndSaveAudit: () -> Unit,
    onPrintReport: () -> Unit,
    onShareReport: () -> Unit,
    onLocateItem: (String) -> Unit,
    onMainTabChange: (AuditMainTab) -> Unit,
    onScanStatusFilterChange: (AuditScanStatusFilter) -> Unit,
    onSearchChange: (String) -> Unit,
    onPowerChange: (Float) -> Unit,
    onScanModeChange: (AuditScanMode) -> Unit,
    onReadModeChange: (AuditReadMode) -> Unit,
    onDuplicatesChange: (Boolean) -> Unit,
    onSoundChange: (Boolean) -> Unit,
    onVibrationChange: (Boolean) -> Unit,
    onClearMessage: () -> Unit
) {
    val themeColors = MiraTheme.colors
    val BgNavy = themeColors.backgroundTop
    val CardNavy = themeColors.cardSurface
    val InnerNavy = themeColors.backgroundMid
    val AccentGold = themeColors.goldPrimary
    val TextLight = themeColors.textPrimary
    val TextDim = themeColors.textSecondary

    val context = LocalContext.current
    val listState = rememberLazyListState()
    val showStickyHud by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }

    var showOptionsDialog by remember { mutableStateOf(false) }
    var showCloseAuditDialog by remember { mutableStateOf(false) }
    var expandedEpc by remember { mutableStateOf<String?>(null) }

    val uniqueScannedCount = state.matchedCount + state.uncataloguedCount

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgNavy)
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = 84.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "audit_header_card") {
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
                                    text = "${state.branchName} • ${state.sessionCode} • ${state.catalogSourceLabel}",
                                    color = if (state.isSessionClosed) AccentAmber else if (state.isScanning) AccentEmerald else AccentGold,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = CairoFont,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val modeShort = if (state.scanMode == AuditScanMode.CONTINUOUS) "مستمر" else "مفرد"
                            val dupLabel = if (state.allowDuplicates) "تكرار: مفعل" else "تكرار: متوقف"
                            Text(
                                text = "${state.powerDbm.toInt()} dBm • ${state.readMode.label} ($modeShort) • $dupLabel",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (state.isScanning) AccentEmerald else AccentCyan
                            )
                            Text(
                                text = "${state.elapsedSeconds}s • ${state.readsPerSecond} tags/s",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = AccentGold
                            )
                        }

                        // مؤشر المطابقة الدائري + شبكة الإحصائيات الرباعية
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(modifier = Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                                Canvas(modifier = Modifier.matchParentSize()) {
                                    drawArc(
                                        color = InnerNavy,
                                        startAngle = 0f,
                                        sweepAngle = 360f,
                                        useCenter = false,
                                        style = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                    drawArc(
                                        color = AccentEmerald,
                                        startAngle = -90f,
                                        sweepAngle = (state.matchPct / 100f) * 360f,
                                        useCenter = false,
                                        style = Stroke(7.dp.toPx(), cap = StrokeCap.Round)
                                    )
                                }
                                Text(
                                    text = "${state.matchPct}%",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    color = AccentGold
                                )
                            }

                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AuditMiniStat(
                                        label = "الممسوح",
                                        value = "$uniqueScannedCount (${state.totalTagReads})",
                                        color = AccentCyan,
                                        innerNavy = InnerNavy,
                                        textDim = TextDim,
                                        modifier = Modifier.weight(1f)
                                    )
                                    AuditMiniStat(
                                        label = "المطابق",
                                        value = "${state.matchedCount}/${state.expectedCount}",
                                        color = AccentEmerald,
                                        innerNavy = InnerNavy,
                                        textDim = TextDim,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AuditMiniStat(
                                        label = "المتبقية",
                                        value = state.missingCount.toString(),
                                        color = AccentRose,
                                        innerNavy = InnerNavy,
                                        textDim = TextDim,
                                        modifier = Modifier.weight(1f)
                                    )
                                    AuditMiniStat(
                                        label = "الوزن",
                                        value = "${String.format(Locale.US, "%.2f", state.scannedWeightGrams)}g",
                                        color = AccentGold,
                                        innerNavy = InnerNavy,
                                        textDim = TextDim,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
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
                                modifier = Modifier.weight(1.25f).height(44.dp)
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
                                    fontSize = 12.sp,
                                    fontFamily = CairoFont
                                )
                            }

                            Button(
                                onClick = { showCloseAuditDialog = true },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AccentGold,
                                    contentColor = BgNavy
                                ),
                                modifier = Modifier.weight(1.15f).height(44.dp)
                            ) {
                                Icon(Icons.Rounded.FactCheck, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("إغلاق وتقرير", fontWeight = FontWeight.ExtraBold, fontSize = 11.sp, fontFamily = CairoFont)
                            }

                            OutlinedButton(
                                onClick = onOpenNewSession,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AccentCyan.copy(alpha = 0.6f)),
                                modifier = Modifier.height(44.dp)
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            item(key = "audit_message_and_tabs") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.activeMainTab == AuditMainTab.SCANNED,
                            onClick = { onMainTabChange(AuditMainTab.SCANNED) },
                            label = {
                                Text(
                                    text = "الممسوحة ($uniqueScannedCount)",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = CairoFont
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = state.activeMainTab == AuditMainTab.REMAINING,
                            onClick = { onMainTabChange(AuditMainTab.REMAINING) },
                            label = {
                                Text(
                                    text = "المتبقية (${state.remainingRows.size})",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = CairoFont
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AccentRose.copy(alpha = 0.20f),
                                selectedLabelColor = AccentRose
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }

                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = onSearchChange,
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        placeholder = {
                            Text(
                                text = "بحث بالاسم أو العيار أو EPC / TAG...",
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
                }
            }

            if (state.activeMainTab == AuditMainTab.REMAINING) {
                if (state.remainingRows.isEmpty()) {
                    item(key = "remaining_empty") {
                        Surface(
                            color = AccentEmerald.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "اكتمل المسح — لا توجد قطع متبقية",
                                    color = AccentEmerald,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    fontFamily = CairoFont
                                )
                            }
                        }
                    }
                }

                items(state.remainingRows, key = { "rem_${it.epc}" }) { rem ->
                    Surface(
                        color = CardNavy,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, AccentRose.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = rem.title,
                                    color = TextLight,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    fontFamily = CairoFont,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "عيار ${rem.karat} • ${String.format(Locale.US, "%.2fg", rem.weight)}",
                                    color = AccentGold,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = CairoFont
                                )
                                Text(
                                    text = "EPC: ${rem.epc}",
                                    color = TextDim,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { copyTextToClipboard(context, rem.epc, onShowToast = {}) },
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = AccentGold, modifier = Modifier.size(16.dp))
                                }
                                FilledTonalButton(
                                    onClick = { onLocateItem(rem.epc) },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(Icons.Rounded.Radar, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("رادار", fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                                }
                            }
                        }
                    }
                }
            } else {
                item(key = "scan_status_pills") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            AuditScanStatusFilter.ALL to "الكل ($uniqueScannedCount)",
                            AuditScanStatusFilter.MATCHED to "مطابق (${state.matchedCount})",
                            AuditScanStatusFilter.UNCATALOGUED to "غير مسجل (${state.uncataloguedCount})"
                        ).forEach { (flt, lbl) ->
                            FilterChip(
                                selected = state.scanStatusFilter == flt,
                                onClick = { onScanStatusFilterChange(flt) },
                                label = { Text(lbl, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = CairoFont) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // بطاقة «آخر قطعة ممسوحة الآن» الفورية
                state.latestScannedRow?.let { hero ->
                    if (state.searchQuery.isBlank()) {
                        item(key = "live_hero_ticker") {
                            val heroAccent = if (hero.status == AuditTagStatus.MATCHED) AccentEmerald else AccentAmber
                            val heroBadge = if (hero.status == AuditTagStatus.MATCHED) "مطابق ✓" else "غير مسجل"
                            Surface(
                                color = InnerNavy,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.5.dp, heroAccent),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (hero.status == AuditTagStatus.MATCHED) Icons.Rounded.Verified else Icons.Rounded.NewReleases,
                                        contentDescription = null,
                                        tint = heroAccent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "آخر قطعة ممسوحة الآن • عيار ${hero.karat} • ${String.format(Locale.US, "%.2fg", hero.weight)}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = CairoFont,
                                            color = heroAccent
                                        )
                                        Text(
                                            text = hero.title,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = CairoFont,
                                            color = TextLight,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Surface(
                                        color = heroAccent.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = "$heroBadge • x${hero.readCount}",
                                            color = heroAccent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = CairoFont,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                items(state.rows, key = { it.epc }) { row ->
                    val accent = when (row.status) {
                        AuditTagStatus.MATCHED -> AccentEmerald
                        AuditTagStatus.UNCATALOGUED -> AccentAmber
                        AuditTagStatus.MISSING -> AccentRose
                    }
                    val badge = when (row.status) {
                        AuditTagStatus.MATCHED -> "مطابق ✓"
                        AuditTagStatus.UNCATALOGUED -> "غير مسجل"
                        AuditTagStatus.MISSING -> "مفقود"
                    }
                    val rssiVal = if (row.rssi == Int.MIN_VALUE) -60 else row.rssi
                    val strength = ((rssiVal + 85).coerceIn(0, 50)) / 50f
                    val isExpanded = expandedEpc == row.epc

                    Surface(
                        color = CardNavy,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.75f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedEpc = if (isExpanded) null else row.epc }
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = row.title,
                                    color = TextLight,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 13.sp,
                                    fontFamily = CairoFont,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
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
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "x${row.readCount}",
                                    color = AccentGold,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Icon(
                                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = TextDim,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "عيار ${row.karat} • ${String.format(Locale.US, "%.2fg", row.weight)} • ${row.epc}",
                                    color = accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                LinearProgressIndicator(
                                    progress = { strength },
                                    color = accent,
                                    trackColor = InnerNavy,
                                    modifier = Modifier.width(54.dp).height(4.dp).clip(RoundedCornerShape(3.dp))
                                )
                            }

                            if (row.lastSeen.isNotBlank()) {
                                val rssiDisplay = if (row.rssi == Int.MIN_VALUE) "N/A" else "${row.rssi} dBm"
                                Text(
                                    text = "آخر قراءة: ${row.lastSeen} • $rssiDisplay • TX ${row.txPower}dBm",
                                    color = TextDim,
                                    fontSize = 10.sp,
                                    fontFamily = CairoFont
                                )
                            }

                            AnimatedVisibility(visible = isExpanded) {
                                Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    HorizontalDivider(color = InnerNavy)
                                    Text(
                                        text = "رمز الشريحة: ${row.tagCode}",
                                        color = TextDim,
                                        fontSize = 11.sp,
                                        fontFamily = CairoFont
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // شريط علوي عائم (Sticky HUD) عند التمرير للأسفل
        AnimatedVisibility(
            visible = showStickyHud,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Surface(
                color = CardNavy,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.6f)),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "${state.matchPct}%",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            color = AccentEmerald
                        )
                        Text(
                            text = "$uniqueScannedCount/${state.expectedCount}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = AccentGold
                        )
                    }
                    Button(
                        onClick = onToggleScan,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isScanning) AccentRose else AccentEmerald,
                            contentColor = Color.White
                        ),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(
                            imageVector = if (state.isScanning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (state.isScanning) "إيقاف" else "بدء المسح",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 11.sp,
                            fontFamily = CairoFont
                        )
                    }
                }
            }
        }
    }

    if (showCloseAuditDialog) {
        val diffWeight = state.scannedWeightGrams - state.expectedWeightGrams
        AlertDialog(
            onDismissRequest = { showCloseAuditDialog = false },
            containerColor = CardNavy,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = state.entityName,
                        color = AccentGold,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "جلسة الجرد: ${state.sessionCode}",
                        color = TextLight,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = "الجهة / الفرع: ${state.branchName}",
                        color = TextLight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "الحالة: ${if (state.isSessionClosed) "مغلقة (${state.closedAt})" else "مفتوحة منذ ${state.sessionOpenedAt}"}",
                        color = AccentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "• المطابق: ${state.matchedCount} من ${state.expectedCount}",
                        color = AccentEmerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "• غير مسجل في السيرفر: ${state.uncataloguedCount}",
                        color = AccentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "• المفقود: ${state.missingCount}",
                        color = AccentRose,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "• وزن الممسوح: ${String.format(Locale.US, "%.2f", state.scannedWeightGrams)}g (فرق الوزن: ${String.format(Locale.US, "%+.2f", diffWeight)}g)",
                        color = AccentGold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "• الجلسات المحفوظة في السجل: ${state.savedSessionsCount}",
                        color = TextDim,
                        fontSize = 11.sp,
                        fontFamily = CairoFont
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                showCloseAuditDialog = false
                                onPrintReport()
                            },
                            border = BorderStroke(1.dp, AccentCyan),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Print, contentDescription = null, tint = AccentCyan, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("طباعة", color = AccentCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                        }
                        OutlinedButton(
                            onClick = {
                                showCloseAuditDialog = false
                                onShareReport()
                            },
                            border = BorderStroke(1.dp, AccentGold),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, tint = AccentGold, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("مشاركة", color = AccentGold, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCloseAuditDialog = false
                        onCloseAndSaveAudit()
                    },
                    enabled = !state.isSubmittingAudit,
                    colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color.White)
                ) {
                    Text(
                        text = if (state.isSubmittingAudit) "جاري الإغلاق..." else "إغلاق وحفظ الجلسة",
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCloseAuditDialog = false
                        onReset()
                    }
                ) {
                    Text("تصفير القراءات", color = TextDim, fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                }
            }
        )
    }

    if (showOptionsDialog) {
        Dialog(onDismissRequest = { showOptionsDialog = false }) {
            Surface(
                color = CardNavy,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, AccentGold.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "إعدادات قارئ الجرد (مستقلة)",
                        color = AccentGold,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp,
                        fontFamily = CairoFont
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "قوة / مسافة القراءة: ${state.powerDbm.toInt()} dBm",
                            color = AccentGold,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont
                        )
                        Slider(
                            value = state.powerDbm,
                            onValueChange = onPowerChange,
                            valueRange = 5f..30f,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentGold,
                                activeTrackColor = AccentGold
                            )
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "نمط المسح",
                            color = TextLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AuditScanMode.entries.forEach { mode ->
                                val selected = state.scanMode == mode
                                FilterChip(
                                    selected = selected,
                                    onClick = { onScanModeChange(mode) },
                                    label = {
                                        Text(
                                            text = mode.labelAr,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = CairoFont
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "وضع القراءة (EPC للمدى البعيد والسرعة القصوى)",
                            color = TextLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AuditReadMode.entries.forEach { mode ->
                                val selected = state.readMode == mode
                                FilterChip(
                                    selected = selected,
                                    onClick = { onReadModeChange(mode) },
                                    label = {
                                        Text(
                                            text = mode.label,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("السماح بقراءة التكرار", color = TextLight, fontSize = 12.sp, fontFamily = CairoFont)
                        Switch(checked = state.allowDuplicates, onCheckedChange = onDuplicatesChange)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("صوت التنبيه عند القراءة", color = TextLight, fontSize = 12.sp, fontFamily = CairoFont)
                        Switch(checked = state.soundEnabled, onCheckedChange = onSoundChange)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("الاهتزاز عند القراءة", color = TextLight, fontSize = 12.sp, fontFamily = CairoFont)
                        Switch(checked = state.vibrationEnabled, onCheckedChange = onVibrationChange)
                    }

                    Button(
                        onClick = { showOptionsDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = AccentGold, contentColor = BgNavy),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("حفظ وإغلاق", fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditMiniStat(
    label: String,
    value: String,
    color: Color,
    innerNavy: Color,
    textDim: Color,
    modifier: Modifier
) {
    Surface(modifier = modifier, color = innerNavy, shape = RoundedCornerShape(10.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, fontSize = 10.sp, color = textDim, fontFamily = CairoFont)
            Text(value, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = color)
        }
    }
}

private fun copyTextToClipboard(context: Context, text: String, onShowToast: (String) -> Unit) {
    runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("EPC", text))
        onShowToast(text)
    }
}
