package com.example.uhf.manager;

import android.content.Context;
import android.util.Log;

import com.example.uhf.api.MiraApiClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MiraItemSyncManager v2.1 — مزامنة آمنة للكتالوج والبحث المحلي للجرد ونقاط البيع
 */
public class MiraItemSyncManager {

    private static final String TAG = "MiraItemSyncManager";
    private static volatile MiraItemSyncManager instance;

    private final Context context;
    private final MiraApiClient apiClient;
    private final MiraLocalItemCache itemCache;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean isSyncing = new AtomicBoolean(false);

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
        if (!isSyncing.compareAndSet(false, true)) {
            Log.d(TAG, "Already syncing, skipping duplicate request");
            return;
        }

        executor.execute(() -> {
            try {
                Log.d(TAG, "🔄 Starting full item sync for branch=" + branchId);

                JSONArray collectedItems = new JSONArray();
                int page = 1;
                int perPage = 200;
                boolean hasMore = true;

                while (hasMore) {
                    String endpoint = "/branches/" + branchId
                            + "/inventory/items?page=" + page
                            + "&per_page=" + perPage;

                    MiraApiClient.ApiResponse response = apiClient.getWithAuth(endpoint);

                    if (response != null && response.isSuccess && response.data != null) {
                        JSONArray pageItems = response.data.optJSONArray("items");
                        if (pageItems == null) {
                            pageItems = response.data.optJSONArray("data");
                        }

                        if (pageItems != null && pageItems.length() > 0) {
                            for (int i = 0; i < pageItems.length(); i++) {
                                JSONObject obj = pageItems.optJSONObject(i);
                                if (obj != null) {
                                    collectedItems.put(obj);
                                }
                            }
                            page++;
                            if (pageItems.length() < perPage) {
                                hasMore = false;
                            }
                        } else {
                            hasMore = false;
                        }
                    } else {
                        String err = (response != null && response.error != null)
                                ? response.error
                                : "Failed to sync items on page " + page;
                        throw new Exception(err);
                    }
                }

                if (collectedItems.length() > 0) {
                    itemCache.cacheAllItems(collectedItems);
                }
                itemCache.updateLastSyncTime();

                int totalSynced = collectedItems.length();
                Log.d(TAG, "✅ Synced " + totalSynced + " items for branch=" + branchId);

                if (callback != null) {
                    callback.onSyncComplete(totalSynced);
                }

            } catch (Exception e) {
                Log.e(TAG, "syncAllItems error: " + e.getMessage(), e);
                if (callback != null) {
                    callback.onSyncError(e.getMessage() != null ? e.getMessage() : "Sync error");
                }
            } finally {
                isSyncing.set(false);
            }
        });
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
