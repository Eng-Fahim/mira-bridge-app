package com.example.uhf.fragment;

import android.app.AlertDialog;
import android.content.Context;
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
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
import java.util.ArrayList;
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

    private static final String TAG = "MiraInventoryFastCmp";
    private static final int STATE_IDLE = 0;
    private static final int STATE_SCANNING = 1;
    private static final long UI_REFRESH_MS = 140L;
    private static final String PREFS_NAME = "MIRA_BRIDGE_SETTINGS";

    // لوحة ألوان MIRA الداكنة
    private static final int COLOR_BG_DEEP = 0xFF070B14;
    private static final int COLOR_CARD_GLASS = 0xFF101827;
    private static final int COLOR_CARD_ELEVATED = 0xFF172236;
    private static final int COLOR_BORDER_SUBTLE = 0xFF24324D;
    private static final int COLOR_GOLD_PRIMARY = 0xFFF59E0B;
    private static final int COLOR_GOLD_SOFT = 0xFFFBBF24;
    private static final int COLOR_CYAN_ACCENT = 0xFF38BDF8;
    private static final int COLOR_EMERALD_OK = 0xFF22C55E;
    private static final int COLOR_CRIMSON_ERR = 0xFFEF4444;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF8FAFC;
    private static final int COLOR_TEXT_SECONDARY = 0xFF94A3B8;

    private final Object stateLock = new Object();
    private final AtomicInteger scanState = new AtomicInteger(STATE_IDLE);
    private final AtomicBoolean snapshotDirty = new AtomicBoolean(false);
    private final AtomicLong totalReads = new AtomicLong(0L);
    private final AtomicLong lastFeedbackMs = new AtomicLong(0L);

    private final ConcurrentHashMap<String, FastTagEntry> tagIndexMap = new ConcurrentHashMap<>();
    private final List<String> orderedTagKeys = new ArrayList<>();
    private final ConcurrentHashMap<String, String> serverItemsMap = new ConcurrentHashMap<>();

    private volatile long startTimeMs = 0L;
    private volatile long workTimeLimitSec = 0L;
    private volatile boolean singleMode = false;
    private volatile int rfPower = 30;
    private volatile boolean soundEnabled = true;
    private volatile boolean vibrateEnabled = true;
    private volatile boolean serverSyncInProgress = false;
    private volatile String activeLocation = "Main Showroom";
    private volatile int activeBranchId = 1;
    private volatile String lastServerSyncSource = "Cache";

    private MiraApiClient apiClient;
    private MiraLocalItemCache localCache;
    private UHFMainActivity mainActivity;
    private boolean listenerRegistered = false;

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
    private RadioButton rbAuto;
    private RadioButton rbSingle;
    private EditText etWorkTime;
    private CheckBox cbSound;
    private CheckBox cbVibrate;
    private Button btnStartStop;
    private Button btnClear;
    private Button btnCompareServer;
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
        loadServerCatalogFromApiAndCache(false);

        View root = buildProgrammaticUi(ctx);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        root.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getRepeatCount() == 0
                    && isTriggerKey(keyCode)) {
                onHardwareTrigger();
                return true;
            }
            return false;
        });

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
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
        syncPowerFromHardware();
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
    }

    public boolean isScanning() {
        return scanState.get() == STATE_SCANNING;
    }

    public void onHardwareTrigger() {
        if (isScanning()) {
            stopInventory();
        } else {
            startInventory();
        }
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

        singleMode = (rbSingle != null && rbSingle.isChecked());
        workTimeLimitSec = parseWorkTimeInput();
        startTimeMs = System.currentTimeMillis();

        updateScanUiState(true);
        playFeedback("start");
        startRefreshLoop();

        boolean startedViaActivity = false;
        if (mainActivity != null) {
            try {
                if (singleMode) {
                    mainActivity.startUHFScan();
                    startedViaActivity = true;
                } else {
                    startedViaActivity = invokeActivityInventoryStart(mainActivity);
                }
            } catch (Throwable t) {
                Log.w(TAG, "Activity scan fallback: " + t.getMessage());
                startedViaActivity = false;
            }
        }

        if (!startedViaActivity) {
            startDirectHardwarePolling();
        }
    }

    private boolean invokeActivityInventoryStart(UHFMainActivity act) {
        try {
            Method m = act.getClass().getMethod("startInventoryUHFScan");
            Object res = m.invoke(act);
            if (res instanceof Boolean) {
                if ((Boolean) res) {
                    return true;
                }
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
            return;
        }
        synchronized (stateLock) {
            tagIndexMap.clear();
            orderedTagKeys.clear();
        }
        totalReads.set(0L);

        mainHandler.post(() -> {
            if (tvTagCount != null) tvTagCount.setText("TAG  0");
            if (tvAllReadsCount != null) tvAllReadsCount.setText("All: 0");
            if (tvElapsedTime != null) {
                tvElapsedTime.setText((isArabic() ? "الزمن" : "Time") + ": 0.0s");
            }
            if (tvReadsRate != null) tvReadsRate.setText("⚡ 0/s");
            if (listContainer != null) listContainer.removeAllViews();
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

        totalReads.incrementAndGet();
        final String finalKey = cleanEpc.isEmpty() ? cleanTid : cleanEpc;
        String foundTitle = serverItemsMap.get(cleanEpc);
        if (foundTitle == null && !cleanTid.isEmpty()) {
            foundTitle = serverItemsMap.get(cleanTid);
        }
        final String finalKnown = foundTitle;

        synchronized (stateLock) {
            FastTagEntry existing = tagIndexMap.get(finalKey);
            if (existing != null) {
                existing.count++;
                if (rssiVal != 0) existing.rssi = rssiVal;
                if (!cleanTid.isEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid;
                if (finalKnown != null && existing.knownTitle == null) existing.knownTitle = finalKnown;
            } else {
                FastTagEntry entry = new FastTagEntry(
                        finalKey,
                        cleanEpc.isEmpty() ? finalKey : cleanEpc,
                        cleanTid,
                        1,
                        rssiVal,
                        finalKnown
                );
                tagIndexMap.put(finalKey, entry);
                orderedTagKeys.add(finalKey);
            }
        }

        snapshotDirty.set(true);
        playThrottledScanBeep();

        if (singleMode) {
            mainHandler.post(() -> {
                if (isScanning()) {
                    stopInventory();
                }
            });
        }
    }

    // ═══════════════════════════════════════════════════════
    //  جلب قائمة السيرفر عبر MiraApiClient ومقارنة النتائج
    // ═══════════════════════════════════════════════════════

    private void loadServerCatalogFromApiAndCache(boolean forceRemoteRefresh) {
        if (serverSyncInProgress) return;
        serverSyncInProgress = true;

        Thread t = new Thread(() -> {
            int remoteAdded = 0;
            String sourceUsed = lastServerSyncSource;

            try {
                if (apiClient != null) {
                    MiraApiClient.ApiResponse resp = apiClient.getInventoryExpectedCatalog(
                            activeBranchId, activeLocation
                    );
                    if (resp == null || !resp.isSuccess || resp.data == null) {
                        resp = apiClient.getBranchItemsListWithLongTimeout(activeBranchId);
                    }

                    if (resp != null && resp.isSuccess && resp.data != null) {
                        JSONArray arr = extractCatalogArray(resp.data);
                        if (arr != null && arr.length() > 0) {
                            remoteAdded = indexCatalogJsonArray(arr);
                            if (remoteAdded > 0) {
                                sourceUsed = "API (" + activeBranchId + ")";
                            }
                        }
                    }
                }

                if (remoteAdded == 0 && localCache != null) {
                    List<JSONObject> cached = localCache.getAllItems(0);
                    if (cached != null && !cached.isEmpty()) {
                        for (JSONObject obj : cached) {
                            if (indexSingleCatalogObject(obj)) {
                                remoteAdded++;
                            }
                        }
                        if (remoteAdded > 0) {
                            sourceUsed = "Local Cache";
                        }
                    }
                }

                // تحديث أسماء الشرائح الممسوحة مسبقاً إن وُجدت مطابقة جديدة
                synchronized (stateLock) {
                    for (String k : orderedTagKeys) {
                        FastTagEntry e = tagIndexMap.get(k);
                        if (e != null && e.knownTitle == null) {
                            String match = serverItemsMap.get(e.epc);
                            if (match == null && !e.tid.isEmpty()) {
                                match = serverItemsMap.get(e.tid);
                            }
                            if (match != null) {
                                e.knownTitle = match;
                            }
                        }
                    }
                }
            } catch (Throwable ex) {
                Log.w(TAG, "Catalog load warning: " + ex.getMessage());
            } finally {
                lastServerSyncSource = sourceUsed;
                serverSyncInProgress = false;
                final int finalCount = remoteAdded;
                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    if (tvServerCount != null) {
                        tvServerCount.setText("SRV: " + serverItemsMap.size());
                    }
                    refreshSnapshotNow();
                    if (forceRemoteRefresh) {
                        showToastSafe(
                                isArabic()
                                        ? "تم تحديث بيانات السيرفر (" + serverItemsMap.size() + " عنصر)"
                                        : "Server catalog updated (" + serverItemsMap.size() + " items)",
                                Toast.LENGTH_SHORT
                        );
                    } else if (finalCount == 0 && BuildConfigDebugSafe()) {
                        Log.d(TAG, "No server catalog items indexed yet");
                    }
                });
            }
        }, "MiraFast-ApiCatalog");
        t.setDaemon(true);
        t.start();
    }

    private boolean BuildConfigDebugSafe() {
        try {
            Class<?> bc = Class.forName("com.example.uhf.BuildConfig");
            return bc.getField("DEBUG").getBoolean(null);
        } catch (Throwable ignored) {
            return false;
        }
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

    private int indexCatalogJsonArray(JSONArray arr) {
        int added = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (indexSingleCatalogObject(obj)) {
                added++;
            }
        }
        return added;
    }

    private boolean indexSingleCatalogObject(JSONObject obj) {
        if (obj == null) return false;
        String title = firstNonEmpty(obj,
                "item_title", "title", "name", "product_name", "description", "sku");
        String epc = firstNonEmpty(obj,
                "rfid_epc", "epc", "tag_epc", "epc_code", "barcode", "serial_no")
                .toUpperCase(Locale.US);
        String tid = firstNonEmpty(obj,
                "tag_tid", "tid", "tid_code")
                .toUpperCase(Locale.US);

        String karat = firstNonEmpty(obj, "karat", "purity_code", "purity");
        String displayLabel = title.isEmpty() ? epc : title;
        if (!karat.isEmpty() && !displayLabel.contains(karat)) {
            displayLabel = displayLabel + " • " + karat;
        }

        boolean indexed = false;
        if (!epc.isEmpty()) {
            serverItemsMap.put(epc, displayLabel.isEmpty() ? epc : displayLabel);
            indexed = true;
        }
        if (!tid.isEmpty()) {
            serverItemsMap.put(tid, displayLabel.isEmpty() ? tid : displayLabel);
            indexed = true;
        }
        return indexed;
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

    private void openServerComparisonDialog(Context ctx) {
        if (isScanning()) {
            stopInventory();
        }

        final Set<String> scannedSet = new HashSet<>();
        final Map<String, FastTagRow> scannedMap = new LinkedHashMap<>();
        synchronized (stateLock) {
            for (int i = orderedTagKeys.size() - 1; i >= 0; i--) {
                String k = orderedTagKeys.get(i);
                FastTagEntry e = tagIndexMap.get(k);
                if (e != null) {
                    scannedSet.add(e.key);
                    if (!e.epc.isEmpty()) scannedSet.add(e.epc);
                    if (!e.tid.isEmpty()) scannedSet.add(e.tid);
                    scannedMap.put(e.key, new FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, e.knownTitle));
                }
            }
        }

        final Set<String> serverKeys = new HashSet<>(serverItemsMap.keySet());
        final List<String> matchedList = new ArrayList<>();
        final List<String> extraList = new ArrayList<>();
        final List<String> missingList = new ArrayList<>();

        for (FastTagRow row : scannedMap.values()) {
            String srvTitle = serverItemsMap.get(row.epc);
            if (srvTitle == null && !row.tid.isEmpty()) {
                srvTitle = serverItemsMap.get(row.tid);
            }
            if (srvTitle != null) {
                matchedList.add("• " + row.key + " — " + srvTitle);
            } else {
                extraList.add("• " + row.key + (row.rssi != 0 ? " (" + row.rssi + " dBm)" : ""));
            }
        }

        for (Map.Entry<String, String> entry : serverItemsMap.entrySet()) {
            String sKey = entry.getKey();
            if (!scannedSet.contains(sKey)) {
                missingList.add("• " + sKey + " — " + entry.getValue());
            }
        }

        boolean arabic = isArabic();
        StringBuilder sb = new StringBuilder();
        sb.append(arabic ? "المصدر: " : "Source: ").append(lastServerSyncSource).append("\n");
        sb.append(arabic ? "الفرع: " : "Branch: ").append(activeBranchId)
          .append(" | ").append(activeLocation).append("\n");
        sb.append(arabic ? "إجمالي المسح الفريد: " : "Scanned Unique: ").append(scannedMap.size()).append("\n");
        sb.append(arabic ? "عناصر السيرفر المفهرسة: " : "Server Keys: ").append(serverKeys.size()).append("\n");
        sb.append("──────────────────────────\n");
        sb.append(arabic ? "✅ مطابق للسيرفر: " : "✅ Matched: ").append(matchedList.size()).append("\n");
        sb.append(arabic ? "⚠️ غير مسجل في السيرفر (زائد): " : "⚠️ Extra / Unknown: ").append(extraList.size()).append("\n");
        sb.append(arabic ? "❌ موجود في السيرفر ولم يُمسح (ناقص): " : "❌ Missing on Scan: ").append(missingList.size()).append("\n\n");

        if (!extraList.isEmpty()) {
            sb.append(arabic ? "[غير مسجل في السيرفر]\n" : "[Unregistered on Server]\n");
            for (int i = 0; i < Math.min(extraList.size(), 15); i++) {
                sb.append(extraList.get(i)).append("\n");
            }
            if (extraList.size() > 15) sb.append("... +").append(extraList.size() - 15).append("\n");
            sb.append("\n");
        }

        if (!missingList.isEmpty()) {
            sb.append(arabic ? "[ناقص / لم يُمسح]\n" : "[Missing on Scan]\n");
            for (int i = 0; i < Math.min(missingList.size(), 15); i++) {
                sb.append(missingList.get(i)).append("\n");
            }
            if (missingList.size() > 15) sb.append("... +").append(missingList.size() - 15).append("\n");
        }

        new AlertDialog.Builder(ctx)
                .setTitle(arabic ? "نتيجة مقارنة الجرد مع السيرفر" : "Server Inventory Comparison")
                .setMessage(sb.toString().trim())
                .setNeutralButton(arabic ? "تحديث من السيرفر" : "Refresh Server",
                        (d, w) -> loadServerCatalogFromApiAndCache(true))
                .setPositiveButton(arabic ? "إغلاق" : "Close", null)
                .show();
    }

    // ═══════════════════════════════════════════════════════
    //  تحديث اللقطة والمؤقت الزمني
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
        final List<FastTagRow> copy;
        final int uniqueCount;
        final long allCount = totalReads.get();

        synchronized (stateLock) {
            uniqueCount = orderedTagKeys.size();
            copy = new ArrayList<>(uniqueCount);
            for (int i = orderedTagKeys.size() - 1; i >= 0; i--) {
                String k = orderedTagKeys.get(i);
                FastTagEntry e = tagIndexMap.get(k);
                if (e != null) {
                    copy.add(new FastTagRow(e.key, e.epc, e.tid, e.count, e.rssi, e.knownTitle));
                }
            }
        }

        mainHandler.post(() -> {
            if (!isAdded() || listContainer == null) {
                return;
            }
            if (tvTagCount != null) tvTagCount.setText("TAG  " + uniqueCount);
            if (tvAllReadsCount != null) tvAllReadsCount.setText("All: " + allCount);
            if (tvServerCount != null) tvServerCount.setText("SRV: " + serverItemsMap.size());

            listContainer.removeAllViews();
            Context ctx = getContext();
            if (ctx == null) return;
            boolean arabic = isArabic();

            for (FastTagRow row : copy) {
                listContainer.addView(buildTagRowView(ctx, row, arabic));
            }
        });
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
                    btnStartStop.setText(arabic ? "⏹ إيقاف (Stop)" : "⏹ Stop");
                    btnStartStop.setBackground(createRoundedBg(COLOR_CRIMSON_ERR, COLOR_CRIMSON_ERR, 20));
                } else {
                    btnStartStop.setText(arabic ? "▶ بدء (Start)" : "▶ Start");
                    btnStartStop.setBackground(createRoundedBg(0xFF0E7490, 0xFF0E7490, 20));
                }
            }
            if (btnClear != null) btnClear.setEnabled(!scanning);
            if (btnCompareServer != null) btnCompareServer.setEnabled(!scanning);
            if (etWorkTime != null) etWorkTime.setEnabled(!scanning);
            if (rbAuto != null) rbAuto.setEnabled(!scanning);
            if (rbSingle != null) rbSingle.setEnabled(!scanning);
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
    //  جسر قارئ Chainway C72 والتحكم في المدى/القوة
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

    private void syncPowerFromHardware() {
        if (uhfReaderInstance == null || mGetPower == null) return;
        try {
            Object res = mGetPower.invoke(uhfReaderInstance);
            if (res instanceof Integer) {
                int p = (Integer) res;
                if (p >= 5 && p <= 30) {
                    rfPower = p;
                    updatePowerUi();
                }
            }
        } catch (Throwable ignored) {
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
        }, "MiraFast-Power");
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
                        Thread.sleep(6L);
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
        }, "MiraFast-Poller");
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
    //  الواجهة الموحدة: المسح السريع + الإعدادات + المقارنة
    // ═══════════════════════════════════════════════════════

    private View buildProgrammaticUi(Context ctx) {
        final boolean arabic = isArabic();
        final int pad = dp(ctx, 10);
        final int gap = dp(ctx, 6);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG_DEEP);
        root.setPadding(pad, dp(ctx, 8), pad, dp(ctx, 8));
        if (arabic) {
            root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        }

        // 1. شريط العنوان وقوة الإرسال السريعة (10 / 20 / 30 dBm)
        LinearLayout topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 24));
        topBar.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));

        statusDot = new View(ctx);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(ctx, 9), dp(ctx, 9));
        dotLp.setMarginEnd(dp(ctx, 7));
        statusDot.setLayoutParams(dotLp);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(COLOR_GOLD_SOFT);
        statusDot.setBackground(dotBg);
        topBar.addView(statusDot);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(arabic ? "الجرد السريع • MIRA UHF" : "Fast Scan • MIRA UHF");
        tvTitle.setTextColor(COLOR_TEXT_PRIMARY);
        tvTitle.setTextSize(13f);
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

        // 2. شريط التحكم الدقيق بمسافة القراءة (Power 5..30 dBm) + الوضع والمؤقت والصوت/الاهتزاز
        LinearLayout settingsCard = new LinearLayout(ctx);
        settingsCard.setOrientation(LinearLayout.VERTICAL);
        settingsCard.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 24));
        settingsCard.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));

        LinearLayout rangeRow = new LinearLayout(ctx);
        rangeRow.setOrientation(LinearLayout.HORIZONTAL);
        rangeRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvRangeLbl = new TextView(ctx);
        tvRangeLbl.setText(arabic ? "مدى القراءة:" : "Range Power:");
        tvRangeLbl.setTextColor(COLOR_TEXT_SECONDARY);
        tvRangeLbl.setTextSize(11f);
        tvRangeLbl.setTypeface(null, Typeface.BOLD);
        rangeRow.addView(tvRangeLbl);

        seekPower = new SeekBar(ctx);
        seekPower.setMax(25);
        seekPower.setProgress(Math.max(0, Math.min(25, rfPower - 5)));
        LinearLayout.LayoutParams seekLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        seekLp.setMarginStart(dp(ctx, 6));
        seekLp.setMarginEnd(dp(ctx, 6));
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
        tvPowerValue.setTextSize(11.5f);
        tvPowerValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        rangeRow.addView(tvPowerValue);
        settingsCard.addView(rangeRow);

        root.addView(spaceV(ctx, dp(ctx, 4)));

        LinearLayout modeSoundRow = new LinearLayout(ctx);
        modeSoundRow.setOrientation(LinearLayout.HORIZONTAL);
        modeSoundRow.setGravity(Gravity.CENTER_VERTICAL);

        RadioGroup rgMode = new RadioGroup(ctx);
        rgMode.setOrientation(RadioGroup.HORIZONTAL);
        rgMode.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rbAuto = new RadioButton(ctx);
        rbAuto.setText("Auto");
        rbAuto.setTextColor(COLOR_TEXT_PRIMARY);
        rbAuto.setTextSize(11f);
        rbAuto.setChecked(!singleMode);

        rbSingle = new RadioButton(ctx);
        rbSingle.setText("Single");
        rbSingle.setTextColor(COLOR_TEXT_PRIMARY);
        rbSingle.setTextSize(11f);
        rbSingle.setChecked(singleMode);

        rgMode.addView(rbAuto);
        rgMode.addView(rbSingle);
        modeSoundRow.addView(rgMode);

        cbSound = new CheckBox(ctx);
        cbSound.setText(arabic ? "صوت" : "Sound");
        cbSound.setTextColor(COLOR_TEXT_SECONDARY);
        cbSound.setTextSize(11f);
        cbSound.setChecked(soundEnabled);
        cbSound.setOnCheckedChangeListener((btn, checked) -> {
            soundEnabled = checked;
            saveBoolPref("inventory_sound", checked);
        });
        modeSoundRow.addView(cbSound);

        cbVibrate = new CheckBox(ctx);
        cbVibrate.setText(arabic ? "اهتزاز" : "Vib");
        cbVibrate.setTextColor(COLOR_TEXT_SECONDARY);
        cbVibrate.setTextSize(11f);
        cbVibrate.setChecked(vibrateEnabled);
        cbVibrate.setOnCheckedChangeListener((btn, checked) -> {
            vibrateEnabled = checked;
            saveBoolPref("inventory_vibrate", checked);
        });
        modeSoundRow.addView(cbVibrate);

        TextView tvWorkLbl = new TextView(ctx);
        tvWorkLbl.setText(arabic ? "ث:" : "Sec:");
        tvWorkLbl.setTextColor(COLOR_TEXT_SECONDARY);
        tvWorkLbl.setTextSize(11f);
        LinearLayout.LayoutParams wLblLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wLblLp.setMarginStart(dp(ctx, 4));
        wLblLp.setMarginEnd(dp(ctx, 3));
        tvWorkLbl.setLayoutParams(wLblLp);
        modeSoundRow.addView(tvWorkLbl);

        etWorkTime = new EditText(ctx);
        etWorkTime.setText("0");
        etWorkTime.setInputType(InputType.TYPE_CLASS_NUMBER);
        etWorkTime.setTextColor(COLOR_GOLD_SOFT);
        etWorkTime.setTextSize(11.5f);
        etWorkTime.setGravity(Gravity.CENTER);
        etWorkTime.setTypeface(Typeface.MONOSPACE);
        etWorkTime.setBackground(createRoundedBg(0xFF0A0F1C, COLOR_BORDER_SUBTLE, 14));
        etWorkTime.setPadding(dp(ctx, 4), dp(ctx, 2), dp(ctx, 4), dp(ctx, 2));
        etWorkTime.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 46), dp(ctx, 32)));
        modeSoundRow.addView(etWorkTime);

        settingsCard.addView(modeSoundRow);
        root.addView(settingsCard);

        updatePowerUi();
        root.addView(spaceV(ctx, gap));

        // 3. أزرار Start / Stop + Clear + مقارنة السيرفر
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        btnStartStop = new Button(ctx);
        btnStartStop.setText(arabic ? "▶ بدء (Start)" : "▶ Start");
        btnStartStop.setTextColor(Color.WHITE);
        btnStartStop.setTextSize(12.5f);
        btnStartStop.setTypeface(null, Typeface.BOLD);
        btnStartStop.setBackground(createRoundedBg(0xFF0E7490, 0xFF0E7490, 20));
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, dp(ctx, 40), 1.3f);
        startLp.setMarginEnd(dp(ctx, 6));
        btnStartStop.setLayoutParams(startLp);
        btnStartStop.setOnClickListener(v -> {
            if (isScanning()) stopInventory();
            else startInventory();
        });

        btnClear = new Button(ctx);
        btnClear.setText(arabic ? "مسح" : "Clear");
        btnClear.setTextColor(COLOR_GOLD_SOFT);
        btnClear.setTextSize(12f);
        btnClear.setTypeface(null, Typeface.BOLD);
        btnClear.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_GOLD_PRIMARY, 20));
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(0, dp(ctx, 40), 0.75f);
        clrLp.setMarginEnd(dp(ctx, 6));
        btnClear.setLayoutParams(clrLp);
        btnClear.setOnClickListener(v -> clearScannedTags());

        btnCompareServer = new Button(ctx);
        btnCompareServer.setText(arabic ? "مقارنة السيرفر" : "Compare Server");
        btnCompareServer.setTextColor(COLOR_BG_DEEP);
        btnCompareServer.setTextSize(11.5f);
        btnCompareServer.setTypeface(null, Typeface.BOLD);
        btnCompareServer.setBackground(createRoundedBg(COLOR_EMERALD_OK, COLOR_EMERALD_OK, 20));
        btnCompareServer.setLayoutParams(new LinearLayout.LayoutParams(0, dp(ctx, 40), 1.15f));
        btnCompareServer.setOnClickListener(v -> openServerComparisonDialog(ctx));

        btnRow.addView(btnStartStop);
        btnRow.addView(btnClear);
        btnRow.addView(btnCompareServer);
        root.addView(btnRow);

        root.addView(spaceV(ctx, gap));

        // 4. شريط الزمن والسرعة
        LinearLayout timeRow = new LinearLayout(ctx);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        timeRow.setPadding(dp(ctx, 4), 0, dp(ctx, 4), 0);

        tvElapsedTime = new TextView(ctx);
        tvElapsedTime.setText((arabic ? "الزمن" : "Time") + ": 0.0s");
        tvElapsedTime.setTextColor(COLOR_TEXT_SECONDARY);
        tvElapsedTime.setTextSize(11.5f);
        tvElapsedTime.setTypeface(Typeface.MONOSPACE);
        tvElapsedTime.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvReadsRate = new TextView(ctx);
        tvReadsRate.setText("⚡ 0/s");
        tvReadsRate.setTextColor(COLOR_CYAN_ACCENT);
        tvReadsRate.setTextSize(11.5f);
        tvReadsRate.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

        timeRow.addView(tvElapsedTime);
        timeRow.addView(tvReadsRate);
        root.addView(timeRow);

        root.addView(spaceV(ctx, gap));

        // 5. شريط العدادات الرئيسي (TAG / All / SRV / Count / RSSI)
        LinearLayout headerCounters = new LinearLayout(ctx);
        headerCounters.setOrientation(LinearLayout.HORIZONTAL);
        headerCounters.setGravity(Gravity.CENTER_VERTICAL);
        headerCounters.setBackground(createRoundedBg(COLOR_CARD_ELEVATED, COLOR_BORDER_SUBTLE, 20));
        headerCounters.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));

        tvTagCount = new TextView(ctx);
        tvTagCount.setText("TAG  0");
        tvTagCount.setTextColor(COLOR_CRIMSON_ERR);
        tvTagCount.setTextSize(12.5f);
        tvTagCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.setMarginEnd(dp(ctx, 10));
        tvTagCount.setLayoutParams(tagLp);

        tvAllReadsCount = new TextView(ctx);
        tvAllReadsCount.setText("All: 0");
        tvAllReadsCount.setTextColor(COLOR_CRIMSON_ERR);
        tvAllReadsCount.setTextSize(12.5f);
        tvAllReadsCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        allLp.setMarginEnd(dp(ctx, 10));
        tvAllReadsCount.setLayoutParams(allLp);

        tvServerCount = new TextView(ctx);
        tvServerCount.setText("SRV: " + serverItemsMap.size());
        tvServerCount.setTextColor(COLOR_EMERALD_OK);
        tvServerCount.setTextSize(11.5f);
        tvServerCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvServerCount.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvCountHdr = new TextView(ctx);
        tvCountHdr.setText(arabic ? "تكرار" : "Count");
        tvCountHdr.setTextColor(COLOR_TEXT_PRIMARY);
        tvCountHdr.setTextSize(11f);
        tvCountHdr.setTypeface(null, Typeface.BOLD);
        tvCountHdr.setGravity(Gravity.CENTER);
        tvCountHdr.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 48), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvRssiHdr = new TextView(ctx);
        tvRssiHdr.setText("RSSI");
        tvRssiHdr.setTextColor(COLOR_TEXT_PRIMARY);
        tvRssiHdr.setTextSize(11f);
        tvRssiHdr.setTypeface(null, Typeface.BOLD);
        tvRssiHdr.setGravity(Gravity.END);
        tvRssiHdr.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 56), ViewGroup.LayoutParams.WRAP_CONTENT));

        headerCounters.addView(tvTagCount);
        headerCounters.addView(tvAllReadsCount);
        headerCounters.addView(tvServerCount);
        headerCounters.addView(tvCountHdr);
        headerCounters.addView(tvRssiHdr);
        root.addView(headerCounters);

        root.addView(spaceV(ctx, dp(ctx, 4)));

        // 6. قائمة الشرائح المقروءة لحظياً
        ScrollView scroll = new ScrollView(ctx);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(listContainer);
        root.addView(scroll);

        return root;
    }

    private View buildTagRowView(Context ctx, FastTagRow row, boolean arabic) {
        boolean inServer = row.knownTitle != null;
        int borderCol = inServer ? COLOR_EMERALD_OK : COLOR_GOLD_PRIMARY;

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(createRoundedBg(COLOR_CARD_GLASS, borderCol, 20));
        card.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(ctx, 4);
        card.setLayoutParams(cardLp);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        infoCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvEpc = new TextView(ctx);
        tvEpc.setText("EPC:" + row.epc);
        tvEpc.setTextColor(COLOR_TEXT_PRIMARY);
        tvEpc.setTextSize(11.5f);
        tvEpc.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvEpc.setSingleLine(true);
        infoCol.addView(tvEpc);

        if (!row.tid.isEmpty()) {
            TextView tvTid = new TextView(ctx);
            tvTid.setText("TID:" + row.tid);
            tvTid.setTextColor(COLOR_TEXT_SECONDARY);
            tvTid.setTextSize(10.5f);
            tvTid.setTypeface(Typeface.MONOSPACE);
            tvTid.setSingleLine(true);
            infoCol.addView(tvTid);
        }

        TextView tvStatusTag = new TextView(ctx);
        if (inServer) {
            tvStatusTag.setText("✓ " + row.knownTitle);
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
        tvCount.setText(String.valueOf(row.count));
        tvCount.setTextColor(COLOR_GOLD_SOFT);
        tvCount.setTextSize(13f);
        tvCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvCount.setGravity(Gravity.CENTER);
        tvCount.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 48), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvRssi = new TextView(ctx);
        tvRssi.setText(row.rssi != 0 ? String.valueOf(row.rssi) : "—");
        tvRssi.setTextColor(COLOR_CYAN_ACCENT);
        tvRssi.setTextSize(12f);
        tvRssi.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvRssi.setGravity(Gravity.END);
        tvRssi.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 56), ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(infoCol);
        card.addView(tvCount);
        card.addView(tvRssi);
        card.setOnClickListener(v -> showTagQuickDialog(ctx, row, arabic));

        return card;
    }

    private void showTagQuickDialog(Context ctx, FastTagRow row, boolean arabic) {
        String srvState = row.knownTitle != null
                ? (arabic ? "مطابق للسيرفر: " : "Server Match: ") + row.knownTitle
                : (arabic ? "غير موجود في قائمة السيرفر" : "Not found on server");

        String msg = "EPC: " + row.epc
                + (row.tid.isEmpty() ? "" : "\nTID: " + row.tid)
                + "\n" + (arabic ? "التكرار: " : "Count: ") + row.count
                + "\nRSSI: " + (row.rssi != 0 ? row.rssi + " dBm" : "—")
                + "\n" + srvState;

        new AlertDialog.Builder(ctx)
                .setTitle(row.knownTitle != null ? row.knownTitle : (arabic ? "تفاصيل الشريحة" : "Tag Details"))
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

    private boolean isTriggerKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_F9
                || keyCode == KeyEvent.KEYCODE_F4
                || keyCode == KeyEvent.KEYCODE_BUTTON_R1
                || keyCode == KeyEvent.KEYCODE_CAMERA
                || keyCode == 139
                || keyCode == 280
                || keyCode == 293
                || keyCode == 294;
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
        rfPower = prefs.getInt("inventory_power", 30);
        if (rfPower < 5 || rfPower > 30) rfPower = 30;

        String loc = prefs.getString("inventory_location", "Main Showroom");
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
                    long ms = "scan".equals(type) ? 25L : 110L;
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

    private static final class FastTagEntry {
        final String key;
        final String epc;
        String tid;
        int count;
        int rssi;
        String knownTitle;

        FastTagEntry(String key, String epc, String tid, int count, int rssi, String knownTitle) {
            this.key = key;
            this.epc = epc;
            this.tid = tid;
            this.count = count;
            this.rssi = rssi;
            this.knownTitle = knownTitle;
        }
    }

    private static final class FastTagRow {
        final String key;
        final String epc;
        final String tid;
        final int count;
        final int rssi;
        final String knownTitle;

        FastTagRow(String key, String epc, String tid, int count, int rssi, String knownTitle) {
            this.key = key;
            this.epc = epc;
            this.tid = tid;
            this.count = count;
            this.rssi = rssi;
            this.knownTitle = knownTitle;
        }
    }
}
