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
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * MiraLocalItemCache v2.3 — مخزن محلي آمن للخيوط مع معالجة قيم null وتوحيد المفتاح الأساسي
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

    private String safeString(JSONObject obj, String... keys) {
        if (obj == null) return "";
        for (String key : keys) {
            if (!obj.has(key) || obj.isNull(key)) continue;
            String val = obj.optString(key, "").trim();
            if (!val.isEmpty() && !"null".equalsIgnoreCase(val)) {
                return val;
            }
        }
        return "";
    }

    private String normalizeKey(String raw) {
        if (raw == null) return "";
        String clean = raw.trim();
        if (clean.isEmpty() || "null".equalsIgnoreCase(clean)) return "";
        return clean.toUpperCase(Locale.ROOT);
    }

    private boolean isSoftDeleted(JSONObject item) {
        if (item == null) return true;
        String deletedAt = safeString(item, "deleted_at");
        if (!deletedAt.isEmpty()) return true;
        String status = safeString(item, "vault_status", "status").toLowerCase(Locale.ROOT);
        return "deleted".equals(status);
    }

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
                if (item != null && !isSoftDeleted(item)) {
                    registerItem(item);
                }
            }

            Log.d(TAG, "✅ Loaded " + uniqueItems.size()
                    + " unique items (indexed: " + itemCache.size() + ")");
        } catch (Exception e) {
            Log.e(TAG, "loadCache error: " + e.getMessage(), e);
        }
    }

    private void indexValue(String rawValue, JSONObject item) {
        String clean = rawValue != null ? rawValue.trim() : "";
        if (clean.isEmpty() || "null".equalsIgnoreCase(clean)) return;
        itemCache.put(clean, item);
        itemCache.put(clean.toUpperCase(Locale.ROOT), item);
    }

    private void registerItem(JSONObject item) {
        if (item == null) return;

        try {
            String id = safeString(item, "id", "item_id");
            String epc = safeString(item, "rfid_epc", "epc_final", "epc");
            String tid = safeString(item, "tag_tid", "tid");
            String serial = safeString(item, "serial_number", "serial");
            String gtin = safeString(item, "gtin13", "gtin");
            String barcode = safeString(item, "barcode");
            int branchId = item.optInt("branch_id", 0);
            String branchPrefix = branchId > 0 ? ("B" + branchId + ":") : "";

            // إذا كانت القطعة محذوفة منطقياً، نزيلها من الكاش
            if (isSoftDeleted(item)) {
                if (!id.isEmpty()) uniqueItems.remove(branchPrefix + "ID:" + id.toUpperCase(Locale.ROOT));
                if (!epc.isEmpty()) uniqueItems.remove(branchPrefix + "EPC:" + epc.toUpperCase(Locale.ROOT));
                if (!serial.isEmpty()) uniqueItems.remove(branchPrefix + "SN:" + serial.toUpperCase(Locale.ROOT));
                return;
            }

            // المفتاح الأساسي يعتمد على id الثابت أولاً لمنع التكرار عند تشفير القطعة لاحقاً
            String baseKey;
            if (!id.isEmpty() && !"0".equals(id)) {
                baseKey = "ID:" + id.toUpperCase(Locale.ROOT);
                // تنظيف أي مفاتيح قديمة أُنشئت قبل معرفة id
                if (!epc.isEmpty()) uniqueItems.remove(branchPrefix + "EPC:" + epc.toUpperCase(Locale.ROOT));
                if (!serial.isEmpty()) uniqueItems.remove(branchPrefix + "SN:" + serial.toUpperCase(Locale.ROOT));
            } else if (!epc.isEmpty()) {
                baseKey = "EPC:" + epc.toUpperCase(Locale.ROOT);
            } else if (!serial.isEmpty()) {
                baseKey = "SN:" + serial.toUpperCase(Locale.ROOT);
            } else if (!gtin.isEmpty()) {
                baseKey = "GTIN:" + gtin.toUpperCase(Locale.ROOT);
            } else {
                baseKey = "UNKNOWN:" + System.identityHashCode(item);
            }

            String primaryKey = branchPrefix + baseKey;
            uniqueItems.put(primaryKey, item);

            indexValue(epc, item);
            indexValue(tid, item);
            indexValue(serial, item);
            indexValue(gtin, item);
            indexValue(barcode, item);
            if (!"0".equals(id)) {
                indexValue(id, item);
            }

        } catch (Exception e) {
            Log.e(TAG, "registerItem error: " + e.getMessage());
        }
    }

    public void cacheItem(String code, JSONObject item) {
        if (item == null) return;
        try {
            if (code != null && !code.trim().isEmpty() && !"null".equalsIgnoreCase(code.trim())) {
                indexValue(code, item);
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

    public void replaceBranchItems(int branchId, JSONArray items) {
        if (branchId <= 0) {
            cacheAllItems(items);
            return;
        }
        try {
            clearBranch(branchId);
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    if (item != null) {
                        if (!item.has("branch_id") || item.isNull("branch_id") || item.optInt("branch_id", 0) <= 0) {
                            item.put("branch_id", branchId);
                        }
                        registerItem(item);
                    }
                }
            }
            scheduleSave();
            Log.d(TAG, "✅ Replaced branch " + branchId + " cache, unique total: " + uniqueItems.size());
        } catch (Exception e) {
            Log.e(TAG, "replaceBranchItems error: " + e.getMessage(), e);
        }
    }

    public void clearBranch(int branchId) {
        if (branchId <= 0) return;
        List<String> keysToRemove = new ArrayList<>();
        for (Map.Entry<String, JSONObject> entry : uniqueItems.entrySet()) {
            JSONObject obj = entry.getValue();
            if (obj != null && obj.optInt("branch_id", 0) == branchId) {
                keysToRemove.add(entry.getKey());
            }
        }
        for (String k : keysToRemove) {
            uniqueItems.remove(k);
        }

        List<String> indexKeysToRemove = new ArrayList<>();
        for (Map.Entry<String, JSONObject> entry : itemCache.entrySet()) {
            JSONObject obj = entry.getValue();
            if (obj != null && obj.optInt("branch_id", 0) == branchId) {
                indexKeysToRemove.add(entry.getKey());
            }
        }
        for (String k : indexKeysToRemove) {
            itemCache.remove(k);
        }
    }

    public JSONObject findItemComprehensive(String code) {
        try {
            if (code == null || code.trim().isEmpty()) return null;
            String cleanCode = code.trim();
            String upperCode = normalizeKey(cleanCode);
            if (upperCode.isEmpty()) return null;

            JSONObject direct = itemCache.get(cleanCode);
            if (direct != null) return direct;

            JSONObject upperMatch = itemCache.get(upperCode);
            if (upperMatch != null) return upperMatch;

            for (JSONObject item : uniqueItems.values()) {
                if (matchesAnyField(item, upperCode)) {
                    return item;
                }
            }
            return null;
        } catch (Exception e) {
            Log.e(TAG, "findItemComprehensive error: " + e.getMessage());
            return null;
        }
    }

    private boolean matchesAnyField(JSONObject item, String upperCode) {
        if (upperCode.isEmpty()) return false;
        String epc = normalizeKey(safeString(item, "rfid_epc", "epc_final", "epc"));
        String tid = normalizeKey(safeString(item, "tag_tid", "tid"));
        String serial = normalizeKey(safeString(item, "serial_number", "serial"));
        String gtin = normalizeKey(safeString(item, "gtin13", "gtin"));
        String barcode = normalizeKey(safeString(item, "barcode"));
        String id = normalizeKey(safeString(item, "id", "item_id"));

        return upperCode.equals(epc)
                || upperCode.equals(tid)
                || upperCode.equals(serial)
                || upperCode.equals(gtin)
                || upperCode.equals(barcode)
                || upperCode.equals(id);
    }

    private boolean matchesBranch(JSONObject item, int branchId) {
        if (branchId <= 0 || item == null) return true;
        int itemBranch = item.optInt("branch_id", 0);
        return itemBranch <= 0 || itemBranch == branchId;
    }

    public JSONObject findItem(String code) {
        return findItemComprehensive(code);
    }

    public JSONObject findByEpc(String epc, int branchId) {
        String upper = normalizeKey(epc);
        if (upper.isEmpty()) return null;
        String clean = epc.trim();

        JSONObject item = itemCache.get(clean);
        if (item != null && matchesBranch(item, branchId)) return item;

        item = itemCache.get(upper);
        if (item != null && matchesBranch(item, branchId)) return item;

        for (JSONObject candidate : uniqueItems.values()) {
            if (!matchesBranch(candidate, branchId)) continue;
            String cEpc = normalizeKey(safeString(candidate, "rfid_epc", "epc_final", "epc"));
            if (upper.equals(cEpc)) {
                return candidate;
            }
        }
        return null;
    }

    public JSONObject findBySerialNumber(String serial, int branchId) {
        String upper = normalizeKey(serial);
        if (upper.isEmpty()) return null;
        for (JSONObject item : uniqueItems.values()) {
            if (!matchesBranch(item, branchId)) continue;
            String s = normalizeKey(safeString(item, "serial_number", "serial"));
            if (upper.equals(s)) return item;
        }
        return null;
    }

    public JSONObject findByGtin(String gtin, int branchId) {
        String upper = normalizeKey(gtin);
        if (upper.isEmpty()) return null;
        for (JSONObject item : uniqueItems.values()) {
            if (!matchesBranch(item, branchId)) continue;
            String g = normalizeKey(safeString(item, "gtin13", "gtin"));
            if (upper.equals(g)) return item;
        }
        return null;
    }

    public JSONObject findByBarcode(String barcode, int branchId) {
        String upper = normalizeKey(barcode);
        if (upper.isEmpty()) return null;
        for (JSONObject item : uniqueItems.values()) {
            if (!matchesBranch(item, branchId)) continue;
            String b = normalizeKey(safeString(item, "barcode", "gtin13", "gtin"));
            if (upper.equals(b)) return item;
        }
        return null;
    }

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
            registerItem(item);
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
                registerItem(item);
                scheduleSave();
            }
        } catch (Exception e) {
            Log.e(TAG, "markItemAsAvailable error: " + e.getMessage(), e);
        }
    }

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
