package com.example.uhf.fragment

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.Diamond
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PendingActions
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.example.uhf.R
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.api.MiraApiClient
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraPriceManager
import com.example.uhf.manager.PermissionManager
import com.example.uhf.tools.SessionManager
import com.example.uhf.ui.theme.MiraJewelryTheme
import com.example.uhf.ui.theme.MiraTheme
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

class MiraInventoryDashboardFragment : Fragment() {

    companion object {
        private const val TAG = "InvDashboardFragment"
        private const val AUDIT_PREFS_NAME = "mira_audit_reader_prefs"
        private const val KEY_SAVED_SESSIONS = "saved_audit_sessions_v1"
        private const val ENTITY_HEADER = "ميرا تكنولوجي للحلول الذكية المتكاملة • MIRA ID™"
    }

    private data class BranchOption(
        val id: Int,
        val name: String
    )

    private data class AuditSessionItemRecord(
        val epc: String,
        val title: String,
        val karat: String,
        val weightGrams: Double,
        val status: String,
        val readCount: Int
    )

    private data class AuditSessionRecord(
        val serverId: Int,
        val sessionCode: String,
        val branchId: Int,
        val branchName: String,
        val auditedAt: String,
        val status: String,
        val expectedCount: Int,
        val matchedCount: Int,
        val missingCount: Int,
        val extraCount: Int,
        val scannedWeightGrams: Double,
        val expectedWeightGrams: Double,
        val isLocalOnly: Boolean,
        val rawPayload: JSONObject?
    )

    private data class SessionComparisonResult(
        val session1Label: String,
        val session2Label: String,
        val matchedDiff: Int,
        val missingDiff: Int,
        val extraDiff: Int,
        val weightDiff: Double,
        val newlyMissingEpcs: List<String>,
        val newlyFoundEpcs: List<String>,
        val rawSummaryText: String
    )

    private val CairoFont = FontFamily(
        Font(R.font.cairo_regular, FontWeight.Normal),
        Font(R.font.cairo_bold, FontWeight.Bold)
    )

