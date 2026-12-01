package com.example.uhf.ui.package com.example.uhf.ui.reports

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.uhf.R
import com.example.uhf.api.MiraApiClient
import com.example.uhf.charts.ReportChartGenerator
import com.example.uhf.export.ReportExporter
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraOrgProfileManager
import com.example.uhf.manager.PermissionManager
import com.example.uhf.model.ReportModels
import com.example.uhf.print.ReportPrintManager
import com.example.uhf.repository.ReportRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

// لوحة الألوان الداكنة والذهبية المعتمدة لنظام MIRA ID
private val MiraBgDark = androidx.compose.ui.graphics.Color(0xFF0A101D)
private val MiraSurfaceCard = androidx.compose.ui.graphics.Color(0xFF121C31)
private val MiraBorderSubtle = androidx.compose.ui.graphics.Color(0xFF1E2D4D)
private val MiraGoldPrimary = androidx.compose.ui.graphics.Color(0xFFD4AF37)
private val MiraGoldSoft = androidx.compose.ui.graphics.Color(0xFFC9A84C)
private val MiraEmerald = androidx.compose.ui.graphics.Color(0xFF10B981)
private val MiraTextSecondary = androidx.compose.ui.graphics.Color(0xFF94A3B8)

data class ReportsUiState(
    val isArabic: Boolean = Locale.getDefault().language == "ar",
    val branchName: String = "",
    val branchId: Int = 1,
    val selectedCategoryIndex: Int = 0,
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val isLoading: Boolean = false,
    val allReports: List<ReportModels.ReportItem> = emptyList(),
    val filteredReports: List<ReportModels.ReportItem> = emptyList(),
    val activeViewer: ActiveReportViewer? = null,
    val lastLoadedData: JSONObject? = null,
    val lastLoadedType: String = "",
    val lastFromDate: String = "",
    val lastToDate: String = "",
    val showQuickExportSheet: Boolean = false
)

