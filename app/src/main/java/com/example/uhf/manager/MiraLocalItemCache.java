package com.example.uhf.manager;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * MiraLocalItemCache v3.0 — مخزن محلي موثوق وآمن للخيوط لكتالوج MIRA ID™
 * • حفظ ذرّي على ملف مستقل في الذاكرة الداخلية مع استيراد تلقائي من SharedPreferences
 * • تنظيف كامل للمفاتيح القديمة عند التحديث أو الحذف لتفادي بقاء قطع قديمة
 * • إشعار فوري للمستمعين (OnCacheUpdatedListener) لتحديث شاشات الجرد لحظياً
 */
public class MiraLocalItemCache {

    private static final String TAG = "MiraLocalItemCache";
    private static final String META_PREFS = "mira_item_cache_meta";
    private static final String LEGACY_PREFS = "mira_item_cache";
    private static final String LEGACY_ITEMS_KEY = "cached_items";
    private static final String LAST_SYNC_KEY = "last_sync_time";
    private static final String CACHE_FILE_NAME = "mira_items_catalog_v3.json";
    private static final String TEMP_FILE_NAME = "mira_items_catalog_v3.tmp";
    private static final long SAVE_DEBOUNCE_MS = 600L;

    public interface OnCacheUpdatedListener {
        void onCacheUpdated(int branchId, int totalUniqueItems);
    }

    private static volatile MiraLocalItemCache instance;

    private final Context appContext;
    private final SharedPreferences metaPrefs;
    private final File cacheFile;
    private final File tempFile;

    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock(true);
    private final Map<String, JSONObject> uniqueItems = new LinkedHashMap<>();
    private final Map<String, JSONObject> itemCache = new LinkedHashMap<>();
    private final Map<String, Set<String>> primaryKeyToIndexKeys = new LinkedHashMap<>();

    private final CopyOnWriteArrayList<OnCacheUpdatedListener> listeners = new CopyOnWriteArrayList<>();

