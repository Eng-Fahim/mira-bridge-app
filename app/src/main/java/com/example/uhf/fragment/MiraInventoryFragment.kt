package com.example.uhf.fragment

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.Fragment
import com.example.uhf.activity.UHFMainActivity
import com.example.uhf.manager.MiraLocalItemCache
import java.lang.reflect.Method
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * MiraInventoryFragment — محرك الجرد السريع (Fast UHF Scan)
 * مستلهم من منطق UHF الرسمي مع تحسينات الأداء والواجهة لنظام MIRA ID™:
 * • عداد الشرائح الفريدة (TAG) + إجمالي القراءات (All) + الزمن (Time)
 * • وضع المسح المستمر (Auto) أو القراءة الفردية (Single) + حد زمني (WorkTime)
 * • عرض EPC و TID و Count و RSSI مع تمييز سريع للقطع المعروفة من الكاش المحلي
 */
class MiraInventoryFragment : Fragment() {

    companion object {
        private const val TAG = "MiraInventoryFast"
        private const val STATE_IDLE = 0
        private const val STATE_SCANNING = 1
        private const val UI_REFRESH_MS = 140L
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
    //  حالة واجهة الجرد السريع (Compose)
    // ═══════════════════════════════════════════════════════
    private var uiScanState by mutableIntStateOf(STATE_IDLE)
    private var uiSingleMode by mutableStateOf(false) // false = Auto, true = Single
    private var uiWorkTimeInput by mutableStateOf("0") // 0 = بلا حد زمني (بالثواني)
    private var uiUniqueTagCount by mutableIntStateOf(0)
    private var uiTotalReadsCount by mutableLongStateOf(0L)
    private var uiElapsedSecText by mutableStateOf("0.0s")
    private var uiReadsPerSecText by mutableStateOf("0/s")
    private var uiRfPower by mutableIntStateOf(30)

    private val uiRows = mutableStateListOf<FastTagRow>()
    private var uiSelectedRow by mutableStateOf<FastTagRow?>(null)

    // ═══════════════════════════════════════════════════════
    //  حالة المسح السريع (O(1) بدون تأخير شبكة)
    // ═══════════════════════════════════════════════════════
    private val stateLock = Any()
    private val scanState = AtomicInteger(STATE_IDLE)
    private val snapshotDirty = AtomicBoolean(false)
    private val totalReads = AtomicLong(0L)
    private val lastFeedbackMs = AtomicLong(0L)

    @Volatile private var startTimeMs = 0L
    @Volatile private var workTimeLimitSec = 0L
    @Volatile private var soundEnabled = true
    @Volatile private var vibrateEnabled = true

    private val tagIndexMap = ConcurrentHashMap<String, FastTagEntry>()
    private val orderedTagKeys = ArrayList<String>()
    private val knownCatalogMap = ConcurrentHashMap<String, String>() // key -> title

    private var localCache: MiraLocalItemCache? = null
    private val handler = Handler(Looper.getMainLooper())
    private var refreshRunnable: Runnable? = null

    // جسر قارئ Chainway C72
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
        localCache = MiraLocalItemCache.getInstance(appCtx)
        loadPreferences(appCtx)
        initChainwayHardwareBridge()
        preloadKnownCatalogTitles()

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
                        FastInventoryScreen(arabic = arabic)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (activity as? UHFMainActivity)?.let { act ->
            mainActivity = act
            act.setActiveRfidListener { payload -> onRfidScanned(payload) }
            act.setActiveInventoryBasicFragment(this)
            listenerRegistered = true
        }
        syncPowerFromHardware()
    }

