package com.example.uhf.ui.reports

import android.app.DatePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.uhf.R
import com.example.uhf.charts.ReportChartGenerator
import com.example.uhf.model.ReportModels
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

private val ViewerBg = androidx.compose.ui.graphics.Color(0xFF0A101D)
private val ViewerCard = androidx.compose.ui.graphics.Color(0xFF121C31)
private val ViewerBorder = androidx.compose.ui.graphics.Color(0xFF1E2D4D)
private val ViewerGold = androidx.compose.ui.graphics.Color(0xFFD4AF37)
private val ViewerEmerald = androidx.compose.ui.graphics.Color(0xFF10B981)
private val ViewerMuted = androidx.compose.ui.graphics.Color(0xFF94A3B8)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportViewerDialog(
    viewer: ActiveReportViewer,
    advancedInputs: AdvancedContextInputs,
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onScanSerialClick: () -> Unit,
    onApplyFilters: (
        fromDate: String,
        toDate: String,
        search: String,
        f1: String,
        f2: String,
        userId: Int?,
        gateId: Int?,
        serialNumber: String
    ) -> Unit,
    onExportCsv: () -> Unit,
    onExportPdf: () -> Unit,
    onPrint: () -> Unit
) {
    val context = LocalContext.current

    var fromDate by remember(viewer.type, viewer.fromDate) { mutableStateOf(viewer.fromDate) }
    var toDate by remember(viewer.type, viewer.toDate) { mutableStateOf(viewer.toDate) }
    var search by remember(viewer.type, viewer.searchFilter) { mutableStateOf(viewer.searchFilter) }
    var filter1 by remember(viewer.type, viewer.filter1) { mutableStateOf(viewer.filter1) }
    var filter2 by remember(viewer.type, viewer.filter2) { mutableStateOf(viewer.filter2) }
    var showFilterInputs by remember { mutableStateOf(false) }

    var selectedUserId by remember(viewer.type, advancedInputs.selectedUserId) {
        mutableStateOf(advancedInputs.selectedUserId)
    }
    var selectedGateId by remember(viewer.type, advancedInputs.selectedGateId) {
        mutableStateOf(advancedInputs.selectedGateId)
    }
    var serialNumber by remember(viewer.type, advancedInputs.serialNumber) {
        mutableStateOf(advancedInputs.serialNumber)
    }

    var userMenuExpanded by remember { mutableStateOf(false) }
    var gateMenuExpanded by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = ViewerBg
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // شريط الرأس
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ViewerCard)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = viewer.title,
                        color = androidx.compose.ui.graphics.Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = onPrint) {
                            Icon(Icons.Outlined.Print, contentDescription = null, tint = ViewerGold)
                        }
                        IconButton(onClick = onExportCsv) {
                            Icon(Icons.Outlined.TableChart, contentDescription = null, tint = ViewerEmerald)
                        }
                        IconButton(onClick = onExportPdf) {
                            Icon(Icons.Outlined.PictureAsPdf, contentDescription = null, tint = androidx.compose.ui.graphics.Color(0xFFF59E0B))
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = null, tint = ViewerMuted)
                        }
                    }
                }

                // شريط الفلاتر والتاريخ والحقول الخاصة بكل تقرير متقدم
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // حقول التاريخ مع DatePickerDialog
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DateSelectorField(
                            label = if (isArabic) "من تاريخ" else "From Date",
                            value = fromDate,
                            modifier = Modifier.weight(1f),
                            onClick = { showSystemDatePicker(context, fromDate) { fromDate = it } }
                        )
                        DateSelectorField(
                            label = if (isArabic) "إلى تاريخ" else "To Date",
                            value = toDate,
                            modifier = Modifier.weight(1f),
                            onClick = { showSystemDatePicker(context, toDate) { toDate = it } }
                        )
                    }

                    // اختيار المستخدم الحقيقي لتقرير user_timeline
                    if (viewer.type == "user_timeline") {
                        val currentUser = advancedInputs.users.firstOrNull { it.id == selectedUserId }
                        ExposedDropdownMenuBox(
                            expanded = userMenuExpanded,
                            onExpandedChange = { userMenuExpanded = !userMenuExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = currentUser?.let { "👤 ${it.name} (@${it.username})" }
                                    ?: (if (isArabic) "اختر المستخدم..." else "Select User..."),
                                onValueChange = {},
                                readOnly = true,
                                label = {
                                    Text(
                                        if (isArabic) "المستخدم (تايم لاين)" else "User (Timeline)",
                                        fontSize = 11.sp
                                    )
                                },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = userMenuExpanded)
                                },
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ViewerGold,
                                    unfocusedBorderColor = ViewerBorder,
                                    focusedTextColor = androidx.compose.ui.graphics.Color.White,
                                    unfocusedTextColor = androidx.compose.ui.graphics.Color.White
                                )
                            )
                            ExposedDropdownMenu(
                                expanded = userMenuExpanded,
                                onDismissRequest = { userMenuExpanded = false },
                                modifier = Modifier.background(ViewerCard)
                            ) {
                                advancedInputs.users.forEach { user ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "👤 ${user.name} (@${user.username})",
                                                color = androidx.compose.ui.graphics.Color.White
                                            )
                                        },
                                        onClick = {
                                            selectedUserId = user.id
                                            userMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // اختيار البوابة الحقيقي لتقرير gate_security_index
                    if (viewer.type == "gate_security_index") {
                        val currentGate = advancedInputs.gates.firstOrNull { it.id == selectedGateId }
                        ExposedDropdownMenuBox(
                            expanded = gateMenuExpanded,
                            onExpandedChange = { gateMenuExpanded = !gateMenuExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = currentGate?.let { "🚪 ${it.name} (${it.gateId})" }
                                    ?: (if (isArabic) "🚪 كل البوابات" else "🚪 All Gates"),
                                onValueChange = {},
                                readOnly = true,
                                label = {
                                    Text(
                                        if (isArabic) "البوابة الأمنية" else "Security Gate",
                                        fontSize = 11.sp
                                    )
                                },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = gateMenuExpanded)
                                },
                                modifier = Modifier
                                    .menuAnchor()
                                    .fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ViewerGold,
                                    unfocusedBorderColor = ViewerBorder,
                                    focusedTextColor = androidx.compose.ui.graphics.Color.White,
                                    unfocusedTextColor = androidx.compose.ui.graphics.Color.White
                                )
                            )
                            ExposedDropdownMenu(
                                expanded = gateMenuExpanded,
                                onDismissRequest = { gateMenuExpanded = false },
                                modifier = Modifier.background(ViewerCard)
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isArabic) "🚪 كل البوابات" else "🚪 All Gates",
                                            color = ViewerGold
                                        )
                                    },
                                    onClick = {
                                        selectedGateId = null
                                        gateMenuExpanded = false
                                    }
                                )
                                advancedInputs.gates.forEach { gate ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = "🚪 ${gate.name} (${gate.gateId})",
                                                color = androidx.compose.ui.graphics.Color.White
                                            )
                                        },
                                        onClick = {
                                            selectedGateId = gate.id
                                            gateMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // حقل الرقم التسلسلي + زر المسح السريع لتقرير item_passport
                    if (viewer.type == "item_passport") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = serialNumber,
                                onValueChange = { serialNumber = it },
                                singleLine = true,
                                label = {
                                    Text(
                                        if (isArabic) "الرقم التسلسلي للقطعة (Serial / RFID)" else "Item Serial Number",
                                        fontSize = 11.sp
                                    )
                                },
                                placeholder = {
                                    Text(
                                        if (isArabic) "مثال: MR-24K-00129" else "e.g. MR-24K-00129",
                                        color = ViewerMuted,
                                        fontSize = 12.sp
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = ViewerGold)
                                },
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ViewerGold,
                                    unfocusedBorderColor = ViewerBorder,
                                    focusedTextColor = androidx.compose.ui.graphics.Color.White,
                                    unfocusedTextColor = androidx.compose.ui.graphics.Color.White,
                                    cursorColor = ViewerGold
                                )
                            )
                            Surface(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onScanSerialClick),
                                shape = RoundedCornerShape(12.dp),
                                color = ViewerGold.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, ViewerGold)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Outlined.Rfid,
                                        contentDescription = if (isArabic) "مسح سريع" else "Quick Scan",
                                        tint = ViewerGold
                                    )
                                }
                            }
                        }
                    }

                    if (showFilterInputs) {
                        OutlinedTextField(
                            value = search,
                            onValueChange = { search = it },
                            label = { Text(if (isArabic) "بحث / سيريال / عميل" else "Search / Serial", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ViewerGold,
                                unfocusedBorderColor = ViewerBorder,
                                focusedTextColor = androidx.compose.ui.graphics.Color.White,
                                unfocusedTextColor = androidx.compose.ui.graphics.Color.White
                            )
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = filter1,
                                onValueChange = { filter1 = it },
                                label = { Text(if (isArabic) "العيار / الفئة" else "Karat / Cat", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ViewerGold,
                                    unfocusedBorderColor = ViewerBorder,
                                    focusedTextColor = androidx.compose.ui.graphics.Color.White,
                                    unfocusedTextColor = androidx.compose.ui.graphics.Color.White
                                )
                            )
                            OutlinedTextField(
                                value = filter2,
                                onValueChange = { filter2 = it },
                                label = { Text(if (isArabic) "الحالة" else "Status", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ViewerGold,
                                    unfocusedBorderColor = ViewerBorder,
                                    focusedTextColor = androidx.compose.ui.graphics.Color.White,
                                    unfocusedTextColor = androidx.compose.ui.graphics.Color.White
                                )
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { showFilterInputs = !showFilterInputs },
                            border = BorderStroke(1.dp, ViewerBorder),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.FilterList, contentDescription = null, tint = ViewerGold, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isArabic) "فلترة" else "Filter", color = androidx.compose.ui.graphics.Color.White, fontSize = 13.sp)
                        }
                        Button(
                            onClick = {
                                onApplyFilters(
                                    fromDate,
                                    toDate,
                                    search,
                                    filter1,
                                    filter2,
                                    selectedUserId,
                                    selectedGateId,
                                    serialNumber.trim()
                                )
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ViewerGold, contentColor = ViewerBg),
                            modifier = Modifier.weight(1.4f)
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isArabic) "تطبيق" else "Apply", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }

                // المحتوى أو التحميل أو الخطأ
                when {
                    viewer.isLoadingData -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = ViewerGold)
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = if (isArabic) "جاري تحميل بيانات التقرير..." else "Loading report data...",
                                    color = ViewerMuted,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                    viewer.errorMessage != null -> {
                        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Surface(
                                color = ViewerCard,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, androidx.compose.ui.graphics.Color(0xFFEF4444).copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "❌ ${viewer.errorMessage}",
                                    color = androidx.compose.ui.graphics.Color(0xFFFCA5A5),
                                    modifier = Modifier.padding(16.dp)
                                )
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            viewer.chartBitmap?.let { bmp ->
                                item(key = "report_chart") {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp)),
                                        color = ViewerCard,
                                        border = BorderStroke(1.dp, ViewerBorder)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .padding(10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Image(
                                                bitmap = bmp.asImageBitmap(),
                                                contentDescription = viewer.title,
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.height(220.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            items(viewer.formattedItems) { entry ->
                                if (entry.key == "──────────") {
                                    HorizontalDivider(
                                        color = ViewerGold.copy(alpha = 0.35f),
                                        thickness = 1.dp,
                                        modifier = Modifier.padding(vertical = 4.dp)
                                    )
                                } else {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp),
                                        color = ViewerCard,
                                        border = BorderStroke(1.dp, ViewerBorder)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = entry.key,
                                                color = ViewerMuted,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.weight(0.45f)
                                            )
                                            Text(
                                                text = entry.value,
                                                color = androidx.compose.ui.graphics.Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(0.55f)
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
    }
}

@Composable
private fun DateSelectorField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = ViewerCard,
        border = BorderStroke(1.dp, ViewerBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(text = label, color = ViewerMuted, fontSize = 11.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = value.ifBlank { "----/--/--" },
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Icon(
                imageVector = Icons.Outlined.CalendarMonth,
                contentDescription = label,
                tint = ViewerGold,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

private fun showSystemDatePicker(
    context: Context,
    initialIsoDate: String,
    onDateSelected: (String) -> Unit
) {
    val cal = Calendar.getInstance()
    val parts = initialIsoDate.split("-")
    if (parts.size == 3) {
        val y = parts[0].toIntOrNull()
        val m = parts[1].toIntOrNull()
        val d = parts[2].toIntOrNull()
        if (y != null && m != null && d != null && m in 1..12 && d in 1..31) {
            cal.set(Calendar.YEAR, y)
            cal.set(Calendar.MONTH, m - 1)
            cal.set(Calendar.DAY_OF_MONTH, d)
        }
    }

    DatePickerDialog(
        context,
        { _, year, month, dayOfMonth ->
            val formatted = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth)
            onDateSelected(formatted)
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH)
    ).show()
}

@Composable
fun QuickExportDialog(
    isArabic: Boolean,
    onDismiss: () -> Unit,
    onCsv: () -> Unit,
    onPdf: () -> Unit,
    onPrint: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ViewerCard,
        title = {
            Text(
                text = if (isArabic) "تصدير وطباعة التقرير" else "Export & Print",
                color = ViewerGold,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onCsv, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isArabic) "📄 تصدير CSV" else "📄 Export CSV", color = androidx.compose.ui.graphics.Color.White)
                }
                TextButton(onClick = onPdf, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isArabic) "📑 تصدير PDF" else "📑 Export PDF", color = androidx.compose.ui.graphics.Color.White)
                }
                TextButton(onClick = onPrint, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isArabic) "🖨️ طباعة مباشرة" else "🖨️ Print Report", color = androidx.compose.ui.graphics.Color.White)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isArabic) "إغلاق" else "Close", color = ViewerMuted)
            }
        }
    )
}

