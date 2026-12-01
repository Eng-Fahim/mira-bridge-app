package com.example.uhf.fragment;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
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
import com.example.uhf.api.MiraApiClient;
import com.example.uhf.manager.MiraBranchesManager;
import com.example.uhf.manager.MiraLocalItemCache;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MiraInventoryFragment — الجرد الفعلي عبر قارئ RFID اليدوي
 * ✅ يعتمد على UHFMainActivity.startInventoryUHFScan() / stopUHFScan()
 * ✅ مطابقة فورية من MiraLocalItemCache + مزامنة عبر MiraApiClient
 * ✅ Deduplication عبر HashSet — O(1)
 */
public class MiraInventoryFragment extends Fragment {

    private static final String TAG = "MiraInventoryFragment";

    // ═══════════════════════════════════════════════════════
    //  UI Elements
    // ═══════════════════════════════════════════════════════
    private TextView tvInventoryStatus, tvExpectedCount, tvScannedCount, tvMissingCount;
    private TextView tvAccuracy, tvElapsedTime, tvLocation, tvLastScan, tvRssi;
    private View progressScanned;
    private Button btnStartInventory, btnStopInventory, btnGenerateReport;
    private RecyclerView rvInventoryItems;

    // ═══════════════════════════════════════════════════════
    //  إعدادات الجرد
    // ═══════════════════════════════════════════════════════
    private boolean soundEnabled = true;
    private boolean vibrateEnabled = true;
    private boolean autoStopEnabled = false;
    private String inventoryMode = "Full";

    // ═══════════════════════════════════════════════════════
    //  State
    // ═══════════════════════════════════════════════════════
    private volatile boolean isScanning = false;
    private int expectedCount = 0;
    private int scannedCount = 0;
    private int foundCount = 0;
    private int missingCount = 0;
    private long sessionId = 0L;
    private long startTime = 0L;
    private int activeBranchId = 1;
    private String activeBranchName = "";

    // ═══════════════════════════════════════════════════════
    //  Lists & Managers
    // ═══════════════════════════════════════════════════════
    private final List<InventoryItem> scannedItems = new ArrayList<>();
    private final Set<String> scannedEpcs = new HashSet<>();
    private InventoryAdapter adapter;

