package com.example.uhf.manager;

import android.content.Context;
import android.util.Log;

import com.example.uhf.api.MiraApiClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MiraItemSyncManager v2.2 — مزامنة كاملة متعددة الصفحات للكتالوج والبحث المحلي للجرد ونقاط البيع
 */
public class MiraItemSyncManager {

    private static final String TAG = "MiraItemSyncManager";
    private static volatile MiraItemSyncManager instance;

    private final Context context;
    private final MiraApiClient apiClient;
    private final MiraLocalItemCache itemCache;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean isSyncing = new AtomicBoolean(false);
    private final CopyOnWriteArrayList<SyncCallback> pendingCallbacks = new CopyOnWriteArrayList<>();

    public interface SyncCallback {
        void onSyncComplete(int itemCount);
        void onSyncError(String error);
    }

    public interface ItemLookupCallback {
        void onItemFound(JSONObject item, boolean fromServer);
        void onItemNotFound();
    }

    public static MiraItemSyncManager getInstance(Context context) {
        if (instance == null) {
            synchronized (MiraItemSyncManager.class) {
                if (instance == null) {
                    instance = new MiraItemSyncManager(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private MiraItemSyncManager(Context context) {
        this.context = context;
        this.apiClient = MiraApiClient.getInstance(context);
        this.itemCache = MiraLocalItemCache.getInstance(context);
    }

    public boolean isSyncInProgress() {
        return isSyncing.get();
    }

    public void syncAllItems(SyncCallback callback) {
        syncAllItems(getActiveBranchId(), callback);
    }

    public void syncAllItems(int branchId, SyncCallback callback) {
        if (callback != null) {
            pendingCallbacks.add(callback);
        }

        if (!isSyncing.compareAndSet(false, true)) {
            Log.d(TAG, "Sync already in progress — queued callback for branch=" + branchId);
            return;
        }

        executor.execute(() -> {
            try {
                Log.d(TAG, "🔄 Starting full multi-page item sync for branch=" + branchId);

                JSONArray collectedItems = new JSONArray();
                Set<String> seenKeys = new HashSet<>();
                int page = 1;
                final int perPage = 200;
                final int maxPages = 100;

                while (page <= maxPages) {
                    String endpoint = "/branches/" + branchId
                            + "/inventory/items?page=" + page
                            + "&per_page=" + perPage;

                    MiraApiClient.ApiResponse response = apiClient.getWithAuth(endpoint);

                    if (response == null || !response.isSuccess || response.data == null) {
                        String err = (response != null && response.error != null)
                                ? response.error
                                : "Failed to sync items on page " + page;
                        throw new Exception(err);
                    }

                    JSONArray pageItems = extractItemsArray(response.data);
                    if (pageItems == null || pageItems.length() == 0) {
                        break;
                    }

                    int newlyAddedInPage = 0;
                    for (int i = 0; i < pageItems.length(); i++) {
                        JSONObject obj = pageItems.optJSONObject(i);
                        if (obj == null) continue;

                        if (!obj.has("branch_id") || obj.isNull("branch_id") || obj.optInt("branch_id", 0) <= 0) {
                            obj.put("branch_id", branchId);
                        }

                        String uniqueKey = buildDedupKey(obj, page, i);
                        if (seenKeys.add(uniqueKey)) {
                            collectedItems.put(obj);
                            newlyAddedInPage++;
                        }
                    }

                    // حماية من التكرار إذا تجاهل السيرفر معامل page وأعاد نفس الصفحة الأولى
                    if (newlyAddedInPage == 0) {
                        break;
                    }

                    JSONObject meta = extractMetaObject(response.data);
                    int lastPage = (meta != null)
                            ? meta.optInt("last_page", meta.optInt("total_pages", -1))
                            : -1;
                    int totalItems = (meta != null)
                            ? meta.optInt("total", meta.optInt("total_items", -1))
                            : -1;

                    if (lastPage > 0 && page >= lastPage) {
                        break;
                    }
                    if (totalItems > 0 && collectedItems.length() >= totalItems) {
                        break;
                    }

                    page++;
                }

                if (collectedItems.length() > 0) {
                itemCache.replaceBranchItems(branchId, collectedItems);
                }
                itemCache.updateLastSyncTime();

                int totalSynced = collectedItems.length();
                Log.d(TAG, "✅ Synced " + totalSynced + " items across " + page + " page(s) for branch=" + branchId);

                notifySyncComplete(totalSynced);

            } catch (Exception e) {
                Log.e(TAG, "syncAllItems error: " + e.getMessage(), e);
                notifySyncError(e.getMessage() != null ? e.getMessage() : "Sync error");
            } finally {
                isSyncing.set(false);
            }
        });
    }

    private JSONArray extractItemsArray(JSONObject root) {
        JSONArray arr = root.optJSONArray("items");
        if (arr != null) return arr;

        arr = root.optJSONArray("data");
        if (arr != null) return arr;

        JSONObject nestedData = root.optJSONObject("data");
        if (nestedData != null) {
            arr = nestedData.optJSONArray("items");
            if (arr != null) return arr;
            arr = nestedData.optJSONArray("data");
            if (arr != null) return arr;
        }
        return null;
    }

    private JSONObject extractMetaObject(JSONObject root) {
        JSONObject meta = root.optJSONObject("meta");
        if (meta != null) return meta;

        meta = root.optJSONObject("pagination");
        if (meta != null) return meta;

        JSONObject nestedData = root.optJSONObject("data");
        if (nestedData != null) {
            meta = nestedData.optJSONObject("meta");
            if (meta != null) return meta;
            meta = nestedData.optJSONObject("pagination");
            if (meta != null) return meta;
            if (nestedData.has("last_page") || nestedData.has("total")) {
                return nestedData;
            }
        }

        if (root.has("last_page") || root.has("total")) {
            return root;
        }
        return null;
    }

    private String buildDedupKey(JSONObject obj, int page, int index) {
        int id = obj.optInt("id", obj.optInt("item_id", 0));
        if (id > 0) return "ID_" + id;

        String epc = obj.optString("rfid_epc", "").trim();
        if (!epc.isEmpty() && !"null".equalsIgnoreCase(epc)) return "EPC_" + epc;

        String serial = obj.optString("serial_number", "").trim();
        if (!serial.isEmpty() && !"null".equalsIgnoreCase(serial)) return "SER_" + serial;

        String gtin = obj.optString("gtin13", "").trim();
        if (!gtin.isEmpty() && !"null".equalsIgnoreCase(gtin)) return "GTIN_" + gtin;

        return "ROW_" + page + "_" + index;
    }

    private void notifySyncComplete(int totalSynced) {
        List<SyncCallback> snapshot = new ArrayList<>(pendingCallbacks);
        pendingCallbacks.clear();
        for (SyncCallback cb : snapshot) {
            try {
                cb.onSyncComplete(totalSynced);
            } catch (Exception ignored) {
            }
        }
    }

    private void notifySyncError(String error) {
        List<SyncCallback> snapshot = new ArrayList<>(pendingCallbacks);
        pendingCallbacks.clear();
        for (SyncCallback cb : snapshot) {
            try {
                cb.onSyncError(error);
            } catch (Exception ignored) {
            }
        }
    }

    public void findItem(String code, ItemLookupCallback callback) {
        findItem(code, getActiveBranchId(), "inventory_audit", callback);
    }

    public void findItem(String code, int branchId, ItemLookupCallback callback) {
        findItem(code, branchId, "inventory_audit", callback);
    }

    public void findItem(String code, int branchId, String searchContext, ItemLookupCallback callback) {
        if (code == null || code.trim().isEmpty()) {
            if (callback != null) callback.onItemNotFound();
            return;
        }

        final String cleanCode = code.trim();

        executor.execute(() -> {
            try {
                Log.d(TAG, "🔍 findItem: code=" + cleanCode + ", branchId=" + branchId + ", ctx=" + searchContext);

                JSONObject cachedItem = itemCache.findItemComprehensive(cleanCode);
                if (cachedItem != null) {
                    int cachedBranchId = cachedItem.optInt("branch_id", -1);
                    if (cachedBranchId <= 0 || cachedBranchId == branchId) {
                        Log.i(TAG, "✅ Found in local cache: " + cleanCode + " (fromServer=false)");
                        if (callback != null) {
                            callback.onItemFound(cachedItem, false);
                        }
                        return;
                    }
                }

                JSONObject payload = new JSONObject();
                payload.put("epc", cleanCode);
                payload.put("serial_no", cleanCode);
                payload.put("branch_id", branchId);
                payload.put("context", searchContext != null ? searchContext : "inventory_audit");

                MiraApiClient.ApiResponse response = apiClient.searchPosItem(payload);

                if (response != null && response.isSuccess && response.data != null) {
                    JSONObject item = response.data.optJSONObject("item");
                    if (item != null) {
                        int itemBranchId = item.optInt("branch_id", -1);
                        if (itemBranchId <= 0 || itemBranchId == branchId) {
                            itemCache.cacheItem(cleanCode, item);
                            Log.i(TAG, "✅ Found on server: " + cleanCode + " (fromServer=true)");
                            if (callback != null) {
                                callback.onItemFound(item, true);
                            }
                            return;
                        }
                    }
                }

                JSONObject retryCached = itemCache.findItemComprehensive(cleanCode);
                if (retryCached != null) {
                    int retryBranchId = retryCached.optInt("branch_id", -1);
                    if (retryBranchId <= 0 || retryBranchId == branchId) {
                        Log.i(TAG, "✅ Found after retry: " + cleanCode);
                        if (callback != null) {
                            callback.onItemFound(retryCached, false);
                        }
                        return;
                    }
                }

                if (callback != null) {
                    callback.onItemNotFound();
                }

            } catch (Exception e) {
                Log.e(TAG, "findItem exception: " + e.getMessage(), e);
                try {
                    JSONObject cachedItem = itemCache.findItemComprehensive(cleanCode);
                    if (cachedItem != null) {
                        int cachedBranchId = cachedItem.optInt("branch_id", -1);
                        if (cachedBranchId <= 0 || cachedBranchId == branchId) {
                            if (callback != null) {
                                callback.onItemFound(cachedItem, false);
                            }
                            return;
                        }
                    }
                } catch (Exception ignored) {}

                if (callback != null) {
                    callback.onItemNotFound();
                }
            }
        });
    }

    private int getActiveBranchId() {
        try {
            return MiraBranchesManager.getInstance(context).getActiveBranchId();
        } catch (Exception e) {
            return 1;
        }
    }
}