internal data class PreparedReportPayload(
    val normalizedJson: JSONObject,
    val formattedItems: List<ReportModels.GenericItem>,
    val chartBitmap: Bitmap?
)

internal fun prepareReportPayload(
    type: String,
    rawData: JSONObject,
    isArabic: Boolean
): PreparedReportPayload {
    val working = JSONObject(rawData.toString())
    if (type == "dashboard") {
        val gross = working.optDouble("total_revenue_usd", 0.0)
        val refunds = working.optDouble("total_refunds_usd", 0.0)
        runCatching {
            working.put("net_revenue_usd", gross - refunds)
            working.put("total_refunds_usd", refunds)
        }
    } else if (type == "sales") {
        val keys = listOf("items", "invoices", "sales", "data")
        for (k in keys) {
            val arr = working.optJSONArray(k)
            if (arr != null) {
                val filtered = JSONArray()
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val st = row.optString("status", "completed")
                    val refSt = row.optString("refund_status", "completed")
                    if (st != "refunded" && st != "fully_refunded" && refSt != "refunded" && refSt != "fully_refunded") {
                        filtered.put(row)
                    }
                }
                runCatching { working.put(k, filtered) }
                break
            }
        }
    }

    val items = parseReportGenericItems(working, isArabic)
    val chart = buildChartForReportType(type, working, isArabic)
    return PreparedReportPayload(working, items, chart)
}