    private MiraApiClient apiClient;
    private MiraLocalItemCache localCache;
    private MiraBranchesManager branchesManager;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MiraInv-IO");
        t.setDaemon(true);
        return t;
    });

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Runnable timerRunnable;
    private WebView activePrintWebView;

    // ═══════════════════════════════════════════════════════
    //  ربط UHFMainActivity
    // ═══════════════════════════════════════════════════════
    private UHFMainActivity mainActivity;
    private boolean listenerRegistered = false;

    // ═══════════════════════════════════════════════════════
    //  Lifecycle
    // ═══════════════════════════════════════════════════════

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {

        View v = inflater.inflate(R.layout.fragment_mira_inventory, container, false);

        Context appCtx = requireContext().getApplicationContext();
        apiClient = MiraApiClient.getInstance(appCtx);
        localCache = MiraLocalItemCache.getInstance(appCtx);
        branchesManager = MiraBranchesManager.getInstance(appCtx);
        activeBranchId = branchesManager != null ? branchesManager.getActiveBranchId() : 1;

        loadInventorySettings();
        resolveBranchLabel();

        // Bind Views
        tvInventoryStatus = v.findViewById(R.id.tvInventoryStatus);
        tvExpectedCount   = v.findViewById(R.id.tvExpectedCount);
        tvScannedCount    = v.findViewById(R.id.tvScannedCount);
        tvMissingCount    = v.findViewById(R.id.tvMissingCount);
        tvAccuracy        = v.findViewById(R.id.tvAccuracy);
        tvElapsedTime     = v.findViewById(R.id.tvElapsedTime);
        tvLocation        = v.findViewById(R.id.tvLocation);
        tvLastScan        = v.findViewById(R.id.tvLastScan);
        tvRssi            = v.findViewById(R.id.tvRssi);
        progressScanned   = v.findViewById(R.id.progressScanned);
        btnStartInventory = v.findViewById(R.id.btnStartInventory);
        btnStopInventory  = v.findViewById(R.id.btnStopInventory);
        btnGenerateReport = v.findViewById(R.id.btnGenerateReport);
        rvInventoryItems  = v.findViewById(R.id.rvInventoryItems);

        if (tvLocation != null) {
            tvLocation.setText(activeBranchName);
        }

        preloadExpectedCountFromCache();

        adapter = new InventoryAdapter(scannedItems);
        rvInventoryItems.setLayoutManager(new LinearLayoutManager(getContext()));
        rvInventoryItems.setAdapter(adapter);

        btnStartInventory.setEnabled(true);
        btnStopInventory.setEnabled(false);
        btnGenerateReport.setEnabled(false);

        btnStartInventory.setOnClickListener(view -> startInventory());
        btnStopInventory.setOnClickListener(view -> stopInventory());
        btnGenerateReport.setOnClickListener(view -> generatePrintableReport());

        updateUI();
        return v;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() instanceof UHFMainActivity) {
            mainActivity = (UHFMainActivity) getActivity();
            mainActivity.setActiveRfidListener(this::onRfidScanned);
            mainActivity.setActiveInventoryBasicFragment(this);
            listenerRegistered = true;
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (mainActivity != null && listenerRegistered) {
            mainActivity.setActiveRfidListener(null);
            listenerRegistered = false;
        }
        if (isScanning) {
            stopInventory();
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        stopTimer();
        handler.removeCallbacksAndMessages(null);

        if (mainActivity != null) {
            if (listenerRegistered) {
                mainActivity.setActiveRfidListener(null);
                listenerRegistered = false;
            }
            mainActivity.setActiveInventoryBasicFragment(null);
            if (isScanning) {
                try {
                    mainActivity.stopUHFScan();
                } catch (Exception ignored) {
                }
            }
        }
        mainActivity = null;
        activePrintWebView = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (!ioExecutor.isShutdown()) {
            ioExecutor.shutdownNow();
        }
    }

    // ═══════════════════════════════════════════════════════
    //  استقبال الشرائح الحقيقية
    // ═══════════════════════════════════════════════════════

    private void onRfidScanned(String epc) {
        if (!isScanning || epc == null) return;
        final String cleanEpc = epc.trim().toUpperCase(Locale.US);
        if (cleanEpc.isEmpty()) return;

        if (!scannedEpcs.add(cleanEpc)) {
            return;
        }

        processScannedEpc(cleanEpc);
    }

    // ═══════════════════════════════════════════════════════
    //  بدء وإيقاف جلسة الجرد
    // ═══════════════════════════════════════════════════════

    private void startInventory() {
        boolean arabic = isArabic();

        if (mainActivity == null) {
            showToastSafe(arabic ? "⚠️ القارئ غير متصل" : "⚠️ Reader not available", Toast.LENGTH_LONG);
            return;
        }

        activeBranchId = branchesManager != null ? branchesManager.getActiveBranchId() : activeBranchId;
        resolveBranchLabel();

        btnStartInventory.setEnabled(false);
        btnStartInventory.setText(arabic ? "● جاري الجرد..." : "● SCANNING...");
        btnStopInventory.setEnabled(true);
        btnGenerateReport.setEnabled(false);

        isScanning = true;
        startTime = System.currentTimeMillis();

        scannedItems.clear();
        scannedEpcs.clear();
        scannedCount = 0;
        foundCount = 0;
        missingCount = 0;
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }

        preloadExpectedCountFromCache();

        if (tvInventoryStatus != null) {
            tvInventoryStatus.setText(arabic ? "● جاري الجرد" : "● SCANNING");
            tvInventoryStatus.setTextColor(Color.parseColor("#38BDF8"));
        }
        if (tvLocation != null) {
            tvLocation.setText(activeBranchName);
        }

        playInventorySound("start");
        startSessionOnServer();
        startTimer();

        try {
            boolean started = mainActivity.startInventoryUHFScan();
            if (!started) {
                mainActivity.startUHFScan();
            }
        } catch (Exception e) {
            Log.e(TAG, "startInventoryUHFScan error", e);
        }

        showToastSafe(
            arabic ? "🟢 بدأ الجرد — قرّب الشرائح من القارئ"
                   : "🟢 Inventory started — move tags near the reader",
            Toast.LENGTH_SHORT
        );
    }

    public void stopInventory() {
        isScanning = false;
        boolean arabic = isArabic();

        playInventorySound("complete");

        if (mainActivity != null) {
            try {
                mainActivity.stopUHFScan();
            } catch (Exception ignored) {
            }
        }

        btnStartInventory.setEnabled(true);
        btnStartInventory.setText(arabic ? "▶ بدء الجرد" : "▶ START");
        btnStopInventory.setEnabled(false);
        btnGenerateReport.setEnabled(true);

        if (tvInventoryStatus != null) {
            tvInventoryStatus.setText(arabic ? "● مكتمل" : "● COMPLETED");
            tvInventoryStatus.setTextColor(Color.parseColor("#22C55E"));
        }

        stopTimer();
        closeSessionOnServer();

        missingCount = Math.max(0, expectedCount - foundCount);
        updateUI();

        showToastSafe(
            (arabic ? "✅ اكتمل الجرد: " : "✅ Completed: ") + foundCount + "/" + expectedCount,
            Toast.LENGTH_LONG
        );
    }

    public boolean isScanning() {
        return isScanning;
    }

    // ═══════════════════════════════════════════════════════
    //  الكاش المحلي والسيرفر
    // ═══════════════════════════════════════════════════════

    private void preloadExpectedCountFromCache() {
        if (localCache == null) return;
        List<JSONObject> items = localCache.getAllItems(activeBranchId);
        int count = 0;
        for (JSONObject item : items) {
            if (item == null) continue;
            String st = item.optString("vault_status", item.optString("status", "in_stock"))
                    .toLowerCase(Locale.US);
            if (!"sold".equals(st) && !"exited".equals(st) && !"deleted".equals(st)) {
                count++;
            }
        }
        if (count > 0) {
            expectedCount = count;
        }
        if (tvExpectedCount != null) {
            tvExpectedCount.setText(String.valueOf(expectedCount));
        }
    }

    private void startSessionOnServer() {
        if (apiClient == null || ioExecutor.isShutdown()) return;
        final String locLabel = activeBranchName;
        final int bId = activeBranchId;
        final String mode = inventoryMode != null ? inventoryMode.toLowerCase(Locale.US) : "full";

        ioExecutor.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("location", locLabel);
                body.put("type", mode);
                body.put("branch_id", bId);

                MiraApiClient.ApiResponse resp = apiClient.postWithAuth("/inventory/start-session", body);
                if (resp != null && resp.isSuccess && resp.data != null) {
                    JSONObject dataObj = resp.data.optJSONObject("data") != null
                            ? resp.data.optJSONObject("data") : resp.data;
                    long srvSessionId = dataObj.optLong("session_id", dataObj.optLong("id", 0L));
                    int srvExpected = dataObj.optInt("expected_count", expectedCount);
                    if (srvSessionId > 0L) {
                        sessionId = srvSessionId;
                    }
                    if (srvExpected > 0) {
                        expectedCount = srvExpected;
                    }
                } else if (sessionId <= 0L) {
                    sessionId = System.currentTimeMillis() / 1000L;
                }
            } catch (Exception e) {
                Log.w(TAG, "startSessionOnServer warning: " + e.getMessage());
                if (sessionId <= 0L) {
                    sessionId = System.currentTimeMillis() / 1000L;
                }
            }

            runOnUiSafe(() -> {
                if (tvExpectedCount != null) {
                    tvExpectedCount.setText(String.valueOf(expectedCount));
                }
                if (tvLocation != null) {
                    tvLocation.setText(locLabel);
                }
                updateUI();
            });
        });
    }

    private void closeSessionOnServer() {
        if (apiClient == null || ioExecutor.isShutdown()) return;
        final long currentSid = sessionId;
        final boolean arabic = isArabic();

        ioExecutor.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("session_id", currentSid);
                body.put("branch_id", activeBranchId);
                body.put("expected_count", expectedCount);
                body.put("scanned_count", scannedCount);
                body.put("matched_count", foundCount);
                body.put("missing_count", Math.max(0, expectedCount - foundCount));

                MiraApiClient.ApiResponse resp = apiClient.closeInventorySession(body);
                if (resp != null && resp.isSuccess && resp.data != null) {
                    JSONObject dataObj = resp.data.optJSONObject("data") != null
                            ? resp.data.optJSONObject("data") : resp.data;
                    JSONObject report = dataObj.optJSONObject("report");
                    if (report != null) {
                        final double acc = report.optDouble("accuracy",
                                expectedCount > 0 ? (foundCount * 100.0 / expectedCount) : 0.0);
                        runOnUiSafe(() -> {
                            if (tvAccuracy != null) {
                                tvAccuracy.setText((arabic ? "الدقة: " : "Accuracy: ")
                                        + String.format(Locale.US, "%.1f%%", acc));
                            }
                            updateUI();
                        });
                        return;
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "closeSessionOnServer warning: " + e.getMessage());
            }
            runOnUiSafe(this::updateUI);
        });
    }

    private void processScannedEpc(final String epc) {
        if (ioExecutor.isShutdown()) return;

        ioExecutor.execute(() -> {
            boolean arabic = isArabic();
            String defaultLoc = activeBranchName.isEmpty()
                    ? (arabic ? "المعرض الرئيسي" : "Main Showroom")
                    : activeBranchName;

            String title = epc;
            String karat = "-";
            String weight = "-";
            String location = defaultLoc;
            String status = "✗";
            boolean found = false;

            // 1) مطابقة فورية من الكاش المحلي
            if (localCache != null) {
                JSONObject cached = localCache.findByEpc(epc, activeBranchId);
                if (cached == null) {
                    cached = localCache.findItemComprehensive(epc);
                }
                if (cached != null) {
                    title = cached.optString("title", cached.optString("item_title", epc));
                    karat = cached.optString("karat", cached.optString("gold_karat", "-"));
                    double w = cached.optDouble("weight", cached.optDouble("gross_weight", 0.0));
                    weight = w > 0.0 ? String.format(Locale.US, "%.1fg", w) : "-";
                    location = cached.optString("location", defaultLoc);

                    String st = cached.optString("vault_status", cached.optString("status", "in_stock"))
                            .toLowerCase(Locale.US);
                    if (!"deleted".equals(st)) {
                        status = "✓";
                        found = true;
                    }
                }
            }

            // 2) استعلام السيرفر وتحديث البيانات إن لم تكن مكتملة محلياً
            if (apiClient != null) {
                try {
                    MiraApiClient.ApiResponse authResp = apiClient.authorize(epc, "inventory", null);
                    if (authResp != null && authResp.isSuccess && authResp.data != null) {
                        JSONObject dataObj = authResp.data.optJSONObject("data") != null
                                ? authResp.data.optJSONObject("data") : authResp.data;
                        JSONObject item = dataObj.optJSONObject("item");
                        if (item != null) {
                            title = item.optString("title", title);
                            karat = item.optString("karat", karat);
                            double w = item.optDouble("weight", 0.0);
                            if (w > 0.0) {
                                weight = String.format(Locale.US, "%.1fg", w);
                            }
                            location = item.optString("location", location);

                            String vaultStatus = item.optString("status", "").toLowerCase(Locale.US);
                            if ("deleted".equals(vaultStatus)) {
                                status = "✗";
                                found = false;
                            } else {
                                status = "✓";
                                found = true;
                            }
                            if (localCache != null) {
                                localCache.cacheItem(epc, item);
                            }
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "authorize lookup warning for " + epc + ": " + e.getMessage());
                }
            }

            final String fTitle = title;
            final String fKarat = karat;
            final String fWeight = weight;
            final String fLocation = location;
            final String fStatus = status;
            final boolean fFound = found;
            final int simulatedRssi = -(40 + (int) (Math.random() * 30));

            runOnUiSafe(() -> {
                scannedItems.add(0, new InventoryItem(epc, fTitle, fKarat, fWeight, fStatus, fLocation));
                if (adapter != null) {
                    adapter.notifyItemInserted(0);
                }
                if (rvInventoryItems != null) {
                    rvInventoryItems.scrollToPosition(0);
                }

                playInventorySound("✓".equals(fStatus) ? "scan" : "alert");

                scannedCount++;
                if (fFound) {
                    foundCount++;
                }

                if (tvLastScan != null) tvLastScan.setText(epc);
                if (tvRssi != null) tvRssi.setText(simulatedRssi + " dBm");
                if (tvScannedCount != null) tvScannedCount.setText(String.valueOf(scannedCount));

                double acc = expectedCount > 0 ? (foundCount * 100.0 / expectedCount) : 0.0;
                if (tvAccuracy != null) {
                    tvAccuracy.setText((arabic ? "الدقة: " : "Accuracy: ")
                            + String.format(Locale.US, "%.1f%%", acc));
                }

                if (progressScanned != null && progressScanned.getParent() instanceof View) {
                    View parent = (View) progressScanned.getParent();
                    int parentWidth = parent.getWidth();
                    if (parentWidth > 0) {
                        int pct = expectedCount > 0
                                ? Math.min(100, (scannedCount * 100) / expectedCount)
                                : 0;
                        progressScanned.getLayoutParams().width = Math.max(1, (pct * parentWidth) / 100);
                        progressScanned.requestLayout();
                    }
                }

                if (autoStopEnabled && expectedCount > 0 && scannedCount >= expectedCount) {
                    stopInventory();
                }
            });

            if (apiClient != null && sessionId > 0L) {
                try {
                    apiClient.scanInventoryItem((int) sessionId, epc, String.valueOf(simulatedRssi));
                } catch (Exception ignored) {
                }
            }
        });
    }

    // ═══════════════════════════════════════════════════════
    //  تقرير قابل للطباعة
    // ═══════════════════════════════════════════════════════

    private void generatePrintableReport() {
        if (getContext() == null) return;
        boolean arabic = isArabic();
        String reportHtml = buildReportHtml();

        WebView webView = new WebView(getContext());
        activePrintWebView = webView;
        webView.getSettings().setJavaScriptEnabled(false);
        webView.loadDataWithBaseURL(null, reportHtml, "text/html", "UTF-8", null);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                Context ctx = getContext();
                if (ctx == null || !isAdded()) return;
                PrintManager printManager = (PrintManager) ctx.getSystemService(Context.PRINT_SERVICE);
                if (printManager != null) {
                    PrintDocumentAdapter printAdapter =
                            view.createPrintDocumentAdapter("MIRA_Inventory_Report");
                    printManager.print("MIRA Inventory Report", printAdapter,
                            new PrintAttributes.Builder().build());
                }
            }
        });

        showToastSafe(
            arabic ? "🖨️ جاري فتح نافذة الطباعة..." : "🖨️ Opening print dialog...",
            Toast.LENGTH_SHORT
        );
    }

    private String buildReportHtml() {
        boolean arabic = isArabic();
        StringBuilder rows = new StringBuilder();
        int count = 1;

        for (int i = scannedItems.size() - 1; i >= 0; i--) {
            InventoryItem item = scannedItems.get(i);
            String color = "✓".equals(item.status) ? "#22C55E" : "#EF4444";
            String icon  = "✓".equals(item.status) ? "✅" : "⚠️";

            rows.append(String.format(Locale.US,
                "<tr>" +
                "<td style='text-align:center;'>%d</td>" +
                "<td style='text-align:center;color:%s;font-size:18px;'>%s</td>" +
                "<td style='direction:%s;text-align:%s;'>%s</td>" +
                "<td style='direction:%s;text-align:%s;'>%s</td>" +
                "<td style='text-align:center;'>%s</td>" +
                "<td style='text-align:center;'>%s</td>" +
                "</tr>",
                count++, color, icon,
                arabic ? "rtl" : "ltr", arabic ? "right" : "left", item.serial,
                arabic ? "rtl" : "ltr", arabic ? "right" : "left", item.title,
                item.karat, item.weight
            ));
        }

        double accuracyVal = expectedCount > 0 ? (foundCount * 100.0 / expectedCount) : 0.0;
        String accuracyColor = accuracyVal >= 98 ? "#22C55E" : accuracyVal >= 90 ? "#F59E0B" : "#EF4444";

        String dir = arabic ? "rtl" : "ltr";
        String elapsedStr = (tvElapsedTime != null && tvElapsedTime.getText() != null)
                ? tvElapsedTime.getText().toString() : "00:00:00";

        return "<!DOCTYPE html><html dir='" + dir + "'><head><meta charset='UTF-8'>" +
            "<meta name='viewport' content='width=device-width, initial-scale=1.0'>" +
            "<style>" +
            "@import url('https://fonts.googleapis.com/css2?family=Cairo:wght@400;600;700&display=swap');" +
            "body{font-family:'Cairo',sans-serif;color:#1a1a1a;padding:20px;direction:" + dir + ";background:#fff}" +
            ".header{text-align:center;border-bottom:3px solid #1A237E;padding-bottom:15px;margin-bottom:20px}" +
            ".header h1{color:#1A237E;font-size:24px;margin:0}" +
            ".header .sub{color:#666;font-size:13px;margin-top:5px}" +
            ".summary{display:flex;justify-content:space-around;margin:20px 0;gap:10px}" +
            ".summary-card{flex:1;text-align:center;padding:15px 10px;background:#f8f9fa;border-radius:12px;border:1px solid #e0e0e0}" +
            ".summary-card .val{font-size:26px;font-weight:700}" +
            ".summary-card .lbl{font-size:11px;color:#666;margin-top:4px}" +
            ".found .val{color:#22C55E} .missing .val{color:#EF4444} .accuracy .val{color:" + accuracyColor + "}" +
            "table{width:100%;border-collapse:collapse;margin-top:20px;font-size:13px}" +
            "th{background:#1A237E;color:white;padding:10px 8px;text-align:center;font-size:12px}" +
            "td{padding:8px;border-bottom:1px solid #e0e0e0;text-align:center}" +
            "tr:nth-child(even){background:#f5f5f5}" +
            ".footer{text-align:center;margin-top:30px;padding-top:15px;border-top:1px solid #e0e0e0;color:#999;font-size:11px}" +
            ".logo{text-align:center;margin-bottom:10px;font-size:14px;font-weight:700;color:#1A237E;letter-spacing:2px}" +
            "@media print{body{padding:0}.summary-card{background:#fff!important}}" +
            "</style></head><body>" +
            "<div class='logo'>🏷️ MIRA BRIDGE™</div>" +
            "<div class='header'>" +
            "<h1>" + (arabic ? "📊 تقرير الجرد" : "📊 Inventory Report") + "</h1>" +
            "<div class='sub'>" + new SimpleDateFormat("yyyy-MM-dd  |  HH:mm:ss",
                new Locale(arabic ? "ar" : "en")).format(new Date()) + "</div>" +
            "<div class='sub'>" + (arabic ? "📍 الموقع: " : "📍 Location: ") + activeBranchName + "</div>" +
            "</div>" +
            "<div class='summary'>" +
            "<div class='summary-card'><div class='val'>" + expectedCount + "</div><div class='lbl'>" + (arabic ? "العدد المتوقع" : "Expected Count") + "</div></div>" +
            "<div class='summary-card found'><div class='val'>" + foundCount + "</div><div class='lbl'>" + (arabic ? "✅ تم العثور" : "✅ Found") + "</div></div>" +
            "<div class='summary-card missing'><div class='val'>" + missingCount + "</div><div class='lbl'>" + (arabic ? "❌ مفقود" : "❌ Missing") + "</div></div>" +
            "<div class='summary-card accuracy'><div class='val'>" + String.format(Locale.US, "%.1f%%", accuracyVal) + "</div><div class='lbl'>" + (arabic ? "📊 الدقة" : "📊 Accuracy") + "</div></div>" +
            "</div>" +
            "<table>" +
            "<tr><th>#</th><th>" + (arabic ? "الحالة" : "Status") + "</th><th>" + (arabic ? "الرمز" : "Code") + "</th><th>" + (arabic ? "القطعة" : "Item") + "</th><th>" + (arabic ? "العيار" : "Karat") + "</th><th>" + (arabic ? "الوزن" : "Weight") + "</th></tr>" +
            rows.toString() +
            "</table>" +
            "<div class='footer'>" +
            "<strong>MIRA Technology © 2026</strong><br>" +
            (arabic ? "تم الإنشاء بواسطة MIRA Bridge™<br>" : "Generated by MIRA Bridge™<br>") +
            (arabic ? "المدة: " : "Duration: ") + elapsedStr +
            "</div>" +
            "</body></html>";
    }

    // ═══════════════════════════════════════════════════════
    //  المؤقت والأدوات المساعدة
    // ═══════════════════════════════════════════════════════

    private void resolveBranchLabel() {
        boolean arabic = isArabic();
        String name = branchesManager != null ? branchesManager.getActiveBranchDisplayName() : "";
        if (name == null || name.trim().isEmpty()) {
            name = arabic ? "المعرض الرئيسي" : "Main Showroom";
        }
        activeBranchName = name.trim();
    }

    private void startTimer() {
        stopTimer();
        timerRunnable = () -> {
            if (!isAdded() || tvElapsedTime == null) return;
            long elapsed = System.currentTimeMillis() - startTime;
            long s = (elapsed / 1000) % 60;
            long m = (elapsed / (1000 * 60)) % 60;
            long h = (elapsed / (1000 * 60 * 60)) % 24;
            tvElapsedTime.setText(String.format(Locale.US, "%02d:%02d:%02d", h, m, s));
            handler.postDelayed(timerRunnable, 1000);
        };
        handler.post(timerRunnable);
    }

    private void stopTimer() {
        if (timerRunnable != null) {
            handler.removeCallbacks(timerRunnable);
            timerRunnable = null;
        }
    }

    private void updateUI() {
        if (tvScannedCount != null) tvScannedCount.setText(String.valueOf(scannedCount));
        if (tvMissingCount != null) tvMissingCount.setText(String.valueOf(missingCount));
    }

    private boolean isArabic() {
        return AppCompatDelegate.getApplicationLocales().toLanguageTags().contains("ar")
                || Locale.getDefault().getLanguage().equals("ar");
    }

    private void runOnUiSafe(Runnable r) {
        if (getActivity() != null && isAdded()) {
            getActivity().runOnUiThread(() -> {
                if (isAdded() && getView() != null) {
                    r.run();
                }
            });
        }
    }

    private void showToastSafe(String msg, int duration) {
        runOnUiSafe(() -> {
            Context ctx = getContext();
            if (ctx != null) {
                Toast.makeText(ctx, msg, duration).show();
            }
        });
    }

    // ═══════════════════════════════════════════════════════
    //  Model & Adapter
    // ═══════════════════════════════════════════════════════

    public static class InventoryItem {
        public final String serial, title, karat, weight, status, location;

        public InventoryItem(String s, String t, String k, String w, String st, String l) {
            serial = s;
            title = t;
            karat = k;
            weight = w;
            status = st;
            location = l;
        }
    }

    private static class InventoryAdapter extends RecyclerView.Adapter<InventoryAdapter.VH> {
        private final List<InventoryItem> items;

        InventoryAdapter(List<InventoryItem> items) {
            this.items = items;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            return new VH(LayoutInflater.from(p.getContext())
                    .inflate(R.layout.item_inventory, p, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            InventoryItem item = items.get(pos);
            h.s.setText(item.status);
            h.serial.setText(item.serial);
            h.title.setText(item.title);
            h.details.setText(item.karat + " | " + item.weight);
            h.s.setTextColor("✓".equals(item.status)
                    ? Color.parseColor("#22C55E")
                    : Color.parseColor("#EF4444"));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final TextView s, serial, title, details;

            VH(View v) {
                super(v);
                s = v.findViewById(R.id.tvItemStatus);
                serial = v.findViewById(R.id.tvItemSerial);
                title = v.findViewById(R.id.tvItemTitle);
                details = v.findViewById(R.id.tvItemDetails);
            }
        }
    }

    // ═══════════════════════════════════════════════════════
    //  الإعدادات والأصوات
    // ═══════════════════════════════════════════════════════

    private void loadInventorySettings() {
        if (getContext() == null) return;
        SharedPreferences prefs = getContext()
                .getSharedPreferences("MIRA_BRIDGE_SETTINGS", Context.MODE_PRIVATE);
        soundEnabled = "true".equals(prefs.getString("inventory_sound", "true"));
        vibrateEnabled = "true".equals(prefs.getString("inventory_vibrate", "true"));
        autoStopEnabled = "true".equals(prefs.getString("inventory_auto_stop", "false"));
        inventoryMode = prefs.getString("inventory_mode", "Full");
    }

    private void playInventorySound(String type) {
        if (soundEnabled && getActivity() instanceof UHFMainActivity) {
            UHFMainActivity activity = (UHFMainActivity) getActivity();
            switch (type) {
                case "start":
                case "scan":
                    safePlaySound(activity, 1);
                    break;
                case "complete":
                    safePlaySound(activity, 1);
                    safePlaySound(activity, 1);
                    break;
                case "alert":
                    safePlaySound(activity, 2);
                    break;
            }
        }

        if (vibrateEnabled && getContext() != null) {
            try {
                Vibrator vibrator = (Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    switch (type) {
                        case "start":
                            vibrator.vibrate(200);
                            break;
                        case "complete":
                            vibrator.vibrate(new long[]{0, 100, 100, 100, 100, 300}, -1);
                            break;
                        case "scan":
                            vibrator.vibrate(50);
                            break;
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void safePlaySound(UHFMainActivity activity, int soundId) {
        try {
            activity.playSound(soundId);
        } catch (Exception ignored) {
        }
    }
}
