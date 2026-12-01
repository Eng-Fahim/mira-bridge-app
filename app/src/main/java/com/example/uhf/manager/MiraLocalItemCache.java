package com.example.uhf.manager;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ✅ MiraLocalItemCache v2.1 — مخزن محلي آمن للخيوط وعالي الأداء
 */
public class MiraLocalItemCache {

    private static final String TAG = "MiraLocalItemCache";
    private static final String CACHE_PREFS = "mira_item_cache";
    private static final String ITEMS_KEY = "cached_items";
    private static final String LAST_SYNC_KEY = "last_sync_time";
    private static final long SAVE_DEBOUNCE_MS = 800L;

    private static volatile MiraLocalItemCache instance;

    private final SharedPreferences prefs;
    private final Map<String, JSONObject> itemCache = new ConcurrentHashMap<>();
    private final Map<String, JSONObject> uniqueItems = new ConcurrentHashMap<>();

    private final ExecutorService diskExecutor = Executors.newSingleThreadExecutor();
    private final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private final Runnable pendingSaveTask = this::saveCacheNow;

    // ==================== Singleton ====================

    public static MiraLocalItemCache getInstance(Context context) {
        if (instance == null) {
            synchronized (MiraLocalItemCache.class) {
                if (instance == null) {
                    instance = new MiraLocalItemCache(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private MiraLocalItemCache(Context context) {
        prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE);
        loadCache();
    }

    // ==================== Load ====================

    private void loadCache() {
        try {
            String json = prefs.getString(ITEMS_KEY, "{}");
            JSONObject allItems = new JSONObject(json);

            itemCache.clear();
            uniqueItems.clear();

            Iterator<String> keys = allItems.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject item = allItems.optJSONObject(key);
                if (item != null) {
                    registerItem(item);
                }
            }

            Log.d(TAG, "✅ Loaded " + uniqueItems.size()
                    + " unique items (indexed: " + itemCache.size() + ")");

        } catch (Exception e) {
            Log.e(TAG, "loadCache error: " + e.getMessage(), e);
        }
    }

    // ==================== Register Item ====================

    private void registerItem(JSONObject item) {
        if (item == null) return;

        try {
            String epc = item.optString("epc", "").trim();
            String rfidEpc = item.optString("rfid_epc", "").trim();
            String serial = item.optString("serial",
                    item.optString("serial_number", "")).trim();
            String gtin = item.optString("gtin",
                    item.optString("gtin13", "")).trim();
            String barcode = item.optString("barcode", "").trim();
            String id = item.optString("id",
                    item.optString("item_id", "")).trim();

            String primaryKey = !epc.isEmpty() ? epc
                    : (!serial.isEmpty() ? "SN:" + serial
                    : (!id.isEmpty() ? "ID:" + id
                    : "UNKNOWN:" + System.identityHashCode(item)));

            uniqueItems.put(primaryKey, item);

            if (!epc.isEmpty()) itemCache.put(epc, item);
            if (!rfidEpc.isEmpty() && !rfidEpc.equals(epc)) {
                itemCache.put(rfidEpc, item);
            }
            if (!serial.isEmpty()) itemCache.put(serial, item);
            if (!gtin.isEmpty()) itemCache.put(gtin, item);
            if (!barcode.isEmpty()) itemCache.put(barcode, item);
            if (!id.isEmpty()) itemCache.put(id, item);

        } catch (Exception e) {
            Log.e(TAG, "registerItem error: " + e.getMessage());
        }
    }

    // ==================== Cache Operations ====================

    public void cacheItem(String code, JSONObject item) {
        if (item == null) return;
        try {
            if (code != null && !code.trim().isEmpty()) {
                itemCache.put(code.trim(), item);
            }
            registerItem(item);
            scheduleSave();
        } catch (Exception e) {
            Log.e(TAG, "cacheItem error: " + e.getMessage(), e);
        }
    }

    public void cacheAllItems(JSONArray items) {
        if (items == null) return;
        try {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) {
                    registerItem(item);
                }
            }
            scheduleSave();
            Log.d(TAG, "✅ Cached " + items.length()
                    + " items, unique: " + uniqueItems.size());
        } catch (Exception e) {
            Log.e(TAG, "cacheAllItems error: " + e.getMessage(), e);
        }
    }

    // ==================== Lookup ====================

    public JSONObject findItemComprehensive(String code) {
        try {
            if (code == null || code.trim().isEmpty()) return null;
            String cleanCode = code.trim();

            JSONObject direct = itemCache.get(cleanCode);
            if (direct != null) return direct;

            for (Map.Entry<String, JSONObject> entry : itemCache.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(cleanCode)) {
                    return entry.getValue();
                }
            }

            for (JSONObject item : uniqueItems.values()) {
                if (matchesAnyField(item, cleanCode)) {
                    return item;
                }
            }
            return null;
        } catch (Exception e) {
            Log.e(TAG, "findItemComprehensive error: " + e.getMessage());
            return null;
        }
    }

    private boolean matchesAnyField(JSONObject item, String code) {
        String epc = item.optString("epc", "");
        String serial = item.optString("serial", item.optString("serial_number", ""));
        String gtin = item.optString("gtin", item.optString("gtin13", ""));
        String barcode = item.optString("barcode", "");
        String rfidEpc = item.optString("rfid_epc", "");
        String id = item.optString("id", item.optString("item_id", ""));

        return code.equalsIgnoreCase(epc)
                || code.equalsIgnoreCase(serial)
                || code.equalsIgnoreCase(gtin)
                || code.equalsIgnoreCase(barcode)
                || code.equalsIgnoreCase(rfidEpc)
                || code.equalsIgnoreCase(id);
    }

