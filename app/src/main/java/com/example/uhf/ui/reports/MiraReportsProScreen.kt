package com.example.uhf.ui.reports

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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
import android.view.View
import android.view.ViewGroup

private data class MiraReportsThemePalette(
    val bgDark: Color,
    val bgElevated: Color,
    val surfaceCard: Color,
    val surfaceCardTop: Color,
    val borderSubtle: Color,
    val goldPrimary: Color,
    val goldSoft: Color,
    val goldGlow: Color,
    val emerald: Color,
    val cyan: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val fontFamily: FontFamily
)

@Composable
private fun rememberMiraReportsPalette(): MiraReportsThemePalette {
    val scheme = MaterialTheme.colorScheme
    val typo = MaterialTheme.typography

    val resolvedFont = remember(typo) {
        val bodyFont = typo.bodyMedium.fontFamily
        if (bodyFont != null && bodyFont != FontFamily.Default) bodyFont else FontFamily.SansSerif
    }

    val isLightScheme = scheme.background.red * 0.299f +
        scheme.background.green * 0.587f +
        scheme.background.blue * 0.114f > 0.5f

    return remember(scheme, resolvedFont, isLightScheme) {
        if (isLightScheme) {
            MiraReportsThemePalette(
                bgDark = scheme.background,
                bgElevated = scheme.surface,
                surfaceCard = scheme.surfaceContainerLow,
                surfaceCardTop = scheme.surfaceContainerHigh,
                borderSubtle = scheme.outlineVariant,
                goldPrimary = scheme.primary.takeIf { it != Color.Unspecified } ?: Color(0xFFB48A32),
                goldSoft = scheme.secondary.takeIf { it != Color.Unspecified } ?: Color(0xFFC9A84C),
                goldGlow = scheme.primary,
                emerald = Color(0xFF059669),
                cyan = Color(0xFF0284C7),
                textPrimary = scheme.onBackground,
                textSecondary = scheme.onSurfaceVariant,
                fontFamily = resolvedFont
            )
        } else {
            MiraReportsThemePalette(
                bgDark = scheme.background.takeIf { it != Color.Unspecified } ?: Color(0xFF0A101D),
                bgElevated = scheme.surface.takeIf { it != Color.Unspecified } ?: Color(0xFF10192C),
                surfaceCard = scheme.surfaceContainerLow.takeIf { it != Color.Unspecified } ?: Color(0xFF131E34),
                surfaceCardTop = scheme.surfaceContainerHigh.takeIf { it != Color.Unspecified } ?: Color(0xFF182642),
                borderSubtle = scheme.outlineVariant.takeIf { it != Color.Unspecified } ?: Color(0xFF223458),
                goldPrimary = Color(0xFFD4AF37),
                goldSoft = Color(0xFFC9A84C),
                goldGlow = Color(0xFFF3D26B),
                emerald = Color(0xFF10B981),
                cyan = Color(0xFF0EA5E9),
                textPrimary = scheme.onBackground.takeIf { it != Color.Unspecified } ?: Color(0xFFF8FAFC),
                textSecondary = scheme.onSurfaceVariant.takeIf { it != Color.Unspecified } ?: Color(0xFF94A3B8),
                fontFamily = resolvedFont
            )
        }
    }
}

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
    val palette = rememberMiraReportsPalette()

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
                                "اربط onOpenScannerForSerial بماسح الباركود أو UHF RFID"
                            else
                                "Connect onOpenScannerForSerial to Barcode / UHF RFID scanner",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    Scaffold(
        containerColor = palette.bgDark,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                palette.surfaceCardTop,
                                palette.bgElevated,
                                palette.bgDark
                            )
                        )
                    )
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (onNavigateBack != null) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.surfaceCard)
                                    .border(1.dp, palette.goldPrimary.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                    .clickable(onClick = onNavigateBack),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowBack,
                                    contentDescription = if (state.isArabic) "رجوع" else "Back",
                                    tint = palette.goldPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (state.isArabic) "مركز التقارير الذكي" else "Smart Reports Hub",
                                    fontSize = 18.sp,
                                    fontFamily = palette.fontFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.goldPrimary.copy(alpha = 0.14f))
                                        .border(0.8.dp, palette.goldPrimary.copy(alpha = 0.45f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "MIRA ID",
                                        fontSize = 9.sp,
                                        fontFamily = palette.fontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.goldGlow,
                                        letterSpacing = 0.6.sp
                                    )
                                }
                            }

                            Spacer(Modifier.height(2.dp))

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Verified,
                                    contentDescription = null,
                                    tint = palette.emerald,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = state.branchName,
                                    fontSize = 12.sp,
                                    fontFamily = palette.fontFamily,
                                    color = palette.goldSoft,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HeaderActionButton(
                            icon = Icons.Rounded.Search,
                            contentDescription = if (state.isArabic) "بحث" else "Search",
                            tint = palette.goldPrimary,
                            active = state.isSearchVisible,
                            palette = palette,
                            onClick = { viewModel.toggleSearchBar() }
                        )
                        HeaderActionButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = if (state.isArabic) "تحديث" else "Refresh",
                            tint = palette.emerald,
                            active = false,
                            palette = palette,
                            onClick = { viewModel.refreshContextData() }
                        )
                        HeaderActionButton(
                            icon = Icons.Rounded.FileDownload,
                            contentDescription = if (state.isArabic) "تصدير سريع" else "Quick Export",
                            tint = palette.bgDark,
                            active = true,
                            filledGold = true,
                            palette = palette,
                            onClick = { viewModel.setQuickExportSheetVisible(true) }
                        )
                    }
                }

                if (state.isSearchVisible) {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = { viewModel.updateSearchQuery(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(fontFamily = palette.fontFamily),
                        placeholder = {
                            Text(
                                text = if (state.isArabic)
                                    "ابحث باسم التقرير أو التصنيف..."
                                else
                                    "Search report title or category...",
                                color = palette.textSecondary,
                                fontFamily = palette.fontFamily,
                                fontSize = 13.sp
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = palette.goldPrimary
                            )
                        },
                        trailingIcon = {
                            if (state.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Clear,
                                        contentDescription = null,
                                        tint = palette.textSecondary
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.surfaceCard,
                            unfocusedContainerColor = palette.surfaceCard,
                            focusedBorderColor = palette.goldPrimary,
                            unfocusedBorderColor = palette.borderSubtle,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary,
                            cursorColor = palette.goldPrimary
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
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(categoryLabels.size) { index ->
                        val selected = state.selectedCategoryIndex == index
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    if (selected)
                                        Brush.horizontalGradient(
                                            listOf(
                                                palette.goldPrimary.copy(alpha = 0.28f),
                                                palette.goldSoft.copy(alpha = 0.16f)
                                            )
                                        )
                                    else
                                        Brush.horizontalGradient(listOf(palette.surfaceCard, palette.surfaceCard))
                                )
                                .border(
                                    width = if (selected) 1.2.dp else 1.dp,
                                    color = if (selected) palette.goldPrimary else palette.borderSubtle,
                                    shape = RoundedCornerShape(11.dp)
                                )
                                .clickable { viewModel.selectCategory(index) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = categoryLabels[index],
                                color = if (selected) palette.goldGlow else palette.textSecondary,
                                fontFamily = palette.fontFamily,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surfaceCard.copy(alpha = 0.72f))
                        .border(1.dp, palette.borderSubtle.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(palette.emerald)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (state.isArabic)
                                "التقارير المتاحة: ${state.filteredReports.size}"
                            else
                                "Available Reports: ${state.filteredReports.size}",
                            color = palette.textPrimary,
                            fontFamily = palette.fontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Text(
                        text = if (state.isArabic) "PDF • CSV • طباعة" else "PDF • CSV • Print",
                        color = palette.goldSoft,
                        fontFamily = palette.fontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                HorizontalDivider(
                    color = palette.borderSubtle.copy(alpha = 0.65f),
                    thickness = 1.dp
                )
            }
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.filteredReports, key = { it.type }) { item ->
                ReportCardCompose(
                    item = item,
                    isArabic = state.isArabic,
                    palette = palette,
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
private fun HeaderActionButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    active: Boolean,
    filledGold: Boolean = false,
    palette: MiraReportsThemePalette,
    onClick: () -> Unit
) {
    val bgBrush = when {
        filledGold -> Brush.linearGradient(listOf(palette.goldGlow, palette.goldPrimary))
        active -> Brush.linearGradient(
            listOf(palette.goldPrimary.copy(alpha = 0.25f), palette.surfaceCardTop)
        )
        else -> Brush.linearGradient(listOf(palette.surfaceCard, palette.surfaceCard))
    }
    val borderColor = when {
        filledGold -> palette.goldGlow
        active -> palette.goldPrimary
        else -> palette.borderSubtle
    }

    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bgBrush)
            .border(1.dp, borderColor, RoundedCornerShape(11.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }
}

private data class ReportVisualStyle(
    val icon: ImageVector,
    val accent: Color
)

private fun resolveReportVisualStyle(
    item: ReportModels.ReportItem,
    palette: MiraReportsThemePalette
): ReportVisualStyle {
    val key = "${item.type} ${item.title}".lowercase()
    return when {
        key.contains("sale") || key.contains("pos") || key.contains("مبيع") || key.contains("فاتور") ->
            ReportVisualStyle(Icons.Rounded.PointOfSale, palette.emerald)
        key.contains("inv") || key.contains("stock") || key.contains("مخزون") || key.contains("قطع") ->
            ReportVisualStyle(Icons.Rounded.Inventory2, palette.goldPrimary)
        key.contains("transfer") || key.contains("move") || key.contains("تحويل") || key.contains("حرك") ->
            ReportVisualStyle(Icons.Rounded.SwapHoriz, palette.cyan)
        key.contains("gate") || key.contains("sec") || key.contains("بواب") || key.contains("أمان") ->
            ReportVisualStyle(Icons.Rounded.Security, Color(0xFFF59E0B))
        key.contains("branch") || key.contains("فرع") ->
            ReportVisualStyle(Icons.Rounded.Apartment, Color(0xFF38BDF8))
        key.contains("fin") || key.contains("gold") || key.contains("مال") || key.contains("ذهب") || key.contains("محاسب") ->
            ReportVisualStyle(Icons.Rounded.AccountBalanceWallet, palette.goldGlow)
        key.contains("analy") || key.contains("dash") || key.contains("تحليل") || key.contains("لوح") ->
            ReportVisualStyle(Icons.Rounded.Analytics, palette.emerald)
        else ->
            ReportVisualStyle(Icons.Rounded.Assessment, palette.goldPrimary)
    }
}

@Composable
private fun ReportCardCompose(
    item: ReportModels.ReportItem,
    isArabic: Boolean,
    palette: MiraReportsThemePalette,
    onClick: () -> Unit
) {
    val style = remember(item, palette) { resolveReportVisualStyle(item, palette) }
    val cardGradient = Brush.verticalGradient(
        listOf(
            palette.surfaceCardTop,
            palette.surfaceCard
        )
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 136.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        border = BorderStroke(
            width = if (item.isAdvanced) 1.3.dp else 1.dp,
            color = if (item.isAdvanced)
                palette.goldPrimary.copy(alpha = 0.65f)
            else
                palette.borderSubtle
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(cardGradient)
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    style.accent.copy(alpha = 0.24f),
                                    style.accent.copy(alpha = 0.08f)
                                )
                            )
                        )
                        .border(1.dp, style.accent.copy(alpha = 0.42f), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = style.icon,
                        contentDescription = null,
                        tint = style.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }

                if (item.isAdvanced) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.goldPrimary.copy(alpha = 0.16f))
                            .border(0.8.dp, palette.goldPrimary.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (isArabic) "متقدم" else "PRO",
                            color = palette.goldGlow,
                            fontFamily = palette.fontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Column {
                Text(
                    text = item.title,
                    color = palette.textPrimary,
                    fontFamily = palette.fontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = item.subtitle,
                    color = palette.textSecondary,
                    fontFamily = palette.fontFamily,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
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
    val hostActivity = composeView.context as? Activity
    val rootView = hostActivity?.findViewById<ViewGroup>(android.R.id.content)
    val bottomNav = rootView?.findViewById<View>(com.example.uhf.R.id.bottomNavContainer)
    val mainToolbar = hostActivity?.findViewById<View>(com.example.uhf.R.id.toolbar)
    val secondaryToolbar = hostActivity?.findViewById<View>(com.example.uhf.R.id.secondaryToolbar)

    val prevBottomVis = bottomNav?.visibility
    val prevMainToolbarVis = mainToolbar?.visibility
    val prevSecToolbarVis = secondaryToolbar?.visibility

    bottomNav?.visibility = View.GONE
    mainToolbar?.visibility = View.GONE
    secondaryToolbar?.visibility = View.GONE

    val wrappedBack: (() -> Unit)? = {
        bottomNav?.visibility = prevBottomVis ?: View.VISIBLE
        mainToolbar?.visibility = prevMainToolbarVis ?: View.VISIBLE
        secondaryToolbar?.visibility = prevSecToolbarVis ?: View.VISIBLE
        onNavigateBack?.invoke()
    }

    composeView.setContent {
        MiraReportsProScreen(
            context = composeView.context,
            onNavigateBack = wrappedBack,
            onOpenScannerForSerial = onOpenScannerForSerial
        )
    }
}