private fun buildChartForReportType(type: String, data: JSONObject, isArabic: Boolean): Bitmap? {
    return runCatching {
        when (type) {
            "dashboard", "inventory", "reorder" -> {
                val breakdown = data.optJSONArray("karat_breakdown")
                    ?: data.optJSONArray("breakdown_by_karat")
                    ?: data.optJSONArray("reorder_items")
                val palette = intArrayOf(
                    Color.parseColor("#D4AF37"),
                    Color.parseColor("#E5C87E"),
                    Color.parseColor("#10B981"),
                    Color.parseColor("#0EA5E9")
                )
                val list = mutableListOf<ReportChartGenerator.ChartData>()
                if (breakdown != null) {
                    for (i in 0 until breakdown.length()) {
                        val obj = breakdown.optJSONObject(i) ?: continue
                        val label = obj.optString("gold_karat", obj.optString("karat", "K"))
                        val valFloat = obj.optDouble(
                            "weight",
                            obj.optDouble("gross_weight", obj.optDouble("count", obj.optDouble("remaining_stock", 0.0)))
                        ).toFloat()
                        list.add(ReportChartGenerator.ChartData(label, valFloat, palette[i % palette.size]))
                    }
                }
                if (list.isNotEmpty()) {
                    ReportChartGenerator.generateBarChart(
                        list,
                        if (isArabic) "الوزن حسب العيار" else "Weight by Karat",
                        800,
                        460,
                        isArabic
                    )
                } else null
            }
            "sales" -> {
                val payments = data.optJSONArray("payment_breakdown") ?: return null
                val palette = intArrayOf(
                    Color.parseColor("#10B981"),
                    Color.parseColor("#0EA5E9"),
                    Color.parseColor("#D4AF37"),
                    Color.parseColor("#A855F7")
                )
                val list = mutableListOf<ReportChartGenerator.ChartData>()
                for (i in 0 until payments.length()) {
                    val p = payments.optJSONObject(i) ?: continue
                    val rawMethod = p.optString("payment_method", "CASH")
                    val total = p.optDouble("total", 0.0).toFloat()
                    val label = if (isArabic) {
                        when (rawMethod.lowercase(Locale.US)) {
                            "cash" -> "نقدي"
                            "card" -> "بطاقة"
                            "transfer" -> "تحويل"
                            else -> rawMethod
                        }
                    } else rawMethod
                    list.add(ReportChartGenerator.ChartData(label, total, palette[i % palette.size]))
                }
                if (list.isNotEmpty()) {
                    ReportChartGenerator.generatePieChart(
                        list,
                        if (isArabic) "طرق الدفع" else "Payment Methods",
                        800,
                        540,
                        isArabic
                    )
                } else null
            }
            else -> null
        }
    }.getOrNull()
}