    private var apiClient: MiraApiClient? = null
    private var sessionManager: SessionManager? = null
    private var permissionManager: PermissionManager? = null
    private var branchesManager: MiraBranchesManager? = null
    private var priceManager: MiraPriceManager? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "InvDashboard-Net").apply { isDaemon = true }
    }

    private var isReceiverRegistered = false
    private var refreshReceiver: BroadcastReceiver? = null
    private var isArabic: Boolean = true
    private var lastFetchTimeMs: Long = 0L

    // ═══════════════════════════════════════════════════════════════════
    //  Jetpack Compose Reactive States
    // ═══════════════════════════════════════════════════════════════════

    private var isLoadingState by mutableStateOf(false)
    private var errorMessageState by mutableStateOf<String?>(null)

    private var canViewAllBranchesState by mutableStateOf(false)
    private var selectedBranchIdState by mutableIntStateOf(0)
    private var selectedBranchNameState by mutableStateOf("")
    private var branchOptionsState by mutableStateOf<List<BranchOption>>(emptyList())

    private var totalValueUsdState by mutableDoubleStateOf(0.0)
    private var totalItemsState by mutableIntStateOf(0)
    private var totalWeightState by mutableDoubleStateOf(0.0)

    private var matchedItemsState by mutableIntStateOf(0)
    private var missingItemsState by mutableIntStateOf(0)
    private var extraItemsState by mutableIntStateOf(0)
    private var pendingSessionsState by mutableIntStateOf(0)
    private var lastAuditLabelState by mutableStateOf("")

    private var sessionsListState by mutableStateOf<List<AuditSessionRecord>>(emptyList())
    private var inspectedSessionState by mutableStateOf<AuditSessionRecord?>(null)
    private var inspectedSessionItemsState by mutableStateOf<List<AuditSessionItemRecord>>(emptyList())
    private var isLoadingSessionDetailState by mutableStateOf(false)

    private var showComparePickerState by mutableStateOf(false)
    private var isComparingSessionsState by mutableStateOf(false)
    private var comparisonResultState by mutableStateOf<SessionComparisonResult?>(null)

    private fun checkIsArabic(): Boolean {
        return AppCompatDelegate.getApplicationLocales().toLanguageTags().contains("ar") ||
            resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════════════════════════

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                MiraJewelryTheme {
                    InventoryDashboardScreen()
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        isArabic = checkIsArabic()

        context?.let { ctx ->
            apiClient = MiraApiClient.getInstance(ctx)
            sessionManager = SessionManager(ctx)
            permissionManager = PermissionManager.getInstance(ctx)
            branchesManager = MiraBranchesManager.getInstance(ctx)
            priceManager = MiraPriceManager.getInstance(ctx)
        }

        setupBranchFilter()
        fetchInventoryDashboardData()
    }

    override fun onResume() {
        super.onResume()
        registerRefreshReceiver()
        if (System.currentTimeMillis() - lastFetchTimeMs > 1200L) {
            fetchInventoryDashboardData()
        }
    }

    override fun onPause() {
        super.onPause()
        unregisterRefreshReceiver()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        unregisterRefreshReceiver()
        mainHandler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!networkExecutor.isShutdown) {
            networkExecutor.shutdownNow()
        }
    }

    private fun registerRefreshReceiver() {
        try {
            val ctx = context ?: return
            if (isReceiverRegistered) return

            refreshReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent == null || !isAdded) return
                    val action = intent.action
                    if ("com.example.uhf.REFRESH_INVENTORY" == action ||
                        "com.example.uhf.REFRESH_DASHBOARD" == action
                    ) {
                        mainHandler.post {
                            if (isAdded) {
                                fetchInventoryDashboardData()
                            }
                        }
                    }
                }
            }

            val filter = IntentFilter().apply {
                addAction("com.example.uhf.REFRESH_INVENTORY")
                addAction("com.example.uhf.REFRESH_DASHBOARD")
            }

            ContextCompat.registerReceiver(
                ctx,
                refreshReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isReceiverRegistered = true
        } catch (e: Exception) {
            Log.e(TAG, "registerRefreshReceiver error: ${e.message}")
        }
    }

    private fun unregisterRefreshReceiver() {
        try {
            val ctx = context
            if (ctx != null && isReceiverRegistered && refreshReceiver != null) {
                ctx.unregisterReceiver(refreshReceiver)
                isReceiverRegistered = false
            }
        } catch (_: Exception) {
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Branch & Network + Local Storage Logic
    // ═══════════════════════════════════════════════════════════════════

    private fun setupBranchFilter() {
        val bm = branchesManager
        val sessionBranch = sessionManager?.branchId ?: 0
        val activeBranch = bm?.activeBranchId?.takeIf { it > 0 } ?: sessionBranch
        val canViewAll = permissionManager?.canViewAllBranches() == true

        if (canViewAll) {
            canViewAllBranchesState = true
            selectedBranchIdState = activeBranch
            val options = ArrayList<BranchOption>()
            options.add(BranchOption(0, if (isArabic) "جميع الفروع" else "All Branches"))
            bm?.allBranches?.forEach { b ->
                options.add(BranchOption(b.id, b.name ?: "#${b.id}"))
            }
            branchOptionsState = options
            selectedBranchNameState = options.firstOrNull { it.id == activeBranch }?.name
                ?: (if (isArabic) "جميع الفروع" else "All Branches")
        } else {
            canViewAllBranchesState = false
            selectedBranchIdState = activeBranch
            selectedBranchNameState = bm?.activeBranchDisplayName
                ?: (if (isArabic) "الفرع الحالي" else "Current Branch")
            branchOptionsState = emptyList()
        }
    }

    private fun loadLocalSavedSessions(filterBranchId: Int): List<AuditSessionRecord> {
        val ctx = context ?: return emptyList()
        val prefs = ctx.getSharedPreferences(AUDIT_PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SAVED_SESSIONS, "[]") ?: "[]"
        val list = ArrayList<AuditSessionRecord>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val bId = obj.optInt("branch_id", 0)
                if (filterBranchId > 0 && bId > 0 && bId != filterBranchId) continue
                val sum = obj.optJSONObject("summary") ?: JSONObject()
                val code = obj.optString("session_code", "AUD-${i + 1}")
                val closedAt = obj.optString("closed_at", obj.optString("audited_at", ""))
                val bName = obj.optString("branch_name", selectedBranchNameState)
                list.add(
                    AuditSessionRecord(
                        serverId = obj.optInt("session_id", 0),
                        sessionCode = code,
                        branchId = bId,
                        branchName = bName,
                        auditedAt = closedAt,
                        status = obj.optString("status", "CLOSED"),
                        expectedCount = sum.optInt("expected_count", 0),
                        matchedCount = sum.optInt("matched_count", 0),
                        missingCount = sum.optInt("missing_count", 0),
                        extraCount = sum.optInt("uncatalogued_count", sum.optInt("extra_count", 0)),
                        scannedWeightGrams = sum.optDouble("scanned_weight_grams", 0.0),
                        expectedWeightGrams = sum.optDouble("expected_weight_grams", 0.0),
                        isLocalOnly = true,
                        rawPayload = obj
                    )
                )
            }
        }
        return list
    }

    private fun extractSessionsArray(root: JSONObject?): JSONArray? {
        if (root == null) return null
        for (k in listOf("sessions", "audits", "records", "data")) {
            root.optJSONArray(k)?.let { return it }
        }
        val nested = root.optJSONObject("data") ?: return null
        for (k in listOf("sessions", "audits", "records", "data")) {
            nested.optJSONArray(k)?.let { return it }
        }
        return null
    }

    private fun parseServerSessions(root: JSONObject?, filterBranchId: Int): List<AuditSessionRecord> {
        val arr = extractSessionsArray(root) ?: return emptyList()
        val result = ArrayList<AuditSessionRecord>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val bId = obj.optInt("branch_id", 0)
            if (filterBranchId > 0 && bId > 0 && bId != filterBranchId) continue
            val id = obj.optInt("id", obj.optInt("session_id", 0))
            val code = obj.optString(
                "session_code",
                obj.optString("reference", if (id > 0) "AUD-#$id" else "AUD-${i + 1}")
            )
            val bName = obj.optString("branch_name", selectedBranchNameState)
            val dateStr = obj.optString(
                "closed_at",
                obj.optString("audited_at", obj.optString("created_at", ""))
            )
            val statusStr = obj.optString("status", "CLOSED").uppercase(Locale.US)
            val expected = obj.optInt("expected_count", obj.optInt("total_expected", 0))
            val matched = obj.optInt("matched_count", obj.optInt("matched_items", 0))
            val missing = obj.optInt("missing_count", obj.optInt("missing_items", 0))
            val extra = obj.optInt("uncatalogued_count", obj.optInt("extra_items", obj.optInt("extra_count", 0)))
            val scannedW = obj.optDouble("scanned_weight_grams", obj.optDouble("scanned_weight", 0.0))
            val expectedW = obj.optDouble("expected_weight_grams", obj.optDouble("expected_weight", 0.0))

            result.add(
                AuditSessionRecord(
                    serverId = id,
                    sessionCode = code,
                    branchId = bId,
                    branchName = bName,
                    auditedAt = dateStr,
                    status = statusStr,
                    expectedCount = expected,
                    matchedCount = matched,
                    missingCount = missing,
                    extraCount = extra,
                    scannedWeightGrams = scannedW,
                    expectedWeightGrams = expectedW,
                    isLocalOnly = false,
                    rawPayload = obj
                )
            )
        }
        return result
    }

    private fun fetchInventoryDashboardData() {
        if (!isAdded || networkExecutor.isShutdown) return

        lastFetchTimeMs = System.currentTimeMillis()
        val branchId = selectedBranchIdState
        isLoadingState = true
        errorMessageState = null

        networkExecutor.execute {
            try {
                val client = apiClient ?: context?.let { MiraApiClient.getInstance(it) }
                val localSessions = loadLocalSavedSessions(branchId)

                if (client == null) {
                    mainHandler.post {
                        if (!isAdded) return@post
                        isLoadingState = false
                        sessionsListState = localSessions
                        applyFallbackStatsFromSessions(localSessions)
                        errorMessageState = if (isArabic) "خطأ في تهيئة الاتصال" else "Client initialization error"
                    }
                    return@execute
                }

                val response = client.getBranchInventoryStats(branchId)
                val sessionsResp = runCatching {
                    if (branchId > 0) client.getInventoryReports(branchId, 1, 25)
                    else client.getInventorySessionsList()
                }.getOrNull()

                val serverSessions = if (sessionsResp != null && sessionsResp.isSuccess) {
                    parseServerSessions(sessionsResp.data, branchId)
                } else {
                    emptyList()
                }

                val mergedSessions = LinkedHashMap<String, AuditSessionRecord>()
                for (s in serverSessions) {
                    mergedSessions[s.sessionCode] = s
                }
                for (loc in localSessions) {
                    if (!mergedSessions.containsKey(loc.sessionCode)) {
                        mergedSessions[loc.sessionCode] = loc
                    }
                }
                val combinedSessionsList = mergedSessions.values.toList()

                if (response != null && response.isSuccess && response.data != null) {
                    val data = response.data!!.optJSONObject("data") ?: response.data!!

                    val totalValue = data.optDouble("total_value", data.optDouble("total_value_usd", 0.0))
                    val totalItems = data.optInt("total_items", data.optInt("items_count", 0))
                    val totalWeight = data.optDouble("total_weight", data.optDouble("total_net_weight", 0.0))

                    val hasAuditData = data.has("matched_items") || data.has("missing_items") || data.has("last_session_id")
                    var missing = data.optInt("missing_items", 0)
                    var matched = if (hasAuditData) data.optInt("matched_items", 0) else 0
                    var extra = data.optInt("extra_items", 0)
                    val pending = data.optInt("pending_sessions", 0)
                    val lastSessionId = data.optInt("last_session_id", 0)
                    val lastAuditAt = data.optString("last_audit_at", "")

                    val latestLocalOrServer = combinedSessionsList.firstOrNull()
                    if (!hasAuditData && latestLocalOrServer != null) {
                        matched = latestLocalOrServer.matchedCount
                        missing = latestLocalOrServer.missingCount
                        extra = latestLocalOrServer.extraCount
                    }

                    val auditLabel = when {
                        lastSessionId > 0 -> {
                            if (isArabic) "آخر جرد معتمد: #$lastSessionId" + (if (lastAuditAt.isNotBlank()) " • $lastAuditAt" else "")
                            else "Last audit: #$lastSessionId" + (if (lastAuditAt.isNotBlank()) " • $lastAuditAt" else "")
                        }
                        latestLocalOrServer != null -> {
                            if (isArabic) "آخر جلسة: ${latestLocalOrServer.sessionCode}" + (if (latestLocalOrServer.auditedAt.isNotBlank()) " • ${latestLocalOrServer.auditedAt}" else "")
                            else "Latest session: ${latestLocalOrServer.sessionCode}"
                        }
                        else -> ""
                    }

                    mainHandler.post {
                        if (!isAdded) return@post
                        isLoadingState = false
                        errorMessageState = null

                        totalValueUsdState = totalValue
                        totalItemsState = totalItems
                        totalWeightState = totalWeight

                        matchedItemsState = matched
                        missingItemsState = missing
                        extraItemsState = extra
                        pendingSessionsState = pending
                        lastAuditLabelState = auditLabel
                        sessionsListState = combinedSessionsList
                    }
                } else {
                    Log.e(TAG, "Failed to fetch inventory stats: ${response?.message}")
                    mainHandler.post {
                        if (!isAdded) return@post
                        isLoadingState = false
                        sessionsListState = combinedSessionsList
                        applyFallbackStatsFromSessions(combinedSessionsList)
                        errorMessageState = response?.message?.takeIf { it.isNotBlank() }
                            ?: (if (isArabic) "تعذر جلب إحصائيات الجرد من السيرفر" else "Failed to load inventory stats")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error fetching inventory data", e)
                val localFallback = loadLocalSavedSessions(branchId)
                mainHandler.post {
                    if (!isAdded) return@post
                    isLoadingState = false
                    sessionsListState = localFallback
                    applyFallbackStatsFromSessions(localFallback)
                    errorMessageState = if (isArabic) "خطأ في الاتصال بالشبكة" else "Network error"
                }
            }
        }
    }

    private fun applyFallbackStatsFromSessions(sessions: List<AuditSessionRecord>) {
        val latest = sessions.firstOrNull() ?: return
        matchedItemsState = latest.matchedCount
        missingItemsState = latest.missingCount
        extraItemsState = latest.extraCount
        lastAuditLabelState = if (isArabic) {
            "آخر جلسة محفوظة: ${latest.sessionCode} • ${latest.auditedAt}"
        } else {
            "Latest saved session: ${latest.sessionCode} • ${latest.auditedAt}"
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Session Inspection, Printing & Comparison
    // ═══════════════════════════════════════════════════════════════════

    private fun inspectSession(session: AuditSessionRecord) {
        inspectedSessionState = session
        inspectedSessionItemsState = parseItemsFromPayload(session.rawPayload)

        if (session.serverId <= 0 || networkExecutor.isShutdown) return
        val client = apiClient ?: return

        isLoadingSessionDetailState = true
        networkExecutor.execute {
            val loadedItems = ArrayList<AuditSessionItemRecord>()
            runCatching {
                val itemsResp = client.getInventorySessionItems(session.serverId)
                if (itemsResp != null && itemsResp.isSuccess && itemsResp.data != null) {
                    loadedItems.addAll(parseItemsFromPayload(itemsResp.data))
                }
                if (loadedItems.isEmpty()) {
                    val detailResp = client.getInventorySessionDetail(session.serverId)
                    if (detailResp != null && detailResp.isSuccess && detailResp.data != null) {
                        loadedItems.addAll(parseItemsFromPayload(detailResp.data))
                    }
                }
            }
            mainHandler.post {
                if (!isAdded) return@post
                isLoadingSessionDetailState = false
                if (loadedItems.isNotEmpty()) {
                    inspectedSessionItemsState = loadedItems
                }
            }
        }
    }

    private fun parseItemsFromPayload(root: JSONObject?): List<AuditSessionItemRecord> {
        if (root == null) return emptyList()
        val out = ArrayList<AuditSessionItemRecord>()
        val source = root.optJSONObject("data") ?: root

        fun appendArray(arr: JSONArray?, defaultStatus: String) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val epc = obj.optString("epc", obj.optString("rfid_epc", obj.optString("tag_code", ""))).trim()
                if (epc.isEmpty()) continue
                val title = obj.optString("title", obj.optString("item_title", "قطعة مجوهرات"))
                val karat = obj.optString("karat", obj.optString("gold_karat", "—"))
                val weight = obj.optDouble("weight_grams", obj.optDouble("weight", 0.0))
                val status = obj.optString("status", defaultStatus).uppercase(Locale.US)
                val reads = obj.optInt("read_count", 1)
                out.add(AuditSessionItemRecord(epc, title, karat, weight, status, reads))
            }
        }

        val combinedArr = source.optJSONArray("items")
        if (combinedArr != null && combinedArr.length() > 0) {
            appendArray(combinedArr, "MATCHED")
        } else {
            appendArray(source.optJSONArray("matched_items"), "MATCHED")
            appendArray(source.optJSONArray("uncatalogued_items"), "UNCATALOGUED")
            appendArray(source.optJSONArray("extra_items"), "UNCATALOGUED")
            appendArray(source.optJSONArray("missing_items"), "MISSING")
        }
        return out
    }

    private fun buildSessionReportText(
        session: AuditSessionRecord,
        items: List<AuditSessionItemRecord>
    ): String {
        val diffWeight = session.scannedWeightGrams - session.expectedWeightGrams
        return buildString {
            appendLine("==========================================")
            appendLine(ENTITY_HEADER)
            appendLine("تقرير جلسة جرد الذهب والقطع")
            appendLine("==========================================")
            appendLine("الجهة / الفرع : ${session.branchName}")
            appendLine("رقم الجلسة    : ${session.sessionCode}")
            appendLine("التاريخ       : ${session.auditedAt}")
            appendLine("الحالة        : ${session.status}")
            appendLine("------------------------------------------")
            appendLine("ملخص الجرد:")
            appendLine("• القطع المتوقعة : ${session.expectedCount} (${String.format(Locale.US, "%.2f", session.expectedWeightGrams)}g)")
            appendLine("• القطع المطابقة : ${session.matchedCount} (${String.format(Locale.US, "%.2f", session.scannedWeightGrams)}g)")
            appendLine("• قطع مفقودة     : ${session.missingCount}")
            appendLine("• قطع غير مسجلة  : ${session.extraCount}")
            appendLine("• فرق الوزن      : ${String.format(Locale.US, "%+.2f", diffWeight)}g")
            if (items.isNotEmpty()) {
                appendLine("------------------------------------------")
                appendLine("قائمة القطع (${items.size}):")
                items.forEachIndexed { index, item ->
                    val statusAr = when (item.status) {
                        "MATCHED" -> "مطابق"
                        "MISSING" -> "مفقود"
                        else -> "غير مسجل"
                    }
                    appendLine(
                        "${index + 1}. [$statusAr] ${item.title} | عيار ${item.karat} | ${String.format(Locale.US, "%.2fg", item.weightGrams)}"
                    )
                    appendLine("   EPC: ${item.epc}")
                }
            }
            appendLine("==========================================")
            appendLine("التوقيع / الاعتماد: ______________________")
        }.trim()
    }

    private fun printSessionReport(
        session: AuditSessionRecord,
        items: List<AuditSessionItemRecord>
    ) {
        val act = activity
        if (!isAdded || act == null || act.isFinishing) {
            shareSessionReport(session, items)
            return
        }
        val printManager = act.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            shareSessionReport(session, items)
            return
        }

        val content = buildSessionReportText(session, items)
        val jobName = "$ENTITY_HEADER - ${session.sessionCode}"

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
                    val info = PrintDocumentInfo.Builder("audit_${session.sessionCode}.pdf")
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
                            out.write(content.toByteArray(Charsets.UTF_8))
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
            shareSessionReport(session, items)
        }
    }

    private fun shareSessionReport(
        session: AuditSessionRecord,
        items: List<AuditSessionItemRecord>
    ) {
        if (!isAdded) return
        val text = buildSessionReportText(session, items)
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "تقرير جرد • ${session.branchName} • ${session.sessionCode}")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            startActivity(Intent.createChooser(intent, if (isArabic) "طباعة / مشاركة التقرير" else "Share Audit Report"))
        }
    }

    private fun compareTwoSessions(s1: AuditSessionRecord, s2: AuditSessionRecord) {
        if (networkExecutor.isShutdown) return
        isComparingSessionsState = true
        val client = apiClient

        networkExecutor.execute {
            var serverText = ""
            if (client != null && s1.serverId > 0 && s2.serverId > 0) {
                runCatching {
                    val resp = client.compareInventorySessions(s1.serverId, s2.serverId)
                    if (resp != null && resp.isSuccess && resp.data != null) {
                        serverText = resp.data!!.optString("summary_ar", resp.data!!.optString("message", ""))
                    }
                }
            }

            val items1 = parseItemsFromPayload(s1.rawPayload)
            val items2 = parseItemsFromPayload(s2.rawPayload)
            val matched1 = items1.filter { it.status == "MATCHED" }.map { it.epc }.toSet()
            val matched2 = items2.filter { it.status == "MATCHED" }.map { it.epc }.toSet()

            val newlyMissing = (matched1 - matched2).toList()
            val newlyFound = (matched2 - matched1).toList()

            val result = SessionComparisonResult(
                session1Label = "${s1.sessionCode} (${s1.auditedAt})",
                session2Label = "${s2.sessionCode} (${s2.auditedAt})",
                matchedDiff = s2.matchedCount - s1.matchedCount,
                missingDiff = s2.missingCount - s1.missingCount,
                extraDiff = s2.extraCount - s1.extraCount,
                weightDiff = s2.scannedWeightGrams - s1.scannedWeightGrams,
                newlyMissingEpcs = newlyMissing,
                newlyFoundEpcs = newlyFound,
                rawSummaryText = serverText
            )

            mainHandler.post {
                if (!isAdded) return@post
                isComparingSessionsState = false
                showComparePickerState = false
                comparisonResultState = result
            }
        }
    }

    private fun openInventoryScanner(targetSession: AuditSessionRecord? = null) {
        try {
            val fragment = MiraInventoryFragment().apply {
                if (targetSession != null) {
                    arguments = Bundle().apply {
                        putInt("session_id", targetSession.serverId)
                        putString("session_code", targetSession.sessionCode)
                        putInt("branch_id", targetSession.branchId)
                    }
                }
            }
            val act = activity
            if (act is UHFMainActivity) {
                act.loadFragment(fragment, "Inventory")
            } else if (isAdded) {
                parentFragmentManager.beginTransaction()
                    .replace(android.R.id.content, fragment, "Inventory")
                    .addToBackStack("Inventory")
                    .commit()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error opening MiraInventoryFragment", e)
            context?.let {
                Toast.makeText(
                    it,
                    if (isArabic) "تعذر فتح شاشة الجرد" else "Unable to open inventory scanner",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun formatInventoryValue(usdAmount: Double): Pair<String, String> {
        val defaultFormatted = try {
            priceManager?.formatPriceDefault(usdAmount)
        } catch (_: Exception) {
            null
        }
        val usdFormatted = String.format(Locale.US, "$%,.2f", usdAmount)

        return if (!defaultFormatted.isNullOrBlank() && !defaultFormatted.contains("$")) {
            defaultFormatted to usdFormatted
        } else {
            val rate = try {
                priceManager?.getExchangeRate("YER")?.takeIf { it > 1.0 } ?: 530.0
            } catch (_: Exception) {
                530.0
            }
            String.format(Locale.US, "%,.0f YER", usdAmount * rate) to usdFormatted
        }
    }

    // ═══════════════════════════════════════════════════════════════════
    //  Jetpack Compose UI
    // ═══════════════════════════════════════════════════════════════════

    @Composable
    private fun InventoryDashboardScreen() {
        val colors = MiraTheme.colors
        val isAr = isArabic
        var branchMenuExpanded by remember { mutableStateOf(false) }

        val (primaryValueStr, secondaryUsdStr) = formatInventoryValue(totalValueUsdState)

        Scaffold(
            containerColor = colors.backgroundTop,
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = { openInventoryScanner(null) },
                    containerColor = colors.goldPrimary,
                    contentColor = Color(0xFF0D1B2A),
                    shape = RoundedCornerShape(16.dp),
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    text = {
                        Text(
                            text = if (isAr) "بدء جرد RFID جديد" else "Start New RFID Audit",
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = CairoFont,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(colors.backgroundTop, colors.backgroundMid, colors.backgroundTop)
                        )
                    )
                    .padding(innerPadding)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. الشريط العلوي
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.goldPrimary.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Inventory,
                                    contentDescription = null,
                                    tint = colors.goldPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = if (isAr) "لوحة تحكم الجرد" else "Inventory Dashboard",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = CairoFont,
                                    color = colors.textPrimary
                                )
                                if (selectedBranchNameState.isNotEmpty() && !canViewAllBranchesState) {
                                    Text(
                                        text = selectedBranchNameState,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = CairoFont,
                                        color = colors.goldPrimary
                                    )
                                }
                                if (lastAuditLabelState.isNotEmpty()) {
                                    Text(
                                        text = lastAuditLabelState,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = CairoFont,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (canViewAllBranchesState) {
                                Box {
                                    Surface(
                                        modifier = Modifier.clickable { branchMenuExpanded = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = colors.cardSurface,
                                        border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.4f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Store,
                                                contentDescription = null,
                                                tint = colors.goldPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = selectedBranchNameState,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFamily = CairoFont,
                                                color = colors.textPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 110.dp)
                                            )
                                            Spacer(modifier = Modifier.width(2.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = null,
                                                tint = colors.goldPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }

                                    DropdownMenu(
                                        expanded = branchMenuExpanded,
                                        onDismissRequest = { branchMenuExpanded = false }
                                    ) {
                                        branchOptionsState.forEach { branch ->
                                            DropdownMenuItem(
                                                text = {
                                                    Text(
                                                        text = branch.name,
                                                        fontFamily = CairoFont,
                                                        fontWeight = if (branch.id == selectedBranchIdState)
                                                            FontWeight.Bold else FontWeight.Normal
                                                    )
                                                },
                                                onClick = {
                                                    branchMenuExpanded = false
                                                    selectedBranchIdState = branch.id
                                                    selectedBranchNameState = branch.name
                                                    fetchInventoryDashboardData()
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            val infiniteTransition = rememberInfiniteTransition(label = "inv_spin")
                            val spinAngle by infiniteTransition.animateFloat(
                                initialValue = 0f,
                                targetValue = 360f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(900, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart
                                ),
                                label = "inv_spin_angle"
                            )

                            Surface(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clickable(enabled = !isLoadingState) {
                                        fetchInventoryDashboardData()
                                    },
                                shape = RoundedCornerShape(12.dp),
                                color = colors.cardSurface,
                                border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.35f))
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        tint = colors.goldPrimary,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .rotate(if (isLoadingState) spinAngle else 0f)
                                    )
                                }
                            }
                        }
                    }

                    // تنبيه خطأ إن وجد
                    errorMessageState?.let { err ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFFEF4444).copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = CairoFont,
                                    color = Color(0xFFFCA5A5),
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { fetchInventoryDashboardData() }) {
                                    Text(
                                        text = if (isAr) "إعادة المحاولة" else "Retry",
                                        color = colors.goldPrimary,
                                        fontFamily = CairoFont,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // 2. البطاقة الرئيسية لقيمة وأوزان المخزون
                    InventoryHeroValueCard(
                        isArabic = isAr,
                        primaryValue = primaryValueStr,
                        secondaryUsd = secondaryUsdStr,
                        totalItems = totalItemsState,
                        totalWeight = totalWeightState,
                        isLoading = isLoadingState
                    )

                    // 3. شبكة مؤشرات المطابقة (2x2 Grid)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AuditStatTile(
                            modifier = Modifier.weight(1f),
                            title = if (isAr) "قطع مطابقة" else "Matched Items",
                            count = matchedItemsState,
                            accentColor = Color(0xFF10B981),
                            icon = Icons.Rounded.CheckCircle
                        )
                        AuditStatTile(
                            modifier = Modifier.weight(1f),
                            title = if (isAr) "قطع مفقودة" else "Missing Items",
                            count = missingItemsState,
                            accentColor = Color(0xFFEF4444),
                            icon = Icons.Rounded.WarningAmber
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AuditStatTile(
                            modifier = Modifier.weight(1f),
                            title = if (isAr) "قطع زائدة / غير مسجلة" else "Extra / Uncatalogued",
                            count = extraItemsState,
                            accentColor = Color(0xFF3B82F6),
                            icon = Icons.Rounded.AddCircleOutline
                        )
                        AuditStatTile(
                            modifier = Modifier.weight(1f),
                            title = if (isAr) "جلسات معلقة" else "Pending Audits",
                            count = pendingSessionsState,
                            accentColor = Color(0xFFF59E0B),
                            icon = Icons.Rounded.PendingActions
                        )
                    }

                    // 4. الرسم البياني الدائري لتوزيع حالة الجرد
                    InventoryAuditDonutCard(
                        isArabic = isAr,
                        matched = matchedItemsState,
                        missing = missingItemsState,
                        extra = extraItemsState
                    )

                    // 5. سجل جلسات الجرد + الطباعة + المقارنة بين جلستين
                    AuditSessionsHistoryCard(
                        isArabic = isAr,
                        sessions = sessionsListState,
                        onInspectSession = { inspectSession(it) },
                        onPrintSession = { session ->
                            printSessionReport(session, parseItemsFromPayload(session.rawPayload))
                        },
                        onOpenSessionInScanner = { openInventoryScanner(it) },
                        onOpenCompareDialog = { showComparePickerState = true }
                    )
                }
            }
        }

        // نافذة تفاصيل جلسة معينة + طباعتها + فتحها في الماسح
        inspectedSessionState?.let { session ->
            SessionDetailDialog(
                isArabic = isAr,
                session = session,
                items = inspectedSessionItemsState,
                isLoading = isLoadingSessionDetailState,
                onDismiss = {
                    inspectedSessionState = null
                    inspectedSessionItemsState = emptyList()
                },
                onPrint = { printSessionReport(session, inspectedSessionItemsState) },
                onShare = { shareSessionReport(session, inspectedSessionItemsState) },
                onOpenInScanner = {
                    inspectedSessionState = null
                    openInventoryScanner(session)
                }
            )
        }

        // نافذة اختيار جلستين للمقارنة
        if (showComparePickerState) {
            CompareSessionsPickerDialog(
                isArabic = isAr,
                sessions = sessionsListState,
                isComparing = isComparingSessionsState,
                onDismiss = { showComparePickerState = false },
                onCompare = { s1, s2 -> compareTwoSessions(s1, s2) }
            )
        }

        // نافذة نتيجة المقارنة بين جلستين
        comparisonResultState?.let { result ->
            ComparisonResultDialog(
                isArabic = isAr,
                result = result,
                onDismiss = { comparisonResultState = null }
            )
        }
    }

    @Composable
    private fun AuditSessionsHistoryCard(
        isArabic: Boolean,
        sessions: List<AuditSessionRecord>,
        onInspectSession: (AuditSessionRecord) -> Unit,
        onPrintSession: (AuditSessionRecord) -> Unit,
        onOpenSessionInScanner: (AuditSessionRecord) -> Unit,
        onOpenCompareDialog: () -> Unit
    ) {
        val colors = MiraTheme.colors

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.28f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = colors.goldPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = if (isArabic) "سجل جلسات الجرد (${sessions.size})" else "Audit Sessions (${sessions.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont,
                            color = colors.textPrimary
                        )
                    }

                    if (sessions.size >= 2) {
                        OutlinedButton(
                            onClick = onOpenCompareDialog,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFF06B6D4).copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CompareArrows,
                                contentDescription = null,
                                tint = Color(0xFF06B6D4),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isArabic) "مقارنة جلستين" else "Compare",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = CairoFont,
                                color = Color(0xFF06B6D4)
                            )
                        }
                    }
                }

                if (sessions.isEmpty()) {
                    Text(
                        text = if (isArabic) "لا توجد جلسات جرد محفوظة بعد — ابدأ جلسة جرد جديدة من الزر أدناه."
                        else "No audit sessions recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = CairoFont,
                        color = colors.textSecondary
                    )
                } else {
                    sessions.take(15).forEach { session ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onInspectSession(session) },
                            shape = RoundedCornerShape(14.dp),
                            color = colors.backgroundMid.copy(alpha = 0.7f),
                            border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.2f))
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.sessionCode,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 13.sp,
                                            color = colors.goldPrimary
                                        )
                                        Text(
                                            text = "${session.branchName} • ${session.auditedAt}",
                                            fontSize = 11.sp,
                                            fontFamily = CairoFont,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (session.isLocalOnly) {
                                            Color(0xFFF59E0B).copy(alpha = 0.16f)
                                        } else {
                                            Color(0xFF10B981).copy(alpha = 0.16f)
                                        }
                                    ) {
                                        Text(
                                            text = if (session.isLocalOnly) {
                                                if (isArabic) "محلي" else "Local"
                                            } else {
                                                if (isArabic) "معتمد" else "Synced"
                                            },
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = CairoFont,
                                            color = if (session.isLocalOnly) Color(0xFFF59E0B) else Color(0xFF10B981),
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (isArabic) "مطابق: ${session.matchedCount}/${session.expectedCount}"
                                        else "Matched: ${session.matchedCount}/${session.expectedCount}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = CairoFont,
                                        color = Color(0xFF10B981)
                                    )
                                    Text(
                                        text = if (isArabic) "مفقود: ${session.missingCount}" else "Missing: ${session.missingCount}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = CairoFont,
                                        color = Color(0xFFEF4444)
                                    )
                                    Text(
                                        text = if (isArabic) "زائد: ${session.extraCount}" else "Extra: ${session.extraCount}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = CairoFont,
                                        color = Color(0xFF3B82F6)
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.2fg", session.scannedWeightGrams),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = colors.goldPrimary
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onInspectSession(session) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.weight(1f).height(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (isArabic) "التفاصيل" else "Details",
                                            fontSize = 10.sp,
                                            fontFamily = CairoFont,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { onPrintSession(session) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.weight(1f).height(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.Print, contentDescription = null, tint = Color(0xFF06B6D4), modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (isArabic) "طباعة" else "Print",
                                            fontSize = 10.sp,
                                            fontFamily = CairoFont,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF06B6D4)
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = { onOpenSessionInScanner(session) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.weight(1f).height(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = colors.goldPrimary, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (isArabic) "فتح" else "Open",
                                            fontSize = 10.sp,
                                            fontFamily = CairoFont,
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
        }
    }

    @Composable
    private fun SessionDetailDialog(
        isArabic: Boolean,
        session: AuditSessionRecord,
        items: List<AuditSessionItemRecord>,
        isLoading: Boolean,
        onDismiss: () -> Unit,
        onPrint: () -> Unit,
        onShare: () -> Unit,
        onOpenInScanner: () -> Unit
    ) {
        val colors = MiraTheme.colors
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = colors.cardSurface,
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = session.sessionCode,
                        color = colors.goldPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "${session.branchName} • ${session.auditedAt}",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = CairoFont
                    )
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isArabic) {
                            "مطابق: ${session.matchedCount}/${session.expectedCount} • مفقود: ${session.missingCount} • غير مسجل: ${session.extraCount}"
                        } else {
                            "Matched: ${session.matchedCount}/${session.expectedCount} • Missing: ${session.missingCount} • Extra: ${session.extraCount}"
                        },
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = if (isArabic) {
                            "الوزن الممسوح: ${String.format(Locale.US, "%.2fg", session.scannedWeightGrams)}"
                        } else {
                            "Scanned weight: ${String.format(Locale.US, "%.2fg", session.scannedWeightGrams)}"
                        },
                        color = colors.goldPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )

                    if (isLoading) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = colors.goldPrimary, modifier = Modifier.size(26.dp))
                        }
                    } else if (items.isNotEmpty()) {
                        Divider(color = colors.textSecondary.copy(alpha = 0.2f))
                        items.take(40).forEach { item ->
                            val stColor = when (item.status) {
                                "MATCHED" -> Color(0xFF10B981)
                                "MISSING" -> Color(0xFFEF4444)
                                else -> Color(0xFFF59E0B)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = CairoFont,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.karat} • ${String.format(Locale.US, "%.2fg", item.weightGrams)} • ${item.epc}",
                                        color = colors.textSecondary,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = item.status,
                                    color = stColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(onClick = onPrint, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Print, contentDescription = null, tint = Color(0xFF06B6D4), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isArabic) "طباعة" else "Print", color = Color(0xFF06B6D4), fontSize = 11.sp, fontFamily = CairoFont)
                        }
                        OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Share, contentDescription = null, tint = colors.goldPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isArabic) "مشاركة" else "Share", color = colors.goldPrimary, fontSize = 11.sp, fontFamily = CairoFont)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onOpenInScanner,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.goldPrimary, contentColor = Color(0xFF0D1B2A))
                ) {
                    Text(
                        text = if (isArabic) "فتح في شاشة الجرد" else "Open in Scanner",
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(if (isArabic) "إغلاق" else "Close", fontFamily = CairoFont, color = colors.textSecondary)
                }
            }
        )
    }

    @Composable
    private fun CompareSessionsPickerDialog(
        isArabic: Boolean,
        sessions: List<AuditSessionRecord>,
        isComparing: Boolean,
        onDismiss: () -> Unit,
        onCompare: (AuditSessionRecord, AuditSessionRecord) -> Unit
    ) {
        val colors = MiraTheme.colors
        var firstIdx by remember { mutableIntStateOf(if (sessions.size > 1) 1 else 0) }
        var secondIdx by remember { mutableIntStateOf(0) }

        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = colors.cardSurface,
            title = {
                Text(
                    text = if (isArabic) "مقارنة جلستي جرد" else "Compare Two Audit Sessions",
                    color = colors.goldPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = CairoFont,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (isArabic) "الجلسة الأولى (الأساس):" else "First Session (Baseline):",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    sessions.forEachIndexed { idx, s ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { firstIdx = idx },
                            shape = RoundedCornerShape(10.dp),
                            color = if (firstIdx == idx) colors.goldPrimary.copy(alpha = 0.18f) else colors.backgroundMid,
                            border = BorderStroke(
                                1.dp,
                                if (firstIdx == idx) colors.goldPrimary else colors.textSecondary.copy(alpha = 0.2f)
                            )
                        ) {
                            Text(
                                text = "${s.sessionCode} • ${s.auditedAt} (${s.matchedCount}/${s.expectedCount})",
                                color = colors.textPrimary,
                                fontSize = 11.sp,
                                fontFamily = CairoFont,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Text(
                        text = if (isArabic) "الجلسة الثانية (للمقارنة):" else "Second Session (Target):",
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    sessions.forEachIndexed { idx, s ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { secondIdx = idx },
                            shape = RoundedCornerShape(10.dp),
                            color = if (secondIdx == idx) Color(0xFF06B6D4).copy(alpha = 0.18f) else colors.backgroundMid,
                            border = BorderStroke(
                                1.dp,
                                if (secondIdx == idx) Color(0xFF06B6D4) else colors.textSecondary.copy(alpha = 0.2f)
                            )
                        ) {
                            Text(
                                text = "${s.sessionCode} • ${s.auditedAt} (${s.matchedCount}/${s.expectedCount})",
                                color = colors.textPrimary,
                                fontSize = 11.sp,
                                fontFamily = CairoFont,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !isComparing && sessions.size >= 2 && firstIdx != secondIdx,
                    onClick = { onCompare(sessions[firstIdx], sessions[secondIdx]) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF06B6D4), contentColor = Color(0xFF0D1B2A))
                ) {
                    Text(
                        text = if (isComparing) (if (isArabic) "جاري المقارنة..." else "Comparing...")
                        else (if (isArabic) "تنفيذ المقارنة" else "Compare Now"),
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(if (isArabic) "إلغاء" else "Cancel", fontFamily = CairoFont, color = colors.textSecondary)
                }
            }
        )
    }

    @Composable
    private fun ComparisonResultDialog(
        isArabic: Boolean,
        result: SessionComparisonResult,
        onDismiss: () -> Unit
    ) {
        val colors = MiraTheme.colors
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = colors.cardSurface,
            title = {
                Text(
                    text = if (isArabic) "نتيجة المقارنة بين الجلستين" else "Session Comparison Result",
                    color = colors.goldPrimary,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = CairoFont,
                    fontSize = 15.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "1) ${result.session1Label}",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = "2) ${result.session2Label}",
                        color = Color(0xFF06B6D4),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Divider(color = colors.textSecondary.copy(alpha = 0.2f))
                    Text(
                        text = if (isArabic) "فرق القطع المطابقة: ${String.format(Locale.US, "%+d", result.matchedDiff)}"
                        else "Matched diff: ${String.format(Locale.US, "%+d", result.matchedDiff)}",
                        color = Color(0xFF10B981),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = if (isArabic) "فرق القطع المفقودة: ${String.format(Locale.US, "%+d", result.missingDiff)}"
                        else "Missing diff: ${String.format(Locale.US, "%+d", result.missingDiff)}",
                        color = Color(0xFFEF4444),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    Text(
                        text = if (isArabic) "فرق الوزن الممسوح: ${String.format(Locale.US, "%+.2fg", result.weightDiff)}"
                        else "Scanned weight diff: ${String.format(Locale.US, "%+.2fg", result.weightDiff)}",
                        color = colors.goldPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont
                    )
                    if (result.newlyMissingEpcs.isNotEmpty()) {
                        Text(
                            text = if (isArabic) "قطع اختفت في الجلسة الثانية (${result.newlyMissingEpcs.size}):"
                            else "Newly missing (${result.newlyMissingEpcs.size}):",
                            color = Color(0xFFEF4444),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont
                        )
                        result.newlyMissingEpcs.take(15).forEach { epc ->
                            Text(text = "• $epc", color = colors.textSecondary, fontSize = 10.sp)
                        }
                    }
                    if (result.newlyFoundEpcs.isNotEmpty()) {
                        Text(
                            text = if (isArabic) "قطع ظهرت في الجلسة الثانية (${result.newlyFoundEpcs.size}):"
                            else "Newly found (${result.newlyFoundEpcs.size}):",
                            color = Color(0xFF10B981),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = CairoFont
                        )
                        result.newlyFoundEpcs.take(15).forEach { epc ->
                            Text(text = "• $epc", color = colors.textSecondary, fontSize = 10.sp)
                        }
                    }
                    if (result.rawSummaryText.isNotBlank()) {
                        Text(
                            text = result.rawSummaryText,
                            color = colors.textPrimary,
                            fontSize = 11.sp,
                            fontFamily = CairoFont
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.goldPrimary, contentColor = Color(0xFF0D1B2A))
                ) {
                    Text(if (isArabic) "تم" else "Done", fontWeight = FontWeight.Bold, fontFamily = CairoFont)
                }
            }
        )
    }

    @Composable
    private fun InventoryHeroValueCard(
        isArabic: Boolean,
        primaryValue: String,
        secondaryUsd: String,
        totalItems: Int,
        totalWeight: Double,
        isLoading: Boolean
    ) {
        val colors = MiraTheme.colors

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.45f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                colors.goldPrimary.copy(alpha = 0.18f),
                                Color(0xFF06B6D4).copy(alpha = 0.10f),
                                Color.Transparent
                            )
                        )
                    )
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isArabic) "القيمة التقديرية للمخزون" else "Estimated Stock Value",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = CairoFont,
                                color = colors.textSecondary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (isLoading && totalItems == 0) "..." else primaryValue,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.goldPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = secondaryUsd,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF10B981)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.goldPrimary.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Diamond,
                                contentDescription = null,
                                tint = colors.goldPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }

                    Divider(color = colors.textSecondary.copy(alpha = 0.15f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Inventory2,
                                contentDescription = null,
                                tint = Color(0xFF06B6D4),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (isArabic) "إجمالي القطع" else "Total Pieces",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = CairoFont,
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = String.format(Locale.US, "%,d", totalItems),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = colors.textPrimary
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(32.dp)
                                .background(colors.textSecondary.copy(alpha = 0.2f))
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Scale,
                                contentDescription = null,
                                tint = colors.goldPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = if (isArabic) "إجمالي الوزن الصافي" else "Total Net Weight",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = CairoFont,
                                    color = colors.textSecondary
                                )
                                Text(
                                    text = String.format(Locale.US, "%,.3f g", totalWeight),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun AuditStatTile(
        modifier: Modifier = Modifier,
        title: String,
        count: Int,
        accentColor: Color,
        icon: ImageVector
    ) {
        val colors = MiraTheme.colors

        Card(
            modifier = modifier,
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, accentColor.copy(alpha = 0.32f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = CairoFont,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = String.format(Locale.US, "%,d", count),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = accentColor
                    )
                }

                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }

    @Composable
    private fun InventoryAuditDonutCard(
        isArabic: Boolean,
        matched: Int,
        missing: Int,
        extra: Int
    ) {
        val colors = MiraTheme.colors
        val total = matched + missing + extra
        val matchPercent = if (total > 0) (matched * 100f) / total else 0f

        val animProgress by animateFloatAsState(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            label = "donut_anim"
        )

        val matchedColor = Color(0xFF10B981)
        val missingColor = Color(0xFFEF4444)
        val extraColor = Color(0xFF3B82F6)

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.cardSurface),
            border = BorderStroke(1.dp, colors.goldPrimary.copy(alpha = 0.25f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PieChart,
                        contentDescription = null,
                        tint = colors.goldPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (isArabic) "تحليل حالة مطابقة الجرد" else "Inventory Audit Status Breakdown",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        fontFamily = CairoFont,
                        color = colors.textPrimary
                    )
                }

                if (total <= 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isArabic) "📭 لا توجد بيانات جرد مسجلة بعد" else "📭 No previous audit data available",
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = CairoFont,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        Box(
                            modifier = Modifier.size(150.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val strokeWidth = 22.dp.toPx()
                                val diameter = size.minDimension - strokeWidth
                                val topLeft = Offset(
                                    (size.width - diameter) / 2f,
                                    (size.height - diameter) / 2f
                                )
                                val arcSize = Size(diameter, diameter)

                                val segments = listOf(
                                    matched to matchedColor,
                                    missing to missingColor,
                                    extra to extraColor
                                ).filter { it.first > 0 }

                                var startAngle = -90f
                                val gap = if (segments.size > 1) 3f else 0f

                                segments.forEach { (value, segColor) ->
                                    val sweep = ((value.toFloat() / total.toFloat()) * 360f * animProgress) - gap
                                    if (sweep > 0f) {
                                        drawArc(
                                            color = segColor,
                                            startAngle = startAngle + (gap / 2f),
                                            sweepAngle = sweep,
                                            useCenter = false,
                                            topLeft = topLeft,
                                            size = arcSize,
                                            style = Stroke(width = strokeWidth, cap = StrokeCap.Butt)
                                        )
                                    }
                                    startAngle += (value.toFloat() / total.toFloat()) * 360f * animProgress
                                }
                            }

                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = String.format(Locale.US, "%.0f%%", matchPercent),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = matchedColor
                                )
                                Text(
                                    text = if (isArabic) "نسبة المطابقة" else "Matched",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = CairoFont,
                                    color = colors.textSecondary
                                )
                            }
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(start = 8.dp)
                        ) {
                            LegendItemRow(
                                label = if (isArabic) "مطابق" else "Matched",
                                count = matched,
                                total = total,
                                color = matchedColor
                            )
                            LegendItemRow(
                                label = if (isArabic) "مفقود" else "Missing",
                                count = missing,
                                total = total,
                                color = missingColor
                            )
                            LegendItemRow(
                                label = if (isArabic) "زائد / غير مسجل" else "Extra",
                                count = extra,
                                total = total,
                                color = extraColor
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun LegendItemRow(
        label: String,
        count: Int,
        total: Int,
        color: Color
    ) {
        val colors = MiraTheme.colors
        val pct = if (total > 0) (count * 100f) / total else 0f

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = CairoFont,
                    color = colors.textPrimary
                )
                Text(
                    text = String.format(Locale.US, "%,d (%.1f%%)", count, pct),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary
                )
            }
        }
    }
}