    private boolean matchesBranch(JSONObject item, int branchId) {
        if (branchId <= 0 || item == null) return true;
        int itemBranch = item.optInt("branch_id", 0);
        return itemBranch <= 0 || itemBranch == branchId;
    }

    public JSONObject findItem(String code) {
        return findItemComprehensive(code);
    }

    // ==================== Specialized Finders ====================

    public JSONObject findByEpc(String epc, int branchId) {
        if (epc == null || epc.trim().isEmpty()) return null;
        String clean = epc.trim();
        JSONObject item = itemCache.get(clean);
        if (item != null && matchesBranch(item, branchId)) return item;

        for (Map.Entry<String, JSONObject> e : itemCache.entrySet()) {
            if (e.getKey().equalsIgnoreCase(clean) && matchesBranch(e.getValue(), branchId)) {
                return e.getValue();
            }
        }
        return null;
    }

    public JSONObject findBySerialNumber(String serial, int branchId) {
        if (serial == null || serial.trim().isEmpty()) return null;
        String clean = serial.trim();
        for (JSONObject item : uniqueItems.values()) {
            if (!matchesBranch(item, branchId)) continue;
            String s = item.optString("serial", item.optString("serial_number", ""));
            if (s.equalsIgnoreCase(clean)) return item;
        }
        return null;
    }

    public JSONObject findByGtin(String gtin, int branchId) {
        if (gtin == null || gtin.trim().isEmpty()) return null;
        String clean = gtin.trim();
        for (JSONObject item : uniqueItems.values()) {
            if (!matchesBranch(item, branchId)) continue;
            String g = item.optString("gtin", item.optString("gtin13", ""));
            if (g.equalsIgnoreCase(clean)) return item;
        }
        return null;
    }

    public JSONObject findByBarcode(String barcode, int branchId) {
        if (barcode == null || barcode.trim().isEmpty()) return null;
        String clean = barcode.trim();
        for (JSONObject item : uniqueItems.values()) {
            if (!matchesBranch(item, branchId)) continue;
            String b = item.optString("barcode", "");
            if (b.equalsIgnoreCase(clean)) return item;
        }
        return null;
    }

    // ==================== Status Updates ====================

    public void markItemAsSold(String epc) {
        if (epc == null || epc.trim().isEmpty()) return;
        try {
            JSONObject item = findItemComprehensive(epc);
            if (item == null) {
                Log.w(TAG, "markItemAsSold: item not found: " + epc);
                return;
            }
            synchronized (item) {
                item.put("status", "sold");
                item.put("vault_status", "sold");
                item.put("last_update", System.currentTimeMillis());
            }
            scheduleSave();
        } catch (Exception e) {
            Log.e(TAG, "markItemAsSold error: " + e.getMessage(), e);
        }
    }

    public void markItemAsAvailable(String identifier) {
        if (identifier == null || identifier.trim().isEmpty()) return;
        try {
            String code = identifier.trim();
            prefs.edit()
                 .remove("sold_" + code)
                 .remove("item_sold_" + code)
                 .apply();

            JSONObject item = findItemComprehensive(code);
            if (item != null) {
                synchronized (item) {
                    item.put("status", "available");
                    item.put("vault_status", "in_stock");
                    item.put("is_refunded", true);
                    item.put("last_update", System.currentTimeMillis());
                }
                scheduleSave();
            }
        } catch (Exception e) {
            Log.e(TAG, "markItemAsAvailable error: " + e.getMessage(), e);
        }
    }

    // ==================== Save (Debounced + Background) ====================

    private void scheduleSave() {
        debounceHandler.removeCallbacks(pendingSaveTask);
        debounceHandler.postDelayed(pendingSaveTask, SAVE_DEBOUNCE_MS);
    }

    private void saveCacheNow() {
        diskExecutor.execute(() -> {
            try {
                JSONObject allItems = new JSONObject();
                for (Map.Entry<String, JSONObject> entry : uniqueItems.entrySet()) {
                    JSONObject val = entry.getValue();
                    if (val != null) {
                        synchronized (val) {
                            allItems.put(entry.getKey(), new JSONObject(val.toString()));
                        }
                    }
                }
                prefs.edit().putString(ITEMS_KEY, allItems.toString()).apply();
                Log.d(TAG, "💾 Saved " + uniqueItems.size() + " unique items to disk");
            } catch (Exception e) {
                Log.e(TAG, "saveCacheNow error: " + e.getMessage(), e);
            }
        });
    }

    // ==================== Utility ====================

    public List<JSONObject> getAllItems(int branchId) {
        if (branchId <= 0) {
            return new ArrayList<>(uniqueItems.values());
        }
        List<JSONObject> filtered = new ArrayList<>();
        for (JSONObject item : uniqueItems.values()) {
            if (matchesBranch(item, branchId)) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    public void updateLastSyncTime() {
        prefs.edit().putLong(LAST_SYNC_KEY, System.currentTimeMillis()).apply();
    }

    public long getLastSyncTime() {
        return prefs.getLong(LAST_SYNC_KEY, 0);
    }

    public int getCachedItemCount() {
        return uniqueItems.size();
    }

    public void clearCache() {
        debounceHandler.removeCallbacks(pendingSaveTask);
        itemCache.clear();
        uniqueItems.clear();
        prefs.edit().remove(ITEMS_KEY).apply();
        Log.d(TAG, "🗑️ Cache cleared");
    }
}