private fun parseReportGenericItems(data: JSONObject, isArabic: Boolean): List<ReportModels.GenericItem> {
    val result = mutableListOf<ReportModels.GenericItem>()
    val arrayKeys = listOf(
        "items", "invoices", "sales", "movements", "transfers",
        "users", "gate_logs", "branches_performance", "journal_entries",
        "reorder_items", "timeline", "gate_history", "breakdown_by_karat"
    )
    for (key in arrayKeys) {
        val arr = data.optJSONArray(key)
        if (arr != null && arr.length() > 0) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val itKeys = obj.keys()
                while (itKeys.hasNext()) {
                    val k = itKeys.next()
                    val rawVal = obj.optString(k, "")
                    result.add(ReportModels.GenericItem(formatReportKey(k, isArabic), formatReportValue(rawVal, k, isArabic)))
                }
                if (i < arr.length() - 1) {
                    result.add(ReportModels.GenericItem("──────────", ""))
                }
            }
            return result
        }
    }

    val it = data.keys()
    while (it.hasNext()) {
        val k = it.next()
        if (k in setOf("success", "timestamp", "type", "branch_id", "filters_applied")) continue
        val v = data.opt(k) ?: continue
        result.add(ReportModels.GenericItem(formatReportKey(k, isArabic), formatReportValue(v.toString(), k, isArabic)))
    }
    return result
}

