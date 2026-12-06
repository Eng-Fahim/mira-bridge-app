package com.example.uhf.application;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.room.Room;

import com.example.uhf.AppContext;
import com.example.uhf.api.MiraApiClient;
import com.example.uhf.database.InventoryDatabase;
import com.example.uhf.manager.AppCrashHandler;
import com.example.uhf.manager.AppRestartManager;
import com.example.uhf.manager.MiraBranchesManager;
import com.example.uhf.manager.MiraOrgProfileManager;
import com.example.uhf.manager.MiraServerConfig;
import com.example.uhf.manager.PermissionManager;
import com.example.uhf.manager.PermissionSyncManager;
import com.example.uhf.network.NetworkClient;
import com.example.uhf.tools.SessionManager;
import com.example.uhf.utils.MiraExecutorService;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

public class MiraApplication extends AppContext {

    private static final String TAG = "MiraApplication";
    private static final String DATABASE_NAME = "inventory_database";
    private static final String DEMO_WATERMARK_TAG = "MIRA_DEMO_WATERMARK";

    private static volatile MiraApplication instance;

    private volatile InventoryDatabase inventoryDatabase;
    private volatile NetworkClient networkClient;
    private volatile PermissionSyncManager PermissionSyncManager;
    private int startedActivitiesCount = 0;

    private final AtomicBoolean isRestarting = new AtomicBoolean(false);
    private final AtomicBoolean isInitialized = new AtomicBoolean(false);
    private final AtomicBoolean isInitializing = new AtomicBoolean(false);

    private final ReentrantLock dbLock = new ReentrantLock();
    private final CountDownLatch initLatch = new CountDownLatch(1);
    private volatile Runnable onInitComplete;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;