data class ActiveReportViewer(
    val type: String,
    val title: String,
    val isAdvanced: Boolean,
    val fromDate: String,
    val toDate: String,
    val searchFilter: String = "",
    val filter1: String = "",
    val filter2: String = "",
    val isLoadingData: Boolean = true,
    val rawData: JSONObject? = null,
    val formattedItems: List<ReportModels.GenericItem> = emptyList(),
    val chartBitmap: Bitmap? = null,
    val errorMessage: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiraReportsProScreen(
    context: Context = LocalContext.current,
    onNavigateBack: (() -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val orgProfile = remember { MiraOrgProfileManager.getInstance(context) }
    val apiClient = remember { MiraApiClient.getInstance(context) }
    val branchesManager = remember { MiraBranchesManager.getInstance(context) }
    val permissionManager = remember { PermissionManager.getInstance(context) }
    val reportRepository = remember { ReportRepository.getInstance(context) }

    val uiStateFlow = remember {
        val isAr = Locale.getDefault().language == "ar"
        val activeBranchId = branchesManager?.activeBranchId ?: 1
        val activeBranchName = branchesManager?.activeBranchName ?: if (isAr) "الفرع الرئيسي" else "Main Branch"
        val initialList = buildReportsCatalog(isAr)
        MutableStateFlow(
            ReportsUiState(
                isArabic = isAr,
                branchId = activeBranchId,
                branchName = activeBranchName,
                allReports = initialList,
                filteredReports = initialList
            )
        )
    }
    val state by uiStateFlow.collectAsState()

    fun applyFilters(
        all: List<ReportModels.ReportItem>,
        categoryIdx: Int,
        query: String
    ): List<ReportModels.ReportItem> {
        val q = query.trim().lowercase(Locale.getDefault())
        val categories = ReportModels.ReportCategory.values()
        val byCat = if (categoryIdx == 0) {
            all
        } else {
            val target = categories.getOrNull(categoryIdx - 1)
            if (target != null) all.filter { it.category == target } else all
        }
        if (q.isEmpty()) return byCat
        return byCat.filter { item ->
            item.title.lowercase(Locale.getDefault()).contains(q) ||
                item.subtitle.lowercase(Locale.getDefault()).contains(q) ||
                item.type.lowercase(Locale.getDefault()).contains(q)
        }
    }

    fun executeReportFetch(
        type: String,
        title: String,
        isAdvanced: Boolean,
        fromDate: String,
        toDate: String,
        searchFilter: String = "",
        filter1: String = "",
        filter2: String = "",
        extraFilters: ReportModels.ReportFilters? = null
    ) {
        uiStateFlow.update {
            it.copy(
                activeViewer = ActiveReportViewer(
                    type = type,
                    title = title,
                    isAdvanced = isAdvanced,
                    fromDate = fromDate,
                    toDate = toDate,
                    searchFilter = searchFilter,
                    filter1 = filter1,
                    filter2 = filter2,
                    isLoadingData = true,
                    errorMessage = null
                )
            )
        }

        val filters = extraFilters ?: ReportModels.ReportFilters().apply {
            this.fromDate = fromDate
            this.toDate = toDate
            this.branchId = state.branchId
            this.searchQuery = searchFilter
            this.filter1 = filter1
            this.filter2 = filter2
        }

        val liveData = if (isAdvanced) {
            reportRepository.fetchAdvancedReport(type, filters)
        } else {
            reportRepository.fetchReport(type, filters)
        }

        liveData.observeForever { result ->
            if (result == null || !result.success || result.data == null) {
                val err = result?.errorMessage ?: if (state.isArabic) "فشل تحميل التقرير" else "Failed to load report"
                uiStateFlow.update { prev ->
                    prev.copy(
                        activeViewer = prev.activeViewer?.copy(
                            isLoadingData = false,
                            errorMessage = err
                        )
                    )
                }
                return@observeForever
            }

            scope.launch {
                val preparedData = withContext(Dispatchers.Default) {
                    prepareReportPayload(type, result.data, state.isArabic)
                }
                uiStateFlow.update { prev ->
                    prev.copy(
                        lastLoadedData = preparedData.normalizedJson,
                        lastLoadedType = type,
                        lastFromDate = fromDate,
                        lastToDate = toDate,
                        activeViewer = prev.activeViewer?.copy(
                            isLoadingData = false,
                            rawData = preparedData.normalizedJson,
                            formattedItems = preparedData.formattedItems,
                            chartBitmap = preparedData.chartBitmap,
                            errorMessage = null
                        )
                    )
                }
            }
        }
    }

    fun onReportCardClick(item: ReportModels.ReportItem) {
        if (permissionManager != null && !permissionManager.canAccessFragment("Reports")) {
            Toast.makeText(
                context,
                if (state.isArabic) "⛔ غير مصرح بالوصول للتقارير" else "⛔ Access Denied",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val defaultFrom = defaultDateOffset(-30)
        val defaultTo = defaultDateOffset(0)
        val reportTitle = "${item.icon} ${item.title}"

        when (item.type) {
            "user_timeline" -> {
                reportRepository.fetchUsers().observeForever { users ->
                    if (users.isNullOrEmpty()) {
                        Toast.makeText(
                            context,
                            if (state.isArabic) "لا يوجد مستخدمين" else "No users found",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@observeForever
                    }
                    val firstUser = users.first()
                    val filters = ReportModels.ReportFilters().apply {
                        userId = firstUser.id
                        fromDate = defaultFrom
                        toDate = defaultTo
                        branchId = state.branchId
                    }
                    executeReportFetch(item.type, reportTitle, true, defaultFrom, defaultTo, extraFilters = filters)
                }
            }
            "gate_security_index" -> {
                reportRepository.fetchGates(state.branchId).observeForever { gates ->
                    val filters = ReportModels.ReportFilters().apply {
                        branchId = state.branchId
                        if (!gates.isNullOrEmpty()) {
                            gateId = gates.first().id
                        }
                    }
                    executeReportFetch(item.type, reportTitle, true, defaultFrom, defaultTo, extraFilters = filters)
                }
            }
            else -> {
                executeReportFetch(
                    type = item.type,
                    title = reportTitle,
                    isAdvanced = item.isAdvanced,
                    fromDate = defaultFrom,
                    toDate = defaultTo
                )
            }
        }
    }

    Scaffold(
        containerColor = MiraBgDark,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(androidx.compose.ui.graphics.Color(0xFF131F38), MiraBgDark)
                        )
                    )
            ) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                        titleContentColor = androidx.compose.ui.graphics.Color.White
                    ),
                    navigationIcon = {
                        if (onNavigateBack != null) {
                            IconButton(onClick = onNavigateBack) {
                                Icon(
                                    imageVector = Icons.Outlined.ArrowBack,
                                    contentDescription = if (state.isArabic) "رجوع" else "Back",
                                    tint = MiraGoldPrimary
                                )
                            }
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = if (state.isArabic) "مركز التقارير الذكي" else "Smart Reports Hub",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = androidx.compose.ui.graphics.Color.White
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.Storefront,
                                    contentDescription = null,
                                    tint = MiraGoldSoft,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = state.branchName,
                                    fontSize = 12.sp,
                                    color = MiraTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                uiStateFlow.update {
                                    val nextVisible = !it.isSearchVisible
                                    val nextQuery = if (!nextVisible) "" else it.searchQuery
                                    it.copy(
                                        isSearchVisible = nextVisible,
                                        searchQuery = nextQuery,
                                        filteredReports = applyFilters(it.allReports, it.selectedCategoryIndex, nextQuery)
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = if (state.isArabic) "بحث" else "Search",
                                tint = MiraGoldPrimary
                            )
                        }
                        IconButton(
                            onClick = {
                                val updated = buildReportsCatalog(state.isArabic)
                                uiStateFlow.update {
                                    it.copy(
                                        allReports = updated,
                                        filteredReports = applyFilters(updated, it.selectedCategoryIndex, it.searchQuery)
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = if (state.isArabic) "تحديث" else "Refresh",
                                tint = MiraEmerald
                            )
                        }
                    }
                )

                if (state.isSearchVisible) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = { q ->
                            uiStateFlow.update {
                                it.copy(
                                    searchQuery = q,
                                    filteredReports = applyFilters(it.allReports, it.selectedCategoryIndex, q)
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = if (state.isArabic) "ابحث باسم التقرير أو التصنيف..." else "Search report title or type...",
                                color = MiraTextSecondary,
                                fontSize = 13.sp
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = null, tint = MiraGoldPrimary)
                        },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = {
                                    uiStateFlow.update {
                                        it.copy(
                                            searchQuery = "",
                                            filteredReports = applyFilters(it.allReports, it.selectedCategoryIndex, "")
                                        )
                                    }
                                }) {
                                    Icon(Icons.Outlined.Clear, contentDescription = null, tint = MiraTextSecondary)
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MiraGoldPrimary,
                            unfocusedBorderColor = MiraBorderSubtle,
                            focusedTextColor = androidx.compose.ui.graphics.Color.White,
                            unfocusedTextColor = androidx.compose.ui.graphics.Color.White,
                            cursorColor = MiraGoldPrimary
                        ),
                        shape = RoundedCornerShape(14.dp)
                    )
                }

                // شريط تصنيفات التقارير
                val categoryLabels = if (state.isArabic) {
                    listOf("الكل", "عام", "المبيعات", "المخزون", "الحركة", "الأمان", "المالية", "تحليلات")
                } else {
                    listOf("All", "General", "Sales", "Inventory", "Movement", "Security", "Financial", "Analytics")
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(categoryLabels.size) { index ->
                        val selected = state.selectedCategoryIndex == index
                        FilterChip(
                            selected = selected,
                            onClick = {
                                uiStateFlow.update {
                                    it.copy(
                                        selectedCategoryIndex = index,
                                        filteredReports = applyFilters(it.allReports, index, it.searchQuery)
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = categoryLabels[index],
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 12.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MiraSurfaceCard,
                                labelColor = MiraTextSecondary,
                                selectedContainerColor = MiraGoldPrimary.copy(alpha = 0.22f),
                                selectedLabelColor = MiraGoldPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = MiraBorderSubtle,
                                selectedBorderColor = MiraGoldPrimary
                            )
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (state.lastLoadedData == null) {
                        Toast.makeText(
                            context,
                            if (state.isArabic) "⚠️ افتح تقريراً أولاً لتصديره" else "⚠️ Load a report first to export",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        uiStateFlow.update { it.copy(showQuickExportSheet = true) }
                    }
                },
                containerColor = MiraGoldPrimary,
                contentColor = MiraBgDark,
                icon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                text = {
                    Text(
                        text = if (state.isArabic) "تصدير سريع" else "Quick Export",
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 88.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.filteredReports, key = { it.type }) { item ->
                ReportCardCompose(
                    item = item,
                    isArabic = state.isArabic,
                    onClick = { onReportCardClick(item) }
                )
            }
        }
    }

    // نافذة عرض التقرير الموحدة بالرسم البياني والبيانات والتصدير والطباعة
    state.activeViewer?.let { viewer ->
        ReportViewerDialog(
            viewer = viewer,
            isArabic = state.isArabic,
            onDismiss = { uiStateFlow.update { it.copy(activeViewer = null) } },
            onApplyFilters = { newFrom, newTo, q, f1, f2 ->
                executeReportFetch(
                    type = viewer.type,
                    title = viewer.title,
                    isAdvanced = viewer.isAdvanced,
                    fromDate = newFrom,
                    toDate = newTo,
                    searchFilter = q,
                    filter1 = f1,
                    filter2 = f2
                )
            },
            onExportCsv = {
                val data = viewer.rawData ?: return@ReportViewerDialog
                val file = ReportExporter.exportToCSV(
                    context, data, viewer.type, viewer.fromDate, viewer.toDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "text/csv")
            },
            onExportPdf = {
                val data = viewer.rawData ?: return@ReportViewerDialog
                val file = ReportExporter.exportToPDF(
                    context, data, viewer.type, viewer.fromDate, viewer.toDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "application/pdf")
            },
            onPrint = {
                val data = viewer.rawData ?: return@ReportViewerDialog
                val html = ReportPrintManager.generateReportHtml(
                    data,
                    viewer.type,
                    orgProfile?.orgName,
                    branchesManager?.activeBranchName,
                    viewer.fromDate,
                    viewer.toDate,
                    state.isArabic
                )
                ReportPrintManager.printHtmlReport(context, html, "MIRA_Report_${viewer.type}")
            }
        )
    }

    if (state.showQuickExportSheet) {
        QuickExportDialog(
            isArabic = state.isArabic,
            onDismiss = { uiStateFlow.update { it.copy(showQuickExportSheet = false) } },
            onCsv = {
                uiStateFlow.update { it.copy(showQuickExportSheet = false) }
                val data = state.lastLoadedData ?: return@QuickExportDialog
                val file = ReportExporter.exportToCSV(
                    context, data, state.lastLoadedType, state.lastFromDate, state.lastToDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "text/csv")
            },
            onPdf = {
                uiStateFlow.update { it.copy(showQuickExportSheet = false) }
                val data = state.lastLoadedData ?: return@QuickExportDialog
                val file = ReportExporter.exportToPDF(
                    context, data, state.lastLoadedType, state.lastFromDate, state.lastToDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "application/pdf")
            },
            onPrint = {
                uiStateFlow.update { it.copy(showQuickExportSheet = false) }
                val data = state.lastLoadedData ?: return@QuickExportDialog
                val html = ReportPrintManager.generateReportHtml(
                    data,
                    state.lastLoadedType,
                    orgProfile?.orgName,
                    branchesManager?.activeBranchName,
                    state.lastFromDate,
                    state.lastToDate,
                    state.isArabic
                )
                ReportPrintManager.printHtmlReport(context, html, "MIRA_Report_${state.lastLoadedType}")
            }
        )
    }
}

@Composable
private fun ReportCardCompose(
    item: ReportModels.ReportItem,
    isArabic: Boolean,
    onClick: () -> Unit
) {
    val accentTint = if (item.isAdvanced) MiraGoldPrimary else MiraGoldSoft
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 132.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MiraSurfaceCard,
        border = BorderStroke(
            width = if (item.isAdvanced) 1.2.dp else 1.dp,
            color = if (item.isAdvanced) MiraGoldPrimary.copy(alpha = 0.55f) else MiraBorderSubtle
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(accentTint.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = item.icon, fontSize = 20.sp)
                }

                if (item.isAdvanced) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MiraGoldPrimary.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = if (isArabic) "✨ متقدم" else "✨ Pro",
                            color = MiraGoldPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Column {
                Text(
                    text = item.title,
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.subtitle,
                    color = MiraTextSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.uhf.R
import com.example.uhf.api.MiraApiClient
import com.example.uhf.charts.ReportChartGenerator
import com.example.uhf.export.ReportExporter
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraOrgProfileManager
import com.example.uhf.manager.PermissionManager
import com.example.uhf.model.ReportModels
import com.example.uhf.print.ReportPrintManager
import com.example.uhf.repository.ReportRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

// لوحة الألوان الداكنة والذهبية المعتمدة لنظام MIRA ID
private val MiraBgDark = androidx.compose.ui.graphics.Color(0xFF0A101D)
private val MiraSurfaceCard = androidx.compose.ui.graphics.Color(0xFF121C31)
private val MiraBorderSubtle = androidx.compose.ui.graphics.Color(0xFF1E2D4D)
private val MiraGoldPrimary = androidx.compose.ui.graphics.Color(0xFFD4AF37)
private val MiraGoldSoft = androidx.compose.ui.graphics.Color(0xFFC9A84C)
private val MiraEmerald = androidx.compose.ui.graphics.Color(0xFF10B981)
private val MiraTextSecondary = androidx.compose.ui.graphics.Color(0xFF94A3B8)

data class ReportsUiState(
    val isArabic: Boolean = Locale.getDefault().language == "ar",
    val branchName: String = "",
    val branchId: Int = 1,
    val selectedCategoryIndex: Int = 0,
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val isLoading: Boolean = false,
    val allReports: List<ReportModels.ReportItem> = emptyList(),
    val filteredReports: List<ReportModels.ReportItem> = emptyList(),
    val activeViewer: ActiveReportViewer? = null,
    val lastLoadedData: JSONObject? = null,
    val lastLoadedType: String = "",
    val lastFromDate: String = "",
    val lastToDate: String = "",
    val showQuickExportSheet: Boolean = false
)

data class ActiveReportViewer(
    val type: String,
    val title: String,
    val isAdvanced: Boolean,
    val fromDate: String,
    val toDate: String,
    val searchFilter: String = "",
    val filter1: String = "",
    val filter2: String = "",
    val isLoadingData: Boolean = true,
    val rawData: JSONObject? = null,
    val formattedItems: List<ReportModels.GenericItem> = emptyList(),
    val chartBitmap: Bitmap? = null,
    val errorMessage: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiraReportsProScreen(
    context: Context = LocalContext.current,
    onNavigateBack: (() -> Unit)? = null
) {
    val scope = rememberCoroutineScope()
    val orgProfile = remember { MiraOrgProfileManager.getInstance(context) }
    val apiClient = remember { MiraApiClient.getInstance(context) }
    val branchesManager = remember { MiraBranchesManager.getInstance(context) }
    val permissionManager = remember { PermissionManager.getInstance(context) }
    val reportRepository = remember { ReportRepository.getInstance(context) }

    val uiStateFlow = remember {
        val isAr = Locale.getDefault().language == "ar"
        val activeBranchId = branchesManager?.activeBranchId ?: 1
        val activeBranchName = branchesManager?.activeBranchName ?: if (isAr) "الفرع الرئيسي" else "Main Branch"
        val initialList = buildReportsCatalog(isAr)
        MutableStateFlow(
            ReportsUiState(
                isArabic = isAr,
                branchId = activeBranchId,
                branchName = activeBranchName,
                allReports = initialList,
                filteredReports = initialList
            )
        )
    }
    val state by uiStateFlow.collectAsState()

    fun applyFilters(
        all: List<ReportModels.ReportItem>,
        categoryIdx: Int,
        query: String
    ): List<ReportModels.ReportItem> {
        val q = query.trim().lowercase(Locale.getDefault())
        val categories = ReportModels.ReportCategory.values()
        val byCat = if (categoryIdx == 0) {
            all
        } else {
            val target = categories.getOrNull(categoryIdx - 1)
            if (target != null) all.filter { it.category == target } else all
        }
        if (q.isEmpty()) return byCat
        return byCat.filter { item ->
            item.title.lowercase(Locale.getDefault()).contains(q) ||
                item.subtitle.lowercase(Locale.getDefault()).contains(q) ||
                item.type.lowercase(Locale.getDefault()).contains(q)
        }
    }

    fun executeReportFetch(
        type: String,
        title: String,
        isAdvanced: Boolean,
        fromDate: String,
        toDate: String,
        searchFilter: String = "",
        filter1: String = "",
        filter2: String = "",
        extraFilters: ReportModels.ReportFilters? = null
    ) {
        uiStateFlow.update {
            it.copy(
                activeViewer = ActiveReportViewer(
                    type = type,
                    title = title,
                    isAdvanced = isAdvanced,
                    fromDate = fromDate,
                    toDate = toDate,
                    searchFilter = searchFilter,
                    filter1 = filter1,
                    filter2 = filter2,
                    isLoadingData = true,
                    errorMessage = null
                )
            )
        }

        val filters = extraFilters ?: ReportModels.ReportFilters().apply {
            this.fromDate = fromDate
            this.toDate = toDate
            this.branchId = state.branchId
            this.searchQuery = searchFilter
            this.filter1 = filter1
            this.filter2 = filter2
        }

        val liveData = if (isAdvanced) {
            reportRepository.fetchAdvancedReport(type, filters)
        } else {
            reportRepository.fetchReport(type, filters)
        }

        liveData.observeForever { result ->
            if (result == null || !result.success || result.data == null) {
                val err = result?.errorMessage ?: if (state.isArabic) "فشل تحميل التقرير" else "Failed to load report"
                uiStateFlow.update { prev ->
                    prev.copy(
                        activeViewer = prev.activeViewer?.copy(
                            isLoadingData = false,
                            errorMessage = err
                        )
                    )
                }
                return@observeForever
            }

            scope.launch {
                val preparedData = withContext(Dispatchers.Default) {
                    prepareReportPayload(type, result.data, state.isArabic)
                }
                uiStateFlow.update { prev ->
                    prev.copy(
                        lastLoadedData = preparedData.normalizedJson,
                        lastLoadedType = type,
                        lastFromDate = fromDate,
                        lastToDate = toDate,
                        activeViewer = prev.activeViewer?.copy(
                            isLoadingData = false,
                            rawData = preparedData.normalizedJson,
                            formattedItems = preparedData.formattedItems,
                            chartBitmap = preparedData.chartBitmap,
                            errorMessage = null
                        )
                    )
                }
            }
        }
    }

    fun onReportCardClick(item: ReportModels.ReportItem) {
        if (permissionManager != null && !permissionManager.canAccessFragment("Reports")) {
            Toast.makeText(
                context,
                if (state.isArabic) "⛔ غير مصرح بالوصول للتقارير" else "⛔ Access Denied",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val defaultFrom = defaultDateOffset(-30)
        val defaultTo = defaultDateOffset(0)
        val reportTitle = "${item.icon} ${item.title}"

        when (item.type) {
            "user_timeline" -> {
                reportRepository.fetchUsers().observeForever { users ->
                    if (users.isNullOrEmpty()) {
                        Toast.makeText(
                            context,
                            if (state.isArabic) "لا يوجد مستخدمين" else "No users found",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@observeForever
                    }
                    val firstUser = users.first()
                    val filters = ReportModels.ReportFilters().apply {
                        userId = firstUser.id
                        fromDate = defaultFrom
                        toDate = defaultTo
                        branchId = state.branchId
                    }
                    executeReportFetch(item.type, reportTitle, true, defaultFrom, defaultTo, extraFilters = filters)
                }
            }
            "gate_security_index" -> {
                reportRepository.fetchGates(state.branchId).observeForever { gates ->
                    val filters = ReportModels.ReportFilters().apply {
                        branchId = state.branchId
                        if (!gates.isNullOrEmpty()) {
                            gateId = gates.first().id
                        }
                    }
                    executeReportFetch(item.type, reportTitle, true, defaultFrom, defaultTo, extraFilters = filters)
                }
            }
            else -> {
                executeReportFetch(
                    type = item.type,
                    title = reportTitle,
                    isAdvanced = item.isAdvanced,
                    fromDate = defaultFrom,
                    toDate = defaultTo
                )
            }
        }
    }

    Scaffold(
        containerColor = MiraBgDark,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(androidx.compose.ui.graphics.Color(0xFF131F38), MiraBgDark)
                        )
                    )
            ) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                        titleContentColor = androidx.compose.ui.graphics.Color.White
                    ),
                    navigationIcon = {
                        if (onNavigateBack != null) {
                            IconButton(onClick = onNavigateBack) {
                                Icon(
                                    imageVector = Icons.Outlined.ArrowBack,
                                    contentDescription = if (state.isArabic) "رجوع" else "Back",
                                    tint = MiraGoldPrimary
                                )
                            }
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = if (state.isArabic) "مركز التقارير الذكي" else "Smart Reports Hub",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = androidx.compose.ui.graphics.Color.White
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Outlined.Storefront,
                                    contentDescription = null,
                                    tint = MiraGoldSoft,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = state.branchName,
                                    fontSize = 12.sp,
                                    color = MiraTextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                uiStateFlow.update {
                                    val nextVisible = !it.isSearchVisible
                                    val nextQuery = if (!nextVisible) "" else it.searchQuery
                                    it.copy(
                                        isSearchVisible = nextVisible,
                                        searchQuery = nextQuery,
                                        filteredReports = applyFilters(it.allReports, it.selectedCategoryIndex, nextQuery)
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = if (state.isArabic) "بحث" else "Search",
                                tint = MiraGoldPrimary
                            )
                        }
                        IconButton(
                            onClick = {
                                val updated = buildReportsCatalog(state.isArabic)
                                uiStateFlow.update {
                                    it.copy(
                                        allReports = updated,
                                        filteredReports = applyFilters(updated, it.selectedCategoryIndex, it.searchQuery)
                                    )
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = if (state.isArabic) "تحديث" else "Refresh",
                                tint = MiraEmerald
                            )
                        }
                    }
                )

                if (state.isSearchVisible) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = { q ->
                            uiStateFlow.update {
                                it.copy(
                                    searchQuery = q,
                                    filteredReports = applyFilters(it.allReports, it.selectedCategoryIndex, q)
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = if (state.isArabic) "ابحث باسم التقرير أو التصنيف..." else "Search report title or type...",
                                color = MiraTextSecondary,
                                fontSize = 13.sp
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Search, contentDescription = null, tint = MiraGoldPrimary)
                        },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = {
                                    uiStateFlow.update {
                                        it.copy(
                                            searchQuery = "",
                                            filteredReports = applyFilters(it.allReports, it.selectedCategoryIndex, "")
                                        )
                                    }
                                }) {
                                    Icon(Icons.Outlined.Clear, contentDescription = null, tint = MiraTextSecondary)
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MiraGoldPrimary,
                            unfocusedBorderColor = MiraBorderSubtle,
                            focusedTextColor = androidx.compose.ui.graphics.Color.White,
                            unfocusedTextColor = androidx.compose.ui.graphics.Color.White,
                            cursorColor = MiraGoldPrimary
                        ),
                        shape = RoundedCornerShape(14.dp)
                    )
                }

                // شريط تصنيفات التقارير
                val categoryLabels = if (state.isArabic) {
                    listOf("الكل", "عام", "المبيعات", "المخزون", "الحركة", "الأمان", "المالية", "تحليلات")
                } else {
                    listOf("All", "General", "Sales", "Inventory", "Movement", "Security", "Financial", "Analytics")
                }

                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(categoryLabels.size) { index ->
                        val selected = state.selectedCategoryIndex == index
                        FilterChip(
                            selected = selected,
                            onClick = {
                                uiStateFlow.update {
                                    it.copy(
                                        selectedCategoryIndex = index,
                                        filteredReports = applyFilters(it.allReports, index, it.searchQuery)
                                    )
                                }
                            },
                            label = {
                                Text(
                                    text = categoryLabels[index],
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 12.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = MiraSurfaceCard,
                                labelColor = MiraTextSecondary,
                                selectedContainerColor = MiraGoldPrimary.copy(alpha = 0.22f),
                                selectedLabelColor = MiraGoldPrimary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = MiraBorderSubtle,
                                selectedBorderColor = MiraGoldPrimary
                            )
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (state.lastLoadedData == null) {
                        Toast.makeText(
                            context,
                            if (state.isArabic) "⚠️ افتح تقريراً أولاً لتصديره" else "⚠️ Load a report first to export",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        uiStateFlow.update { it.copy(showQuickExportSheet = true) }
                    }
                },
                containerColor = MiraGoldPrimary,
                contentColor = MiraBgDark,
                icon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                text = {
                    Text(
                        text = if (state.isArabic) "تصدير سريع" else "Quick Export",
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 88.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.filteredReports, key = { it.type }) { item ->
                ReportCardCompose(
                    item = item,
                    isArabic = state.isArabic,
                    onClick = { onReportCardClick(item) }
                )
            }
        }
    }

    // نافذة عرض التقرير الموحدة بالرسم البياني والبيانات والتصدير والطباعة
    state.activeViewer?.let { viewer ->
        ReportViewerDialog(
            viewer = viewer,
            isArabic = state.isArabic,
            onDismiss = { uiStateFlow.update { it.copy(activeViewer = null) } },
            onApplyFilters = { newFrom, newTo, q, f1, f2 ->
                executeReportFetch(
                    type = viewer.type,
                    title = viewer.title,
                    isAdvanced = viewer.isAdvanced,
                    fromDate = newFrom,
                    toDate = newTo,
                    searchFilter = q,
                    filter1 = f1,
                    filter2 = f2
                )
            },
            onExportCsv = {
                val data = viewer.rawData ?: return@ReportViewerDialog
                val file = ReportExporter.exportToCSV(
                    context, data, viewer.type, viewer.fromDate, viewer.toDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "text/csv")
            },
            onExportPdf = {
                val data = viewer.rawData ?: return@ReportViewerDialog
                val file = ReportExporter.exportToPDF(
                    context, data, viewer.type, viewer.fromDate, viewer.toDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "application/pdf")
            },
            onPrint = {
                val data = viewer.rawData ?: return@ReportViewerDialog
                val html = ReportPrintManager.generateReportHtml(
                    data,
                    viewer.type,
                    orgProfile?.orgName,
                    branchesManager?.activeBranchName,
                    viewer.fromDate,
                    viewer.toDate,
                    state.isArabic
                )
                ReportPrintManager.printHtmlReport(context, html, "MIRA_Report_${viewer.type}")
            }
        )
    }

    if (state.showQuickExportSheet) {
        QuickExportDialog(
            isArabic = state.isArabic,
            onDismiss = { uiStateFlow.update { it.copy(showQuickExportSheet = false) } },
            onCsv = {
                uiStateFlow.update { it.copy(showQuickExportSheet = false) }
                val data = state.lastLoadedData ?: return@QuickExportDialog
                val file = ReportExporter.exportToCSV(
                    context, data, state.lastLoadedType, state.lastFromDate, state.lastToDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "text/csv")
            },
            onPdf = {
                uiStateFlow.update { it.copy(showQuickExportSheet = false) }
                val data = state.lastLoadedData ?: return@QuickExportDialog
                val file = ReportExporter.exportToPDF(
                    context, data, state.lastLoadedType, state.lastFromDate, state.lastToDate, state.isArabic
                )
                if (file != null) ReportExporter.shareFile(context, file, "application/pdf")
            },
            onPrint = {
                uiStateFlow.update { it.copy(showQuickExportSheet = false) }
                val data = state.lastLoadedData ?: return@QuickExportDialog
                val html = ReportPrintManager.generateReportHtml(
                    data,
                    state.lastLoadedType,
                    orgProfile?.orgName,
                    branchesManager?.activeBranchName,
                    state.lastFromDate,
                    state.lastToDate,
                    state.isArabic
                )
                ReportPrintManager.printHtmlReport(context, html, "MIRA_Report_${state.lastLoadedType}")
            }
        )
    }
}

@Composable
private fun ReportCardCompose(
    item: ReportModels.ReportItem,
    isArabic: Boolean,
    onClick: () -> Unit
) {
    val accentTint = if (item.isAdvanced) MiraGoldPrimary else MiraGoldSoft
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 132.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = MiraSurfaceCard,
        border = BorderStroke(
            width = if (item.isAdvanced) 1.2.dp else 1.dp,
            color = if (item.isAdvanced) MiraGoldPrimary.copy(alpha = 0.55f) else MiraBorderSubtle
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(accentTint.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = item.icon, fontSize = 20.sp)
                }

                if (item.isAdvanced) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MiraGoldPrimary.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = if (isArabic) "✨ متقدم" else "✨ Pro",
                            color = MiraGoldPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Column {
                Text(
                    text = item.title,
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.subtitle,
                    color = MiraTextSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