private fun formatReportKey(key: String, isArabic: Boolean): String {
    if (isArabic) {
        when (key.lowercase(Locale.US)) {
            "id" -> return "المعرف"
            "name" -> return "الاسم"
            "title" -> return "العنوان"
            "status" -> return "الحالة"
            "date" -> return "التاريخ"
            "total" -> return "الإجمالي"
            "amount" -> return "المبلغ"
            "weight" -> return "الوزن"
            "karat", "gold_karat" -> return "العيار"
            "net_revenue_usd" -> return "صافي الإيرادات (USD)"
            "total_refunds_usd" -> return "إجمالي المرتجعات (USD)"
        }
    }
    return key.replace("_", " ").replaceFirstChar { it.titlecase(Locale.US) }
}

private fun formatReportValue(value: String, key: String, isArabic: Boolean): String {
    if (value.isBlank() || value.equals("null", ignoreCase = true)) {
        return if (isArabic) "غير محدد" else "N/A"
    }
    val lower = key.lowercase(Locale.US)
    if (lower.contains("weight")) {
        value.toDoubleOrNull()?.let { return String.format(Locale.US, "%.3f g", it) }
    }
    if (lower.contains("amount") || lower.contains("revenue") || lower.contains("total") || lower.contains("price")) {
        value.toDoubleOrNull()?.let { return String.format(Locale.US, "%,.2f", it) }
    }
    return value
}

internal fun defaultDateOffset(daysOffset: Int): String {
    val cal = Calendar.getInstance()
    cal.add(Calendar.DAY_OF_MONTH, daysOffset)
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
}