        registerActivityLifecycleCallbacks(
                new android.app.Application.ActivityLifecycleCallbacks() {
                    @Override
                    public void onActivityCreated(@NonNull Activity a, @Nullable Bundle s) {
                        enforceDemoProtection(a);
                    }

                    @Override
                    public void onActivityResumed(@NonNull Activity a) {
                        enforceDemoProtection(a);
                    }

                    @Override
                    public void onActivityStarted(@NonNull Activity a) {
                        enforceDemoProtection(a);
                        startedActivitiesCount++;
                        try {
                            SessionManager sm = new SessionManager(MiraApplication.this);
                            if (sm.isLoggedIn()) {
                                getPermissionSyncManager().startPolling();
                            }
                        } catch (Throwable t) {
                            Log.e(TAG, "Failed to start permissions polling", t);
                        }
                    }

                    @Override
                    public void onActivityStopped(@NonNull Activity a) {
                        startedActivitiesCount = Math.max(0, startedActivitiesCount - 1);
                        if (startedActivitiesCount == 0) {
                            try {
                                if (PermissionSyncManager != null) {
                                    PermissionSyncManager.stopPolling();
                                }
                            } catch (Throwable t) {
                                Log.e(TAG, "Failed to stop permissions polling", t);
                            }
                        }
                    }

                    @Override
                    public void onActivityPaused(@NonNull Activity a) {}

                    @Override
                    public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle s) {}

                    @Override
                    public void onActivityDestroyed(@NonNull Activity a) {}
                }
        );

        com.example.uhf.utils.MiraFileLogger.init(this);
        com.example.uhf.utils.MiraFileLogger.log("MiraApplication", "🚀 Application started");

        applySavedTheme();

        try {
            try {
                Thread.setDefaultUncaughtExceptionHandler(new AppCrashHandler(this));
            } catch (Throwable t) {
                Log.e(TAG, "AppCrashHandler init failed", t);
            }

            Log.i(TAG, "MiraApplication Started: onCreate()");
            initializeChainwaySdk();
            initializeExecutors();
            scheduleHeavyInit();
            Log.d(TAG, "MiraApplication onCreate finished — heavy init deferred");
        } catch (Throwable t) {
            Log.e(TAG, "onCreate catastrophic error", t);
        }

        try {
            SessionManager sm = new SessionManager(this);
            if (sm.hasActivationToken()) {
                com.example.uhf.license.HeartbeatScheduler.schedule(this);
                com.example.uhf.license.HeartbeatScheduler.triggerNow(this);
                Log.d("MiraApp", "✅ License heartbeat scheduled");
            } else {
                Log.d("MiraApp", "ℹ️ No license yet — heartbeat not started");
            }
        } catch (Exception e) {
            Log.e("MiraApp", "License init failed: " + e.getMessage(), e);
        }
    }

    private void enforceDemoProtection(@Nullable Activity activity) {
        if (activity == null) return;
        try {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } catch (Throwable ignored) {}

        try {
            View decorView = activity.getWindow().getDecorView();
            if (!(decorView instanceof ViewGroup)) return;
            ViewGroup root = (ViewGroup) decorView;
            if (root.findViewWithTag(DEMO_WATERMARK_TAG) != null) return;

            TextView watermark = new TextView(activity);
            watermark.setTag(DEMO_WATERMARK_TAG);
            watermark.setText("MIRA ID™ Demo • ميرا تكنولوجي");
            watermark.setTextColor(Color.argb(65, 245, 158, 11));
            watermark.setTextSize(12f);
            watermark.setTypeface(Typeface.DEFAULT_BOLD);
            watermark.setGravity(Gravity.BOTTOM | Gravity.START);
            watermark.setPadding(28, 0, 28, 96);
            watermark.setClickable(false);
            watermark.setFocusable(false);
            watermark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            );
            root.addView(watermark, params);
        } catch (Throwable ignored) {}
    }

    private void applySavedTheme() {
        try {
            SharedPreferences prefs = getSharedPreferences("app_theme", Context.MODE_PRIVATE);
            int mode = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            AppCompatDelegate.setDefaultNightMode(mode);
            Log.i(TAG, "✅ Theme applied from prefs: " + mode);
        } catch (Exception e) {
            Log.e(TAG, "Failed to apply saved theme", e);
            try {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            } catch (Exception ignored) {}
        }
    }

    private void scheduleHeavyInit() {
        try {
            final android.view.Choreographer choreographer = android.view.Choreographer.getInstance();
            choreographer.postFrameCallback(frameTimeNanos -> {
                Thread heavyThread = new Thread(this::runHeavyInit, "Mira-HeavyInit");
                heavyThread.setPriority(Thread.NORM_PRIORITY - 1);
                heavyThread.start();
            });
        } catch (Throwable t) {
            Log.e(TAG, "scheduleHeavyInit error — falling back to immediate", t);
            Thread t2 = new Thread(this::runHeavyInit, "Mira-HeavyInit-Fallback");
            t2.setPriority(Thread.NORM_PRIORITY - 1);
            t2.start();
        }
    }

    private void runHeavyInit() {
        if (!isInitializing.compareAndSet(false, true)) {
            Log.w(TAG, "Heavy init already in progress");
            return;
        }

        try {
            long start = System.currentTimeMillis();
            logDeviceInfo();
            initializeCoreServices();
            boolean dbOk = initializeDatabase();
            long elapsed = System.currentTimeMillis() - start;
            Log.d(TAG, "✅ Heavy init complete in " + elapsed + "ms (db=" + (dbOk ? "OK" : "FAIL") + ")");
            isInitialized.set(true);
        } catch (Throwable t) {
            Log.e(TAG, "❌ Heavy init error", t);
        } finally {
            isInitializing.set(false);
            initLatch.countDown();
            try {
                Runnable cb = onInitComplete;
                if (cb != null) {
                    new Handler(Looper.getMainLooper()).post(cb);
                }
            } catch (Throwable ignored) {}
        }
    }

    public boolean waitForInit(long timeoutMs) {
        try {
            return initLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public boolean isHeavyInitComplete() {
        return isInitialized.get();
    }

    public void registerInitCallback(@Nullable Runnable callback) {
        if (callback == null) return;
        if (isInitialized.get()) {
            new Handler(Looper.getMainLooper()).post(callback);
        } else {
            this.onInitComplete = callback;
        }
    }

    private void initializeChainwaySdk() {
        try {
            Log.i(TAG, "🔧 Initializing Chainway SDK...");
            try {
                Class<?> readerClass = Class.forName("com.rscja.deviceapi.RFIDWithUHFUART");
                Log.i(TAG, "✅ Chainway RFIDWithUHFUART class found: " + readerClass.getName());
            } catch (ClassNotFoundException e) {
                Log.w(TAG, "⚠️ Chainway SDK not found in classpath. Reader will fall back to simulator.");
            }

            String[] optionalClasses = {
                    "com.rscja.deviceapi.entity.UHFTAGInfo",
                    "com.imagealgorithmlab.fingerprint.FingerprintManager"
            };
            for (String className : optionalClasses) {
                try {
                    Class.forName(className);
                    Log.d(TAG, "✅ Found: " + className);
                } catch (ClassNotFoundException e) {
                    Log.d(TAG, "ℹ️ Optional class not present: " + className);
                }
            }
            Log.i(TAG, "✅ Chainway SDK initialization complete");
        } catch (Throwable t) {
            Log.e(TAG, "Chainway SDK init error", t);
        }
    }

    private void initializeExecutors() {
        try {
            MiraExecutorService.getInstance();
            Log.d(TAG, "✅ MiraExecutorService initialized");
        } catch (Throwable t) {
            Log.e(TAG, "❌ Failed to initialize MiraExecutorService", t);
        }
    }

    private void logDeviceInfo() {
        try {
            String versionName = "?";
            try {
                versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception ignored) {}

            String deviceInfo = String.format(
                    "Device: %s %s | Android: %s | App Version: %s",
                    Build.MANUFACTURER,
                    Build.MODEL,
                    Build.VERSION.RELEASE,
                    versionName
            );
            Log.i(TAG, "Device Info: " + deviceInfo);
        } catch (Throwable t) {
            Log.e(TAG, "logDeviceInfo error", t);
        }
    }

    private void initializeCoreServices() {
        Context appContext = getApplicationContext();
        try {
            Log.d(TAG, "Initializing Core Services (background)...");
            SessionManager sessionManager = new SessionManager(appContext);
            MiraServerConfig.getInstance(appContext);
            MiraApiClient.getInstance(appContext);
            MiraBranchesManager.getInstance(appContext);
            MiraOrgProfileManager.getInstance(appContext);
            PermissionManager.getInstance(appContext);

            PermissionSyncManager sync = getPermissionSyncManager();
            if (sessionManager.isLoggedIn()) {
                sync.checkNow(null);
            }
            Log.d(TAG, "✅ Core Services Initialized successfully");
        } catch (Throwable t) {
            Log.e(TAG, "❌ Error initializing core services", t);
        }
    }

    private boolean initializeDatabase() {
        dbLock.lock();
        try {
            if (inventoryDatabase != null && inventoryDatabase.isOpen()) {
                return true;
            }
            try {
                Log.d(TAG, "Building database...");
                inventoryDatabase = Room.databaseBuilder(
                                getApplicationContext(),
                                InventoryDatabase.class,
                                DATABASE_NAME
                        )
                        .fallbackToDestructiveMigration()
                        .build();
                Log.d(TAG, "✅ Database Initialized: Success");
                return true;
            } catch (Throwable t) {
                Log.e(TAG, "❌ Database initialization failed", t);
                inventoryDatabase = null;
                return false;
            }
        } finally {
            dbLock.unlock();
        }
    }

    @NonNull
    public NetworkClient getNetworkClient() {
        NetworkClient local = networkClient;
        if (local == null) {
            synchronized (this) {
                local = networkClient;
                if (local == null) {
                    local = new NetworkClient(MiraApiClient.getInstance(getApplicationContext()));
                    networkClient = local;
                }
            }
        }
        return local;
    }

    @NonNull
    public PermissionSyncManager getPermissionSyncManager() {
        PermissionSyncManager local = PermissionSyncManager;
        if (local == null) {
            synchronized (this) {
                local = PermissionSyncManager;
                if (local == null) {
                    local = PermissionSyncManager.getInstance(getApplicationContext(), getNetworkClient());
                    PermissionSyncManager = local;
                }
            }
        }
        return local;
    }

    @Nullable
    public InventoryDatabase getInventoryDatabase() {
        if (inventoryDatabase == null || !inventoryDatabase.isOpen()) {
            if (!initializeDatabase()) {
                Log.e(TAG, "getInventoryDatabase: init failed");
                return null;
            }
        }
        return inventoryDatabase;
    }

    public void getInventoryDatabaseAsync(@NonNull DatabaseCallback callback) {
        MiraExecutorService.getInstance().getBackgroundExecutor().execute(() -> {
            InventoryDatabase db = getInventoryDatabase();
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(db));
        });
    }

    public interface DatabaseCallback {
        void onResult(@Nullable InventoryDatabase db);
    }

    @NonNull
    public static MiraApplication getInstance() {
        MiraApplication local = instance;
        if (local == null) {
            synchronized (MiraApplication.class) {
                local = instance;
                if (local == null) {
                    AppContext ctx = AppContext.tryGetInstance();
                    if (ctx instanceof MiraApplication) {
                        local = (MiraApplication) ctx;
                        instance = local;
                    }
                }
            }
        }
        if (local == null) {
            throw new IllegalStateException(
                    "MiraApplication not initialized. Ensure it's declared in AndroidManifest.xml");
        }
        return local;
    }

    @Nullable
    public static MiraApplication tryGetInstance() {
        try {
            return getInstance();
        } catch (IllegalStateException e) {
            return null;
        }
    }

    public void cleanupOnRestart() {
        if (!isRestarting.compareAndSet(false, true)) {
            Log.w(TAG, "Restart already in progress");
            return;
        }
        try {
            Log.i(TAG, "Cleaning up application resources...");
            dbLock.lock();
            try {
                if (inventoryDatabase != null) {
                    try {
                        inventoryDatabase.close();
                        inventoryDatabase = null;
                        Log.d(TAG, "Database closed successfully");
                    } catch (Exception e) {
                        Log.e(TAG, "Error closing database", e);
                    }
                }
            } finally {
                dbLock.unlock();
            }
            Log.i(TAG, "Cleanup On Restart Completed");
        } catch (Throwable t) {
            Log.e(TAG, "Cleanup error", t);
        } finally {
            isRestarting.set(false);
        }
    }

    public void restartApp() {
        try {
            Log.i(TAG, "Manual restart requested");
            cleanupOnRestart();
            AppRestartManager.restartApp(this);
        } catch (Throwable t) {
            Log.e(TAG, "Restart app error", t);
        }
    }

    public synchronized void reinitializeDatabase() {
        dbLock.lock();
        try {
            if (inventoryDatabase != null) {
                try {
                    inventoryDatabase.close();
                } catch (Exception ignored) {}
                inventoryDatabase = null;
            }
        } finally {
            dbLock.unlock();
        }
        initializeDatabase();
    }

    @Override
    public void onTerminate() {
        Log.i(TAG, "Application Terminating: onTerminate()");
        super.onTerminate();
        dbLock.lock();
        try {
            if (inventoryDatabase != null) {
                try {
                    inventoryDatabase.close();
                    inventoryDatabase = null;
                } catch (Exception e) {
                    Log.e(TAG, "Error closing database", e);
                }
            }
        } finally {
            dbLock.unlock();
        }
        try {
            MiraExecutorService.getInstance().shutdown();
            Log.d(TAG, "Executor service shutdown");
        } catch (Exception e) {
            Log.e(TAG, "Executor shutdown error", e);
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        Log.w(TAG, "Low Memory Warning");
        try {
            dbLock.lock();
            try {
                if (inventoryDatabase != null && !inventoryDatabase.isOpen()) {
                    Log.w(TAG, "DB is closed — will reinitialize on next access");
                    inventoryDatabase = null;
                }
            } finally {
                dbLock.unlock();
            }
        } catch (Throwable t) {
            Log.e(TAG, "Low memory cleanup error", t);
        }
    }

    public boolean isAppHealthy() {
        try {
            dbLock.lock();
            try {
                if (inventoryDatabase != null && !inventoryDatabase.isOpen()) {
                    Log.w(TAG, "DB not open — attempting reinit");
                    inventoryDatabase = null;
                }
            } finally {
                dbLock.unlock();
            }

            try {
                MiraApiClient client = MiraApiClient.getInstance(getApplicationContext());
                if (client == null) {
                    Log.w(TAG, "API Client is null — attempting reinit");
                    MiraApiClient.getInstance(getApplicationContext());
                }
            } catch (Exception e) {
                Log.w(TAG, "API Client check error", e);
            }

            try {
                MiraExecutorService.getInstance();
            } catch (Exception e) {
                Log.w(TAG, "Executor check error", e);
                return false;
            }

            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Health check error", t);
            return false;
        }
    }

    @NonNull
    public String getHealthReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("🏥 MiraApplication Health\n");
        sb.append("─────────────\n");
        sb.append("Initialized: ").append(isInitialized.get()).append("\n");
        sb.append("Initializing: ").append(isInitializing.get()).append("\n");
        sb.append("Restarting: ").append(isRestarting.get()).append("\n");

        dbLock.lock();
        try {
            sb.append("DB: ").append(inventoryDatabase == null ? "null" :
                    (inventoryDatabase.isOpen() ? "OPEN" : "CLOSED")).append("\n");
        } finally {
            dbLock.unlock();
        }

        try {
            sb.append("Executor: ").append(
                    MiraExecutorService.getInstance().isHealthy() ? "OK" : "UNHEALTHY")
                    .append("\n");
        } catch (Exception e) {
            sb.append("Executor: ERROR\n");
        }

        return sb.toString();
    }

    @NonNull
    public PermissionSyncManager getPermissionsSync() {
        return getPermissionSyncManager();
    }
}