    override fun onPause() {
        super.onPause()
        if (mainActivity != null && listenerRegistered) {
            mainActivity?.setActiveRfidListener(null)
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
        handler.removeCallbacksAndMessages(null)
        mainActivity?.let { act ->
            if (listenerRegistered) {
                act.setActiveRfidListener(null)
                listenerRegistered = false
            }
            act.setActiveInventoryBasicFragment(null)
            if (isScanning()) {
                scanState.set(STATE_IDLE)
                try {
                    act.stopUHFScan()
                } catch (_: Exception) {
                }
            }
        }
        mainActivity = null
    }

    // ═══════════════════════════════════════════════════════
    //  واجهة الجرد السريع (مستوحاة من UHF v1.4.6 + MIRA UI)
    // ═══════════════════════════════════════════════════════

    @Composable
    private fun FastInventoryScreen(arabic: Boolean) {
        val scanning = uiScanState == STATE_SCANNING

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = BgDeep
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                // 1. شريط العنوان وقوة الإرسال (10 / 20 / 30 dBm)
                TopFastHeader(arabic = arabic, scanning = scanning)

                Spacer(modifier = Modifier.height(6.dp))

                // 2. وضع القراءة (Single / Auto) + مؤقت WorkTime
                ModeAndWorkTimeBar(arabic = arabic, scanning = scanning)

                Spacer(modifier = Modifier.height(6.dp))

                // 3. أزرار Start / Stop و Clear بنفس منطق UHF الرسمي
                ActionButtonsRow(arabic = arabic, scanning = scanning)

                Spacer(modifier = Modifier.height(6.dp))

                // 4. شريط الزمن والسرعة (WorkTime / Time / Rate)
                TimeTelemetryRow(arabic = arabic)

                Spacer(modifier = Modifier.height(6.dp))

                // 5. شريط العدادات الرئيسي (TAG / All) وأعمدة الجدول (Count / RSSI)
                TableHeaderCounters(arabic = arabic)

                Spacer(modifier = Modifier.height(4.dp))

                // 6. قائمة الشرائح المقروءة لحظياً (EPC + TID + Count + RSSI)
                Box(modifier = Modifier.weight(1f)) {
                    if (uiRows.isEmpty()) {
                        EmptyFastScanBox(arabic = arabic)
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            contentPadding = PaddingValues(bottom = 8.dp)
                        ) {
                            items(
                                items = uiRows,
                                key = { it.key }
                            ) { row ->
                                FastTagItemCard(
                                    row = row,
                                    arabic = arabic,
                                    onClick = { uiSelectedRow = row }
                                )
                            }
                        }
                    }
                }
            }
        }

        uiSelectedRow?.let { selected ->
            TagQuickInfoDialog(
                row = selected,
                arabic = arabic,
                onDismiss = { uiSelectedRow = null }
            )
        }
    }

    @Composable
    private fun TopFastHeader(arabic: Boolean, scanning: Boolean) {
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(if (scanning) EmeraldOk else GoldSoft)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = if (arabic) "الجرد السريع • MIRA UHF" else "Fast Scan • MIRA UHF",
                    color = TextPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PowerBadge(label = "10", selected = uiRfPower <= 15) { applyRfPower(10) }
                PowerBadge(label = "20", selected = uiRfPower in 16..24) { applyRfPower(20) }
                PowerBadge(label = "30", selected = uiRfPower >= 25) { applyRfPower(30) }
            }
        }
    }

    @Composable
    private fun PowerBadge(label: String, selected: Boolean, onClick: () -> Unit) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) GoldPrimary else Color(0xFF0B1220))
                .border(1.dp, if (selected) GoldSoft else BorderSubtle, RoundedCornerShape(7.dp))
                .clickable { onClick() }
                .padding(horizontal = 7.dp, vertical = 3.dp)
        ) {
            Text(
                text = "${label}dB",
                color = if (selected) Color(0xFF070B14) else TextSecondary,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    @Composable
    private fun ModeAndWorkTimeBar(arabic: Boolean, scanning: Boolean) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CardGlass)
                .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ModeRadioChip(
                    label = "Single",
                    selected = uiSingleMode,
                    enabled = !scanning,
                    onClick = { uiSingleMode = true }
                )
                ModeRadioChip(
                    label = "Auto",
                    selected = !uiSingleMode,
                    enabled = !scanning,
                    onClick = { uiSingleMode = false }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (arabic) "مؤقت(ث):" else "WorkTime:",
                    color = TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = uiWorkTimeInput,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(6)
                        uiWorkTimeInput = digits.ifEmpty { "0" }
                        workTimeLimitSec = uiWorkTimeInput.toLongOrNull() ?: 0L
                    },
                    enabled = !scanning,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        color = GoldSoft,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.Center
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedContainerColor = Color(0xFF0A0F1C),
                        unfocusedContainerColor = Color(0xFF0A0F1C)
                    ),
                    modifier = Modifier
                        .width(68.dp)
                        .height(38.dp)
                )
            }
        }
    }

    @Composable
    private fun ModeRadioChip(
        label: String,
        selected: Boolean,
        enabled: Boolean,
        onClick: () -> Unit
    ) {
        val activeColor = if (selected) CyanAccent else TextSecondary
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) CyanAccent.copy(alpha = 0.14f) else Color.Transparent)
                .clickable(enabled = enabled) { onClick() }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, activeColor, CircleShape)
                    .padding(3.dp)
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(CyanAccent)
                    )
                }
            }
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                color = if (selected) TextPrimary else TextSecondary,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    @Composable
    private fun ActionButtonsRow(arabic: Boolean, scanning: Boolean) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { if (scanning) stopInventory() else startInventory() },
                modifier = Modifier
                    .weight(1.55f)
                    .height(42.dp),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (scanning) CrimsonErr else Color(0xFF0E7490),
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = if (scanning) {
                        if (arabic) "⏹ إيقاف (Stop)" else "⏹ Stop"
                    } else {
                        if (arabic) "▶ بدء (Start)" else "▶ Start"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            OutlinedButton(
                onClick = { clearScannedTags() },
                enabled = !scanning,
                modifier = Modifier
                    .weight(0.85f)
                    .height(42.dp),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, if (!scanning) GoldPrimary else BorderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = GoldSoft,
                    disabledContentColor = TextSecondary
                )
            ) {
                Text(
                    text = if (arabic) "مسح (Clear)" else "Clear",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }

    @Composable
    private fun TimeTelemetryRow(arabic: Boolean) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${if (arabic) "الزمن" else "Time"}: $uiElapsedSecText",
                color = TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "⚡ $uiReadsPerSecText",
                color = CyanAccent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }

    @Composable
    private fun TableHeaderCounters(arabic: Boolean) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(CardElevated)
                .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1.35f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TAG  $uiUniqueTagCount",
                    color = CrimsonErr,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "All: $uiTotalReadsCount",
                    color = CrimsonErr,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Text(
                text = if (arabic) "تكرار" else "Count",
                color = TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(54.dp)
            )
            Text(
                text = "RSSI",
                color = TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                modifier = Modifier.width(64.dp)
            )
        }
    }

    @Composable
    private fun FastTagItemCard(
        row: FastTagRow,
        arabic: Boolean,
        onClick: () -> Unit
    ) {
        val isKnown = row.knownTitle != null
        val borderCol = if (isKnown) EmeraldOk.copy(alpha = 0.45f) else BorderSubtle

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.horizontalGradient(listOf(CardGlass, CardElevated)))
                .border(1.dp, borderCol, RoundedCornerShape(10.dp))
                .clickable { onClick() }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1.35f)) {
                Text(
                    text = "EPC:${row.epc}",
                    color = TextPrimary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (row.tid.isNotEmpty()) {
                    Text(
                        text = "TID:${row.tid}",
                        color = TextSecondary,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (row.knownTitle != null) {
                    Text(
                        text = (if (arabic) "✓ " else "✓ ") + row.knownTitle,
                        color = EmeraldOk,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = row.count.toString(),
                color = GoldSoft,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(54.dp)
            )

            Text(
                text = if (row.rssi != 0) row.rssi.toString() else "—",
                color = CyanAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.End,
                modifier = Modifier.width(64.dp)
            )
        }
    }

    @Composable
    private fun EmptyFastScanBox(arabic: Boolean) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(12.dp))
                .background(CardGlass.copy(alpha = 0.65f))
                .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (arabic) "اضغط Start أو اسحب الزناد للمسح السريع (EPC / TID / RSSI)"
                else "Press Start or pull trigger for fast scan (EPC / TID / RSSI)",
                color = TextSecondary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp)
            )
        }
    }

    @Composable
    private fun TagQuickInfoDialog(
        row: FastTagRow,
        arabic: Boolean,
        onDismiss: () -> Unit
    ) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = CardElevated,
            title = {
                Text(
                    text = row.knownTitle ?: (if (arabic) "تفاصيل الشريحة" else "Tag Details"),
                    color = TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    InfoRow("EPC", row.epc)
                    if (row.tid.isNotEmpty()) InfoRow("TID", row.tid)
                    InfoRow(if (arabic) "عدد القراءات" else "Count", row.count.toString())
                    InfoRow("RSSI", if (row.rssi != 0) "${row.rssi} dBm" else "—")
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = BgDeep)
                ) {
                    Text(if (arabic) "إغلاق" else "Close", fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    @Composable
    private fun InfoRow(label: String, value: String) {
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
    //  منطق البدء والإيقاف والمسح السريع
    // ═══════════════════════════════════════════════════════

    fun isScanning(): Boolean = scanState.get() == STATE_SCANNING

    fun onHardwareTrigger() {
        if (isScanning()) stopInventory() else startInventory()
    }

    private fun startInventory() {
        val arabic = isArabic()
        if (mainActivity == null && uhfReaderInstance == null) {
            showToastSafe(if (arabic) "⚠️ القارئ غير متصل" else "⚠️ Reader not available", Toast.LENGTH_SHORT)
            return
        }

        if (!scanState.compareAndSet(STATE_IDLE, STATE_SCANNING)) return

        workTimeLimitSec = uiWorkTimeInput.toLongOrNull() ?: 0L
        startTimeMs = System.currentTimeMillis()
        uiScanState = STATE_SCANNING
        playFeedback("start")
        startRefreshLoop()

        var startedViaActivity = false
        mainActivity?.let { act ->
            try {
                startedViaActivity = if (uiSingleMode) {
                    act.startUHFScan()
                    true
                } else {
                    act.startInventoryUHFScan().also { ok ->
                        if (!ok) act.startUHFScan()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Activity scan fallback: ${e.message}")
                startedViaActivity = false
            }
        }

        if (!startedViaActivity) {
            startDirectHardwarePolling()
        }
    }

    fun stopInventory() {
        if (!scanState.compareAndSet(STATE_SCANNING, STATE_IDLE)) return
        stopDirectHardwarePolling()
        stopRefreshLoop()
        try {
            mainActivity?.stopUHFScan()
        } catch (_: Exception) {
        }
        uiScanState = STATE_IDLE
        playFeedback("stop")
        refreshSnapshotNow()
    }

    private fun clearScannedTags() {
        if (isScanning()) return
        synchronized(stateLock) {
            tagIndexMap.clear()
            orderedTagKeys.clear()
        }
        totalReads.set(0L)
        uiUniqueTagCount = 0
        uiTotalReadsCount = 0L
        uiElapsedSecText = "0.0s"
        uiReadsPerSecText = "0/s"
        uiRows.clear()
    }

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
        val cleanEpc = rawEpc?.trim()?.uppercase(Locale.US).orEmpty()
        val cleanTid = rawTid?.trim()?.uppercase(Locale.US).orEmpty()
        if (cleanEpc.isEmpty() && cleanTid.isEmpty()) return

        totalReads.incrementAndGet()
        val key = cleanEpc.ifEmpty { cleanTid }
        val known = knownCatalogMap[cleanEpc] ?: knownCatalogMap[cleanTid]

        synchronized(stateLock) {
            val existing = tagIndexMap[key]
            if (existing != null) {
                existing.count++
                if (rssiVal != 0) existing.rssi = rssiVal
                if (cleanTid.isNotEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid
                if (known != null && existing.knownTitle == null) existing.knownTitle = known
            } else {
                val entry = FastTagEntry(
                    key = key,
                    epc = cleanEpc.ifEmpty { key },
                    tid = cleanTid,
                    count = 1,
                    rssi = rssiVal,
                    knownTitle = known
                )
                tagIndexMap[key] = entry
                orderedTagKeys.add(key)
            }
        }

        snapshotDirty.set(true)
        playThrottledScanBeep()

        if (uiSingleMode) {
            handler.post { if (isScanning()) stopInventory() }
        }
    }

    // ═══════════════════════════════════════════════════════
    //  تحديث اللقطة والمؤقت الزمني
    // ═══════════════════════════════════════════════════════

    private fun startRefreshLoop() {
        stopRefreshLoop()
        refreshRunnable = object : Runnable {
            override fun run() {
                if (!isAdded || !isScanning()) return
                val elapsedMs = max(0L, System.currentTimeMillis() - startTimeMs)
                val elapsedSec = elapsedMs / 1000.0
                uiElapsedSecText = String.format(Locale.US, "%.1fs", elapsedSec)
                val rate = if (elapsedMs > 200L) (totalReads.get() * 1000.0 / elapsedMs).roundToInt() else 0
                uiReadsPerSecText = "$rate/s"

                if (workTimeLimitSec > 0L && elapsedSec >= workTimeLimitSec) {
                    stopInventory()
                    return
                }

                if (snapshotDirty.getAndSet(false)) {
                    refreshSnapshotNow()
                }
                handler.postDelayed(this, UI_REFRESH_MS)
            }
        }.also { handler.postDelayed(it, UI_REFRESH_MS) }
    }

    private fun stopRefreshLoop() {
        refreshRunnable?.let { handler.removeCallbacks(it) }
        refreshRunnable = null
    }

    private fun refreshSnapshotNow() {
        val listCopy = synchronized(stateLock) {
            val out = ArrayList<FastTagRow>(orderedTagKeys.size)
            for (i in orderedTagKeys.indices.reversed()) {
                val k = orderedTagKeys[i]
                val e = tagIndexMap[k] ?: continue
                out.add(FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, e.knownTitle))
            }
            out
        }
        uiUniqueTagCount = listCopy.size
        uiTotalReadsCount = totalReads.get()
        uiRows.clear()
        uiRows.addAll(listCopy)
    }

    // ═══════════════════════════════════════════════════════
    //  تحكم القارئ المباشر عبر Reflection لـ Chainway C72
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
        } catch (_: Throwable) {
            uhfReaderInstance = null
        }
    }

    private fun syncPowerFromHardware() {
        val reader = uhfReaderInstance ?: return
        val getter = mGetPower ?: return
        try {
            val p = getter.invoke(reader) as? Int ?: return
            if (p in 5..30) uiRfPower = p
        } catch (_: Throwable) {
        }
    }

    private fun applyRfPower(powerDbm: Int) {
        uiRfPower = powerDbm
        val reader = uhfReaderInstance ?: return
        val setter = mSetPower ?: return
        Thread({
            try {
                setter.invoke(reader, powerDbm)
            } catch (_: Throwable) {
            }
        }, "MiraFast-Power").apply {
            isDaemon = true
            start()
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
                        recordTagRead(epc, tid, parseRssiSafe(rssiStr))
                    } else {
                        Thread.sleep(6)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                directHardwarePolling = false
                try {
                    mStopInventory?.invoke(reader)
                } catch (_: Throwable) {
                }
            }
        }, "MiraFast-Poller").apply {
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
    //  أدوات مساعدة، صوت، اهتزاز، وكاش محلي
    // ═══════════════════════════════════════════════════════

    private fun preloadKnownCatalogTitles() {
        Thread({
            try {
                val items = localCache?.getAllItems(0) ?: return@Thread
                for (obj in items) {
                    if (obj == null) continue
                    val title = obj.optString("item_title", obj.optString("title", "")).trim()
                    if (title.isEmpty()) continue
                    val epc = obj.optString("rfid_epc", obj.optString("epc", "")).trim().uppercase(Locale.US)
                    val tid = obj.optString("tag_tid", obj.optString("tid", "")).trim().uppercase(Locale.US)
                    if (epc.isNotEmpty()) knownCatalogMap[epc] = title
                    if (tid.isNotEmpty()) knownCatalogMap[tid] = title
                }
            } catch (_: Exception) {
            }
        }, "MiraFast-CacheIndex").apply {
            isDaemon = true
            start()
        }
    }

    private fun isTriggerKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_F9 ||
            keyCode == KeyEvent.KEYCODE_F4 ||
            keyCode == KeyEvent.KEYCODE_BUTTON_R1 ||
            keyCode == KeyEvent.KEYCODE_CAMERA ||
            keyCode == 139 || keyCode == 280 || keyCode == 293 || keyCode == 294
    }

    private fun parseRssiSafe(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        return try {
            raw.replace(Regex("[^0-9.-]"), "").toDouble().roundToInt()
        } catch (_: Exception) {
            0
        }
    }

    private fun loadPreferences(ctx: Context) {
        val prefs = ctx.getSharedPreferences("MIRA_BRIDGE_SETTINGS", Context.MODE_PRIVATE)
        soundEnabled = prefs.getString("inventory_sound", "true") == "true"
        vibrateEnabled = prefs.getString("inventory_vibrate", "true") == "true"
    }

    private fun playThrottledScanBeep() {
        val now = System.currentTimeMillis()
        val prev = lastFeedbackMs.get()
        if (now - prev >= 90L && lastFeedbackMs.compareAndSet(prev, now)) {
            playFeedback("scan")
        }
    }

    private fun playFeedback(type: String) {
        if (soundEnabled) {
            (activity as? UHFMainActivity)?.let { act ->
                try {
                    act.playSound(if (type == "stop") 2 else 1)
                } catch (_: Exception) {
                }
            }
        }
        if (vibrateEnabled) {
            try {
                @Suppress("DEPRECATION")
                val vib = context?.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (vib != null && vib.hasVibrator()) {
                    val ms = if (type == "scan") 25L else 110L
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                    } else {
                        @Suppress("DEPRECATION")
                        vib.vibrate(ms)
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun isArabic(): Boolean {
        return AppCompatDelegate.getApplicationLocales().toLanguageTags().contains("ar") ||
            Locale.getDefault().language == "ar"
    }

    private fun showToastSafe(msg: String, duration: Int) {
        if (!isAdded) return
        activity?.runOnUiThread {
            if (isAdded) {
                context?.let { Toast.makeText(it, msg, duration).show() }
            }
        }
    }

    private class FastTagEntry(
        val key: String,
        val epc: String,
        var tid: String,
        var count: Int,
        var rssi: Int,
        var knownTitle: String?
    )

    data class FastTagRow(
        val key: String,
        val epc: String,
        val tid: String,
        val count: Int,
        val rssi: Int,
        val knownTitle: String?
    )
}
