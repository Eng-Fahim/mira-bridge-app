package com.example.uhf.manager;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import com.example.uhf.tools.SecureSessionManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * مدير مستقل لمزامنة نمط التشغيل المحاسبي (internal / external_api / hybrid)
 * وتطبيق قواعد إخفاء أو إظهار القوائم والواجهات المحاسبية الداخلية في التطبيق.
 */
public final class AccountingModeManager {

    public static final String MODE_INTERNAL = "internal";
    public static final String MODE_EXTERNAL_API = "external_api";
    public static final String MODE_HYBRID = "hybrid";

    private static final String PREFS_NAME = "mira_accounting_mode_prefs";
    private static final String KEY_MODE = "accounting_mode";
    private static final String KEY_PROVIDER_NAME = "provider_name";
    private static final String KEY_UPDATED_AT = "updated_at";

    public interface ModeSyncCallback {
        void onModeSynced(String mode, boolean hideInternalAccounting, String providerName);
        void onSyncError(String errorMessage);
    }

    private AccountingModeManager() {
    }

    public static String normalizeMode(String rawMode) {
        if (rawMode == null) {
            return MODE_INTERNAL;
        }
        String clean = rawMode.trim().toLowerCase();
        if (MODE_EXTERNAL_API.equals(clean) || "external".equals(clean)) {
            return MODE_EXTERNAL_API;
        }
        if (MODE_HYBRID.equals(clean)) {
            return MODE_HYBRID;
        }
        return MODE_INTERNAL;
    }

    public static String getCachedMode(Context context) {
        if (context == null) {
            return MODE_INTERNAL;
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return normalizeMode(prefs.getString(KEY_MODE, MODE_INTERNAL));
    }

    public static String getCachedProviderName(Context context) {
        if (context == null) {
            return "";
        }
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String name = prefs.getString(KEY_PROVIDER_NAME, "");
        return name != null ? name : "";
    }

    public static void saveMode(Context context, String rawMode, String providerName) {
        if (context == null) {
            return;
        }
        String normalized = normalizeMode(rawMode);
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putString(KEY_MODE, normalized)
                .putString(KEY_PROVIDER_NAME, providerName != null ? providerName.trim() : "")
                .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                .apply();
    }

    public static boolean isExternalOnly(Context context) {
        return MODE_EXTERNAL_API.equals(getCachedMode(context));
    }

    public static boolean isHybrid(Context context) {
        return MODE_HYBRID.equals(getCachedMode(context));
    }

    public static boolean shouldHideInternalAccounting(Context context) {
        return isExternalOnly(context);
    }

    /**
     * إخفاء أو إظهار عناصر واجهة المحاسبة الداخلية (أزرار / بطاقات / تبويبات) بسطر واحد.
     */
    public static void applyViewsVisibility(Context context, View... accountingViews) {
        if (accountingViews == null) {
            return;
        }
        int visibility = shouldHideInternalAccounting(context) ? View.GONE : View.VISIBLE;
        for (View view : accountingViews) {
            if (view != null) {
                view.setVisibility(visibility);
            }
        }
    }

    /**
     * إخفاء أو إظهار عناصر القائمة الجانبية أو السفلية الخاصة بالمحاسبة الداخلية بسطر واحد.
     */
    public static void applyMenuItemsVisibility(Context context, Menu menu, int... accountingMenuIds) {
        if (menu == null || accountingMenuIds == null) {
            return;
        }
        boolean visible = !shouldHideInternalAccounting(context);
        for (int itemId : accountingMenuIds) {
            MenuItem item = menu.findItem(itemId);
            if (item != null) {
                item.setVisible(visible);
            }
        }
    }

    /**
     * مزامنة تلقائية باستخدام رابط الخادم وتوكن الجلسة الحاليين، مع تنفيذ تحديث الواجهة عند الانتهاء.
     */
    public static void syncWithSession(final Context context, final Runnable onUiRefresh) {
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        final String baseUrl = MiraServerConfig.getInstance(appContext).getBaseUrl();
        final String token = SecureSessionManager.getInstance(appContext).getAuthToken();

        if (token == null || token.trim().isEmpty()) {
            return;
        }

        final String previousMode = getCachedMode(appContext);
        syncFromServer(appContext, baseUrl, token, new ModeSyncCallback() {
            @Override
            public void onModeSynced(String mode, boolean hideInternalAccounting, String providerName) {
                if (onUiRefresh != null && !previousMode.equals(mode)) {
                    onUiRefresh.run();
                }
            }

            @Override
            public void onSyncError(String errorMessage) {
                // الاحتفاظ بآخر وضع مخزّن محلياً دون تعطيل الواجهة عند انقطاع الشبكة
            }
        });
    }

    /**
     * جلب نمط التشغيل المحاسبي من الخادم وتحديث الكاش المحلي تلقائياً.
     */
    public static void syncFromServer(
            final Context context,
            final String apiBaseUrl,
            final String bearerToken,
            final ModeSyncCallback callback
    ) {
        if (context == null || apiBaseUrl == null || apiBaseUrl.trim().isEmpty()) {
            notifyError(callback, "Missing context or API base URL");
            return;
        }

        final Context appContext = context.getApplicationContext();
        final String cleanBase = apiBaseUrl.trim().replaceAll("/+$", "");
        final String endpoint = cleanBase + "/settings/erp-integration/mode";

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/json");
                if (bearerToken != null && !bearerToken.trim().isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + bearerToken.trim());
                }

                int code = conn.getResponseCode();
                InputStream stream = (code >= 200 && code < 300)
                        ? conn.getInputStream()
                        : conn.getErrorStream();

                StringBuilder sb = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader reader = new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            sb.append(line);
                        }
                    }
                }

                if (code < 200 || code >= 300) {
                    notifyError(callback, "HTTP " + code + ": " + sb);
                    return;
                }

                JSONObject root = new JSONObject(sb.toString());
                JSONObject data = root.optJSONObject("data");

                String rawMode = root.optString("accounting_mode", "");
                if (rawMode.isEmpty()) {
                    rawMode = root.optString("mode", "");
                }
                if (rawMode.isEmpty() && data != null) {
                    rawMode = data.optString("accounting_mode", data.optString("mode", MODE_INTERNAL));
                }

                String providerName = root.optString("provider_name", "");
                if (providerName.isEmpty() && data != null) {
                    providerName = data.optString("provider_name", "");
                }

                final String finalMode = normalizeMode(rawMode);
                final String finalProvider = providerName;
                saveMode(appContext, finalMode, finalProvider);

                if (callback != null) {
                    new Handler(Looper.getMainLooper()).post(() ->
                            callback.onModeSynced(finalMode, MODE_EXTERNAL_API.equals(finalMode), finalProvider)
                    );
                }
            } catch (Exception e) {
                notifyError(callback, e.getMessage() != null ? e.getMessage() : "Sync error");
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }).start();
    }

    private static void notifyError(final ModeSyncCallback callback, final String message) {
        if (callback == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> callback.onSyncError(message));
    }
}
