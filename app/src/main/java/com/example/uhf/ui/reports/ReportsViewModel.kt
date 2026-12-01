package com.example.uhf.ui.reports

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.uhf.R
import com.example.uhf.charts.ReportChartGenerator
import com.example.uhf.export.ReportExporter
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraOrgProfileManager
import com.example.uhf.manager.PermissionManager
import com.example.uhf.model.ReportModels
import com.example.uhf.print.ReportPrintManager
import com.example.uhf.repository.ReportRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.resume

data class ReportsUiState(
    val isArabic: Boolean = Locale.getDefault().language == "ar",
    val branchName: String = "",
    val branchId: Int = 1,
    val selectedCategoryIndex: Int = 0,
    val searchQuery: String = "",
    val isSearchVisible: Boolean = false,
    val allReports: List<ReportModels.ReportItem> = emptyList(),
    val filteredReports: List<ReportModels.ReportItem> = emptyList(),
    val advancedInputs: AdvancedContextInputs = AdvancedContextInputs(),
    val activeViewer: ActiveReportViewer? = null,
    val lastLoadedData: JSONObject? = null,
    val lastLoadedType: String = "",
    val lastFromDate: String = "",
    val lastToDate: String = "",
    val showQuickExportSheet: Boolean = false
)

data class AdvancedContextInputs(
    val users: List<ReportModels.UserInfo> = emptyList(),
    val gates: List<ReportModels.GateInfo> = emptyList(),
    val selectedUserId: Int? = null,
    val selectedGateId: Int? = null,
    val serialNumber: String = ""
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

sealed interface ReportsUiEvent {
    data class ShowToast(val message: String) : ReportsUiEvent
    data object TriggerScannerForSerial : ReportsUiEvent
}

class ReportsViewModel(
    private val context: Context,
    private val reportRepository: ReportRepository,
    private val branchesManager: MiraBranchesManager?,
    private val orgProfile: MiraOrgProfileManager?,
    private val permissionManager: PermissionManager?
) : ViewModel() {

    private val initialArabic = Locale.getDefault().language == "ar"
    private val initialBranchId = branchesManager?.activeBranchId ?: 1
    private val initialBranchName = branchesManager?.activeBranchName
        ?: if (initialArabic) "الفرع الرئيسي" else "Main Branch"
    private val initialCatalog = buildReportsCatalog(initialArabic)

    private val _uiState = MutableStateFlow(
        ReportsUiState(
            isArabic = initialArabic,
            branchId = initialBranchId,
            branchName = initialBranchName,
            allReports = initialCatalog,
            filteredReports = initialCatalog
        )
    )
    val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<ReportsUiEvent>()
    val events: SharedFlow<ReportsUiEvent> = _events.asSharedFlow()

    init {
        refreshContextData()
    }

    fun refreshContextData() {
        viewModelScope.launch {
            val isAr = Locale.getDefault().language == "ar"
            val activeId = branchesManager?.activeBranchId ?: _uiState.value.branchId
            val activeName = branchesManager?.activeBranchName
                ?: if (isAr) "الفرع الرئيسي" else "Main Branch"
            val catalog = buildReportsCatalog(isAr)

            _uiState.update { prev ->
                prev.copy(
                    isArabic = isAr,
                    branchId = activeId,
                    branchName = activeName,
                    allReports = catalog,
                    filteredReports = filterCatalog(catalog, prev.selectedCategoryIndex, prev.searchQuery)
                )
            }

            val usersResult = runCatching { reportRepository.fetchUsers().awaitResult() }.getOrNull()
            val gatesResult = runCatching { reportRepository.fetchGates(activeId).awaitResult() }.getOrNull()

            _uiState.update { prev ->
                val resolvedUsers = usersResult ?: prev.advancedInputs.users
                val resolvedGates = gatesResult ?: prev.advancedInputs.gates
                val defaultUserId = prev.advancedInputs.selectedUserId ?: resolvedUsers.firstOrNull()?.id
                prev.copy(
                    advancedInputs = prev.advancedInputs.copy(
                        users = resolvedUsers,
                        gates = resolvedGates,
                        selectedUserId = defaultUserId
                    )
                )
            }
        }
    }

    fun toggleSearchBar() {
        _uiState.update { prev ->
            val nextVisible = !prev.isSearchVisible
            val nextQuery = if (!nextVisible) "" else prev.searchQuery
            prev.copy(
                isSearchVisible = nextVisible,
                searchQuery = nextQuery,
                filteredReports = filterCatalog(prev.allReports, prev.selectedCategoryIndex, nextQuery)
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { prev ->
            prev.copy(
                searchQuery = query,
                filteredReports = filterCatalog(prev.allReports, prev.selectedCategoryIndex, query)
            )
        }
    }

    fun selectCategory(index: Int) {
        _uiState.update { prev ->
            prev.copy(
                selectedCategoryIndex = index,
                filteredReports = filterCatalog(prev.allReports, index, prev.searchQuery)
            )
        }
    }

    fun setQuickExportSheetVisible(visible: Boolean) {
        val state = _uiState.value
        if (visible && state.lastLoadedData == null) {
            emitToast(if (state.isArabic) "⚠️ افتح تقريراً أولاً لتصديره" else "⚠️ Load a report first to export")
            return
        }
        _uiState.update { it.copy(showQuickExportSheet = visible) }
    }

    fun closeViewer() {
        _uiState.update { it.copy(activeViewer = null) }
    }

    fun requestSerialScan() {
        viewModelScope.launch {
            _events.emit(ReportsUiEvent.TriggerScannerForSerial)
        }
    }

    fun onScannedSerialReceived(scannedValue: String) {
        val cleaned = scannedValue.trim()
        if (cleaned.isEmpty()) return
        _uiState.update { prev ->
            prev.copy(
                advancedInputs = prev.advancedInputs.copy(serialNumber = cleaned)
            )
        }
    }

    fun openReport(item: ReportModels.ReportItem) {
        val state = _uiState.value
        if (permissionManager != null && !permissionManager.canAccessFragment("Reports")) {
            emitToast(if (state.isArabic) "⛔ غير مصرح بالوصول للتقارير" else "⛔ Access Denied")
            return
        }

        val defaultFrom = defaultDateOffset(-30)
        val defaultTo = defaultDateOffset(0)
        val title = "${item.icon} ${item.title}"

        val customFilters = ReportModels.ReportFilters().apply {
            fromDate = defaultFrom
            toDate = defaultTo
            branchId = state.branchId
            when (item.type) {
                "user_timeline" -> {
                    val uid = state.advancedInputs.selectedUserId ?: state.advancedInputs.users.firstOrNull()?.id
                    if (uid != null) userId = uid
                }
                "gate_security_index" -> {
                    val gid = state.advancedInputs.selectedGateId
                    if (gid != null) gateId = gid
                }
                "item_passport" -> {
                    serialNumber = state.advancedInputs.serialNumber
                }
            }
        }

        fetchReportPayload(
            type = item.type,
            title = title,
            isAdvanced = item.isAdvanced,
            fromDate = defaultFrom,
            toDate = defaultTo,
            filters = customFilters
        )
    }

    fun applyViewerFilters(
        fromDate: String,
        toDate: String,
        search: String,
        filter1: String,
        filter2: String,
        userId: Int?,
        gateId: Int?,
        serialNumber: String
    ) {
        val currentViewer = _uiState.value.activeViewer ?: return
        val state = _uiState.value

        _uiState.update { prev ->
            prev.copy(
                advancedInputs = prev.advancedInputs.copy(
                    selectedUserId = userId,
                    selectedGateId = gateId,
                    serialNumber = serialNumber
                )
            )
        }

        val filters = ReportModels.ReportFilters().apply {
            this.fromDate = fromDate
            this.toDate = toDate
            this.branchId = state.branchId
            this.searchQuery = search
            this.filter1 = filter1
            this.filter2 = filter2
            if (currentViewer.type == "user_timeline" && userId != null) {
                this.userId = userId
            }
            if (currentViewer.type == "gate_security_index" && gateId != null) {
                this.gateId = gateId
            }
            if (currentViewer.type == "item_passport") {
                this.serialNumber = serialNumber
            }
        }

        fetchReportPayload(
            type = currentViewer.type,
            title = currentViewer.title,
            isAdvanced = currentViewer.isAdvanced,
            fromDate = fromDate,
            toDate = toDate,
            searchFilter = search,
            filter1 = filter1,
            filter2 = filter2,
            filters = filters
        )
    }

    private fun fetchReportPayload(
        type: String,
        title: String,
        isAdvanced: Boolean,
        fromDate: String,
        toDate: String,
        searchFilter: String = "",
        filter1: String = "",
        filter2: String = "",
        filters: ReportModels.ReportFilters
    ) {
        _uiState.update { prev ->
            prev.copy(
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

        viewModelScope.launch {
            val isAr = _uiState.value.isArabic
            val liveData = if (isAdvanced) {
                reportRepository.fetchAdvancedReport(type, filters)
            } else {
                reportRepository.fetchReport(type, filters)
            }

            val result = runCatching { liveData.awaitResult() }.getOrNull()
            if (result == null || !result.success || result.data == null) {
                val err = result?.errorMessage ?: if (isAr) "فشل تحميل التقرير" else "Failed to load report"
                _uiState.update { prev ->
                    prev.copy(
                        activeViewer = prev.activeViewer?.copy(
                            isLoadingData = false,
                            errorMessage = err
                        )
                    )
                }
                return@launch
            }

            val prepared = withContext(Dispatchers.Default) {
                prepareReportPayload(type, result.data, isAr)
            }

            _uiState.update { prev ->
                prev.copy(
                    lastLoadedData = prepared.normalizedJson,
                    lastLoadedType = type,
                    lastFromDate = fromDate,
                    lastToDate = toDate,
                    activeViewer = prev.activeViewer?.copy(
                        isLoadingData = false,
                        rawData = prepared.normalizedJson,
                        formattedItems = prepared.formattedItems,
                        chartBitmap = prepared.chartBitmap,
                        errorMessage = null
                    )
                )
            }
        }
    }

    fun exportCsv(fromQuickSheet: Boolean = false) {
        val state = _uiState.value
        val data = if (fromQuickSheet) state.lastLoadedData else state.activeViewer?.rawData ?: state.lastLoadedData
        val type = if (fromQuickSheet) state.lastLoadedType else state.activeViewer?.type ?: state.lastLoadedType
        val from = if (fromQuickSheet) state.lastFromDate else state.activeViewer?.fromDate ?: state.lastFromDate
        val to = if (fromQuickSheet) state.lastToDate else state.activeViewer?.toDate ?: state.lastToDate

        if (data == null) return
        _uiState.update { it.copy(showQuickExportSheet = false) }
        val file = ReportExporter.exportToCSV(context, data, type, from, to, state.isArabic)
        if (file != null) {
            ReportExporter.shareFile(context, file, "text/csv")
        }
    }

    fun exportPdf(fromQuickSheet: Boolean = false) {
        val state = _uiState.value
        val data = if (fromQuickSheet) state.lastLoadedData else state.activeViewer?.rawData ?: state.lastLoadedData
        val type = if (fromQuickSheet) state.lastLoadedType else state.activeViewer?.type ?: state.lastLoadedType
        val from = if (fromQuickSheet) state.lastFromDate else state.activeViewer?.fromDate ?: state.lastFromDate
        val to = if (fromQuickSheet) state.lastToDate else state.activeViewer?.toDate ?: state.lastToDate

        if (data == null) return
        _uiState.update { it.copy(showQuickExportSheet = false) }
        val file = ReportExporter.exportToPDF(context, data, type, from, to, state.isArabic)
        if (file != null) {
            ReportExporter.shareFile(context, file, "application/pdf")
        }
    }

    fun printReport(fromQuickSheet: Boolean = false) {
        val state = _uiState.value
        val data = if (fromQuickSheet) state.lastLoadedData else state.activeViewer?.rawData ?: state.lastLoadedData
        val type = if (fromQuickSheet) state.lastLoadedType else state.activeViewer?.type ?: state.lastLoadedType
        val from = if (fromQuickSheet) state.lastFromDate else state.activeViewer?.fromDate ?: state.lastFromDate
        val to = if (fromQuickSheet) state.lastToDate else state.activeViewer?.toDate ?: state.lastToDate

        if (data == null) return
        _uiState.update { it.copy(showQuickExportSheet = false) }
        val html = ReportPrintManager.generateReportHtml(
            data,
            type,
            orgProfile?.orgName,
            branchesManager?.activeBranchName,
            from,
            to,
            state.isArabic
        )
        ReportPrintManager.printHtmlReport(context, html, "MIRA_Report_$type")
    }

    private fun emitToast(msg: String) {
        viewModelScope.launch {
            _events.emit(ReportsUiEvent.ShowToast(msg))
        }
    }

    private fun filterCatalog(
        all: List<ReportModels.ReportItem>,
        categoryIdx: Int,
        query: String
    ): List<ReportModels.ReportItem> {
        val categories = ReportModels.ReportCategory.values()
        val byCategory = if (categoryIdx == 0) {
            all
        } else {
            val target = categories.getOrNull(categoryIdx - 1)
            if (target != null) all.filter { it.category == target } else all
        }
        val trimmed = query.trim().lowercase(Locale.getDefault())
        if (trimmed.isEmpty()) return byCategory
        return byCategory.filter { item ->
            item.title.lowercase(Locale.getDefault()).contains(trimmed) ||
                item.subtitle.lowercase(Locale.getDefault()).contains(trimmed) ||
                item.type.lowercase(Locale.getDefault()).contains(trimmed)
        }
    }

    private suspend fun <T> LiveData<T>.awaitResult(): T? = suspendCancellableCoroutine { cont ->
        val observer = object : Observer<T> {
            override fun onChanged(value: T) {
                removeObserver(this)
                if (cont.isActive) {
                    cont.resume(value)
                }
            }
        }
        observeForever(observer)
        cont.invokeOnCancellation {
            removeObserver(observer)
        }
    }

    class Factory(
        private val context: Context
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            val appCtx = context.applicationContext
            return ReportsViewModel(
                context = appCtx,
                reportRepository = ReportRepository.getInstance(appCtx),
                branchesManager = MiraBranchesManager.getInstance(appCtx),
                orgProfile = MiraOrgProfileManager.getInstance(appCtx),
                permissionManager = PermissionManager.getInstance(appCtx)
            ) as T
        }
    }
}