internal fun buildReportsCatalog(isArabic: Boolean): List<ReportModels.ReportItem> {
    return if (isArabic) {
        listOf(
            ReportModels.ReportItem("📊", "لوحة القيادة", "نظرة شاملة على الأداء", "dashboard", ReportModels.ReportCategory.GENERAL, false, R.color.icon_dashboard),
            ReportModels.ReportItem("💰", "المبيعات", "الفواتير والعملاء", "sales", ReportModels.ReportCategory.SALES, false, R.color.icon_sales),
            ReportModels.ReportItem("📦", "المخزون", "كل القطع وتفاصيلها", "inventory", ReportModels.ReportCategory.INVENTORY, false, R.color.icon_inventory),
            ReportModels.ReportItem("🔄", "التحويلات", "حركة القطع بين الفروع", "movement", ReportModels.ReportCategory.MOVEMENT, false, R.color.icon_movement),
            ReportModels.ReportItem("🏢", "أداء الفروع", "مقارنة شاملة", "branches", ReportModels.ReportCategory.GENERAL, false, R.color.icon_branches),
            ReportModels.ReportItem("🚪", "البوابات", "سجل المرور الأمني", "gates", ReportModels.ReportCategory.SECURITY, false, R.color.icon_gates),
            ReportModels.ReportItem("📋", "الجرد", "الدقة والفروقات", "audit", ReportModels.ReportCategory.INVENTORY, false, R.color.icon_audit),
            ReportModels.ReportItem("💎", "النواقص", "الأكثر مبيعاً", "reorder", ReportModels.ReportCategory.INVENTORY, false, R.color.icon_reorder),
            ReportModels.ReportItem("👥", "المستخدمين", "الموظفين والأدوار", "users", ReportModels.ReportCategory.GENERAL, false, R.color.icon_users),
            ReportModels.ReportItem("💵", "المالية", "القيود المحاسبية", "financial", ReportModels.ReportCategory.FINANCIAL, false, R.color.icon_financial),
            ReportModels.ReportItem("⏱️", "تايم لاين", "سجل نشاطات الموظف", "user_timeline", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced),
            ReportModels.ReportItem("💠", "بصمة القطعة", "سجل حياة القطعة", "item_passport", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced),
            ReportModels.ReportItem("🛡️", "مؤشر الأمان", "تحليل المرور", "gate_security_index", ReportModels.ReportCategory.SECURITY, true, R.color.icon_advanced),
            ReportModels.ReportItem("📅", "أعمار المخزون", "تحليل الركود", "inventory_aging", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced),
            ReportModels.ReportItem("⚠️", "الفروقات", "فروقات الجرد", "audit_discrepancy_detail", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced)
        )
    } else {
        listOf(
            ReportModels.ReportItem("📊", "Dashboard", "Performance overview", "dashboard", ReportModels.ReportCategory.GENERAL, false, R.color.icon_dashboard),
            ReportModels.ReportItem("💰", "Sales", "Invoices & customers", "sales", ReportModels.ReportCategory.SALES, false, R.color.icon_sales),
            ReportModels.ReportItem("📦", "Inventory", "All items & details", "inventory", ReportModels.ReportCategory.INVENTORY, false, R.color.icon_inventory),
            ReportModels.ReportItem("🔄", "Transfers", "Branch movements", "movement", ReportModels.ReportCategory.MOVEMENT, false, R.color.icon_movement),
            ReportModels.ReportItem("🏢", "Branches", "Performance comparison", "branches", ReportModels.ReportCategory.GENERAL, false, R.color.icon_branches),
            ReportModels.ReportItem("🚪", "Gates", "Security gate logs", "gates", ReportModels.ReportCategory.SECURITY, false, R.color.icon_gates),
            ReportModels.ReportItem("📋", "Audit", "Accuracy & discrepancies", "audit", ReportModels.ReportCategory.INVENTORY, false, R.color.icon_audit),
            ReportModels.ReportItem("💎", "Reorder", "Best sellers", "reorder", ReportModels.ReportCategory.INVENTORY, false, R.color.icon_reorder),
            ReportModels.ReportItem("👥", "Users", "Staff & roles", "users", ReportModels.ReportCategory.GENERAL, false, R.color.icon_users),
            ReportModels.ReportItem("💵", "Financial", "Journal entries", "financial", ReportModels.ReportCategory.FINANCIAL, false, R.color.icon_financial),
            ReportModels.ReportItem("⏱️", "Timeline", "User activity log", "user_timeline", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced),
            ReportModels.ReportItem("💠", "Passport", "Item lifecycle", "item_passport", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced),
            ReportModels.ReportItem("🛡️", "Security", "Gate analysis", "gate_security_index", ReportModels.ReportCategory.SECURITY, true, R.color.icon_advanced),
            ReportModels.ReportItem("📅", "Aging", "Stock stagnation", "inventory_aging", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced),
            ReportModels.ReportItem("⚠️", "Discrepancies", "Audit details", "audit_discrepancy_detail", ReportModels.ReportCategory.ANALYTICS, true, R.color.icon_advanced)
        )
    }
}
