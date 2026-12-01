package com.example.uhf.ui.reports

import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.uhf.manager.MiraBranchesManager
import com.example.uhf.manager.MiraOrgProfileManager
import com.example.uhf.manager.PermissionManager
import com.example.uhf.model.ReportModels
import com.example.uhf.repository.ReportRepository

private val MiraBgDark = Color(0xFF0A101D)
private val MiraSurfaceCard = Color(0xFF121C31)
private val MiraBorderSubtle = Color(0xFF1E2D4D)
private val MiraGoldPrimary = Color(0xFFD4AF37)
private val MiraGoldSoft = Color(0xFFC9A84C)
private val MiraEmerald = Color(0xFF10B981)
private val MiraTextSecondary = Color(0xFF94A3B8)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MiraReportsProScreen(
    context: Context = LocalContext.current,
    onNavigateBack: (() -> Unit)? = null,
    onOpenScannerForSerial: ((onScanned: (String) -> Unit) -> Unit)? = null
) {
    val appCtx = remember(context) { context.applicationContext }
    val viewModel = remember(appCtx) {
        ReportsViewModel(
            context = appCtx,
            reportRepository = ReportRepository.getInstance(appCtx),
            branchesManager = MiraBranchesManager.getInstance(appCtx),
            orgProfile = MiraOrgProfileManager.getInstance(appCtx),
            permissionManager = PermissionManager.getInstance(appCtx)
        )
    }
    val state by viewModel.uiState.collectAsState()

    DisposableEffect(context, viewModel) {
        val activity = context as? ComponentActivity
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshContextData()
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            activity?.lifecycle?.removeObserver(observer)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ReportsUiEvent.ShowToast -> {
                    Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                }
                is ReportsUiEvent.TriggerScannerForSerial -> {
                    if (onOpenScannerForSerial != null) {
                        onOpenScannerForSerial { scannedCode ->
                            viewModel.onScannedSerialReceived(scannedCode)
                        }
                    } else {
                        Toast.makeText(
                            context,
                            if (state.isArabic)
                                "ℹ️ اربط onOpenScannerForSerial بماسح الباركود أو UHF RFID"
                            else
                                "ℹ️ Connect onOpenScannerForSerial to Barcode / UHF RFID scanner",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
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
                            listOf(Color(0xFF131F38), MiraBgDark)
                        )
                    )
            ) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = Color.White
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
                                color = Color.White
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
                        IconButton(onClick = { viewModel.toggleSearchBar() }) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = if (state.isArabic) "بحث" else "Search",
                                tint = MiraGoldPrimary
                            )
                        }
                        IconButton(onClick = { viewModel.refreshContextData() }) {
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
                        onValueChange = { viewModel.updateSearchQuery(it) },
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
                                IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                    Icon(Icons.Outlined.Clear, contentDescription = null, tint = MiraTextSecondary)
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MiraGoldPrimary,
                            unfocusedBorderColor = MiraBorderSubtle,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            cursorColor = MiraGoldPrimary
                        ),
                        shape = RoundedCornerShape(14.dp)
                    )
                }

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
                            onClick = { viewModel.selectCategory(index) },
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
                onClick = { viewModel.setQuickExportSheetVisible(true) },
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
                    onClick = { viewModel.openReport(item) }
                )
            }
        }
    }

    state.activeViewer?.let { viewer ->
        ReportViewerDialog(
            viewer = viewer,
            advancedInputs = state.advancedInputs,
            isArabic = state.isArabic,
            onDismiss = { viewModel.closeViewer() },
            onScanSerialClick = { viewModel.requestSerialScan() },
            onApplyFilters = { from, to, q, f1, f2, uid, gid, serial ->
                viewModel.applyViewerFilters(from, to, q, f1, f2, uid, gid, serial)
            },
            onExportCsv = { viewModel.exportCsv(fromQuickSheet = false) },
            onExportPdf = { viewModel.exportPdf(fromQuickSheet = false) },
            onPrint = { viewModel.printReport(fromQuickSheet = false) }
        )
    }

    if (state.showQuickExportSheet) {
        QuickExportDialog(
            isArabic = state.isArabic,
            onDismiss = { viewModel.setQuickExportSheetVisible(false) },
            onCsv = { viewModel.exportCsv(fromQuickSheet = true) },
            onPdf = { viewModel.exportPdf(fromQuickSheet = true) },
            onPrint = { viewModel.printReport(fromQuickSheet = true) }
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
                    color = Color.White,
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

fun attachMiraReportsProScreen(
    composeView: ComposeView,
    onNavigateBack: (() -> Unit)? = null,
    onOpenScannerForSerial: ((onScanned: (String) -> Unit) -> Unit)? = null
) {
    composeView.setContent {
        MiraReportsProScreen(
            context = composeView.context,
            onNavigateBack = onNavigateBack,
            onOpenScannerForSerial = onOpenScannerForSerial
        )
    }
}