    private final ExecutorService diskExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "MiraCache-DiskIO");
        t.setDaemon(true);
        return t;
    });

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable pendingSaveTask = this::saveCacheToDiskAsync;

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
        this.appContext = context;
        this.metaPrefs = context.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE);
        File dir = context.getFilesDir();
        this.cacheFile = new File(dir, CACHE_FILE_NAME);
        this.tempFile = new File(dir, TEMP_FILE_NAME);
        loadCacheOnInit();
    }

    public void addOnCacheUpdatedListener(OnCacheUpdatedListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeOnCacheUpdatedListener(OnCacheUpdatedListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    private void notifyCacheUpdated(int branchId) {
        int count = getCachedItemCount();
        Runnable dispatch = () -> {
            for (OnCacheUpdatedListener l : listeners) {
                try {
                    l.onCacheUpdated(branchId, count);
                } catch (Exception e) {
                    Log.w(TAG, "Listener error: " + e.getMessage());
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatch.run();
        } else {
            mainHandler.post(dispatch);
        }
    }

    private String safeString(JSONObject obj, String... keys) {
        if (obj == null || keys == null) return "";
        for (String key : keys) {
            if (key == null || !obj.has(key) || obj.isNull(key)) continue;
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

    private JSONObject cloneJsonObject(JSONObject src) {
        if (src == null) return null;
        try {
            return new JSONObject(src.toString());
        } catch (Exception e) {
            return src;
        }
    }

    private void loadCacheOnInit() {
        rwLock.writeLock().lock();
        try {
            uniqueItems.clear();
            itemCache.clear();
            primaryKeyToIndexKeys.clear();

            String loadedJson = null;
            if (cacheFile.exists() && cacheFile.length() > 0L) {
                loadedJson = readUtf8File(cacheFile);
            }

            if (loadedJson == null || loadedJson.trim().isEmpty()) {
                SharedPreferences legacy = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE);
                String legacyJson = legacy.getString(LEGACY_ITEMS_KEY, null);
                if (legacyJson != null && !legacyJson.trim().isEmpty() && !"{}".equals(legacyJson.trim())) {
                    loadedJson = legacyJson;
                    long legacySync = legacy.getLong(LAST_SYNC_KEY, 0L);
                    if (legacySync > 0L && metaPrefs.getLong(LAST_SYNC_KEY, 0L) == 0L) {
                        metaPrefs.edit().putLong(LAST_SYNC_KEY, legacySync).apply();
                    }
                }
            }

            if (loadedJson != null && !loadedJson.trim().isEmpty()) {
                JSONObject root = new JSONObject(loadedJson);
                Iterator<String> keys = root.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    JSONObject item = root.optJSONObject(k);
                    if (item != null && !isSoftDeleted(item)) {
                        registerItemLocked(item, null);
                    }
                }
            }

            Log.d(TAG, "✅ Loaded " + uniqueItems.size() + " unique items (index size: " + itemCache.size() + ")");
        } catch (Exception e) {
            Log.e(TAG, "loadCacheOnInit error: " + e.getMessage(), e);
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    private String readUtf8File(File file) {
        StringBuilder sb = new StringBuilder();
        try (FileInputStream fis = new FileInputStream(file);
             InputStreamReader isr = new InputStreamReader(fis, StandardCharsets.UTF_8);
             BufferedReader br = new BufferedReader(isr)) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, "readUtf8File error: " + e.getMessage());
            return null;
        }
    }

    private void removePrimaryKeyLocked(String primaryKey) {
        if (primaryKey == null || primaryKey.isEmpty()) return;
        uniqueItems.remove(primaryKey);
        Set<String> idxKeys = primaryKeyToIndexKeys.remove(primaryKey);
        if (idxKeys != null) {
            for (String ik : idxKeys) {
                JSONObject current = itemCache.get(ik);
                if (current != null && buildPrimaryKey(current).equals(primaryKey)) {
                    itemCache.remove(ik);
                }
            }
        }
    }

    private void addIndexKeyLocked(String primaryKey, String rawValue, JSONObject item) {
        if (rawValue == null) return;
        String clean = rawValue.trim();
        if (clean.isEmpty() || "null".equalsIgnoreCase(clean)) return;
        String upper = clean.toUpperCase(Locale.ROOT);

        Set<String> tracked = primaryKeyToIndexKeys.computeIfAbsent(primaryKey, k -> new HashSet<>());
        itemCache.put(clean, item);
        tracked.add(clean);

        itemCache.put(upper, item);
        tracked.add(upper);
    }

    private String buildPrimaryKey(JSONObject item) {
        String id = safeString(item, "id", "item_id");
        String epc = safeString(item, "rfid_epc", "epc_final", "epc");
        String tid = safeString(item, "tag_tid", "tid");
        String serial = safeString(item, "serial_number", "serial");
        String gtin = safeString(item, "gtin13", "gtin");
        int branchId = item.optInt("branch_id", 0);
        String branchPrefix = branchId > 0 ? ("B" + branchId + ":") : "";

        String baseKey;
        if (!id.isEmpty() && !"0".equals(id)) {
            baseKey = "ID:" + id.toUpperCase(Locale.ROOT);
        } else if (!epc.isEmpty()) {
            baseKey = "EPC:" + epc.toUpperCase(Locale.ROOT);
        } else if (!tid.isEmpty()) {
            baseKey = "TID:" + tid.toUpperCase(Locale.ROOT);
        } else if (!serial.isEmpty()) {
            baseKey = "SN:" + serial.toUpperCase(Locale.ROOT);
        } else if (!gtin.isEmpty()) {
            baseKey = "GTIN:" + gtin.toUpperCase(Locale.ROOT);
        } else {
            baseKey = "HASH:" + Integer.toHexString(item.toString().hashCode());
        }
        return branchPrefix + baseKey;
    }

    private void registerItemLocked(JSONObject rawItem, String extraCode) {
        if (rawItem == null) return;
        JSONObject item = cloneJsonObject(rawItem);
        if (item == null) return;

        String id = safeString(item, "id", "item_id");
        String epc = safeString(item, "rfid_epc", "epc_final", "epc");
        String tid = safeString(item, "tag_tid", "tid");
        String serial = safeString(item, "serial_number", "serial");
        String gtin = safeString(item, "gtin13", "gtin");
        String barcode = safeString(item, "barcode");
        int branchId = item.optInt("branch_id", 0);
        String branchPrefix = branchId > 0 ? ("B" + branchId + ":") : "";

        String primaryKey = buildPrimaryKey(item);

        if (isSoftDeleted(item)) {
            removePrimaryKeyLocked(primaryKey);
            if (!id.isEmpty()) removePrimaryKeyLocked(branchPrefix + "ID:" + id.toUpperCase(Locale.ROOT));
            if (!epc.isEmpty()) removePrimaryKeyLocked(branchPrefix + "EPC:" + epc.toUpperCase(Locale.ROOT));
            if (!tid.isEmpty()) removePrimaryKeyLocked(branchPrefix + "TID:" + tid.toUpperCase(Locale.ROOT));
            if (!serial.isEmpty()) removePrimaryKeyLocked(branchPrefix + "SN:" + serial.toUpperCase(Locale.ROOT));
            return;
        }

        // إزالة أي سجل سابق لنفس القطعة قبل معرفة ID الثابت لمنع التكرار
        if (!id.isEmpty() && !"0".equals(id)) {
            if (!epc.isEmpty()) removePrimaryKeyLocked(branchPrefix + "EPC:" + epc.toUpperCase(Locale.ROOT));
            if (!tid.isEmpty()) removePrimaryKeyLocked(branchPrefix + "TID:" + tid.toUpperCase(Locale.ROOT));
            if (!serial.isEmpty()) removePrimaryKeyLocked(branchPrefix + "SN:" + serial.toUpperCase(Locale.ROOT));
            if (!gtin.isEmpty()) removePrimaryKeyLocked(branchPrefix + "GTIN:" + gtin.toUpperCase(Locale.ROOT));
        }

        removePrimaryKeyLocked(primaryKey);
        uniqueItems.put(primaryKey, item);

        addIndexKeyLocked(primaryKey, epc, item);
        addIndexKeyLocked(primaryKey, tid, item);
        addIndexKeyLocked(primaryKey, serial, item);
        addIndexKeyLocked(primaryKey, gtin, item);
        addIndexKeyLocked(primaryKey, barcode, item);
        if (!id.isEmpty() && !"0".equals(id)) {
            addIndexKeyLocked(primaryKey, id, item);
        }
        if (extraCode != null && !extraCode.trim().isEmpty() && !"null".equalsIgnoreCase(extraCode.trim())) {
            addIndexKeyLocked(primaryKey, extraCode, item);
        }
    }

    public void cacheItem(String code, JSONObject item) {
        if (item == null) return;
        int branchId = item.optInt("branch_id", 0);
        rwLock.writeLock().lock();
        try {
            registerItemLocked(item, code);
        } finally {
            rwLock.writeLock().unlock();
        }
        scheduleSave();
        notifyCacheUpdated(branchId);
    }

    public void cacheAllItems(JSONArray items) {
        if (items == null) return;
        rwLock.writeLock().lock();
        try {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null) {
                    registerItemLocked(item, null);
                }
            }
            Log.d(TAG, "✅ Cached " + items.length() + " items, unique: " + uniqueItems.size());
        } finally {
            rwLock.writeLock().unlock();
        }
        scheduleSave();
        notifyCacheUpdated(0);
    }

    public void replaceBranchItems(int branchId, JSONArray items) {
        if (branchId <= 0) {
            cacheAllItems(items);
            return;
        }
        rwLock.writeLock().lock();
        try {
            clearBranchLocked(branchId);
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject raw = items.optJSONObject(i);
                    if (raw != null) {
                        JSONObject copy = cloneJsonObject(raw);
                        if (copy != null) {
                            if (!copy.has("branch_id") || copy.isNull("branch_id") || copy.optInt("branch_id", 0) <= 0) {
                                copy.put("branch_id", branchId);
                            }
                            registerItemLocked(copy, null);
                        }
                    }
                }
            }
            Log.d(TAG, "✅ Replaced branch " + branchId + " cache, unique total: " + uniqueItems.size());
        } catch (Exception e) {
            Log.e(TAG, "replaceBranchItems error: " + e.getMessage(), e);
        } finally {
            rwLock.writeLock().unlock();
        }
        scheduleSave();
        notifyCacheUpdated(branchId);
    }

    public void clearBranch(int branchId) {
        if (branchId <= 0) return;
        rwLock.writeLock().lock();
        try {
            clearBranchLocked(branchId);
        } finally {
            rwLock.writeLock().unlock();
        }
        scheduleSave();
        notifyCacheUpdated(branchId);
    }

    private void clearBranchLocked(int branchId) {
        List<String> keysToRemove = new ArrayList<>();
        for (Map.Entry<String, JSONObject> entry : uniqueItems.entrySet()) {
            JSONObject obj = entry.getValue();
            if (obj != null && obj.optInt("branch_id", 0) == branchId) {
                keysToRemove.add(entry.getKey());
            }
        }
        for (String pk : keysToRemove) {
            removePrimaryKeyLocked(pk);
        }

        List<String> staleIndexKeys = new ArrayList<>();
        for (Map.Entry<String, JSONObject> entry : itemCache.entrySet()) {
            JSONObject obj = entry.getValue();
            if (obj != null && obj.optInt("branch_id", 0) == branchId) {
                staleIndexKeys.add(entry.getKey());
            }
        }
        for (String ik : staleIndexKeys) {
            itemCache.remove(ik);
        }
    }

    public JSONObject findItemComprehensive(String code) {
        if (code == null || code.trim().isEmpty()) return null;
        String cleanCode = code.trim();
        String upperCode = normalizeKey(cleanCode);
        if (upperCode.isEmpty()) return null;

        rwLock.readLock().lock();
        try {
            JSONObject direct = itemCache.get(cleanCode);
            if (direct != null) return cloneJsonObject(direct);

            JSONObject upperMatch = itemCache.get(upperCode);
            if (upperMatch != null) return cloneJsonObject(upperMatch);

            for (JSONObject item : uniqueItems.values()) {
                if (matchesAnyField(item, upperCode)) {
                    return cloneJsonObject(item);
                }
            }
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    private boolean matchesAnyField(JSONObject item, String upperCode) {
        if (item == null || upperCode.isEmpty()) return false;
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

        rwLock.readLock().lock();
        try {
            JSONObject item = itemCache.get(clean);
            if (item != null && matchesBranch(item, branchId)) return cloneJsonObject(item);

            item = itemCache.get(upper);
            if (item != null && matchesBranch(item, branchId)) return cloneJsonObject(item);

            for (JSONObject candidate : uniqueItems.values()) {
                if (!matchesBranch(candidate, branchId)) continue;
                String cEpc = normalizeKey(safeString(candidate, "rfid_epc", "epc_final", "epc"));
                if (upper.equals(cEpc)) {
                    return cloneJsonObject(candidate);
                }
            }
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public JSONObject findBySerialNumber(String serial, int branchId) {
        String upper = normalizeKey(serial);
        if (upper.isEmpty()) return null;

        rwLock.readLock().lock();
        try {
            for (JSONObject item : uniqueItems.values()) {
                if (!matchesBranch(item, branchId)) continue;
                String s = normalizeKey(safeString(item, "serial_number", "serial"));
                if (upper.equals(s)) return cloneJsonObject(item);
            }
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public JSONObject findByGtin(String gtin, int branchId) {
        String upper = normalizeKey(gtin);
        if (upper.isEmpty()) return null;

        rwLock.readLock().lock();
        try {
            for (JSONObject item : uniqueItems.values()) {
                if (!matchesBranch(item, branchId)) continue;
                String g = normalizeKey(safeString(item, "gtin13", "gtin"));
                if (upper.equals(g)) return cloneJsonObject(item);
            }
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public JSONObject findByBarcode(String barcode, int branchId) {
        String upper = normalizeKey(barcode);
        if (upper.isEmpty()) return null;

        rwLock.readLock().lock();
        try {
            for (JSONObject item : uniqueItems.values()) {
                if (!matchesBranch(item, branchId)) continue;
                String b = normalizeKey(safeString(item, "barcode", "gtin13", "gtin"));
                if (upper.equals(b)) return cloneJsonObject(item);
            }
            return null;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void markItemAsSold(String epc) {
        if (epc == null || epc.trim().isEmpty()) return;
        String upper = normalizeKey(epc);
        int branchId = 0;
        boolean updated = false;

        rwLock.writeLock().lock();
        try {
            JSONObject target = findRawItemLocked(upper);
            if (target != null) {
                JSONObject copy = cloneJsonObject(target);
                if (copy != null) {
                    copy.put("status", "sold");
                    copy.put("vault_status", "sold");
                    copy.put("last_update", System.currentTimeMillis());
                    branchId = copy.optInt("branch_id", 0);
                    registerItemLocked(copy, epc);
                    updated = true;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "markItemAsSold error: " + e.getMessage(), e);
        } finally {
            rwLock.writeLock().unlock();
        }

        if (updated) {
            scheduleSave();
            notifyCacheUpdated(branchId);
        }
    }

    public void markItemAsAvailable(String identifier) {
        if (identifier == null || identifier.trim().isEmpty()) return;
        String code = identifier.trim();
        String upper = normalizeKey(code);
        int branchId = 0;
        boolean updated = false;

        metaPrefs.edit()
                .remove("sold_" + code)
                .remove("item_sold_" + code)
                .apply();

        rwLock.writeLock().lock();
        try {
            JSONObject target = findRawItemLocked(upper);
            if (target != null) {
                JSONObject copy = cloneJsonObject(target);
                if (copy != null) {
                    copy.put("status", "available");
                    copy.put("vault_status", "in_stock");
                    copy.put("is_refunded", true);
                    copy.put("last_update", System.currentTimeMillis());
                    branchId = copy.optInt("branch_id", 0);
                    registerItemLocked(copy, code);
                    updated = true;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "markItemAsAvailable error: " + e.getMessage(), e);
        } finally {
            rwLock.writeLock().unlock();
        }

        if (updated) {
            scheduleSave();
            notifyCacheUpdated(branchId);
        }
    }

    private JSONObject findRawItemLocked(String upperCode) {
        if (upperCode.isEmpty()) return null;
        JSONObject direct = itemCache.get(upperCode);
        if (direct != null) return direct;
        for (JSONObject item : uniqueItems.values()) {
            if (matchesAnyField(item, upperCode)) {
                return item;
            }
        }
        return null;
    }

    private void scheduleSave() {
        Runnable task = () -> {
            mainHandler.removeCallbacks(pendingSaveTask);
            mainHandler.postDelayed(pendingSaveTask, SAVE_DEBOUNCE_MS);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }

    private void saveCacheToDiskAsync() {
        final String serializedPayload;
        final int count;

        rwLock.readLock().lock();
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, JSONObject> entry : uniqueItems.entrySet()) {
                JSONObject val = entry.getValue();
                if (val != null) {
                    root.put(entry.getKey(), val);
                }
            }
            count = uniqueItems.size();
            serializedPayload = root.toString();
        } catch (Exception e) {
            Log.e(TAG, "serialize cache error: " + e.getMessage(), e);
            return;
        } finally {
            rwLock.readLock().unlock();
        }

        if (diskExecutor.isShutdown()) return;
        diskExecutor.execute(() -> {
            try {
                byte[] bytes = serializedPayload.getBytes(StandardCharsets.UTF_8);
                try (FileOutputStream fos = new FileOutputStream(tempFile, false)) {
                    fos.write(bytes);
                    fos.flush();
                    fos.getFD().sync();
                }
                if (cacheFile.exists() && !cacheFile.delete()) {
                    Log.w(TAG, "Could not remove old cache file before replace");
                }
                if (!tempFile.renameTo(cacheFile)) {
                    try (FileOutputStream fos = new FileOutputStream(cacheFile, false)) {
                        fos.write(bytes);
                        fos.flush();
                    }
                }
                Log.d(TAG, "💾 Saved " + count + " unique items atomically to disk");
            } catch (Exception e) {
                Log.e(TAG, "saveCacheToDiskAsync error: " + e.getMessage(), e);
            }
        });
    }

    public List<JSONObject> getAllItems(int branchId) {
        rwLock.readLock().lock();
        try {
            List<JSONObject> result = new ArrayList<>();
            for (JSONObject item : uniqueItems.values()) {
                if (branchId <= 0 || matchesBranch(item, branchId)) {
                    JSONObject copy = cloneJsonObject(item);
                    if (copy != null) result.add(copy);
                }
            }
            return result;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void updateLastSyncTime() {
        metaPrefs.edit().putLong(LAST_SYNC_KEY, System.currentTimeMillis()).apply();
    }

    public long getLastSyncTime() {
        return metaPrefs.getLong(LAST_SYNC_KEY, 0L);
    }

    public int getCachedItemCount() {
        rwLock.readLock().lock();
        try {
            return uniqueItems.size();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void clearCache() {
        mainHandler.removeCallbacks(pendingSaveTask);
        rwLock.writeLock().lock();
        try {
            uniqueItems.clear();
            itemCache.clear();
            primaryKeyToIndexKeys.clear();
        } finally {
            rwLock.writeLock().unlock();
        }
        if (!diskExecutor.isShutdown()) {
            diskExecutor.execute(() -> {
                if (tempFile.exists()) {
                    //noinspection ResultIgnored
                    tempFile.delete();
                }
                if (cacheFile.exists()) {
                    //noinspection ResultIgnored
                    cacheFile.delete();
                }
            });
        }
        appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(LEGACY_ITEMS_KEY)
                .apply();
        Log.d(TAG, "🗑️ Cache cleared");
        notifyCacheUpdated(0);
    }
}
