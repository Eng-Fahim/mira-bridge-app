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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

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

    private static final String TAG = "MiraInventoryJava";
    private static final int STATE_IDLE = 0;
    private static final int STATE_SCANNING = 1;
    private static final long UI_REFRESH_MS = 140L;

    // ألوان هوية MIRA الداكنة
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
    private final ConcurrentHashMap<String, String> knownCatalogMap = new ConcurrentHashMap<>();

    private volatile long startTimeMs = 0L;
    private volatile long workTimeLimitSec = 0L;
    private volatile boolean singleMode = false;
    private volatile int rfPower = 30;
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
    private TextView tvTagCount;
    private TextView tvAllReadsCount;
    private TextView tvElapsedTime;
    private TextView tvReadsRate;
    private EditText etWorkTime;
    private RadioGroup rgMode;
    private RadioButton rbAuto;
    private RadioButton rbSingle;
    private Button btnStartStop;
    private Button btnClear;
    private Button btnPwr10;
    private Button btnPwr20;
    private Button btnPwr30;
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

        localCache = MiraLocalItemCache.getInstance(appCtx);
        loadPreferences(appCtx);
        initChainwayHardwareBridge();
        preloadKnownCatalogTitles();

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
        String key = cleanEpc.isEmpty() ? cleanTid : cleanEpc;
        String known = knownCatalogMap.get(cleanEpc);
        if (known == null && !cleanTid.isEmpty()) {
            known = knownCatalogMap.get(cleanTid);
        }

        synchronized (stateLock) {
            FastTagEntry existing = tagIndexMap.get(key);
            if (existing != null) {
                existing.count++;
                if (rssiVal != 0) existing.rssi = rssiVal;
                if (!cleanTid.isEmpty() && existing.tid.isEmpty()) existing.tid = cleanTid;
                if (known != null && existing.knownTitle == null) existing.knownTitle = known;
            } else {
                FastTagEntry entry = new FastTagEntry(
                        key,
                        cleanEpc.isEmpty() ? key : cleanEpc,
                        cleanTid,
                        1,
                        rssiVal,
                        known
                );
                tagIndexMap.put(key, entry);
                orderedTagKeys.add(key);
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
    //  جسر قارئ Chainway C72 عبر Reflection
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
                    updatePowerButtonsUi();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void applyRfPower(int powerDbm) {
        rfPower = powerDbm;
        updatePowerButtonsUi();
        if (uhfReaderInstance == null || mSetPower == null) return;

        Thread t = new Thread(() -> {
            try {
                mSetPower.invoke(uhfReaderInstance, powerDbm);
            } catch (Throwable ignored) {
            }
        }, "MiraJava-Power");
        t.setDaemon(true);
        t.start();
    }

    private void updatePowerButtonsUi() {
        mainHandler.post(() -> {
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
        }, "MiraJava-Poller");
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
    //  الكاش المحلي، الصوت، الاهتزاز، والواجهة
    // ═══════════════════════════════════════════════════════

    private void preloadKnownCatalogTitles() {
        if (localCache == null) return;
        Thread t = new Thread(() -> {
            try {
                List<JSONObject> items = localCache.getAllItems(0);
                if (items == null) return;
                for (JSONObject obj : items) {
                    if (obj == null) continue;
                    String title = obj.optString("item_title", obj.optString("title", "")).trim();
                    if (title.isEmpty()) continue;
                    String epc = obj.optString("rfid_epc", obj.optString("epc", ""))
                            .trim().toUpperCase(Locale.US);
                    String tid = obj.optString("tag_tid", obj.optString("tid", ""))
                            .trim().toUpperCase(Locale.US);
                    if (!epc.isEmpty()) knownCatalogMap.put(epc, title);
                    if (!tid.isEmpty()) knownCatalogMap.put(tid, title);
                }
            } catch (Throwable ignored) {
            }
        }, "MiraJava-CacheIndex");
        t.setDaemon(true);
        t.start();
    }

    private View buildProgrammaticUi(Context ctx) {
        boolean arabic = isArabic();
        int pad = dp(ctx, 10);
        int gap = dp(ctx, 6);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG_DEEP);
        root.setPadding(pad, dp(ctx, 8), pad, dp(ctx, 8));
        if (arabic) {
            root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        }

        // 1. شريط العنوان وقوة الإرسال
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
        tvTitle.setTextSize(13.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tvTitle.setLayoutParams(titleLp);
        topBar.addView(tvTitle);

        btnPwr10 = createMiniPowerBtn(ctx, "10dB", v -> applyRfPower(10));
        btnPwr20 = createMiniPowerBtn(ctx, "20dB", v -> applyRfPower(20));
        btnPwr30 = createMiniPowerBtn(ctx, "30dB", v -> applyRfPower(30));
        topBar.addView(btnPwr10);
        topBar.addView(btnPwr20);
        topBar.addView(btnPwr30);
        updatePowerButtonsUi();
        root.addView(topBar);

        root.addView(spaceV(ctx, gap));

        // 2. وضع القراءة ومؤقت الزمن
        LinearLayout modeBar = new LinearLayout(ctx);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeBar.setGravity(Gravity.CENTER_VERTICAL);
        modeBar.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_BORDER_SUBTLE, 24));
        modeBar.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));

        rgMode = new RadioGroup(ctx);
        rgMode.setOrientation(RadioGroup.HORIZONTAL);
        rgMode.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rbAuto = new RadioButton(ctx);
        rbAuto.setText("Auto");
        rbAuto.setTextColor(COLOR_TEXT_PRIMARY);
        rbAuto.setChecked(true);

        rbSingle = new RadioButton(ctx);
        rbSingle.setText("Single");
        rbSingle.setTextColor(COLOR_TEXT_PRIMARY);

        rgMode.addView(rbAuto);
        rgMode.addView(rbSingle);
        modeBar.addView(rgMode);

        TextView tvWorkLbl = new TextView(ctx);
        tvWorkLbl.setText(arabic ? "مؤقت(ث):" : "WorkTime:");
        tvWorkLbl.setTextColor(COLOR_TEXT_SECONDARY);
        tvWorkLbl.setTextSize(11f);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lblLp.setMarginEnd(dp(ctx, 6));
        tvWorkLbl.setLayoutParams(lblLp);
        modeBar.addView(tvWorkLbl);

        etWorkTime = new EditText(ctx);
        etWorkTime.setText("0");
        etWorkTime.setInputType(InputType.TYPE_CLASS_NUMBER);
        etWorkTime.setTextColor(COLOR_GOLD_SOFT);
        etWorkTime.setTextSize(12f);
        etWorkTime.setGravity(Gravity.CENTER);
        etWorkTime.setTypeface(Typeface.MONOSPACE);
        etWorkTime.setBackground(createRoundedBg(0xFF0A0F1C, COLOR_BORDER_SUBTLE, 16));
        etWorkTime.setPadding(dp(ctx, 6), dp(ctx, 4), dp(ctx, 6), dp(ctx, 4));
        etWorkTime.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 64), dp(ctx, 36)));
        modeBar.addView(etWorkTime);

        root.addView(modeBar);
        root.addView(spaceV(ctx, gap));

        // 3. أزرار Start / Stop و Clear
        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);

        btnStartStop = new Button(ctx);
        btnStartStop.setText(arabic ? "▶ بدء (Start)" : "▶ Start");
        btnStartStop.setTextColor(Color.WHITE);
        btnStartStop.setTextSize(13f);
        btnStartStop.setTypeface(null, Typeface.BOLD);
        btnStartStop.setBackground(createRoundedBg(0xFF0E7490, 0xFF0E7490, 20));
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, dp(ctx, 42), 1.55f);
        startLp.setMarginEnd(dp(ctx, 8));
        btnStartStop.setLayoutParams(startLp);
        btnStartStop.setOnClickListener(v -> {
            if (isScanning()) stopInventory();
            else startInventory();
        });

        btnClear = new Button(ctx);
        btnClear.setText(arabic ? "مسح (Clear)" : "Clear");
        btnClear.setTextColor(COLOR_GOLD_SOFT);
        btnClear.setTextSize(12.5f);
        btnClear.setTypeface(null, Typeface.BOLD);
        btnClear.setBackground(createRoundedBg(COLOR_CARD_GLASS, COLOR_GOLD_PRIMARY, 20));
        btnClear.setLayoutParams(new LinearLayout.LayoutParams(0, dp(ctx, 42), 0.85f));
        btnClear.setOnClickListener(v -> clearScannedTags());

        btnRow.addView(btnStartStop);
        btnRow.addView(btnClear);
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

        // 5. شريط العدادات الرئيسي
        LinearLayout headerCounters = new LinearLayout(ctx);
        headerCounters.setOrientation(LinearLayout.HORIZONTAL);
        headerCounters.setGravity(Gravity.CENTER_VERTICAL);
        headerCounters.setBackground(createRoundedBg(COLOR_CARD_ELEVATED, COLOR_BORDER_SUBTLE, 20));
        headerCounters.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));

        tvTagCount = new TextView(ctx);
        tvTagCount.setText("TAG  0");
        tvTagCount.setTextColor(COLOR_CRIMSON_ERR);
        tvTagCount.setTextSize(13f);
        tvTagCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tagLp.setMarginEnd(dp(ctx, 12));
        tvTagCount.setLayoutParams(tagLp);

        tvAllReadsCount = new TextView(ctx);
        tvAllReadsCount.setText("All: 0");
        tvAllReadsCount.setTextColor(COLOR_CRIMSON_ERR);
        tvAllReadsCount.setTextSize(13f);
        tvAllReadsCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvAllReadsCount.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvCountHdr = new TextView(ctx);
        tvCountHdr.setText(arabic ? "تكرار" : "Count");
        tvCountHdr.setTextColor(COLOR_TEXT_PRIMARY);
        tvCountHdr.setTextSize(11.5f);
        tvCountHdr.setTypeface(null, Typeface.BOLD);
        tvCountHdr.setGravity(Gravity.CENTER);
        tvCountHdr.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 54), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvRssiHdr = new TextView(ctx);
        tvRssiHdr.setText("RSSI");
        tvRssiHdr.setTextColor(COLOR_TEXT_PRIMARY);
        tvRssiHdr.setTextSize(11.5f);
        tvRssiHdr.setTypeface(null, Typeface.BOLD);
        tvRssiHdr.setGravity(Gravity.END);
        tvRssiHdr.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 64), ViewGroup.LayoutParams.WRAP_CONTENT));

        headerCounters.addView(tvTagCount);
        headerCounters.addView(tvAllReadsCount);
        headerCounters.addView(tvCountHdr);
        headerCounters.addView(tvRssiHdr);
        root.addView(headerCounters);

        root.addView(spaceV(ctx, dp(ctx, 4)));

        // 6. قائمة الشرائح المقروءة
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scroll.setLayoutParams(scrollLp);

        listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll.addView(listContainer);
        root.addView(scroll);

        return root;
    }

    private View buildTagRowView(Context ctx, FastTagRow row, boolean arabic) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        int borderCol = row.knownTitle != null ? COLOR_EMERALD_OK : COLOR_BORDER_SUBTLE;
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

        if (row.knownTitle != null) {
            TextView tvKnown = new TextView(ctx);
            tvKnown.setText("✓ " + row.knownTitle);
            tvKnown.setTextColor(COLOR_EMERALD_OK);
            tvKnown.setTextSize(10.5f);
            tvKnown.setTypeface(null, Typeface.BOLD);
            tvKnown.setSingleLine(true);
            infoCol.addView(tvKnown);
        }

        TextView tvCount = new TextView(ctx);
        tvCount.setText(String.valueOf(row.count));
        tvCount.setTextColor(COLOR_GOLD_SOFT);
        tvCount.setTextSize(13f);
        tvCount.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvCount.setGravity(Gravity.CENTER);
        tvCount.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 54), ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tvRssi = new TextView(ctx);
        tvRssi.setText(row.rssi != 0 ? String.valueOf(row.rssi) : "—");
        tvRssi.setTextColor(COLOR_CYAN_ACCENT);
        tvRssi.setTextSize(12f);
        tvRssi.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvRssi.setGravity(Gravity.END);
        tvRssi.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 64), ViewGroup.LayoutParams.WRAP_CONTENT));

        card.addView(infoCol);
        card.addView(tvCount);
        card.addView(tvRssi);
        card.setOnClickListener(v -> showTagDialog(ctx, row, arabic));

        return card;
    }

    private void showTagDialog(Context ctx, FastTagRow row, boolean arabic) {
        String msg = "EPC: " + row.epc
                + (row.tid.isEmpty() ? "" : "\nTID: " + row.tid)
                + "\n" + (arabic ? "التكرار: " : "Count: ") + row.count
                + "\nRSSI: " + (row.rssi != 0 ? row.rssi + " dBm" : "—");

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
        SharedPreferences prefs = ctx.getSharedPreferences("MIRA_BRIDGE_SETTINGS", Context.MODE_PRIVATE);
        soundEnabled = "true".equals(prefs.getString("inventory_sound", "true"));
        vibrateEnabled = "true".equals(prefs.getString("inventory_vibrate", "true"));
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
