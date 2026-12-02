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
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.uhf.R;
import com.example.uhf.activity.UHFMainActivity;
import com.example.uhf.manager.MiraLocalItemCache;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class MiraInventoryFragment extends Fragment {

    private static final String TAG = "MiraInventoryFrag";
    private static final int STATE_IDLE = 0;
    private static final int STATE_SCANNING = 1;
    private static final long UI_REFRESH_MS = 140L;

    private final Object stateLock = new Object();
    private final AtomicInteger scanState = new AtomicInteger(STATE_IDLE);
    private final AtomicBoolean snapshotDirty = new AtomicBoolean(false);
    private final AtomicLong totalReads = new AtomicLong(0L);
    private final AtomicLong lastFeedbackMs = new AtomicLong(0L);

    private final ConcurrentHashMap<String, InventoryTagEntry> tagIndexMap = new ConcurrentHashMap<>();
    private final List<String> orderedTagKeys = new ArrayList<>();
    private final ConcurrentHashMap<String, String> knownCatalogMap = new ConcurrentHashMap<>();

    private volatile int expectedCount = 1270;
    private volatile long startTimeMs = 0L;
    private volatile boolean soundEnabled = true;
    private volatile boolean vibrateEnabled = true;

    private MiraLocalItemCache localCache;
    private UHFMainActivity mainActivity;
    private boolean listenerRegistered = false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable refreshRunnable;

    private volatile boolean directHardwarePolling = false;
    private Thread directHardwareThread;
    private Object uhfReaderInstance;
    private Method mStartInventoryTag;
    private Method mStopInventory;
    private Method mReadTagFromBuffer;
    private Method mTagGetEpc;
    private Method mTagGetTid;
    private Method mTagGetRssi;

    // عناصر fragment_mira_inventory.xml
    private TextView tvInventoryStatus;
    private TextView tvExpectedCount;
    private TextView tvScannedCount;
    private TextView tvMissingCount;
    private View progressScanned;
    private TextView tvAccuracy;
    private TextView tvElapsedTime;
    private TextView tvLocation;
    private TextView tvLastScan;
    private TextView tvRssi;
    private Button btnStartInventory;
    private Button btnStopInventory;
    private RecyclerView rvInventoryItems;
    private Button btnGenerateReport;

    private InventoryItemsAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        Context ctx = requireContext();
        Context appCtx = ctx.getApplicationContext();

        localCache = MiraLocalItemCache.getInstance(appCtx);
        loadPreferencesAndLocation(appCtx);
        initChainwayHardwareBridge();
        preloadKnownCatalogFromCache();

        View view = inflater.inflate(R.layout.fragment_mira_inventory, container, false);
        bindViews(ctx, view);
        setupListeners(ctx);
        updateStatusBadge(false);
        updateSummaryMetrics(0, 0L);

        view.setFocusableInTouchMode(true);
        view.requestFocus();
        view.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getRepeatCount() == 0
                    && isTriggerKey(keyCode)) {
                onHardwareTrigger();
                return true;
            }
            return false;
        });

        return view;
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

        tvInventoryStatus = null;
        tvExpectedCount = null;
        tvScannedCount = null;
        tvMissingCount = null;
        progressScanned = null;
        tvAccuracy = null;
        tvElapsedTime = null;
        tvLocation = null;
        tvLastScan = null;
        tvRssi = null;
        btnStartInventory = null;
        btnStopInventory = null;
        rvInventoryItems = null;
        btnGenerateReport = null;
        adapter = null;
    }

    private void bindViews(Context ctx, View root) {
        tvInventoryStatus = root.findViewById(R.id.tvInventoryStatus);
        tvExpectedCount = root.findViewById(R.id.tvExpectedCount);
        tvScannedCount = root.findViewById(R.id.tvScannedCount);
        tvMissingCount = root.findViewById(R.id.tvMissingCount);
        progressScanned = root.findViewById(R.id.progressScanned);
        tvAccuracy = root.findViewById(R.id.tvAccuracy);
        tvElapsedTime = root.findViewById(R.id.tvElapsedTime);
        tvLocation = root.findViewById(R.id.tvLocation);
        tvLastScan = root.findViewById(R.id.tvLastScan);
        tvRssi = root.findViewById(R.id.tvRssi);
        btnStartInventory = root.findViewById(R.id.btnStartInventory);
        btnStopInventory = root.findViewById(R.id.btnStopInventory);
        rvInventoryItems = root.findViewById(R.id.rvInventoryItems);
        btnGenerateReport = root.findViewById(R.id.btnGenerateReport);

        if (rvInventoryItems != null) {
            rvInventoryItems.setLayoutManager(new LinearLayoutManager(ctx));
            rvInventoryItems.setNestedScrollingEnabled(false);
            adapter = new InventoryItemsAdapter(ctx);
            rvInventoryItems.setAdapter(adapter);
        }
    }

    private void setupListeners(Context ctx) {
        if (btnStartInventory != null) {
            btnStartInventory.setOnClickListener(v -> startInventory());
        }
        if (btnStopInventory != null) {
            btnStopInventory.setOnClickListener(v -> stopInventory());
        }
        if (btnGenerateReport != null) {
            btnGenerateReport.setOnClickListener(v -> showInventoryReportDialog(ctx));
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

        startTimeMs = System.currentTimeMillis();
        updateStatusBadge(true);
        playFeedback("start");
        startRefreshLoop();

        boolean startedViaActivity = false;
        if (mainActivity != null) {
            try {
                startedViaActivity = invokeActivityInventoryStart(mainActivity);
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

        updateStatusBadge(false);
        playFeedback("stop");
        refreshSnapshotNow();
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
        String foundTitle = knownCatalogMap.get(cleanEpc);
        if (foundTitle == null && !cleanTid.isEmpty()) {
            foundTitle = knownCatalogMap.get(cleanTid);
        }
        final String finalKnown = foundTitle;

        synchronized (stateLock) {
            InventoryTagEntry existing = tagIndexMap.get(finalKey);
            if (existing != null) {
                existing.count++;
                if (rssiVal != 0) existing.rssi = rssiVal;
                if (!cleanTid.isEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid;
                if (finalKnown != null && existing.knownTitle == null) existing.knownTitle = finalKnown;
            } else {
                InventoryTagEntry entry = new InventoryTagEntry(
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

        mainHandler.post(() -> {
            if (!isAdded()) return;
            if (tvLastScan != null) {
                String label = finalKnown != null ? (finalKnown + " (" + finalKey + ")") : finalKey;
                tvLastScan.setText(label);
            }
            if (tvRssi != null) {
                tvRssi.setText(rssiVal != 0 ? (rssiVal + " dBm") : "");
            }
        });
    }

    private void startRefreshLoop() {
        stopRefreshLoop();
        refreshRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isAdded() || !isScanning()) {
                    return;
                }
                long elapsedMs = Math.max(0L, System.currentTimeMillis() - startTimeMs);
                if (tvElapsedTime != null) {
                    tvElapsedTime.setText(formatHms(elapsedMs));
                }
                if (snapshotDirty.getAndSet(false)) {
                    refreshSnapshotNow();
                } else {
                    int uniqueNow;
                    synchronized (stateLock) {
                        uniqueNow = orderedTagKeys.size();
                    }
                    updateSummaryMetrics(uniqueNow, totalReads.get());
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
        final List<InventoryTagRow> copy;
        final int uniqueCount;
        final long allCount = totalReads.get();

        synchronized (stateLock) {
            uniqueCount = orderedTagKeys.size();
            copy = new ArrayList<>(uniqueCount);
            for (int i = orderedTagKeys.size() - 1; i >= 0; i--) {
                String k = orderedTagKeys.get(i);
                InventoryTagEntry e = tagIndexMap.get(k);
                if (e != null) {
                    copy.add(new InventoryTagRow(e.key, e.epc, e.tid, e.count, e.rssi, e.knownTitle));
                }
            }
        }

        mainHandler.post(() -> {
            if (!isAdded()) return;
            updateSummaryMetrics(uniqueCount, allCount);
            if (adapter != null) {
                adapter.submitList(copy);
            }
        });
    }

    private void updateSummaryMetrics(int scannedUnique, long allReadsCount) {
        int exp = Math.max(0, expectedCount);
        int missing = Math.max(0, exp - scannedUnique);
        double ratio = exp > 0 ? Math.min(1.0, (double) scannedUnique / exp) : 0.0;
        double accuracyPct = ratio * 100.0;

        if (tvExpectedCount != null) {
            tvExpectedCount.setText(String.format(Locale.US, "%,d", exp));
        }
        if (tvScannedCount != null) {
            tvScannedCount.setText(String.format(Locale.US, "%,d", scannedUnique));
        }
        if (tvMissingCount != null) {
            tvMissingCount.setText(String.format(Locale.US, "%,d", missing));
        }
        if (tvAccuracy != null) {
            String accStr = exp > 0
                    ? String.format(Locale.US, "Accuracy: %.1f%%  (Reads: %d)", accuracyPct, allReadsCount)
                    : String.format(Locale.US, "Accuracy: --%%  (Reads: %d)", allReadsCount);
            tvAccuracy.setText(accStr);
        }
        if (progressScanned != null && progressScanned.getParent() instanceof View) {
            View parent = (View) progressScanned.getParent();
            int parentW = parent.getWidth();
            if (parentW > 0) {
                ViewGroup.LayoutParams lp = progressScanned.getLayoutParams();
                lp.width = (int) Math.round(parentW * ratio);
                progressScanned.setLayoutParams(lp);
            } else {
                parent.post(() -> updateSummaryMetrics(scannedUnique, allReadsCount));
            }
        }
    }

    private void updateStatusBadge(boolean scanning) {
        if (tvInventoryStatus != null) {
            if (scanning) {
                tvInventoryStatus.setText("● SCANNING");
                tvInventoryStatus.setTextColor(0xFF38BDF8);
            } else {
                tvInventoryStatus.setText("● IDLE");
                tvInventoryStatus.setTextColor(0xFF22C55E);
            }
        }
        if (btnStartInventory != null) {
            btnStartInventory.setEnabled(!scanning);
            btnStartInventory.setAlpha(scanning ? 0.55f : 1.0f);
        }
        if (btnStopInventory != null) {
            btnStopInventory.setEnabled(scanning);
            btnStopInventory.setAlpha(scanning ? 1.0f : 0.65f);
        }
    }

    private void showInventoryReportDialog(Context ctx) {
        int uniqueCount;
        synchronized (stateLock) {
            uniqueCount = orderedTagKeys.size();
        }
        int exp = Math.max(0, expectedCount);
        int missing = Math.max(0, exp - uniqueCount);
        long allCount = totalReads.get();
        String loc = tvLocation != null ? tvLocation.getText().toString() : "Main Showroom";
        String elapsed = tvElapsedTime != null ? tvElapsedTime.getText().toString() : "00:00:00";

        String report = "Location: " + loc
                + "\nElapsed: " + elapsed
                + "\nExpected: " + exp
                + "\nScanned (Unique): " + uniqueCount
                + "\nMissing: " + missing
                + "\nTotal Reads: " + allCount;

        new AlertDialog.Builder(ctx)
                .setTitle(isArabic() ? "تقرير الجرد" : "Inventory Report")
                .setMessage(report)
                .setPositiveButton(isArabic() ? "حسناً" : "OK", null)
                .show();
    }

    // ═══════════════════════════════════════════════════════
    //  جسر قارئ Chainway C72 عبر Reflection
    // ═══════════════════════════════════════════════════════

    private void initChainwayHardwareBridge() {
        try {
            Class<?> readerCls = Class.forName("com.rscja.deviceapi.RFIDWithUHFUART");
            Method getInst = readerCls.getMethod("getInstance");
            uhfReaderInstance = getInst.invoke(null);
            if (uhfReaderInstance != null) {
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
        }, "MiraInv-Poller");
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
    //  الكاش المحلي، الإعدادات، الصوت، والاهتزاز
    // ═══════════════════════════════════════════════════════

    private void preloadKnownCatalogFromCache() {
        if (localCache == null) return;
        Thread t = new Thread(() -> {
            try {
                List<JSONObject> items = localCache.getAllItems(0);
                if (items == null || items.isEmpty()) return;
                int loaded = 0;
                for (JSONObject obj : items) {
                    if (obj == null) continue;
                    loaded++;
                    String title = obj.optString("item_title", obj.optString("title", "")).trim();
                    String epc = obj.optString("rfid_epc", obj.optString("epc", ""))
                            .trim().toUpperCase(Locale.US);
                    String tid = obj.optString("tag_tid", obj.optString("tid", ""))
                            .trim().toUpperCase(Locale.US);
                    if (!title.isEmpty()) {
                        if (!epc.isEmpty()) knownCatalogMap.put(epc, title);
                        if (!tid.isEmpty()) knownCatalogMap.put(tid, title);
                    }
                }
                if (loaded > 0) {
                    expectedCount = loaded;
                    mainHandler.post(() -> {
                        int u;
                        synchronized (stateLock) {
                            u = orderedTagKeys.size();
                        }
                        updateSummaryMetrics(u, totalReads.get());
                    });
                }
            } catch (Throwable ignored) {
            }
        }, "MiraInv-Cache");
        t.setDaemon(true);
        t.start();
    }

    private void loadPreferencesAndLocation(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences("MIRA_BRIDGE_SETTINGS", Context.MODE_PRIVATE);
        soundEnabled = "true".equals(prefs.getString("inventory_sound", "true"));
        vibrateEnabled = "true".equals(prefs.getString("inventory_vibrate", "true"));
        String loc = prefs.getString("inventory_location", "Main Showroom");
        if (tvLocation != null && loc != null && !loc.trim().isEmpty()) {
            tvLocation.setText(loc.trim());
        }
    }

    private String formatHms(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long hrs = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs);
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

    private static final class InventoryTagEntry {
        final String key;
        final String epc;
        String tid;
        int count;
        int rssi;
        String knownTitle;

        InventoryTagEntry(String key, String epc, String tid, int count, int rssi, String knownTitle) {
            this.key = key;
            this.epc = epc;
            this.tid = tid;
            this.count = count;
            this.rssi = rssi;
            this.knownTitle = knownTitle;
        }
    }

    private static final class InventoryTagRow {
        final String key;
        final String epc;
        final String tid;
        final int count;
        final int rssi;
        final String knownTitle;

        InventoryTagRow(String key, String epc, String tid, int count, int rssi, String knownTitle) {
            this.key = key;
            this.epc = epc;
            this.tid = tid;
            this.count = count;
            this.rssi = rssi;
            this.knownTitle = knownTitle;
        }
    }

    private static final class InventoryItemsAdapter
            extends RecyclerView.Adapter<InventoryItemsAdapter.TagVh> {

        private final Context ctx;
        private final List<InventoryTagRow> items = new ArrayList<>();

        InventoryItemsAdapter(Context ctx) {
            this.ctx = ctx;
        }

        void submitList(List<InventoryTagRow> next) {
            items.clear();
            if (next != null) {
                items.addAll(next);
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public TagVh onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            int hPad = Math.round(10 * ctx.getResources().getDisplayMetrics().density);
            int vPad = Math.round(7 * ctx.getResources().getDisplayMetrics().density);
            row.setPadding(hPad, vPad, hPad, vPad);

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setColor(0xFF111827);
            bg.setStroke(2, 0xFF1E293B);
            bg.setCornerRadius(16);
            row.setBackground(bg);

            LinearLayout infoCol = new LinearLayout(ctx);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvMain = new TextView(ctx);
            tvMain.setTextColor(Color.WHITE);
            tvMain.setTextSize(11.5f);
            tvMain.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvMain.setSingleLine(true);

            TextView tvSub = new TextView(ctx);
            tvSub.setTextColor(0xFF94A3B8);
            tvSub.setTextSize(10.5f);
            tvSub.setSingleLine(true);

            infoCol.addView(tvMain);
            infoCol.addView(tvSub);

            TextView tvCnt = new TextView(ctx);
            tvCnt.setTextColor(0xFFFBBF24);
            tvCnt.setTextSize(12f);
            tvCnt.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvCnt.setGravity(Gravity.CENTER);
            tvCnt.setLayoutParams(new LinearLayout.LayoutParams(
                    Math.round(48 * ctx.getResources().getDisplayMetrics().density),
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            TextView tvSig = new TextView(ctx);
            tvSig.setTextColor(0xFF38BDF8);
            tvSig.setTextSize(11.5f);
            tvSig.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            tvSig.setGravity(Gravity.END);
            tvSig.setLayoutParams(new LinearLayout.LayoutParams(
                    Math.round(58 * ctx.getResources().getDisplayMetrics().density),
                    ViewGroup.LayoutParams.WRAP_CONTENT
            ));

            row.addView(infoCol);
            row.addView(tvCnt);
            row.addView(tvSig);

            return new TagVh(row, tvMain, tvSub, tvCnt, tvSig);
        }

        @Override
        public void onBindViewHolder(@NonNull TagVh h, int position) {
            InventoryTagRow item = items.get(position);
            h.tvMain.setText("EPC: " + item.epc);
            if (item.knownTitle != null && !item.knownTitle.isEmpty()) {
                h.tvSub.setText("✓ " + item.knownTitle);
                h.tvSub.setTextColor(0xFF22C55E);
            } else if (!item.tid.isEmpty()) {
                h.tvSub.setText("TID: " + item.tid);
                h.tvSub.setTextColor(0xFF94A3B8);
            } else {
                h.tvSub.setText("UHF Tag");
                h.tvSub.setTextColor(0xFF64748B);
            }
            h.tvCnt.setText("x" + item.count);
            h.tvSig.setText(item.rssi != 0 ? (item.rssi + " dB") : "—");
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class TagVh extends RecyclerView.ViewHolder {
            final TextView tvMain;
            final TextView tvSub;
            final TextView tvCnt;
            final TextView tvSig;

            TagVh(@NonNull View itemView, TextView tvMain, TextView tvSub, TextView tvCnt, TextView tvSig) {
                super(itemView);
                this.tvMain = tvMain;
                this.tvSub = tvSub;
                this.tvCnt = tvCnt;
                this.tvSig = tvSig;
            }
        }
    }
}
