package com.example.uhf.fragment;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

import com.example.uhf.activity.UHFMainActivity;
import com.example.uhf.api.MiraApiClient;
import com.example.uhf.manager.MiraBranchesManager;
import com.example.uhf.manager.MiraLocalItemCache;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class MiraInventoryFragment extends Fragment {

    private static final String TAG = "MiraInventoryPro";
    private static final int STATE_IDLE = 0;
    private static final int STATE_SCANNING = 1;
    private static final long UI_REFRESH_MS = 140L;
    private static final long TRIGGER_DEBOUNCE_MS = 350L;
    private static final String PREFS_NAME = "MIRA_BRIDGE_SETTINGS";

    // أوضاع المطابقة مع السيرفر
    private static final int MATCH_MODE_BOTH = 0; // EPC + TID
    private static final int MATCH_MODE_EPC  = 1; // EPC فقط
    private static final int MATCH_MODE_TID  = 2; // TID فقط

    // فلاتر العرض
    private static final int FILTER_ALL        = 0;
    private static final int FILTER_MATCHED    = 1;
    private static final int FILTER_UNREG      = 2;
    private static final int FILTER_MISSING    = 3;

    // لوحة ألوان MIRA الداكنة
    private static final int COLOR_BG_DEEP        = 0xFF070B14;
    private static final int COLOR_CARD_GLASS     = 0xFF101827;
    private static final int COLOR_CARD_ELEVATED  = 0xFF172236;
    private static final int COLOR_BORDER_SUBTLE  = 0xFF24324D;
    private static final int COLOR_GOLD_PRIMARY   = 0xFFF59E0B;
    private static final int COLOR_GOLD_SOFT      = 0xFFFBBF24;
    private static final int COLOR_CYAN_ACCENT    = 0xFF38BDF8;
    private static final int COLOR_EMERALD_OK     = 0xFF22C55E;
    private static final int COLOR_CRIMSON_ERR    = 0xFFEF4444;
    private static final int COLOR_TEXT_PRIMARY   = 0xFFF8FAFC;
    private static final int COLOR_TEXT_SECONDARY = 0xFF94A3B8;

    private final Object stateLock = new Object();
    private final AtomicInteger scanState = new AtomicInteger(STATE_IDLE);
    private final AtomicBoolean snapshotDirty = new AtomicBoolean(false);
    private final AtomicLong totalReads = new AtomicLong(0L);
    private final AtomicLong lastFeedbackMs = new AtomicLong(0L);
    private final AtomicLong lastTriggerToggleMs = new AtomicLong(0L);
    private final AtomicBoolean completionAlertShown = new AtomicBoolean(false);

    private final ConcurrentHashMap<String, FastTagEntry> tagIndexMap = new ConcurrentHashMap<>();
    private final List<String> orderedTagKeys = new ArrayList<>();

    // كتالوج السيرفر الموحد (13 قطعة = 13 عنصر بدون تكرار)
    private final List<ServerCatalogItem> serverCatalogList = new ArrayList<>();
    private final ConcurrentHashMap<String, ServerCatalogItem> serverByEpc = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ServerCatalogItem> serverByTid = new ConcurrentHashMap<>();

    private volatile long startTimeMs = 0L;
    private volatile long lastElapsedMs = 0L;
    private volatile long workTimeLimitSec = 0L;
    private volatile boolean singleMode = false;
    private volatile boolean allowDuplicates = true; // true = بتكرار، false = بدون تكرار
    private volatile int rfPower = 30;
    private volatile boolean soundEnabled = true;
    private volatile boolean vibrateEnabled = true;
    private volatile boolean serverSyncInProgress = false;
    private volatile String activeLocation = "showroom";
    private volatile int activeBranchId = 1;
    private volatile String lastServerSyncSource = "Loading...";

    private volatile int currentMatchMode = MATCH_MODE_BOTH;
    private volatile int currentFilterStatus = FILTER_ALL;
    private volatile String currentSearchQuery = "";

    private MiraApiClient apiClient;
    private MiraLocalItemCache localCache;
    private UHFMainActivity mainActivity;
    private boolean listenerRegistered = false;
    private final List<View> hiddenNavViews = new ArrayList<>();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private volatile boolean directHardwarePolling = false;
    private Thread directHardwareThread;
    private Object uhfReaderInstance;
    private Method mSetPower;
    private Method mGetPower;
    private Method mStartInventoryTag;
    private Method mStopInventory;
    private Method mReadTagFromBuffer;
    private Method mTagGetEpc;
    private Method mTagGetTid;
    private Method mTagGetRssi;

    // عناصر الواجهة
    private View statusDot;
    private TextView tvPowerValue;
    private SeekBar seekPower;
    private Button btnPwr10;
    private Button btnPwr20;
    private Button btnPwr30;
    private RadioGroup rgMode;
    private RadioButton rbAuto;
    private RadioButton rbSingle;
    private CheckBox cbNoDuplicate;
    private EditText etWorkTime;
    private CheckBox cbSound;
    private CheckBox cbVibrate;
    private Button btnStartStop;
    private Button btnClear;
    private Button btnCompareServer;
    private Button btnReport;
    private EditText etSearchFilter;
    private Spinner spMatchMode;
    private Spinner spStatusFilter;
    private TextView tvElapsedTime;
    private TextView tvReadsRate;
    private TextView tvTagCount;
    private TextView tvAllReadsCount;
    private TextView tvServerCount;
    private LinearLayout listContainer;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        Context ctx = requireContext();
        Context appCtx = ctx.getApplicationContext();

        apiClient = MiraApiClient.getInstance(appCtx);
        localCache = MiraLocalItemCache.getInstance(appCtx);
        loadPreferences(appCtx);
        initChainwayHardwareBridge();

        // تصفير وعزل القارئ بالكامل عند الدخول للشاشة
        resetAndIsolateReaderAndState(true);

        View root = buildProgrammaticUi(ctx);
        loadServerCatalogFromApiAndCache(false);
        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        hideActivityBottomNavigation();
    }

    @Override
    public void onResume() {
        super.onResume();
        hideActivityBottomNavigation();

        if (getActivity() instanceof UHFMainActivity) {
            mainActivity = (UHFMainActivity) getActivity();
            try {
                mainActivity.setActiveRfidListener(this::onRfidScanned);
            } catch (Throwable ignored) {
            }
            try {
                mainActivity.setActiveInventoryBasicFragment(this);
            } catch (Throwable ignored) {
            }
            listenerRegistered = true;
        }

        // تأكيد عزل القارئ من أي إعدادات خارجية عند استئناف الشاشة
        isolateReaderHardwareState();
        applyRfPower(rfPower);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (mainActivity != null && listenerRegistered) {
            try {
                mainActivity.setActiveRfidListener(null);
            } catch (Throwable ignored) {
            }
            listenerRegistered = false;
        }
        if (isScanning()) {
            stopInventory();
        }
        restoreActivityBottomNavigation();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        stopRefreshLoop();
        stopDirectHardwarePolling();
        mainHandler.removeCallbacksAndMessages(null);

        if (mainActivity != null) {
            if (listenerRegistered) {
                try {
                    mainActivity.setActiveRfidListener(null);
                } catch (Throwable ignored) {
                }
                listenerRegistered = false;
            }
            try {
                mainActivity.setActiveInventoryBasicFragment(null);
            } catch (Throwable ignored) {
            }
            if (isScanning()) {
                scanState.set(STATE_IDLE);
                try {
                    mainActivity.stopUHFScan();
                } catch (Throwable ignored) {
                }
            }
            mainActivity = null;
        }
        restoreActivityBottomNavigation();
    }

    // ═══════════════════════════════════════════════════════
    //  إخفاء واستعادة شريط الملاحة السفلي للـ Activity
    // ═══════════════════════════════════════════════════════

    private void hideActivityBottomNavigation() {
        Activity act = getActivity();
        if (act == null) return;
        View decor = act.getWindow() != null ? act.getWindow().getDecorView() : null;
        if (decor == null) return;

        decor.post(() -> {
            if (!isAdded() || getActivity() == null) return;
            findAndHideBottomNavRecursive(decor);
        });
    }

    private void findAndHideBottomNavRecursive(View v) {
        if (v == null) return;
        String clsName = v.getClass().getName().toLowerCase(Locale.US);
        String idName = "";
        try {
            if (v.getId() != View.NO_ID) {
                idName = v.getResources().getResourceEntryName(v.getId()).toLowerCase(Locale.US);
            }
        } catch (Throwable ignored) {
        }

        boolean isBottomNav = clsName.contains("bottomnavigationview")
                || clsName.contains("navigationbarview")
                || idName.contains("bottom_nav")
                || idName.contains("bottomnav")
                || idName.contains("bottom_bar")
                || idName.contains("bottombar")
                || idName.equals("nav_view");

        if (isBottomNav && v.getVisibility() == View.VISIBLE) {
            v.setVisibility(View.GONE);
            if (!hiddenNavViews.contains(v)) {
                hiddenNavViews.add(v);
            }
            return;
        }

        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                findAndHideBottomNavRecursive(vg.getChildAt(i));
            }
        }
    }

    private void restoreActivityBottomNavigation() {
        for (View v : hiddenNavViews) {
            if (v != null) {
                try {
                    v.setVisibility(View.VISIBLE);
                } catch (Throwable ignored) {
                }
            }
        }
        hiddenNavViews.clear();
    }

    // ═══════════════════════════════════════════════════════
    //  تصفير وعزل القارئ بالكامل عن أي شاشة سابقة
    // ═══════════════════════════════════════════════════════

    private void resetAndIsolateReaderAndState(boolean resetPowerToMax) {
        scanState.set(STATE_IDLE);
        stopDirectHardwarePolling();
        stopRefreshLoop();

        synchronized (stateLock) {
            tagIndexMap.clear();
            orderedTagKeys.clear();
        }
        totalReads.set(0L);
        lastElapsedMs = 0L;
        completionAlertShown.set(false);
        singleMode = false;

        if (resetPowerToMax) {
            rfPower = 30;
            saveIntPref("inventory_power", 30);
        }

        isolateReaderHardwareState();
    }

    private void isolateReaderHardwareState() {
        if (mainActivity != null) {
            try {
                mainActivity.stopUHFScan();
            } catch (Throwable ignored) {
            }
        }

        if (uhfReaderInstance == null) return;
        Thread t = new Thread(() -> {
            try {
                if (mStopInventory != null) {
                    try {
                        mStopInventory.invoke(uhfReaderInstance);
                    } catch (Throwable ignored) {
                    }
                }
                // تفريغ أي شرائح عالقة في الذاكرة المؤقتة للقارئ
                if (mReadTagFromBuffer != null) {
                    for (int i = 0; i < 150; i++) {
                        Object leftover = mReadTagFromBuffer.invoke(uhfReaderInstance);
                        if (leftover == null) break;
                    }
                }
                // إلغاء أي فلتر EPC أو TID كان مفعلاً في شاشة سابقة
                try {
                    Method setFilter = uhfReaderInstance.getClass().getMethod(
                            "setFilter", int.class, int.class, int.class, String.class);
                    setFilter.invoke(uhfReaderInstance, 1, 0, 0, "");
                    setFilter.invoke(uhfReaderInstance, 2, 0, 0, "");
                } catch (Throwable ignored) {
                }
                // تفعيل وضع قراءة EPC + TID معاً لالتقاط جميع الشرائح بدقة
                try {
                    Method setEpcTid = uhfReaderInstance.getClass().getMethod("setEPCAndTIDMode");
                    setEpcTid.invoke(uhfReaderInstance);
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
        }, "MiraInv-Isolate");
        t.setDaemon(true);
        t.start();
    }

    // ═══════════════════════════════════════════════════════
    //  التحكم بالمسح والزناد الفيزيائي دون تضارب
    // ═══════════════════════════════════════════════════════

    public boolean isScanning() {
        return scanState.get() == STATE_SCANNING;
    }

    public void onHardwareTrigger() {
        long now = System.currentTimeMillis();
        long prev = lastTriggerToggleMs.get();
        if (now - prev < TRIGGER_DEBOUNCE_MS || !lastTriggerToggleMs.compareAndSet(prev, now)) {
            return;
        }
        mainHandler.post(() -> {
            if (!isAdded()) return;
            if (isScanning()) {
                stopInventory();
            } else {
                startInventory();
            }
        });
    }

    public void startInventory() {
        boolean arabic = isArabic();
        if (mainActivity == null && uhfReaderInstance == null) {
            showToastSafe(
                    arabic ? "⚠️ القارئ غير متصل" : "⚠️ Reader not available",
                    Toast.LENGTH_SHORT
            );
            return;
        }

        if (!scanState.compareAndSet(STATE_IDLE, STATE_SCANNING)) {
            return;
        }

        // عزل وإيقاف أي عملية سابقة قبل الانطلاق
        if (mainActivity != null) {
            try {
                mainActivity.stopUHFScan();
            } catch (Throwable ignored) {
            }
        }

        singleMode = (rbSingle != null && rbSingle.isChecked());
        allowDuplicates = (cbNoDuplicate == null || !cbNoDuplicate.isChecked());
        workTimeLimitSec = parseWorkTimeInput();
        startTimeMs = System.currentTimeMillis();

        // التأكد من تطبيق قوة الإرسال المختارة على القارئ قبل بدء المسح
        applyRfPower(rfPower);

        updateScanUiState(true);
        playFeedback("start");
        startRefreshLoop();

        // تشغيل القراءة المباشرة عالية السرعة من شريحة القارئ مع الاستماع للـ Activity
        if (uhfReaderInstance != null && mStartInventoryTag != null && mReadTagFromBuffer != null) {
            startDirectHardwarePolling();
        } else if (mainActivity != null) {
            try {
                if (singleMode) {
                    mainActivity.startUHFScan();
                } else {
                    invokeActivityInventoryStart(mainActivity);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Activity scan error: " + t.getMessage());
            }
        }
    }

    private boolean invokeActivityInventoryStart(UHFMainActivity act) {
        try {
            Method m = act.getClass().getMethod("startInventoryUHFScan");
            Object res = m.invoke(act);
            if (res instanceof Boolean) {
                if ((Boolean) res) return true;
                act.startUHFScan();
                return true;
            }
            act.startUHFScan();
            return true;
        } catch (Throwable ignored) {
            try {
                act.startUHFScan();
                return true;
            } catch (Throwable ignored2) {
                return false;
            }
        }
    }

    public void stopInventory() {
        if (!scanState.compareAndSet(STATE_SCANNING, STATE_IDLE)) {
            return;
        }
        if (startTimeMs > 0L) {
            lastElapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
        }
        stopDirectHardwarePolling();
        stopRefreshLoop();

        if (mainActivity != null) {
            try {
                mainActivity.stopUHFScan();
            } catch (Throwable ignored) {
            }
        }

        updateScanUiState(false);
        playFeedback("stop");
        refreshSnapshotNow();
    }

    private void clearScannedTags() {
        if (isScanning()) {
            stopInventory();
        }
        synchronized (stateLock) {
            tagIndexMap.clear();
            orderedTagKeys.clear();
        }
        totalReads.set(0L);
        lastElapsedMs = 0L;
        completionAlertShown.set(false);

        mainHandler.post(() -> {
            if (tvTagCount != null) tvTagCount.setText("TAG  0");
            if (tvAllReadsCount != null) tvAllReadsCount.setText("All: 0");
            if (tvElapsedTime != null) {
                tvElapsedTime.setText((isArabic() ? "الزمن" : "Time") + ": 0.0s");
            }
            if (tvReadsRate != null) tvReadsRate.setText("⚡ 0/s");
            refreshSnapshotNow();
        });
    }

    private void onRfidScanned(String rawPayload) {
        if (!isScanning() || rawPayload == null || rawPayload.trim().isEmpty()) {
            return;
        }

        String epcPart = rawPayload.trim();
        String tidPart = "";
        int rssiVal = 0;

        if (epcPart.contains("|")) {
            String[] parts = epcPart.split("\\|");
            epcPart = parts[0].trim();
            if (parts.length > 1) {
                String p1 = parts[1].trim();
                if (p1.matches("^[0-9A-Fa-f]{12,32}$")) {
                    tidPart = p1;
                    if (parts.length > 2) {
                        rssiVal = parseRssiSafe(parts[2]);
                    }
                } else {
                    rssiVal = parseRssiSafe(p1);
                }
            }
        } else if (epcPart.contains(",")) {
            String[] parts = epcPart.split(",");
            epcPart = parts[0].trim();
            if (parts.length > 1) {
                rssiVal = parseRssiSafe(parts[1]);
            }
        }

        recordTagRead(epcPart, tidPart, rssiVal);
    }

    private void recordTagRead(String rawEpc, String rawTid, int rssiVal) {
        if (!isScanning()) {
            return;
        }
        String cleanEpc = rawEpc == null ? "" : rawEpc.trim().toUpperCase(Locale.US);
        String cleanTid = rawTid == null ? "" : rawTid.trim().toUpperCase(Locale.US);
        if (cleanEpc.isEmpty() && cleanTid.isEmpty()) {
            return;
        }

        // تحديد المفتاح الموحد للشريحة حسب وضع المطابقة أو EPC
        ServerCatalogItem matchedItem = findMatchingServerItem(cleanEpc, cleanTid);
        final String finalKey;
        if (matchedItem != null && !matchedItem.epc.isEmpty()) {
            finalKey = matchedItem.epc;
        } else {
            finalKey = !cleanEpc.isEmpty() ? cleanEpc : cleanTid;
        }

        boolean isNewUnique = false;
        int currentMatchedTotal = 0;
        int expectedServerTotal = 0;

        synchronized (stateLock) {
            FastTagEntry existing = tagIndexMap.get(finalKey);
            if (existing != null) {
                // إذا كان المستخدم اختار "بدون تكرار"، نتجاهل التكرار ولا نزيد العدّاد أو الصوت
                if (!allowDuplicates) {
                    if (rssiVal != 0 && existing.rssi == 0) existing.rssi = rssiVal;
                    if (!cleanTid.isEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid;
                    if (matchedItem != null && existing.serverItem == null) {
                        existing.serverItem = matchedItem;
                    }
                    return;
                }
                existing.count++;
                if (rssiVal != 0) existing.rssi = rssiVal;
                if (!cleanTid.isEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid;
                if (matchedItem != null && existing.serverItem == null) {
                    existing.serverItem = matchedItem;
                }
            } else {
                isNewUnique = true;
                FastTagEntry entry = new FastTagEntry(
                        finalKey,
                        !cleanEpc.isEmpty() ? cleanEpc : finalKey,
                        cleanTid,
                        1,
                        rssiVal,
                        matchedItem
                );
                tagIndexMap.put(finalKey, entry);
                orderedTagKeys.add(finalKey);
            }

            totalReads.incrementAndGet();

            expectedServerTotal = serverCatalogList.size();
            if (expectedServerTotal > 0) {
                Set<Integer> matchedServerIds = new HashSet<>();
                for (FastTagEntry e : tagIndexMap.values()) {
                    if (e.serverItem != null) {
                        matchedServerIds.add(e.serverItem.internalIndex);
                    }
                }
                currentMatchedTotal = matchedServerIds.size();
            }
        }

        snapshotDirty.set(true);
        if (isNewUnique || allowDuplicates) {
            playThrottledScanBeep();
        }

        if (singleMode) {
            mainHandler.post(() -> {
                if (isScanning()) {
                    stopInventory();
                }
            });
            return;
        }

        // التحقق من اكتمال مسح جميع العناصر المتوقعة في السيرفر
        if (isNewUnique && expectedServerTotal > 0
                && currentMatchedTotal >= expectedServerTotal
                && completionAlertShown.compareAndSet(false, true)) {
            final int finalMatched = currentMatchedTotal;
            final int finalExpected = expectedServerTotal;
            mainHandler.post(() -> onExpectedInventoryCompleted(finalMatched, finalExpected));
        }
    }

    private ServerCatalogItem findMatchingServerItem(String epc, String tid) {
        int mode = currentMatchMode;
        if (mode == MATCH_MODE_EPC) {
            return !epc.isEmpty() ? serverByEpc.get(epc) : null;
        } else if (mode == MATCH_MODE_TID) {
            return !tid.isEmpty() ? serverByTid.get(tid) : null;
        } else {
            // MATCH_MODE_BOTH: البحث بـ EPC أو TID معاً
            ServerCatalogItem found = !epc.isEmpty() ? serverByEpc.get(epc) : null;
            if (found == null && !tid.isEmpty()) {
                found = serverByTid.get(tid);
            }
            return found;
        }
    }

    // ═══════════════════════════════════════════════════════
    //  رسالة الاكتمال الاحترافية عند مسح جميع المتوقع
    // ═══════════════════════════════════════════════════════

    private void onExpectedInventoryCompleted(int matchedCount, int expectedCount) {
        if (isScanning()) {
            stopInventory();
        }
        playFeedback("complete");

        Context ctx = getContext();
        if (ctx == null || !isAdded()) return;
        boolean arabic = isArabic();

        double elapsedSec = lastElapsedMs / 1000.0;
        String msg = arabic
                ? "تمت قراءة ومطابقة جميع القطع المسجلة في السيرفر بنجاح!\n\n"
                  + "• القطع المتوقعة في السيرفر: " + expectedCount + "\n"
                  + "• القطع الممسوحة والمطابقة: " + matchedCount + " / " + expectedCount + "\n"
                  + "• زمن الجرد الفعلي: " + String.format(Locale.US, "%.1f", elapsedSec) + " ثانية\n\n"
                  + "ماذا تود أن تفعل الآن؟"
                : "All expected server items have been scanned and matched!\n\n"
                  + "• Expected Server Items: " + expectedCount + "\n"
                  + "• Scanned & Matched: " + matchedCount + " / " + expectedCount + "\n"
                  + "• Elapsed Time: " + String.format(Locale.US, "%.1f", elapsedSec) + "s\n\n"
                  + "What would you like to do next?";

        new AlertDialog.Builder(ctx)
                .setTitle(arabic ? "✅ اكتمل الجرد المتوقع بنجاح" : "✅ Expected Inventory Complete")
                .setMessage(msg)
                .setPositiveButton(arabic ? "📊 عرض التقرير الاحترافي" : "📊 View Pro Report",
                        (d, w) -> openProfessionalReportDialog(ctx))
                .setNeutralButton(arabic ? "☁️ إرسال واعتماد للسيرفر" : "☁️ Sync to Server",
                        (d, w) -> submitInventoryAuditToServer(ctx))
                .setNegativeButton(arabic ? "متابعة المسح" : "Continue Scan",
                        (d, w) -> startInventory())
                .show();
    }

    // ═══════════════════════════════════════════════════════
    //  جلب كتالوج السيرفر الكامل (بدون تكرار EPC/TID)
    // ═══════════════════════════════════════════════════════

    private void loadServerCatalogFromApiAndCache(boolean forceRemoteRefresh) {
        if (serverSyncInProgress) return;
        serverSyncInProgress = true;

        Thread t = new Thread(() -> {
            List<ServerCatalogItem> loadedList = new ArrayList<>();
            String sourceUsed = lastServerSyncSource;

            try {
                if (apiClient != null) {
                    // 1. المحاولة الأساسية: كتالوج الجرد المتوقع
                    MiraApiClient.ApiResponse resp = apiClient.getInventoryExpectedCatalog(
                            activeBranchId, activeLocation
                    );
                    JSONArray arr = (resp != null && resp.isSuccess && resp.data != null)
                            ? extractCatalogArray(resp.data) : null;

                    // 2. مسار احتياطي: جميع عناصر الفرع
                    if (arr == null || arr.length() == 0) {
                        resp = apiClient.getBranchItemsListWithLongTimeout(activeBranchId);
                        arr = (resp != null && resp.isSuccess && resp.data != null)
                                ? extractCatalogArray(resp.data) : null;
                    }

                    // 3. مسار احتياطي ثالث: جدول items مباشرة
                    if (arr == null || arr.length() == 0) {
                        resp = apiClient.getWithAuthLongTimeout(
                                "/items?branch_id=" + activeBranchId + "&per_page=500"
                        );
                        arr = (resp != null && resp.isSuccess && resp.data != null)
                                ? extractCatalogArray(resp.data) : null;
                    }

                    if (arr != null && arr.length() > 0) {
                        parseCatalogArrayUnique(arr, loadedList);
                        if (!loadedList.isEmpty()) {
                            sourceUsed = "API (Branch " + activeBranchId + ")";
                        }
                    }
                }

                // 4. الكاش المحلي عند انقطاع الشبكة
                if (loadedList.isEmpty() && localCache != null) {
                    List<JSONObject> cached = localCache.getAllItems(0);
                    if (cached != null && !cached.isEmpty()) {
                        JSONArray cacheArr = new JSONArray();
                        for (JSONObject o : cached) {
                            if (o != null) cacheArr.put(o);
                        }
                        parseCatalogArrayUnique(cacheArr, loadedList);
                        if (!loadedList.isEmpty()) {
                            sourceUsed = "Local Cache";
                        }
                    }
                }

                synchronized (stateLock) {
                    if (!loadedList.isEmpty()) {
                        serverCatalogList.clear();
                        serverByEpc.clear();
                        serverByTid.clear();

                        serverCatalogList.addAll(loadedList);
                        for (ServerCatalogItem item : serverCatalogList) {
                            if (!item.epc.isEmpty()) {
                                serverByEpc.put(item.epc, item);
                            }
                            if (!item.tid.isEmpty()) {
                                serverByTid.put(item.tid, item);
                            }
                        }
                    }

                    // إعادة ربط الشرائح الممسوحة مسبقاً ببيانات السيرفر المحدثة
                    for (FastTagEntry entry : tagIndexMap.values()) {
                        entry.serverItem = findMatchingServerItem(entry.epc, entry.tid);
                    }
                }
            } catch (Throwable ex) {
                Log.w(TAG, "Server catalog sync error: " + ex.getMessage());
            } finally {
                lastServerSyncSource = sourceUsed;
                serverSyncInProgress = false;
                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    int srvCount;
                    synchronized (stateLock) {
                        srvCount = serverCatalogList.size();
                    }
                    if (tvServerCount != null) {
                        tvServerCount.setText("SRV: " + srvCount);
                    }
                    refreshSnapshotNow();
                    if (forceRemoteRefresh) {
                        showToastSafe(
                                isArabic()
                                        ? "تمت مزامنة السيرفر (" + srvCount + " قطعة)"
                                        : "Server synced (" + srvCount + " items)",
                                Toast.LENGTH_SHORT
                        );
                    }
                });
            }
        }, "MiraPro-CatalogSync");
        t.setDaemon(true);
        t.start();
    }

    private JSONArray extractCatalogArray(JSONObject root) {
        if (root == null) return null;
        String[] keys = new String[]{"items", "catalog", "products", "jewelry_items", "expected_items", "data"};
        for (String k : keys) {
            JSONArray a = root.optJSONArray(k);
            if (a != null) return a;
        }
        JSONObject nested = root.optJSONObject("data");
        if (nested != null) {
            for (String k : keys) {
                JSONArray a = nested.optJSONArray(k);
                if (a != null) return a;
            }
        }
        return null;
    }

    private void parseCatalogArrayUnique(JSONArray arr, List<ServerCatalogItem> outList) {
        Set<String> seenKeys = new HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;

            int dbId = obj.optInt("id", i + 1);
            String title = firstNonEmpty(obj, "item_title", "title", "name", "product_name");
            String category = firstNonEmpty(obj, "jewelry_category", "category", "item_type");
            String karat = firstNonEmpty(obj, "gold_karat", "karat", "purity_code", "purity");
            String serial = firstNonEmpty(obj, "serial_number", "serial_no", "gtin13", "barcode");
            String epc = firstNonEmpty(obj, "rfid_epc", "epc", "tag_epc", "epc_code")
                    .toUpperCase(Locale.US);
            String tid = firstNonEmpty(obj, "tag_tid", "tid", "tid_code")
                    .toUpperCase(Locale.US);
            double grossWeight = obj.optDouble("gross_weight_grams",
                    obj.optDouble("gross_weight", obj.optDouble("net_weight_grams", 0.0)));
            double retailUsd = obj.optDouble("retail_price_usd", obj.optDouble("retail_price", 0.0));

            if (epc.isEmpty() && tid.isEmpty()) continue;

            String dedup = !epc.isEmpty() ? ("E:" + epc) : ("T:" + tid);
            if (seenKeys.contains(dedup)) continue;
            seenKeys.add(dedup);

            ServerCatalogItem item = new ServerCatalogItem(
                    outList.size(),
                    dbId,
                    title.isEmpty() ? (!serial.isEmpty() ? serial : epc) : title,
                    category,
                    karat,
                    serial,
                    epc,
                    tid,
                    grossWeight,
                    retailUsd
            );
            outList.add(item);
        }
    }

    private String firstNonEmpty(JSONObject obj, String... keys) {
        if (obj == null) return "";
        for (String k : keys) {
            String v = obj.optString(k, "");
            if (v != null && !v.trim().isEmpty() && !"null".equalsIgnoreCase(v.trim())) {
                return v.trim();
            }
        }
        return "";
    }

    // ═══════════════════════════════════════════════════════
    //  مقارنة السيرفر + التقرير الاحترافي الشامل + الإرسال
    // ═══════════════════════════════════════════════════════

    private ComparisonSnapshot buildComparisonSnapshot() {
        ComparisonSnapshot snap = new ComparisonSnapshot();
        synchronized (stateLock) {
            snap.serverTotal = serverCatalogList.size();
            snap.scannedUniqueTotal = orderedTagKeys.size();
            snap.totalReadsCount = totalReads.get();

            Set<Integer> matchedServerIndices = new HashSet<>();

            for (int i = orderedTagKeys.size() - 1; i >= 0; i--) {
                String k = orderedTagKeys.get(i);
                FastTagEntry e = tagIndexMap.get(k);
                if (e == null) continue;

                ServerCatalogItem srv = findMatchingServerItem(e.epc, e.tid);
                e.serverItem = srv;
                FastTagRow row = new FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, srv);

                if (srv != null) {
                    snap.matchedRows.add(row);
                    matchedServerIndices.add(srv.internalIndex);
                    snap.matchedTotalWeight += srv.grossWeight;
                    snap.matchedTotalValueUsd += srv.retailPriceUsd;
                } else {
                    snap.extraRows.add(row);
                }
            }

            for (ServerCatalogItem srv : serverCatalogList) {
                snap.serverTotalWeight += srv.grossWeight;
                if (!matchedServerIndices.contains(srv.internalIndex)) {
                    snap.missingServerItems.add(srv);
                    snap.missingTotalWeight += srv.grossWeight;
                }
            }
        }
        return snap;
    }

    private void openServerComparisonDialog(Context ctx) {
        if (isScanning()) {
            stopInventory();
        }
        ComparisonSnapshot snap = buildComparisonSnapshot();
        boolean arabic = isArabic();

        double accuracy = snap.serverTotal > 0
                ? (snap.matchedRows.size() * 100.0 / snap.serverTotal)
                : 0.0;

        StringBuilder sb = new StringBuilder();
        sb.append(arabic ? "المصدر: " : "Source: ").append(lastServerSyncSource).append("\n");
        sb.append(arabic ? "وضع المطابقة: " : "Match Mode: ").append(getMatchModeLabel(arabic)).append("\n");
        sb.append(arabic ? "إجمالي قطع السيرفر: " : "Server Items: ").append(snap.serverTotal).append("\n");
        sb.append(arabic ? "الشرائح الممسوحة: " : "Scanned Unique: ").append(snap.scannedUniqueTotal).append("\n");
        sb.append(String.format(Locale.US, arabic ? "نسبة الدقة: %.1f%%\n" : "Accuracy: %.1f%%\n", accuracy));
        sb.append("──────────────────────────\n");
        sb.append(arabic ? "✅ مطابق للسيرفر: " : "✅ Matched: ").append(snap.matchedRows.size()).append("\n");
        sb.append(arabic ? "❌ ناقص (في السيرفر ولم يُمسح): " : "❌ Missing: ").append(snap.missingServerItems.size()).append("\n");
        sb.append(arabic ? "⚠️ زائد (غير مسجل في السيرفر): " : "⚠️ Extra / Unknown: ").append(snap.extraRows.size()).append("\n\n");

        if (!snap.missingServerItems.isEmpty()) {
            sb.append(arabic ? "[القطع الناقصة / لم تُمسح]\n" : "[Missing Server Items]\n");
            for (ServerCatalogItem m : snap.missingServerItems) {
                sb.append("• ").append(m.title)
                  .append(m.karat.isEmpty() ? "" : " (" + m.karat + ")")
                  .append("\n   EPC: ").append(m.epc)
                  .append(m.tid.isEmpty() ? "" : "\n   TID: " + m.tid)
                  .append("\n");
            }
            sb.append("\n");
        }

        if (!snap.extraRows.isEmpty()) {
            sb.append(arabic ? "[شرائح غير مسجلة في السيرفر]\n" : "[Unregistered Tags]\n");
            for (FastTagRow ex : snap.extraRows) {
                sb.append("• EPC: ").append(ex.epc)
                  .append(ex.tid.isEmpty() ? "" : " | TID: " + ex.tid)
                  .append("\n");
            }
        }

        new AlertDialog.Builder(ctx)
                .setTitle(arabic ? "مقارنة الجرد مع السيرفر" : "Server Inventory Comparison")
                .setMessage(sb.toString().trim())
                .setPositiveButton(arabic ? "📊 التقرير الاحترافي" : "📊 Pro Report",
                        (d, w) -> openProfessionalReportDialog(ctx))
                .setNeutralButton(arabic ? "🔄 تحديث السيرفر" : "🔄 Sync Server",
                        (d, w) -> loadServerCatalogFromApiAndCache(true))
                .setNegativeButton(arabic ? "إغلاق" : "Close", null)
                .show();
    }

    private void openProfessionalReportDialog(Context ctx) {
        if (isScanning()) {
            stopInventory();
        }
        final ComparisonSnapshot snap = buildComparisonSnapshot();
        final boolean arabic = isArabic();
        final String fullReportText = generateFormattedProfessionalReport(snap, arabic);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        scroll.setBackgroundColor(COLOR_BG_DEEP);

        TextView tvBody = new TextView(ctx);
        tvBody.setText(fullReportText);
        tvBody.setTextColor(COLOR_TEXT_PRIMARY);
        tvBody.setTextSize(11.5f);
        tvBody.setTypeface(Typeface.MONOSPACE);
        tvBody.setTextIsSelectable(true);
        scroll.addView(tvBody);

        new AlertDialog.Builder(ctx)
                .setTitle(arabic ? "📊 التقرير الاحترافي لعملية الجرد" : "📊 Professional Inventory Report")
                .setView(scroll)
                .setPositiveButton(arabic ? "☁️ إرسال واعتماد للسيرفر" : "☁️ Submit to Server",
                        (d, w) -> submitInventoryAuditToServer(ctx))
                .setNeutralButton(arabic ? "📤 تصدير / مشاركة" : "📤 Export / Share",
                        (d, w) -> shareReportText(ctx, fullReportText, arabic))
                .setNegativeButton(arabic ? "إغلاق" : "Close", null)
                .show();
    }

    private String generateFormattedProfessionalReport(ComparisonSnapshot snap, boolean arabic) {
        String timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        double elapsedSec = (isScanning()
                ? Math.max(0L, System.currentTimeMillis() - startTimeMs)
                : lastElapsedMs) / 1000.0;
        double accuracy = snap.serverTotal > 0
                ? (snap.matchedRows.size() * 100.0 / snap.serverTotal)
                : 0.0;

        StringBuilder r = new StringBuilder();
        r.append("══════════════════════════════════════\n");
        r.append(arabic
                ? "   منظومة الذهب الدولية • MIRA ID™\n   تقرير الجرد السريع والمطابقة الفورية\n"
                : "   MIRA ID™ • Jewelry Enterprise\n   Fast RFID Inventory Audit Report\n");
        r.append("══════════════════════════════════════\n");
        r.append(arabic ? "التاريخ والوقت : " : "Date & Time    : ").append(timestamp).append("\n");
        r.append(arabic ? "الفرع / الموقع : " : "Branch / Loc   : ")
         .append("Branch #").append(activeBranchId).append(" (").append(activeLocation).append(")\n");
        r.append(arabic ? "مصدر البيانات  : " : "Data Source    : ").append(lastServerSyncSource).append("\n");
        r.append(arabic ? "قوة الإرسال    : " : "RF Power       : ").append(rfPower).append(" dBm\n");
        r.append(arabic ? "آلية المطابقة  : " : "Match Filter   : ").append(getMatchModeLabel(arabic)).append("\n");
        r.append(arabic ? "زمن الجرد      : " : "Scan Duration  : ")
         .append(String.format(Locale.US, "%.1f s\n", elapsedSec));
        r.append("──────────────────────────────────────\n");
        r.append(arabic ? "📌 الملخص التنفيذي (KPIs):\n" : "📌 Executive Summary:\n");
        r.append(String.format(Locale.US,
                arabic ? "• إجمالي قطع السيرفر   : %d قطعة (%.2f g)\n"
                       : "• Server Expected      : %d items (%.2f g)\n",
                snap.serverTotal, snap.serverTotalWeight));
        r.append(String.format(Locale.US,
                arabic ? "• المطابق فعلياً       : %d قطعة (%.2f g)\n"
                       : "• Matched Items        : %d items (%.2f g)\n",
                snap.matchedRows.size(), snap.matchedTotalWeight));
        r.append(String.format(Locale.US,
                arabic ? "• الناقص / غير الممسوح : %d قطعة (%.2f g)\n"
                       : "• Missing Items        : %d items (%.2f g)\n",
                snap.missingServerItems.size(), snap.missingTotalWeight));
        r.append(String.format(Locale.US,
                arabic ? "• الزائد / غير المسجل  : %d شريحة\n"
                       : "• Unregistered Tags    : %d tags\n",
                snap.extraRows.size()));
        r.append(String.format(Locale.US,
                arabic ? "• نسبة دقة الجرد       : %.1f%%\n"
                       : "• Audit Accuracy       : %.1f%%\n",
                accuracy));
        r.append("══════════════════════════════════════\n\n");

        r.append(arabic
                ? "✅ أولاً: القطع المطابقة للسيرفر (" + snap.matchedRows.size() + ")\n"
                : "✅ 1. Matched Server Items (" + snap.matchedRows.size() + ")\n");
        r.append("──────────────────────────────────────\n");
        if (snap.matchedRows.isEmpty()) {
            r.append(arabic ? "لا توجد قطع مطابقة.\n\n" : "No matched items.\n\n");
        } else {
            int idx = 1;
            for (FastTagRow row : snap.matchedRows) {
                ServerCatalogItem s = row.serverItem;
                r.append(idx++).append(". ").append(s != null ? s.title : row.epc);
                if (s != null) {
                    if (!s.karat.isEmpty()) r.append(" | ").append(s.karat);
                    if (s.grossWeight > 0) {
                        r.append(String.format(Locale.US, " | %.2fg", s.grossWeight));
                    }
                    if (!s.serialNumber.isEmpty()) r.append(" | SN:").append(s.serialNumber);
                }
                r.append("\n   EPC: ").append(row.epc);
                if (!row.tid.isEmpty()) r.append("\n   TID: ").append(row.tid);
                r.append("\n   Reads: x").append(row.count)
                 .append(row.rssi != 0 ? " | RSSI: " + row.rssi + " dBm" : "")
                 .append("\n");
            }
            r.append("\n");
        }

        r.append(arabic
                ? "❌ ثانياً: القطع الناقصة (مسجلة في السيرفر ولم تُمسح: " + snap.missingServerItems.size() + ")\n"
                : "❌ 2. Missing Items (" + snap.missingServerItems.size() + ")\n");
        r.append("──────────────────────────────────────\n");
        if (snap.missingServerItems.isEmpty()) {
            r.append(arabic ? "لا يوجد أي عجز — جميع القطع ممسوحة بالكامل.\n\n" : "Zero missing items.\n\n");
        } else {
            int idx = 1;
            for (ServerCatalogItem m : snap.missingServerItems) {
                r.append(idx++).append(". ").append(m.title);
                if (!m.karat.isEmpty()) r.append(" | ").append(m.karat);
                if (m.grossWeight > 0) {
                    r.append(String.format(Locale.US, " | %.2fg", m.grossWeight));
                }
                r.append("\n   EPC: ").append(m.epc);
                if (!m.tid.isEmpty()) r.append("\n   TID: ").append(m.tid);
                r.append("\n");
            }
            r.append("\n");
        }

        r.append(arabic
                ? "⚠️ ثالثاً: شرائح مقروءة غير مسجلة في السيرفر (" + snap.extraRows.size() + ")\n"
                : "⚠️ 3. Unregistered Tags (" + snap.extraRows.size() + ")\n");
        r.append("──────────────────────────────────────\n");
        if (snap.extraRows.isEmpty()) {
            r.append(arabic ? "لا توجد شرائح مجهولة.\n" : "No unregistered tags.\n");
        } else {
            int idx = 1;
            for (FastTagRow ex : snap.extraRows) {
                r.append(idx++).append(". EPC: ").append(ex.epc);
                if (!ex.tid.isEmpty()) r.append(" | TID: ").append(ex.tid);
                r.append(" (x").append(ex.count).append(")\n");
            }
        }

        return r.toString();
    }

    private void shareReportText(Context ctx, String reportText, boolean arabic) {
        try {
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("text/plain");
            sendIntent.putExtra(Intent.EXTRA_SUBJECT,
                    arabic ? "تقرير الجرد السريع - منظومة الذهب الدولية" : "MIRA UHF Inventory Report");
            sendIntent.putExtra(Intent.EXTRA_TEXT, reportText);
            ctx.startActivity(Intent.createChooser(sendIntent,
                    arabic ? "تصدير / مشاركة التقرير عبر" : "Export / Share Report"));
        } catch (Throwable e) {
            showToastSafe(arabic ? "تعذر فتح نافذة المشاركة" : "Unable to share report", Toast.LENGTH_SHORT);
        }
    }

    private void submitInventoryAuditToServer(Context ctx) {
        if (apiClient == null) return;
        final boolean arabic = isArabic();
        final ComparisonSnapshot snap = buildComparisonSnapshot();

        showToastSafe(arabic ? "جاري إرسال تقرير الجرد للسيرفر..." : "Submitting audit to server...", Toast.LENGTH_SHORT);

        Thread t = new Thread(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("branch_id", activeBranchId);
                payload.put("location", activeLocation);
                payload.put("rf_power", rfPower);
                payload.put("expected_count", snap.serverTotal);
                payload.put("matched_count", snap.matchedRows.size());
                payload.put("missing_count", snap.missingServerItems.size());
                payload.put("extra_count", snap.extraRows.size());
                payload.put("total_reads", snap.totalReadsCount);

                JSONArray scannedArr = new JSONArray();
                for (FastTagRow r : snap.matchedRows) {
                    JSONObject o = new JSONObject();
                    o.put("epc", r.epc);
                    o.put("tid", r.tid);
                    o.put("count", r.count);
                    o.put("rssi", r.rssi);
                    o.put("matched", true);
                    scannedArr.put(o);
                }
                for (FastTagRow r : snap.extraRows) {
                    JSONObject o = new JSONObject();
                    o.put("epc", r.epc);
                    o.put("tid", r.tid);
                    o.put("count", r.count);
                    o.put("rssi", r.rssi);
                    o.put("matched", false);
                    scannedArr.put(o);
                }
                payload.put("scanned_tags", scannedArr);

                MiraApiClient.ApiResponse resp = apiClient.submitInventoryAuditReport(payload);
                boolean ok = resp != null && resp.isSuccess;
                String msg = ok
                        ? (arabic ? "✅ تم حفظ واعتماد تقرير الجرد في السيرفر بنجاح"
                                  : "✅ Inventory audit submitted successfully")
                        : (arabic ? "⚠️ تعذر الحفظ على السيرفر: " + (resp != null && resp.error != null ? resp.error : "")
                                  : "⚠️ Server submit failed");
                showToastSafe(msg, Toast.LENGTH_LONG);
            } catch (Throwable e) {
                showToastSafe(arabic ? "خطأ أثناء الإرسال للسيرفر" : "Error submitting to server", Toast.LENGTH_SHORT);
            }
        }, "MiraPro-AuditSubmit");
        t.setDaemon(true);
        t.start();
    }

    // ═══════════════════════════════════════════════════════
    //  تحديث العرض والفلترة الفورية
    // ═══════════════════════════════════════════════════════

    private void startRefreshLoop() {
        stopRefreshLoop();
        refreshRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isAdded() || !isScanning()) {
                    return;
                }
                long elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
                lastElapsedMs = elapsedMs;
                double elapsedSec = elapsedMs / 1000.0;
                long readsNow = totalReads.get();
                long rate = elapsedMs > 200L ? Math.round(readsNow * 1000.0 / elapsedMs) : 0L;

                if (tvElapsedTime != null) {
                    tvElapsedTime.setText(String.format(
                            Locale.US,
                            "%s: %.1fs",
                            isArabic() ? "الزمن" : "Time",
                            elapsedSec
                    ));
                }
                if (tvReadsRate != null) {
                    tvReadsRate.setText("⚡ " + rate + "/s");
                }

                if (workTimeLimitSec > 0L && elapsedSec >= workTimeLimitSec) {
                    stopInventory();
                    return;
                }

                if (snapshotDirty.getAndSet(false)) {
                    refreshSnapshotNow();
                }
                mainHandler.postDelayed(this, UI_REFRESH_MS);
            }
        };
        mainHandler.postDelayed(refreshRunnable, UI_REFRESH_MS);
    }

    private void stopRefreshLoop() {
        if (refreshRunnable != null) {
            mainHandler.removeCallbacks(refreshRunnable);
            refreshRunnable = null;
        }
    }

    private void refreshSnapshotNow() {
        final List<FastTagRow> scannedSnapshot;
        final List<ServerCatalogItem> missingSnapshot;
        final int uniqueCount;
        final int srvCount;
        final long allCount = totalReads.get();
        final String queryLower = currentSearchQuery.trim().toLowerCase(Locale.US);
        final int statusFilter = currentFilterStatus;

        synchronized (stateLock) {
            uniqueCount = orderedTagKeys.size();
            srvCount = serverCatalogList.size();
            scannedSnapshot = new ArrayList<>(uniqueCount);
            Set<Integer> matchedServerIndices = new HashSet<>();

            for (int i = orderedTagKeys.size() - 1; i >= 0; i--) {
                String k = orderedTagKeys.get(i);
                FastTagEntry e = tagIndexMap.get(k);
                if (e == null) continue;
                ServerCatalogItem srv = findMatchingServerItem(e.epc, e.tid);
                e.serverItem = srv;
                if (srv != null) {
                    matchedServerIndices.add(srv.internalIndex);
                }
                scannedSnapshot.add(new FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, srv));
            }

            missingSnapshot = new ArrayList<>();
            for (ServerCatalogItem srv : serverCatalogList) {
                if (!matchedServerIndices.contains(srv.internalIndex)) {
                    missingSnapshot.add(srv);
                }
            }
        }

        mainHandler.post(() -> {
            if (!isAdded() || listContainer == null) {
                return;
            }
            if (tvTagCount != null) tvTagCount.setText("TAG  " + uniqueCount);
            if (tvAllReadsCount != null) tvAllReadsCount.setText("All: " + allCount);
            if (tvServerCount != null) tvServerCount.setText("SRV: " + srvCount);

            listContainer.removeAllViews();
            Context ctx = getContext();
            if (ctx == null) return;
            boolean arabic = isArabic();

            if (statusFilter == FILTER_MISSING) {
                for (ServerCatalogItem missing : missingSnapshot) {
                    if (!matchesSearchQuery(missing.epc, missing.tid, missing.title, missing.serialNumber, queryLower)) {
                        continue;
                    }
                    listContainer.addView(buildMissingServerRowView(ctx, missing, arabic));
                }
                return;
            }

            for (FastTagRow row : scannedSnapshot) {
                boolean isMatched = row.serverItem != null;
                if (statusFilter == FILTER_MATCHED && !isMatched) continue;
                if (statusFilter == FILTER_UNREG && isMatched) continue;

                String title = row.serverItem != null ? row.serverItem.title : "";
                String sn = row.serverItem != null ? row.serverItem.serialNumber : "";
                if (!matchesSearchQuery(row.epc, row.tid, title, sn, queryLower)) {
                    continue;
                }
                listContainer.addView(buildTagRowView(ctx, row, arabic));
            }
        });
    }

    private boolean matchesSearchQuery(String epc, String tid, String title, String sn, String queryLower) {
        if (queryLower == null || queryLower.isEmpty()) return true;
        return (epc != null && epc.toLowerCase(Locale.US).contains(queryLower))
                || (tid != null && tid.toLowerCase(Locale.US).contains(queryLower))
                || (title != null && title.toLowerCase(Locale.US).contains(queryLower))
                || (sn != null && sn.toLowerCase(Locale.US).contains(queryLower));
    }

    private String getMatchModeLabel(boolean arabic) {
        if (currentMatchMode == MATCH_MODE_EPC) return "EPC فقط";
        if (currentMatchMode == MATCH_MODE_TID) return "TID فقط";
        return arabic ? "EPC + TID معاً" : "EPC + TID";
    }

    private void updateScanUiState(boolean scanning) {
        mainHandler.post(() -> {
            boolean arabic = isArabic();
            if (statusDot != null && statusDot.getBackground() instanceof GradientDrawable) {
                ((GradientDrawable) statusDot.getBackground())
                        .setColor(scanning ? COLOR_EMERALD_OK : COLOR_GOLD_SOFT);
            }
            if (btnStartStop != null) {
                if (scanning) {
                    btnStartStop.setText(arabic ? "⏹ إيقاف" : "⏹ Stop");
                    btnStartStop.setBackground(createRoundedBg(COLOR_CRIMSON_ERR, COLOR_CRIMSON_ERR, 18));
                } else {
                    btnStartStop.setText(arabic ? "▶ بدء" : "▶ Start");
                    btnStartStop.setBackground(createRoundedBg(0xFF0E7490, 0xFF0E7490, 18));
                }
            }
            if (etWorkTime != null) etWorkTime.setEnabled(!scanning);
            if (rbAuto != null) rbAuto.setEnabled(!scanning);
            if (rbSingle != null) rbSingle.setEnabled(!scanning);
            if (cbNoDuplicate != null) cbNoDuplicate.setEnabled(!scanning);
        });
    }

    private long parseWorkTimeInput() {
        if (etWorkTime == null) return 0L;
        String raw = etWorkTime.getText().toString().trim();
        if (raw.isEmpty()) return 0L;
        try {
            return Math.max(0L, Long.parseLong(raw));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    // ═══════════════════════════════════════════════════════
    //  جسر قارئ Chainway C72 والتحكم بالمدى
    // ═══════════════════════════════════════════════════════

    private void initChainwayHardwareBridge() {
        try {
            Class<?> readerCls = Class.forName("com.rscja.deviceapi.RFIDWithUHFUART");
            Method getInst = readerCls.getMethod("getInstance");
            uhfReaderInstance = getInst.invoke(null);
            if (uhfReaderInstance != null) {
                mSetPower = readerCls.getMethod("setPower", int.class);
                mGetPower = readerCls.getMethod("getPower");
                mStartInventoryTag = readerCls.getMethod("startInventoryTag");
                mStopInventory = readerCls.getMethod("stopInventory");
                mReadTagFromBuffer = readerCls.getMethod("readTagFromBuffer");

                Class<?> tagInfoCls = Class.forName("com.rscja.deviceapi.entity.UHFTAGInfo");
                mTagGetEpc = tagInfoCls.getMethod("getEPC");
                mTagGetTid = tagInfoCls.getMethod("getTid");
                mTagGetRssi = tagInfoCls.getMethod("getRssi");
            }
        } catch (Throwable ignored) {
            uhfReaderInstance = null;
        }
    }

    private void applyRfPower(int powerDbm) {
        final int clamped = Math.max(5, Math.min(30, powerDbm));
        rfPower = clamped;
        saveIntPref("inventory_power", clamped);
        updatePowerUi();

        if (uhfReaderInstance == null || mSetPower == null) return;
        Thread t = new Thread(() -> {
            try {
                mSetPower.invoke(uhfReaderInstance, clamped);
            } catch (Throwable ignored) {
            }
        }, "MiraPro-Power");
        t.setDaemon(true);
        t.start();
    }

    private void updatePowerUi() {
        mainHandler.post(() -> {
            if (tvPowerValue != null) {
                tvPowerValue.setText(rfPower + " dBm");
            }
            if (seekPower != null && seekPower.getProgress() != rfPower - 5) {
                seekPower.setProgress(rfPower - 5);
            }
            stylePowerButton(btnPwr10, rfPower <= 15);
            stylePowerButton(btnPwr20, rfPower >= 16 && rfPower <= 24);
            stylePowerButton(btnPwr30, rfPower >= 25);
        });
    }

    private void stylePowerButton(Button btn, boolean selected) {
        if (btn == null) return;
        if (selected) {
            btn.setBackground(createRoundedBg(COLOR_GOLD_PRIMARY, COLOR_GOLD_SOFT, 14));
            btn.setTextColor(COLOR_BG_DEEP);
        } else {
            btn.setBackground(createRoundedBg(0xFF0B1220, COLOR_BORDER_SUBTLE, 14));
            btn.setTextColor(COLOR_TEXT_SECONDARY);
        }
    }

    private void startDirectHardwarePolling() {
        if (uhfReaderInstance == null || mStartInventoryTag == null || mReadTagFromBuffer == null) {
            return;
        }
        if (directHardwarePolling) return;

        directHardwarePolling = true;
        directHardwareThread = new Thread(() -> {
            try {
                mStartInventoryTag.invoke(uhfReaderInstance);
                while (directHardwarePolling && isScanning()) {
                    Object tagInfo = mReadTagFromBuffer.invoke(uhfReaderInstance);
                    if (tagInfo != null) {
                        String epc = invokeStringMethod(mTagGetEpc, tagInfo);
                        String tid = invokeStringMethod(mTagGetTid, tagInfo);
                        String rssiStr = invokeStringMethod(mTagGetRssi, tagInfo);
                        recordTagRead(epc, tid, parseRssiSafe(rssiStr));
                    } else {
                        Thread.sleep(5L);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                directHardwarePolling = false;
                if (mStopInventory != null && uhfReaderInstance != null) {
                    try {
                        mStopInventory.invoke(uhfReaderInstance);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "MiraPro-Poller");
        directHardwareThread.setDaemon(true);
        directHardwareThread.start();
    }

    private void stopDirectHardwarePolling() {
        directHardwarePolling = false;
        if (directHardwareThread != null) {
            directHardwareThread.interrupt();
            directHardwareThread = null;
        }
    }

    private String invokeStringMethod(Method m, Object target) {
        if (m == null || target == null) return "";
        try {
            Object v = m.invoke(target);
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable ignored) {
            return "";
        }
    }

    // ═══════════════════════════════════════════════════════
    //  الواجهة الموحدة الكاملة (بدون تغطية سفلية + بحث وفلترة)
    // ═══════════════════════════════════════════════════════

    private View buildProgrammaticUi(Context ctx) {
        final boolean arabic = isArabic();
        final int pad = dp(ctx, 8);
        final int gap = dp(ctx, 5);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG_DEEP);
        root.setPadding(pad, dp(ctx, 6), pad, dp(ctx, 8));
        if (arabic) {
            root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        }

        // 1. شريط العنوان + أزرار القوة السريعة (10 / 20 / 30 dBm)
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 20));
        topBar.setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6));

        statusDot = new View(ctx);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9));
        dotLp.setMarginEnd(dp(ctx, 6));
        statusDot.setLayoutParams(dotLp);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(COLOR_GOLD_SOFT);
        statusDot.setBackground(dotBg);
        topBar.addView(statusDot);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(arabic ? "الجرد السريع • MIRA UHF" : "Fast Scan • MIRA UHF");
        tvTitle.setTextColor(COLOR_TEXT_PRIMARY);
        tvTitle.setTextSize(12.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        topBar.addView(tvTitle);

        btnPwr10 = createMiniPowerBtn(ctx, "10dB", v -> applyRfPower(10));
        btnPwr20 = createMiniPowerBtn(ctx, "20dB", v -> applyRfPower(20));
        btnPwr30 = createMiniPowerBtn(ctx, "30dB", v -> applyRfPower(30));
        topBar.addView(btnPwr10);
        topBar.addView(btnPwr20);
        topBar.addView(btnPwr30);
        root.addView(topBar);

        root.addView(spaceV(ctx, gap));

        // 2. بطاقة الإعدادات المباشرة: مدى القراءة + Auto/Single + بدون تكرار + الصوت/الاهتزاز + الزمن
        LinearLayout settingsCard = new LinearLayout(ctx);
        settingsCard.setOrientation(LinearLayout.VERTICAL);
        settingsCard.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 20));
        settingsCard.setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6));

        // صف المدى
        LinearLayout rangeRow = new LinearLayout(ctx);
        rangeRow.setOrientation(LinearLayout.HORIZONTAL);
        rangeRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvRangeLbl = new TextView(ctx);
        tvRangeLbl.setText(arabic ? "مدى القراءة:" : "Range:");
        tvRangeLbl.setTextColor(COLOR_TEXT_SECONDARY);
        tvRangeLbl.setTextSize(10.5f);
        tvRangeLbl.setTypeface(null, Typeface.BOLD);
        rangeRow.addView(tvRangeLbl);

        seekPower = new SeekBar(ctx);
        seekPower.setMax(25);
        seekPower.setProgress(Math.max(0, Math.min(25, rfPower - 5)));
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        seekLp.setMarginStart(dp(ctx, 5));
        seekLp.setMarginEnd(dp(ctx, 5));
        seekPower.setLayoutParams(seekLp);
        seekPower.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int p = progress + 5;
                if (tvPowerValue != null) tvPowerValue.setText(p + " dBm");
                if (fromUser) applyRfPower(p);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                applyRfPower(seekBar.getProgress() + 5);
            }
        });
        rangeRow.addView(seekPower);

        tvPowerValue = new TextView(ctx);
        tvPowerValue.setText(rfPower + " dBm");
        tvPowerValue.setTextColor(COLOR_GOLD_SOFT);
        tvPowerValue.setTextSize(11f);
        tvPowerValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        rangeRow.addView(tvPowerValue);
        settingsCard.addView(rangeRow);

        // صف الوضع (Auto / Single) + بدون تكرار
        LinearLayout modeRow = new LinearLayout(ctx);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);

        rgMode = new RadioGroup(ctx);
        rgMode.setOrientation(RadioGroup.HORIZONTAL);
        rgMode.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rbAuto = new RadioButton(ctx);
        rbAuto.setId(View.generateViewId());
        rbAuto.setText("Auto");
        rbAuto.setTextColor(COLOR_TEXT_PRIMARY);
        rbAuto.setTextSize(10.5f);

        rbSingle = new RadioButton(ctx);
        rbSingle.setId(View.generateViewId());
        rbSingle.setText("Single");
        rbSingle.setTextColor(COLOR_TEXT_PRIMARY);
        rbSingle.setTextSize(10.5f);

        rgMode.addView(rbAuto);
        rgMode.addView(rbSingle);
        rgMode.check(singleMode ? rbSingle.getId() : rbAuto.getId());
        rgMode.setOnCheckedChangeListener((group, checkedId) -> {
            singleMode = (checkedId == rbSingle.getId());
        });
        modeRow.addView(rgMode);

        cbNoDuplicate = new CheckBox(ctx);
        cbNoDuplicate.setText(arabic ? "بدون تكرار" : "No Repeat");
        cbNoDuplicate.setTextColor(COLOR_CYAN_ACCENT);
        cbNoDuplicate.setTextSize(10.5f);
        cbNoDuplicate.setTypeface(null, Typeface.BOLD);
        cbNoDuplicate.setChecked(!allowDuplicates);
        cbNoDuplicate.setOnCheckedChangeListener((btn, checked) -> {
            allowDuplicates = !checked;
        });
        modeRow.addView(cbNoDuplicate);
        settingsCard.addView(modeRow);

        // صف الصوت والاهتزاز والزمن
        LinearLayout soundRow = new LinearLayout(ctx);
        soundRow.setOrientation(LinearLayout.HORIZONTAL);
        soundRow.setGravity(Gravity.CENTER_VERTICAL);

        cbSound = new CheckBox(ctx);
        cbSound.setText(arabic ? "صوت" : "Sound");
        cbSound.setTextColor(COLOR_TEXT_SECONDARY);
        cbSound.setTextSize(10.5f);
        cbSound.setChecked(soundEnabled);
        cbSound.setOnCheckedChangeListener((btn, checked) -> {
            soundEnabled = checked;
            saveBoolPref("inventory_sound", checked);
        });
        soundRow.addView(cbSound);

        cbVibrate = new CheckBox(ctx);
        cbVibrate.setText(arabic ? "اهتزاز" : "Vib");
        cbVibrate.setTextColor(COLOR_TEXT_SECONDARY);
        cbVibrate.setTextSize(10.5f);
        cbVibrate.setChecked(vibrateEnabled);
        cbVibrate.setOnCheckedChangeListener((btn, checked) -> {
            vibrateEnabled = checked;
            saveBoolPref("inventory_vibrate", checked);
        });
        soundRow.addView(cbVibrate);

        View spacer = new View(ctx);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        soundRow.addView(spacer);

        TextView tvWorkLbl = new TextView(ctx);
        tvWorkLbl.setText(arabic ? "مؤقت (ث):" : "Timer (s):");
        tvWorkLbl.setTextColor(COLOR_TEXT_SECONDARY);
        tvWorkLbl.setTextSize(10.5f);
        tvWorkLbl.setPadding(0, 0, dp(ctx, 4), 0);
        soundRow.addView(tvWorkLbl);

        etWorkTime = new EditText(ctx);
        etWorkTime.setText("0");
        etWorkTime.setInputType(InputType.TYPE_CLASS_NUMBER);
        etWorkTime.setTextColor(COLOR_GOLD_SOFT);
        etWorkTime.setTextSize(11f);
        etWorkTime.setGravity(Gravity.CENTER);
        etWorkTime.setTypeface(Typeface.MONOSPACE);
        etWorkTime.setBackground(createRoundedBg(0xFF0A0F1C, COLOR_BORDER_SUBTLE, 12));
        etWorkTime.setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        etWorkTime.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 28)));
        soundRow.addView(etWorkTime);

        settingsCard.addView(soundRow);
        root.addView(settingsCard);

        updatePowerUi();
        root.addView(spaceV(ctx, gap));

        // 3. أزرار التحكم الأربعة: بدء | مسح | مقارنة السيرفر | التقرير
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        btnStartStop = new Button(ctx);
        btnStartStop.setText(arabic ? "▶ بدء" : "▶ Start");
        btnStartStop.setTextColor(Color.WHITE);
        btnStartStop.setTextSize(11.5f);
        btnStartStop.setTypeface(null, Typeface.BOLD);
        btnStartStop.setBackground(createRoundedBg(0xFF0E7490, 0xFF0E7490, 18));
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, dp(ctx, 38), 1.0f);
        startLp.setMarginEnd(dp(ctx, 4));
        btnStartStop.setLayoutParams(startLp);
        btnStartStop.setOnClickListener(v -> {
            if (isScanning()) stopInventory();
            else startInventory();
        });

        btnClear = new Button(ctx);
        btnClear.setText(arabic ? "مسح" : "Clear");
        btnClear.setTextColor(COLOR_GOLD_SOFT);
        btnClear.setTextSize(11f);
        btnClear.setTypeface(null, Typeface.BOLD);
        btnClear.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_GOLD_PRIMARY, 18));
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(0, dp(ctx, 38), 0.72f);
        clrLp.setMarginEnd(dp(ctx, 4));
        btnClear.setLayoutParams(clrLp);
        btnClear.setOnClickListener(v -> clearScannedTags());

        btnCompareServer = new Button(ctx);
        btnCompareServer.setText(arabic ? "مقارنة السيرفر" : "Compare");
        btnCompareServer.setTextColor(COLOR_BG_DEEP);
        btnCompareServer.setTextSize(10.5f);
        btnCompareServer.setTypeface(null, Typeface.BOLD);
        btnCompareServer.setBackground(createRoundedBg(COLOR_EMERALD_OK, COLOR_EMERALD_OK, 18));
        LinearLayout.LayoutParams cmpLp = new LinearLayout.LayoutParams(0, dp(ctx, 38), 1.15f);
        cmpLp.setMarginEnd(dp(ctx, 4));
        btnCompareServer.setLayoutParams(cmpLp);
        btnCompareServer.setOnClickListener(v -> openServerComparisonDialog(ctx));

        btnReport = new Button(ctx);
        btnReport.setText(arabic ? "📊 التقرير" : "📊 Report");
        btnReport.setTextColor(COLOR_BG_DEEP);
        btnReport.setTextSize(10.5f);
        btnReport.setTypeface(null, Typeface.BOLD);
        btnReport.setBackground(createRoundedBg(COLOR_GOLD_SOFT, COLOR_GOLD_PRIMARY, 18));
        btnReport.setLayoutParams(new LinearLayout.LayoutParams(0, dp(ctx, 38), 0.95f));
        btnReport.setOnClickListener(v -> openProfessionalReportDialog(ctx));

        btnRow.addView(btnStartStop);
        btnRow.addView(btnClear);
        btnRow.addView(btnCompareServer);
        btnRow.addView(btnReport);
        root.addView(btnRow);

        root.addView(spaceV(ctx, gap));

        // 4. شريط الفلترة والبحث (EPC / TID / الكل + حالة الشريحة)
        LinearLayout filterRow = new LinearLayout(ctx);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);

        etSearchFilter = new EditText(ctx);
        etSearchFilter.setHint(arabic ? "بحث EPC / TID / اسم..." : "Search EPC/TID...");
        etSearchFilter.setHintTextColor(COLOR_TEXT_SECONDARY);
        etSearchFilter.setTextColor(COLOR_TEXT_PRIMARY);
        etSearchFilter.setTextSize(10.5f);
        etSearchFilter.setSingleLine(true);
        etSearchFilter.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 14));
        etSearchFilter.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        LinearLayout.LayoutParams srchLp = new LinearLayout.LayoutParams(0, dp(ctx, 32), 1.25f);
        srchLp.setMarginEnd(dp(ctx, 4));
        etSearchFilter.setLayoutParams(srchLp);
        etSearchFilter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentSearchQuery = s != null ? s.toString() : "";
                refreshSnapshotNow();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        spMatchMode = new Spinner(ctx);
        String[] matchOptions = arabic
                ? new String[]{"EPC+TID", "EPC فقط", "TID فقط"}
                : new String[]{"EPC+TID", "EPC Only", "TID Only"};
        ArrayAdapter<String> matchAdapter = createDarkSpinnerAdapter(ctx, matchOptions);
        spMatchMode.setAdapter(matchAdapter);
        spMatchMode.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 14));
        LinearLayout.LayoutParams mmLp = new LinearLayout.LayoutParams(0, dp(ctx, 32), 0.9f);
        mmLp.setMarginEnd(dp(ctx, 4));
        spMatchMode.setLayoutParams(mmLp);
        spMatchMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                currentMatchMode = pos;
                refreshSnapshotNow();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        spStatusFilter = new Spinner(ctx);
        String[] statusOptions = arabic
                ? new String[]{"الكل", "مطابق", "غير مسجل", "ناقص"}
                : new String[]{"All", "Matched", "Unreg", "Missing"};
        ArrayAdapter<String> statusAdapter = createDarkSpinnerAdapter(ctx, statusOptions);
        spStatusFilter.setAdapter(statusAdapter);
        spStatusFilter.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 14));
        spStatusFilter.setLayoutParams(new LinearLayout.LayoutParams(0, dp(ctx, 32), 0.85f));
        spStatusFilter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                currentFilterStatus = pos;
                refreshSnapshotNow();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        filterRow.addView(etSearchFilter);
        filterRow.addView(spMatchMode);
        filterRow.addView(spStatusFilter);
        root.addView(filterRow);

        root.addView(spaceV(ctx, gap));

        // 5. شريط العدادات الموحد (TAG / All / SRV / الزمن / السرعة)
        LinearLayout headerCounters = new LinearLayout(ctx);
        headerCounters.setOrientation(LinearLayout.HORIZONTAL);
        headerCounters.setGravity(Gravity.CENTER_VERTICAL);
        headerCounters.setBackground(createRoundedBg(COLOR_CARD_ELEVATED, COLOR_BORDER_SUBTLE, 16));
        headerCounters.setPadding(dp(ctx, 8), dp(ctx, 5), dp(ctx, 8), dp(ctx, 5));

        tvTagCount = new TextView(ctx);
        tvTagCount.setText("TAG  0");
        tvTagCount.setTextColor(COLOR_CRIMSON_ERR);
        tvTagCount.setTextSize(11.5f);
        tvTagCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.setMarginEnd(dp(ctx, 8));
        tvTagCount.setLayoutParams(tagLp);

        tvAllReadsCount = new TextView(ctx);
        tvAllReadsCount.setText("All: 0");
        tvAllReadsCount.setTextColor(COLOR_GOLD_SOFT);
        tvAllReadsCount.setTextSize(11f);
        tvAllReadsCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        allLp.setMarginEnd(dp(ctx, 8));
        tvAllReadsCount.setLayoutParams(allLp);

        tvServerCount = new TextView(ctx);
        tvServerCount.setText("SRV: 0");
        tvServerCount.setTextColor(COLOR_EMERALD_OK);
        tvServerCount.setTextSize(11f);
        tvServerCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvServerCount.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvElapsedTime = new TextView(ctx);
        tvElapsedTime.setText((arabic ? "الزمن" : "Time") + ": 0.0s");
        tvElapsedTime.setTextColor(COLOR_TEXT_SECONDARY);
        tvElapsedTime.setTextSize(10.5f);
        tvElapsedTime.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams elLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elLp.setMarginEnd(dp(ctx, 6));
        tvElapsedTime.setLayoutParams(elLp);

        tvReadsRate = new TextView(ctx);
        tvReadsRate.setText("⚡ 0/s");
        tvReadsRate.setTextColor(COLOR_CYAN_ACCENT);
        tvReadsRate.setTextSize(10.5f);
        tvReadsRate.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

        headerCounters.addView(tvTagCount);
        headerCounters.addView(tvAllReadsCount);
        headerCounters.addView(tvServerCount);
        headerCounters.addView(tvElapsedTime);
        headerCounters.addView(tvReadsRate);
        root.addView(headerCounters);

        root.addView(spaceV(ctx, dp(ctx, 4)));

        // 6. قائمة الشرائح الكاملة بدون أي تغطية سفلية
        ScrollView scroll = new ScrollView(ctx);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(0, 0, 0, dp(ctx, 16));
        listContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(listContainer);
        root.addView(scroll);

        return root;
    }

    private ArrayAdapter<String> createDarkSpinnerAdapter(Context ctx, String[] items) {
        return new ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, items) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                TextView tv = (TextView) super.getView(position, convertView, parent);
                tv.setTextColor(COLOR_TEXT_PRIMARY);
                tv.setTextSize(10f);
                tv.setGravity(Gravity.CENTER);
                return tv;
            }

            @Override
            public View getDropDownView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                TextView tv = (TextView) super.getDropDownView(position, convertView, parent);
                tv.setBackgroundColor(COLOR_CARD_ELEVATED);
                tv.setTextColor(COLOR_TEXT_PRIMARY);
                tv.setTextSize(11.5f);
                tv.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
                return tv;
            }
        };
    }

    private View buildTagRowView(Context ctx, FastTagRow row, boolean arabic) {
        boolean inServer = row.serverItem != null;
        int borderCol = inServer ? COLOR_EMERALD_OK : COLOR_GOLD_PRIMARY;

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(createRoundedBg(COLOR_CARD_GLASS, borderCol, 16));
        card.setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6));

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(ctx, 4);
        card.setLayoutParams(cardLp);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvEpc = new TextView(ctx);
        tvEpc.setText("EPC: " + row.epc);
        tvEpc.setTextColor(COLOR_TEXT_PRIMARY);
        tvEpc.setTextSize(11f);
        tvEpc.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvEpc.setSingleLine(true);
        infoCol.addView(tvEpc);

        if (!row.tid.isEmpty()) {
            TextView tvTid = new TextView(ctx);
            tvTid.setText("TID: " + row.tid);
            tvTid.setTextColor(COLOR_TEXT_SECONDARY);
            tvTid.setTextSize(10f);
            tvTid.setTypeface(Typeface.MONOSPACE);
            tvTid.setSingleLine(true);
            infoCol.addView(tvTid);
        }

        TextView tvStatusTag = new TextView(ctx);
        if (inServer) {
            ServerCatalogItem s = row.serverItem;
            String label = "✓ " + s.title
                    + (s.karat.isEmpty() ? "" : " • " + s.karat)
                    + (s.grossWeight > 0 ? String.format(Locale.US, " (%.2fg)", s.grossWeight) : "");
            tvStatusTag.setText(label);
            tvStatusTag.setTextColor(COLOR_EMERALD_OK);
        } else {
            tvStatusTag.setText(arabic ? "⚠ غير مسجل في السيرفر" : "⚠ Not on Server");
            tvStatusTag.setTextColor(COLOR_GOLD_SOFT);
        }
        tvStatusTag.setTextSize(10.5f);
        tvStatusTag.setTypeface(null, Typeface.BOLD);
        tvStatusTag.setSingleLine(true);
        infoCol.addView(tvStatusTag);

        TextView tvCount = new TextView(ctx);
        tvCount.setText("x" + row.count);
        tvCount.setTextColor(COLOR_GOLD_SOFT);
        tvCount.setTextSize(12f);
        tvCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvCount.setGravity(Gravity.CENTER);
        tvCount.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 42), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvRssi = new TextView(ctx);
        tvRssi.setText(row.rssi != 0 ? (row.rssi + "dB") : "—");
        tvRssi.setTextColor(COLOR_CYAN_ACCENT);
        tvRssi.setTextSize(11f);
        tvRssi.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvRssi.setGravity(Gravity.END);
        tvRssi.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 48), ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(infoCol);
        card.addView(tvCount);
        card.addView(tvRssi);
        card.setOnClickListener(v -> showTagQuickDialog(ctx, row, arabic));

        return card;
    }

    private View buildMissingServerRowView(Context ctx, ServerCatalogItem missing, boolean arabic) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_CRIMSON_ERR, 16));
        card.setPadding(dp(ctx, 9), dp(ctx, 6), dp(ctx, 9), dp(ctx, 6));

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(ctx, 4);
        card.setLayoutParams(cardLp);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText("❌ " + missing.title
                + (missing.karat.isEmpty() ? "" : " • " + missing.karat)
                + (missing.grossWeight > 0 ? String.format(Locale.US, " (%.2fg)", missing.grossWeight) : ""));
        tvTitle.setTextColor(COLOR_CRIMSON_ERR);
        tvTitle.setTextSize(11f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        card.addView(tvTitle);

        TextView tvIds = new TextView(ctx);
        tvIds.setText("EPC: " + missing.epc + (missing.tid.isEmpty() ? "" : " | TID: " + missing.tid));
        tvIds.setTextColor(COLOR_TEXT_SECONDARY);
        tvIds.setTextSize(10f);
        tvIds.setTypeface(Typeface.MONOSPACE);
        card.addView(tvIds);

        return card;
    }

    private void showTagQuickDialog(Context ctx, FastTagRow row, boolean arabic) {
        String srvState;
        if (row.serverItem != null) {
            ServerCatalogItem s = row.serverItem;
            srvState = (arabic ? "مطابق للسيرفر: " : "Server Match: ") + s.title
                    + (s.karat.isEmpty() ? "" : "\nالعيار: " + s.karat)
                    + (s.grossWeight > 0 ? String.format(Locale.US, "\nالوزن: %.2f g", s.grossWeight) : "")
                    + (s.serialNumber.isEmpty() ? "" : "\nالرقم التسلسلي: " + s.serialNumber);
        } else {
            srvState = arabic ? "غير موجود في قائمة السيرفر" : "Not found on server";
        }

        String msg = "EPC: " + row.epc
                + (row.tid.isEmpty() ? "" : "\nTID: " + row.tid)
                + "\n" + (arabic ? "التكرار: " : "Count: ") + row.count
                + "\nRSSI: " + (row.rssi != 0 ? row.rssi + " dBm" : "—")
                + "\n\n" + srvState;

        new AlertDialog.Builder(ctx)
                .setTitle(row.serverItem != null ? row.serverItem.title : (arabic ? "تفاصيل الشريحة" : "Tag Details"))
                .setMessage(msg)
                .setPositiveButton(arabic ? "إغلاق" : "Close", null)
                .show();
    }

    private Button createMiniPowerBtn(Context ctx, String text, View.OnClickListener listener) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextSize(9.5f);
        b.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 6), dp(ctx, 3), dp(ctx, 6), dp(ctx, 3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(ctx, 4));
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private GradientDrawable createRoundedBg(int fillColor, int strokeColor, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setStroke(2, strokeColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    private View spaceV(Context ctx, int h) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));
        return v;
    }

    private int dp(Context ctx, int value) {
        float density = ctx.getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }

    private int parseRssiSafe(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0;
        try {
            String cleaned = raw.replaceAll("[^0-9.-]", "");
            if (cleaned.isEmpty()) return 0;
            return (int) Math.round(Double.parseDouble(cleaned));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private void loadPreferences(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        soundEnabled = "true".equals(prefs.getString("inventory_sound", "true"));
        vibrateEnabled = "true".equals(prefs.getString("inventory_vibrate", "true"));
        rfPower = 30; // التصفير دائماً على أقصى مدى 30 dBm عند الدخول
        String loc = prefs.getString("inventory_location", "showroom");
        if (loc != null && !loc.trim().isEmpty()) {
            activeLocation = loc.trim();
        }
        try {
            activeBranchId = MiraBranchesManager.getInstance(ctx).getActiveBranchId();
        } catch (Throwable ignored) {
            activeBranchId = 1;
        }
    }

    private void saveBoolPref(String key, boolean val) {
        Context ctx = getContext();
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(key, val ? "true" : "false")
                .apply();
    }

    private void saveIntPref(String key, int val) {
        Context ctx = getContext();
        if (ctx == null) return;
        ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(key, val)
                .apply();
    }

    private void playThrottledScanBeep() {
        long now = System.currentTimeMillis();
        long prev = lastFeedbackMs.get();
        if (now - prev >= 90L && lastFeedbackMs.compareAndSet(prev, now)) {
            playFeedback("scan");
        }
    }

    private void playFeedback(String type) {
        if (soundEnabled && mainActivity != null) {
            try {
                mainActivity.playSound("stop".equals(type) ? 2 : 1);
            } catch (Throwable ignored) {
            }
        }
        if (vibrateEnabled) {
            Context ctx = getContext();
            if (ctx == null) return;
            try {
                Vibrator vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                if (vib != null && vib.hasVibrator()) {
                    long ms = "complete".equals(type) ? 260L : ("scan".equals(type) ? 25L : 110L);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
                    } else {
                        vib.vibrate(ms);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private boolean isArabic() {
        String appLangs = AppCompatDelegate.getApplicationLocales().toLanguageTags();
        if (appLangs != null && appLangs.contains("ar")) {
            return true;
        }
        return "ar".equalsIgnoreCase(Locale.getDefault().getLanguage());
    }

    private void showToastSafe(String msg, int duration) {
        if (!isAdded()) return;
        mainHandler.post(() -> {
            if (isAdded() && getContext() != null) {
                Toast.makeText(getContext(), msg, duration).show();
            }
        });
    }

    private static final class ServerCatalogItem {
        final int internalIndex;
        final int dbId;
        final String title;
        final String category;
        final String karat;
        final String serialNumber;
        final String epc;
        final String tid;
        final double grossWeight;
        final double retailPriceUsd;

        ServerCatalogItem(
                int internalIndex,
                int dbId,
                String title,
                String category,
                String karat,
                String serialNumber,
                String epc,
                String tid,
                double grossWeight,
                double retailPriceUsd
        ) {
            this.internalIndex = internalIndex;
            this.dbId = dbId;
            this.title = title;
            this.category = category;
            this.karat = karat;
            this.serialNumber = serialNumber;
            this.epc = epc;
            this.tid = tid;
            this.grossWeight = grossWeight;
            this.retailPriceUsd = retailPriceUsd;
        }
    }

    private static final class FastTagEntry {
        final String key;
        final String epc;
        String tid;
        int count;
        int rssi;
        ServerCatalogItem serverItem;

        FastTagEntry(String key, String epc, String tid, int count, int rssi, ServerCatalogItem serverItem) {
            this.key = key;
            this.epc = epc;
            this.tid = tid;
            this.count = count;
            this.rssi = rssi;
            this.serverItem = serverItem;
        }
    }

    private static final class FastTagRow {
        final String key;
        final String epc;
        final String tid;
        final int count;
        final int rssi;
        final ServerCatalogItem serverItem;

        FastTagRow(String key, String epc, String tid, int count, int rssi, ServerCatalogItem serverItem) {
            this.key = key;
            this.epc = epc;
            this.tid = tid;
            this.count = count;
            this.rssi = rssi;
            this.serverItem = serverItem;
        }
    }

    private static final class ComparisonSnapshot {
        int serverTotal = 0;
        int scannedUniqueTotal = 0;
        long totalReadsCount = 0L;
        double serverTotalWeight = 0.0;
        double matchedTotalWeight = 0.0;
        double missingTotalWeight = 0.0;
        double matchedTotalValueUsd = 0.0;
        final List<FastTagRow> matchedRows = new ArrayList<>();
        final List<ServerCatalogItem> missingServerItems = new ArrayList<>();
        final List<FastTagRow> extraRows = new ArrayList<>();
    }
}
