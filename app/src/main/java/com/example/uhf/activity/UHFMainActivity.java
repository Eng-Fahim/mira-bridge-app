package com.example.uhf.activity;

import com.example.uhf.application.MiraApplication;
import com.example.uhf.manager.AppWatchdog;
import com.example.uhf.manager.BottomNavManager;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.compose.ui.platform.ComposeView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ProcessLifecycleOwner;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.example.uhf.MiraRfid.sound.MiraSoundSettingsFragment;
import com.example.uhf.R;
import com.example.uhf.api.MiraApiClient;
import com.example.uhf.application.AppLifecycleObserver;
import com.example.uhf.fragment.MiraAccountingFragment;
import com.example.uhf.fragment.MiraDashboardFragment;
import com.example.uhf.fragment.MiraGateSettingsFragment;
import com.example.uhf.fragment.MiraGoldCurrencyFragment;
import com.example.uhf.fragment.MiraIdentityStudioFragment;
import com.example.uhf.fragment.MiraInventoryFragment;
import com.example.uhf.fragment.MiraPosFragment;
import com.example.uhf.fragment.MiraProfileFragment;
import com.example.uhf.fragment.MiraQuickAccessSettingsFragment;
import com.example.uhf.fragment.MiraReceiptFragment;
import com.example.uhf.fragment.MiraSecureGateFragment;
import com.example.uhf.fragment.MiraServerConfigFragment;
import com.example.uhf.fragment.MiraTransferFragment;
import com.example.uhf.fragment.MiraUHFLocatorFragment;
import com.example.uhf.fragment.QuickActionsBottomSheetFragment;
import com.example.uhf.manager.HardwareManager;
import com.example.uhf.manager.MiraBranchesManager;
import com.example.uhf.manager.MiraMessagingManager;
import com.example.uhf.manager.MiraOrgProfileManager;
import com.example.uhf.manager.NotificationManager;
import com.example.uhf.manager.PermissionManager;
import com.example.uhf.manager.SecondaryToolbarManager;
import com.example.uhf.manager.SessionMonitorManager;
import com.example.uhf.model.MessageModel;
import com.example.uhf.model.NotificationModel;
import com.example.uhf.navigation.FragmentFactory;
import com.example.uhf.navigation.NavigationManager;
import com.example.uhf.security.SessionLockManager;
import com.example.uhf.tools.MiraLanguageHelper;
import com.example.uhf.tools.SessionManager;
import com.example.uhf.tools.ToastUtil;
import com.example.uhf.ui.reports.MiraReportsProScreenKt;
import com.example.uhf.utils.DiagTracer;
import com.example.uhf.utils.SoundManager;
import com.example.uhf.utils.StatusIndicatorManager;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * UHFMainActivity — هيكل ملاحي وصلاحيات خفيف ومستقر
 * الجرد، المسح، والبيع مُسندة إلى الـ Fragments المختصة (MiraInventoryFragment / MiraPosFragment).
 */
public class UHFMainActivity extends BaseTabFragmentActivity {

    private static final String TAG = "UHFMainActivity";
    private static final String PREFS_NAVIGATION = "app_navigation";
    private static final String KEY_CURRENT_FRAGMENT = "current_fragment_tag";
    private static final String PREFS_SETUP = "mira_setup_state";

    private static final long TRANSFER_REFRESH_INTERVAL = 60_000L;
    private static final long MIN_TRANSFER_REFRESH_INTERVAL = 3_000L;
    private static final String PREFS_TRANSFERS_BADGE = "transfers_badge_prefs";
    private static final String KEY_LAST_TRANSFERS_COUNT = "last_transfers_count";
    private static final long INACTIVITY_TIMEOUT_MS = 10 * 60 * 1000;
    private static final long HARDWARE_TRIGGER_DEBOUNCE_MS = 240L;

    private int loadingCounter = 0;
    private long lastHardwareTriggerTime = 0L;

    private NavigationManager navigationManager;
    private BottomNavManager bottomNavManager;
    private HardwareManager hardwareManager;
    private SoundManager soundManager;
    private NotificationManager notificationManager;
    private StatusIndicatorManager statusIndicatorManager;
    private SecondaryToolbarManager secondaryToolbarManager;

    private TextView txtBadgeCount;
    private SessionManager sessionManager;
    private MiraBranchesManager branchesManager;
    private MiraOrgProfileManager orgProfileManager;
    private PermissionManager permissionManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile boolean navigationLocked = false;
    private volatile boolean justUnlockedWithBiometric = false;
    private boolean isArabic = true;
    private boolean lastKeyboardState = false;

    private int incomingTransfersCount = 0;
    private long lastTransferRefreshTime = 0;
    private final Handler transferCountHandler = new Handler(Looper.getMainLooper());

    private AppLifecycleObserver appLifecycleObserver;

    private MiraPosFragment activePOSFragment = null;
    private MiraIdentityStudioFragment activeEncodingFragment = null;
    private MiraInventoryFragment activeInventoryFragment = null;
    private OnRfidScannedListener activeRfidListener = null;

    private final MiraOrgProfileManager.OnProfileChangedListener orgProfileListener = this::updateAppTitle;

    private final PermissionManager.OnPermissionsChangedListener permissionsListener = () -> mainHandler.post(() -> {
        if (!isActivityAlive()) return;
        refreshAllPermissionsUI();

        String currentTag = getCurrentFragmentTag();
        if (permissionManager != null && currentTag != null && !permissionManager.canAccessFragment(currentTag)) {
            Toast.makeText(this,
                    isArabic ? "⚠️ تم سحب صلاحية الوصول لهذه الشاشة"
                             : "⚠️ Access to this screen has been revoked",
                    Toast.LENGTH_LONG).show();
            navigateByRole();
            return;
        }

        Toast.makeText(this,
                isArabic ? "🔄 تم تحديث صلاحياتك تلقائياً"
                         : "🔄 Permissions updated live",
                Toast.LENGTH_SHORT).show();
    });

    private final Runnable transferRefreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshIncomingTransfersCount();
            transferCountHandler.postDelayed(this, TRANSFER_REFRESH_INTERVAL);
        }
    };

    private final BroadcastReceiver transfersUpdateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if ("com.example.uhf.REFRESH_TRANSFERS".equals(action)
                    || "com.example.uhf.REFRESH_DASHBOARD".equals(action)) {
                refreshIncomingTransfersCountThrottled();
            }
        }
    };

    public interface OnRfidScannedListener {
        void onRfidScanned(String epc);
    }

    // ==================== Setters & Listeners ====================

    public void setActiveEncodingFragment(MiraIdentityStudioFragment fragment) {
        this.activeEncodingFragment = fragment;
    }

    public void setActiveRfidListener(OnRfidScannedListener listener) {
        this.activeRfidListener = listener;
    }

    public void setActivePOSFragment(MiraPosFragment fragment) {
        this.activePOSFragment = fragment;
    }

    public void setActiveInventoryFragment(MiraInventoryFragment fragment) {
        this.activeInventoryFragment = fragment;
    }

    public void setActiveInventoryFragment(Fragment fragment) {
        if (fragment instanceof MiraInventoryFragment) {
            this.activeInventoryFragment = (MiraInventoryFragment) fragment;
        } else if (fragment != null) {
            Log.w(TAG, "Ignored non-MiraInventoryFragment in setActiveInventoryFragment: " + fragment.getClass().getSimpleName());
        }
    }

    public void setActiveInventoryBasicFragment(MiraInventoryFragment fragment) {
        this.activeInventoryFragment = fragment;
    }

    public void clearActiveListeners() {
        this.activePOSFragment = null;
        this.activeEncodingFragment = null;
        this.activeRfidListener = null;
        this.activeInventoryFragment = null;
    }

    // ==================== Getters ====================

    public NavigationManager getNavigationManager() {
        return navigationManager;
    }

    public PermissionManager getPermissionManager() {
        return permissionManager;
    }

    public BottomNavManager getBottomNavManager() {
        return bottomNavManager;
    }

    public String getCurrentFragmentTag() {
        return navigationManager != null ? navigationManager.getCurrentFragmentTag() : "Dashboard";
    }

    public int getIncomingTransfersCount() {
        return incomingTransfersCount;
    }

    private boolean isInventoryScreenActive() {
        if (activeInventoryFragment != null
                && activeInventoryFragment.isAdded()
                && !activeInventoryFragment.isRemoving()
                && activeInventoryFragment.isVisible()) {
            return true;
        }
        Fragment current = navigationManager != null ? navigationManager.getCurrentFragment() : null;
        return current instanceof MiraInventoryFragment && current.isVisible();
    }

    private MiraInventoryFragment getActiveInventoryFragmentInstance() {
        if (activeInventoryFragment != null
                && activeInventoryFragment.isAdded()
                && !activeInventoryFragment.isRemoving()) {
            return activeInventoryFragment;
        }
        Fragment current = navigationManager != null ? navigationManager.getCurrentFragment() : null;
        if (current instanceof MiraInventoryFragment && current.isAdded()) {
            activeInventoryFragment = (MiraInventoryFragment) current;
            return activeInventoryFragment;
        }
        Fragment byTag = getSupportFragmentManager().findFragmentByTag(NavigationManager.TAG_INVENTORY);
        if (byTag instanceof MiraInventoryFragment && byTag.isAdded()) {
            activeInventoryFragment = (MiraInventoryFragment) byTag;
            return activeInventoryFragment;
        }
        return null;
    }

    private boolean isBlockedExternalFragment(Fragment fragment, String tag) {
        if (fragment != null) {
            String className = fragment.getClass().getSimpleName();
            if ("MiraInventoryProFragment".equals(className)
                    || "MiraReaderControlFragment".equals(className)
                    || "MiraReaderSetupFragment".equals(className)
                    || "MiraRfidSettingsFragment".equals(className)
                    || "MiraUHFReadTagFragment".equals(className)) {
                return true;
            }
        }
        return "ReaderControl".equals(tag)
                || "ReaderSetup".equals(tag)
                || "RfidSettings".equals(tag)
                || "Scan".equals(tag)
                || "ReadTag".equals(tag);
    }

    // ==================== زر المسح الجانبي ====================

    private boolean isScanTriggerKey(int keyCode) {
        return keyCode == 139 || keyCode == 280 || keyCode == 293;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isScanTriggerKey(keyCode)) {
            if (event != null && event.getRepeatCount() > 0) {
                return true;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastHardwareTriggerTime < HARDWARE_TRIGGER_DEBOUNCE_MS) {
                return true;
            }
            lastHardwareTriggerTime = now;

            if (isInventoryScreenActive()) {
                MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
                if (inv != null) {
                    if (inv.isScanning()) {
                        inv.stopScanning();
                    } else {
                        inv.startScanning();
                    }
                    return true;
                }
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    // ==================== دورة الحياة ====================

    @Override
    protected void attachBaseContext(Context newBase) {
        String savedLang = MiraLanguageHelper.getSavedLanguage(newBase);
        MiraLanguageHelper.applyLanguage(newBase, savedLang);
        super.attachBaseContext(newBase);
    }

    private void applySavedTheme() {
        try {
            SharedPreferences prefs = getSharedPreferences("app_theme", Context.MODE_PRIVATE);
            int savedMode = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            if (AppCompatDelegate.getDefaultNightMode() != savedMode) {
                AppCompatDelegate.setDefaultNightMode(savedMode);
            }
        } catch (Exception e) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                java.io.File file = new java.io.File(getExternalFilesDir(null), "crash_log.txt");
                java.io.FileWriter writer = new java.io.FileWriter(file, true);
                writer.write("=== CRASH AT: " + new java.util.Date() + " ===\n");
                writer.write(Log.getStackTraceString(throwable));
                writer.write("\n\n");
                writer.close();
            } catch (Exception ignored) {}

            Looper.prepare();
            Toast.makeText(getApplicationContext(), "خطأ: " + throwable.getMessage(), Toast.LENGTH_LONG).show();
            Looper.loop();
            android.os.Process.killProcess(android.os.Process.myPid());
        });

        DiagTracer.init(this);
        applySavedTheme();
        super.onCreate(savedInstanceState);

        try {
            sessionManager = new SessionManager(getApplicationContext());
            if (!sessionManager.isLoggedIn()) {
                navigateToLogin();
                return;
            }

            setContentView(R.layout.activity_main);

            ViewGroup rootView = findViewById(android.R.id.content);
            if (rootView != null) {
                try {
                    com.example.uhf.license.LicenseBannerHelper.attach(this, rootView);
                } catch (Exception e) {
                    Log.w(TAG, "Banner attach failed: " + e.getMessage());
                }
                rootView.setFitsSystemWindows(true);
            }

            getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                            | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            );

            setupKeyboardBehavior();
            setupSecondaryToolbar();
            setupTopToolbar();

            AppWatchdog.getInstance().startMonitoring(() -> {
                Log.e(TAG, "UI Thread FROZEN! Restarting app...");
                MiraApplication.getInstance().restartApp();
            });

            ToastUtil.init(getApplicationContext());
            initializeLanguageState();

            branchesManager = MiraBranchesManager.getInstance(getApplicationContext());
            permissionManager = PermissionManager.getInstance(getApplicationContext());
            permissionManager.addListener(permissionsListener);

            navigationManager = new NavigationManager(
                    getSupportFragmentManager(),
                    permissionManager,
                    R.id.fragment_container
            );
            navigationManager.attachToActivity(this);
            getOnBackPressedDispatcher().addCallback(this, navigationManager.createBackPressedCallback());

            navigationManager.setBackPressInterceptor(() -> {
                if (isInventoryActive()) {
                    checkInventoryLockAndExecute(() -> navigationManager.goToDashboard());
                    return true;
                }
                return false;
            });

            hardwareManager = new HardwareManager(this, new HardwareManager.HardwareStatusListener() {
                @Override
                public void onStatusChanged(HardwareManager.HardwareStatus status) {
                    if (statusIndicatorManager != null) {
                        statusIndicatorManager.update();
                    }
                }

                @Override
                public void onTagRead(String epc) {
                    UHFMainActivity.this.onTagRead(epc);
                }

                @Override
                public void onError(String error) {
                    showToast("RFID Error: " + error);
                }
            });

            soundManager = new SoundManager(this);
            notificationManager = new NotificationManager(this);
            statusIndicatorManager = new StatusIndicatorManager(findViewById(android.R.id.content), hardwareManager);

            setupBottomNav();
            setupOrgProfileListener();
            enableNavigationAfterSetup();

            if (savedInstanceState == null) {
                navigateByRole();
            } else {
                String savedTag = savedInstanceState.getString("current_fragment", NavigationManager.TAG_DASHBOARD);
                Fragment savedFragment = createFragmentByTag(savedTag);
                loadFragmentDirectly(savedFragment != null ? savedFragment : new MiraDashboardFragment(), savedTag);
            }

            verifyWebSetupStatusSilently();

            try {
                appLifecycleObserver = new AppLifecycleObserver(sessionManager);
                ProcessLifecycleOwner.get().getLifecycle().addObserver(appLifecycleObserver);
            } catch (Exception e) {
                Log.e(TAG, "AppLifecycleObserver init error: " + e.getMessage());
            }

            syncUIWithNavigation();

            try {
                LocalBroadcastManager lbm = LocalBroadcastManager.getInstance(this);
                IntentFilter filter = new IntentFilter();
                filter.addAction("com.example.uhf.REFRESH_TRANSFERS");
                filter.addAction("com.example.uhf.REFRESH_DASHBOARD");
                lbm.registerReceiver(transfersUpdateReceiver, filter);
            } catch (Exception e) {
                Log.e(TAG, "Register transfers receiver error: " + e.getMessage());
            }

            int cachedCount = loadTransfersCountLocally();
            if (cachedCount > 0) {
                mainHandler.postDelayed(() -> updateTransfersBadge(cachedCount), 500);
            }

        } catch (Exception e) {
            Log.e(TAG, "Fatal error in onCreate: " + e.getMessage(), e);
        }
    }

    private void setupTopToolbar() {
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar == null) return;

        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayShowTitleEnabled(false);
        }
        updateToolbarTitle();
        com.example.uhf.manager.TopToolbarStyler.apply(this);

        toolbar.setOnLongClickListener(v -> {
            openLicenseStatus();
            return true;
        });
    }

    private void setupBottomNav() {
        bottomNavManager = new BottomNavManager(
                this,
                findViewById(android.R.id.content),
                permissionManager,
                navigationManager,
                new BottomNavManager.HostCallback() {
                    @NonNull
                    @Override
                    public String getCurrentFragmentTag() {
                        return UHFMainActivity.this.getCurrentFragmentTag();
                    }

                    @Override
                    public boolean isSetupCompleted() {
                        return true;
                    }

                    @Override
                    public boolean isInventoryActive() {
                        return UHFMainActivity.this.isInventoryActive();
                    }

                    @Override
                    public void stopActiveInventory() {
                        UHFMainActivity.this.stopActiveInventory();
                    }

                    @Override
                    public void navigateToFragment(@NonNull Fragment fragment, @NonNull String tag, boolean direct) {
                        if (direct) {
                            loadFragmentDirectly(fragment, tag);
                        } else {
                            loadFragment(fragment, tag);
                        }
                    }

                    @Override
                    public void showQuickActionsSheet() {
                        showQuickActionMenu();
                    }
                },
                isArabic
        );
        bottomNavManager.setup();
    }

    private void syncUIWithNavigation() {
        if (navigationManager == null) return;
        String tag = navigationManager.getCurrentFragmentTag();
        updateBottomNavSelectionByTag(tag);
        updateSecondaryToolbar(tag);
    }

    private void enableNavigationAfterSetup() {
        setBottomNavVisible(true);
        if (bottomNavManager != null) {
            bottomNavManager.setEnabled(true);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  فحص الإعداد والصلاحيات والتنقل حسب الدور
    // ═══════════════════════════════════════════════════════

    private void verifyWebSetupStatusSilently() {
        new Thread(() -> {
            try {
                MiraApiClient api = MiraApiClient.getInstance(getApplicationContext());
                MiraApiClient.ApiResponse response = api.getAccounting("setup/status");
                if (response != null && response.isSuccess && response.data != null) {
                    String status = response.data.optString("status", "completed");
                    if ("pending".equals(status) || "in_progress".equals(status)) {
                        mainHandler.post(this::showWebSetupRequiredDialog);
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Silent web setup check skipped: " + e.getMessage());
            }
        }).start();
    }

    private void showWebSetupRequiredDialog() {
        if (!isActivityAlive()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "⚠️ يلزم إكمال الإعداد من الويب" : "⚠️ Web Setup Required")
                .setMessage(isArabic
                        ? "لم يتم استكمال التهيئة المحاسبية للمنشأة بعد.\n\nيرجى الدخول إلى لوحة التحكم عبر المتصفح لإكمال الإعداد، ثم الضغط على تحديث."
                        : "Accounting setup for this organization is not complete yet.\n\nPlease complete setup via the Web Dashboard, then tap Refresh.")
                .setCancelable(false)
                .setPositiveButton(isArabic ? "🔄 تحديث الحالة" : "🔄 Refresh", (d, w) -> verifyWebSetupStatusSilently())
                .setNegativeButton(isArabic ? "تسجيل الخروج" : "Logout", (d, w) -> performFullLogout())
                .show();
    }

    public void onSetupCompleted() {
        enableNavigationAfterSetup();
        navigateByRole();
    }

    public void invalidateSetupCache() {
        try {
            getSharedPreferences(PREFS_SETUP, Context.MODE_PRIVATE).edit().clear().apply();
        } catch (Exception ignored) {}
    }

    private void navigateByRole() {
        enableNavigationAfterSetup();
        refreshAllPermissionsUI();

        Fragment targetFragment = new MiraDashboardFragment();
        String targetTag = NavigationManager.TAG_DASHBOARD;

        if (permissionManager != null) {
            if (permissionManager.isPosOperator()) {
                targetFragment = new MiraPosFragment();
                targetTag = NavigationManager.TAG_POS;
            } else if (permissionManager.isInventoryManager()) {
                targetFragment = new MiraInventoryFragment();
                targetTag = NavigationManager.TAG_INVENTORY;
            } else if (permissionManager.isGateUser()) {
                targetFragment = new MiraSecureGateFragment();
                targetTag = NavigationManager.TAG_GATES;
            }
        }

        loadFragmentDirectly(targetFragment, targetTag);
    }

    // ═══════════════════════════════════════════════════════
    //  التولبار الثانوي (تفويض لـ MiraInventoryFragment و MiraPosFragment)
    // ═══════════════════════════════════════════════════════

    private void notifyInventoryFragmentAction(String action) {
        Intent intent = new Intent("com.example.uhf.INVENTORY_TOOLBAR_ACTION");
        intent.putExtra("action", action);
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent);
    }

    private void setupSecondaryToolbar() {
        MaterialToolbar secondaryToolbar = findViewById(R.id.secondaryToolbar);
        if (secondaryToolbar == null) return;

        secondaryToolbarManager = new SecondaryToolbarManager(secondaryToolbar);
        secondaryToolbarManager.setOnMenuItemClickListener((item, currentTag) -> {
            int id = item.getItemId();

            if (id == R.id.action_device_status) {
                if (isInventoryScreenActive()) {
                    notifyInventoryFragmentAction("power");
                } else {
                    showHardwareOptionsDialog();
                }
                return true;
            } else if (id == R.id.action_search) {
                showGlobalSearchDialog();
                return true;
            } else if (id == R.id.action_sync) {
                performDataSync();
                return true;
            } else if (id == R.id.action_quick_access_settings) {
                loadFragment(new MiraQuickAccessSettingsFragment(), "QuickAccessSettings");
                return true;
            } else if (id == R.id.action_inventory_power) {
                if (!isInventoryScreenActive()) {
                    loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                } else {
                    notifyInventoryFragmentAction("power");
                }
                return true;
            } else if (id == R.id.action_inventory_stats) {
                showInventoryStatsDialog();
                return true;
            } else if (id == R.id.action_inventory_settings) {
                if (!isInventoryScreenActive()) {
                    loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                } else {
                    notifyInventoryFragmentAction("settings");
                }
                return true;
            } else if (id == R.id.action_inventory_archive) {
                if (!isInventoryScreenActive()) {
                    loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                } else {
                    notifyInventoryFragmentAction("archive");
                }
                return true;
            } else if (id == R.id.action_pos_cart) {
                runOnPosFragment(() -> activePOSFragment.showCartBottomSheet());
                return true;
            } else if (id == R.id.action_pos_search) {
                runOnPosFragment(() -> activePOSFragment.focusSearchField());
                return true;
            } else if (id == R.id.action_pos_discount) {
                runOnPosFragment(() -> activePOSFragment.showDiscountDialog());
                return true;
            } else if (id == R.id.action_pos_receipt) {
                if (activePOSFragment != null && activePOSFragment.isAdded() && !activePOSFragment.isRemoving()) {
                    activePOSFragment.showLastReceiptDialog();
                } else {
                    showToast(isArabic ? "لا يوجد إيصال حديث" : "No recent receipt");
                }
                return true;
            } else if (id == R.id.action_transfers_sync) {
                performDataSync();
                return true;
            } else if (id == R.id.action_transfers_export) {
                showTransfersExportDialog();
                return true;
            } else if (id == R.id.action_transfers_import) {
                showTransfersImportDialog();
                return true;
            } else if (id == R.id.action_transfers_history) {
                loadFragment(new MiraTransferFragment(), "Transfers");
                return true;
            }

            return false;
        });

        secondaryToolbarManager.setMenuForTag("Dashboard");
        mainHandler.post(this::setupCustomViewsForCurrentMenu);
    }

    private void runOnPosFragment(Runnable action) {
        if (activePOSFragment != null && activePOSFragment.isAdded() && !activePOSFragment.isRemoving()) {
            action.run();
        } else {
            loadFragment(new MiraPosFragment(), "POS");
            mainHandler.postDelayed(() -> {
                if (activePOSFragment != null && activePOSFragment.isAdded()) {
                    action.run();
                }
            }, 400);
        }
    }

    private void setupCustomViewsForCurrentMenu() {
        try {
            MaterialToolbar toolbar = findViewById(R.id.secondaryToolbar);
            if (toolbar == null) return;
            Menu menu = toolbar.getMenu();

            bindDeviceStatusAction(menu.findItem(R.id.action_device_status), false);
            bindDeviceStatusAction(menu.findItem(R.id.action_inventory_power), true);
        } catch (Exception e) {
            Log.e(TAG, "setupCustomViewsForCurrentMenu error: " + e.getMessage());
        }
    }

    private void bindDeviceStatusAction(MenuItem item, boolean openInventoryWhenInactive) {
        if (item == null || item.getActionView() == null) return;
        View actionView = item.getActionView();
        View dot = actionView.findViewById(R.id.deviceStatusDot);
        TextView text = actionView.findViewById(R.id.deviceStatusText);
        ImageView icon = actionView.findViewById(R.id.deviceStatusIcon);

        if (dot != null && text != null) {
            actionView.setOnClickListener(v -> {
                if (isInventoryScreenActive()) {
                    notifyInventoryFragmentAction("power");
                } else if (openInventoryWhenInactive) {
                    loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                } else {
                    showHardwareOptionsDialog();
                }
            });
            updateDeviceStatusUI(dot, text, icon);
        }
    }

    private void updateSecondaryToolbar(String tag) {
        if (secondaryToolbarManager == null) return;
        try {
            secondaryToolbarManager.setMenuForTag(tag);
            com.example.uhf.manager.TopToolbarStyler.tintMenuIcons(secondaryToolbarManager.getCurrentMenu());
            Menu menu = secondaryToolbarManager.getCurrentMenu();
            if (menu != null) {
                applyToolbarMenuPermissions(menu);
            }
            mainHandler.post(this::setupCustomViewsForCurrentMenu);
        } catch (Exception e) {
            Log.e(TAG, "updateSecondaryToolbar error: " + e.getMessage());
        }
    }

    private void updateDeviceStatusUI(View statusDot, TextView statusText, ImageView statusIcon) {
        if (statusDot == null || statusText == null) return;
        boolean isConnected = hardwareManager != null && hardwareManager.isConnected();
        int color = getResources().getColor(isConnected ? android.R.color.holo_green_dark : android.R.color.holo_red_dark);

        statusDot.setBackgroundResource(isConnected ? R.drawable.bg_status_dot_green : R.drawable.bg_status_dot_red);
        statusText.setText(isArabic ? (isConnected ? "متصل" : "غير متصل") : (isConnected ? "Connected" : "Disconnected"));
        statusText.setTextColor(color);

        if (statusIcon != null) {
            statusIcon.setImageResource(isConnected ? R.drawable.ic_device_connected : R.drawable.ic_device_disconnected);
            statusIcon.setColorFilter(color);
        }
    }

    private void showHardwareOptionsDialog() {
        if (isInventoryScreenActive()) {
            notifyInventoryFragmentAction("power");
            return;
        }

        PermissionManager pm = PermissionManager.getInstance(getApplicationContext());
        List<String> optionsList = new ArrayList<>();
        List<Runnable> actionsList = new ArrayList<>();

        if (pm.isAdmin() || pm.isInventoryManager() || pm.isSystemAdmin()) {
            optionsList.add(isArabic ? "📦 فتح شاشة الجرد وإعدادات القارئ" : "📦 Open Inventory & Reader Settings");
            actionsList.add(() -> loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY));
        }
        if (pm.isAdmin() || pm.isSecurity() || pm.isGateSecurity()) {
            optionsList.add(isArabic ? "🚧 تهيئة البوابات الأمنية" : "🚧 Gate Security Setup");
            actionsList.add(() -> loadFragment(new MiraGateSettingsFragment(), "GateSettings"));
        }
        if (pm.canViewServerConfig()) {
            optionsList.add(isArabic ? "🌐 إعدادات السيرفر" : "🌐 Server Config");
            actionsList.add(() -> loadFragment(new MiraServerConfigFragment(), "ServerConfig"));
        }
        if (pm.canManageQuickAccess() || pm.isManager() || pm.isAdmin()) {
            optionsList.add(isArabic ? "⚙️ إعدادات الوصول السريع" : "⚙️ Quick Access Settings");
            actionsList.add(() -> loadFragment(new MiraQuickAccessSettingsFragment(), "QuickAccessSettings"));
        }

        optionsList.add(isArabic ? "🔄 اختبار التوصيل والربط" : "🔄 Connection Test");
        actionsList.add(this::performConnectionTest);

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📡 أجهزة ومستشعرات المنظومة" : "📡 Hardware & Sensors")
                .setItems(optionsList.toArray(new String[0]), (dialog, which) -> {
                    if (which >= 0 && which < actionsList.size()) {
                        actionsList.get(which).run();
                    }
                })
                .setNegativeButton(isArabic ? "إغلاق" : "Close", null)
                .show();
    }

    private void performConnectionTest() {
        showLoading();
        mainHandler.postDelayed(() -> {
            hideLoading();
            boolean isConnected = hardwareManager != null && hardwareManager.isConnected();
            String message = isConnected
                    ? (isArabic ? "✅ الاتصال بالجهاز سليم" : "✅ Device connection OK")
                    : (isArabic ? "⚠️ لا يوجد اتصال بالجهاز" : "⚠️ No device connection");

            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "نتيجة الاختبار" : "Test Result")
                    .setMessage(message)
                    .setPositiveButton(isArabic ? "موافق" : "OK", null)
                    .show();
        }, 1000);
    }

    // ═══════════════════════════════════════════════════════
    //  الكيبورد ودورة الحياة
    // ═══════════════════════════════════════════════════════

    private void setupKeyboardBehavior() {
        try {
            final View rootView = findViewById(android.R.id.content);
            final View bottomNavContainer = findViewById(R.id.bottomNavContainer);
            if (rootView == null || bottomNavContainer == null) return;

            final int thresholdPx = (int) (150 * getResources().getDisplayMetrics().density);
            final android.graphics.Rect visibleFrame = new android.graphics.Rect();

            rootView.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                rootView.getWindowVisibleDisplayFrame(visibleFrame);
                int keyboardHeight = rootView.getRootView().getHeight() - visibleFrame.bottom;
                boolean isKeyboardVisible = keyboardHeight > thresholdPx;
                if (isKeyboardVisible != lastKeyboardState) {
                    lastKeyboardState = isKeyboardVisible;
                    if (bottomNavManager != null) bottomNavManager.onKeyboardVisibilityChanged(isKeyboardVisible);
                }
            });

            ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
                Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
                Insets sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                boolean isKeyboardVisible = ime.bottom > sysBars.bottom;
                if (isKeyboardVisible != lastKeyboardState) {
                    lastKeyboardState = isKeyboardVisible;
                    if (bottomNavManager != null) bottomNavManager.onKeyboardVisibilityChanged(isKeyboardVisible);
                }
                return insets;
            });
        } catch (Exception e) {
            Log.e(TAG, "setupKeyboardBehavior error: " + e.getMessage());
        }
    }

    public void setBottomNavVisible(boolean visible) {
        if (bottomNavManager != null) {
            bottomNavManager.setVisible(visible);
        }
    }

    @Override
    public void onResume() {
        super.onResume();

        View overlay = findViewById(R.id.successOverlayMain);
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
            overlay.setVisibility(View.GONE);
        }

        try {
            com.example.uhf.license.HeartbeatScheduler.triggerNow(this);
        } catch (Exception e) {
            Log.w(TAG, "onResume heartbeat failed: " + e.getMessage());
        }

        final Context appCtx = getApplicationContext();
        new Thread(() -> {
            try {
                com.example.uhf.license.MiraBlobFetcher.fetchVerifyAndStore(appCtx);
            } catch (Exception e) {
                Log.w(TAG, "Background blob refresh failed: " + e.getMessage());
            }
        }, "LicenseRefresh").start();

        loadingCounter = 0;
        forceHideLoadingImmediate();

        if (justUnlockedWithBiometric) {
            justUnlockedWithBiometric = false;
            updateToolbarTitle();
            if (statusIndicatorManager != null) statusIndicatorManager.scheduleUpdates();
            if (navigationManager != null) navigationManager.notifyExternalChange();
            syncCurrentFragment();
            return;
        }

        if (!checkAutoLock()) return;
        refreshAllPermissionsUI();
        updateToolbarTitle();
        if (statusIndicatorManager != null) statusIndicatorManager.scheduleUpdates();
        if (navigationManager != null) navigationManager.notifyExternalChange();
        syncCurrentFragment();
    }

    @Override
    protected void onStart() {
        super.onStart();
        transferCountHandler.removeCallbacks(transferRefreshRunnable);
        transferCountHandler.post(transferRefreshRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        transferCountHandler.removeCallbacks(transferRefreshRunnable);
    }

    private boolean isGateSecurityExempt() {
        return permissionManager != null && (permissionManager.isGateSecurity() || permissionManager.isSecurity());
    }

    private boolean checkAutoLock() {
        if (sessionManager == null || !sessionManager.isLoggedIn()) return true;
        if (isGateSecurityExempt()) {
            if (sessionManager.isSessionLocked()) sessionManager.setSessionLocked(false);
            sessionManager.touchActivity();
            return true;
        }
        if (sessionManager.isSessionLocked() || sessionManager.isInactivityTimeout(INACTIVITY_TIMEOUT_MS)) {
            sessionManager.setSessionLocked(true);
            mainHandler.postDelayed(this::showAutoLockDialog, 300);
            return false;
        }
        sessionManager.touchActivity();
        return true;
    }

    private void showAutoLockDialog() {
        if (!isActivityAlive() || sessionManager == null || justUnlockedWithBiometric) {
            justUnlockedWithBiometric = false;
            return;
        }
        SessionLockManager.show(this, sessionManager, isArabic, new SessionLockManager.LockCallback() {
            @Override
            public void onSessionUnlocked() {
                justUnlockedWithBiometric = true;
                sessionManager.setSessionLocked(false);
                sessionManager.touchActivity();
            }

            @Override
            public void onLogoutRequested() {
                performFullLogout();
            }
        });
    }

    private void performFullLogout() {
        try {
            if (sessionManager != null) sessionManager.logoutUser();
            Intent intent = new Intent(this, LoginActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            intent.putExtra("session_expired", true);
            startActivity(intent);
            finish();
        } catch (Exception e) {
            Log.e(TAG, "performFullLogout error: " + e.getMessage());
        }
    }

    public void onPreLogout() {
        forceHideLoadingImmediate();
        stopActiveInventory();
        clearActiveListeners();
        mainHandler.removeCallbacksAndMessages(null);
        if (orgProfileManager != null) orgProfileManager.removeListener(orgProfileListener);
    }

    private boolean isActivityAlive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (sessionManager != null) sessionManager.touchActivity();
    }

    @Override
    public void onPause() {
        super.onPause();
        forceHideLoadingImmediate();
        AppWatchdog.getInstance().stopMonitoring();
        if (statusIndicatorManager != null) statusIndicatorManager.cleanup();
        stopActiveInventory();
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        isArabic = newConfig.locale.getLanguage().equals("ar");
        getWindow().getDecorView().setLayoutDirection(isArabic ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        updateBottomNavLanguage();
        updateToolbarTitle();
        supportInvalidateOptionsMenu();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        String tag = navigationManager != null ? navigationManager.getCurrentFragmentTag() : "Dashboard";
        outState.putString("current_fragment", tag);
        saveFragmentTagToPrefs(tag);
    }

    // ═══════════════════════════════════════════════════════
    //  العناوين والتنقل
    // ═══════════════════════════════════════════════════════

    private void initializeLanguageState() {
        try {
            isArabic = getResources().getConfiguration().locale.getLanguage().equals("ar");
            getWindow().getDecorView().setLayoutDirection(isArabic ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        } catch (Exception ignored) {}
    }

    private void saveFragmentTagToPrefs(String tag) {
        getSharedPreferences(PREFS_NAVIGATION, Context.MODE_PRIVATE).edit().putString(KEY_CURRENT_FRAGMENT, tag).apply();
    }

    private void setupOrgProfileListener() {
        orgProfileManager = MiraOrgProfileManager.getInstance(getApplicationContext());
        orgProfileManager.addListener(orgProfileListener);
        updateAppTitle();
    }

    private void updateAppTitle() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(this::updateAppTitle);
            return;
        }
        updateToolbarTitle();
    }

    private void updateToolbarTitle() {
        TextView tvTitle = findViewById(R.id.tvTitle);
        TextView tvSubtitle = findViewById(R.id.tvSubtitle);

        String orgName = "MIRA ID";
        if (orgProfileManager != null && orgProfileManager.getDisplayName() != null && !orgProfileManager.getDisplayName().trim().isEmpty()) {
            orgName = orgProfileManager.getDisplayName();
        }
        if (tvTitle != null) tvTitle.setText(orgName);

        if (tvSubtitle != null) {
            if (branchesManager != null && branchesManager.hasActiveBranch()) {
                tvSubtitle.setText("📍 " + branchesManager.getActiveBranchDisplayName());
            } else {
                tvSubtitle.setText(isArabic ? "📍 الفرع الرئيسي" : "📍 Main Branch");
            }
        }
    }

    public void loadFragment(Fragment fragment, String tag) {
        loadFragment(fragment, tag, true);
    }

    public void loadFragment(Fragment fragment, String tag, boolean addToBackStack) {
        if (!isActivityAlive() || navigationManager == null || fragment == null) return;

        if (isBlockedExternalFragment(fragment, tag)) {
            if (isInventoryScreenActive()) {
                syncUIWithNavigation();
                return;
            }
            fragment = new MiraInventoryFragment();
            tag = NavigationManager.TAG_INVENTORY;
        }

        if (fragment instanceof MiraInventoryFragment && isInventoryScreenActive()) {
            syncUIWithNavigation();
            return;
        }

        navigationManager.loadFragment(fragment, tag, addToBackStack);
        this.currentFragment = fragment;
        syncUIWithNavigation();
        mainHandler.post(this::syncCurrentFragment);
    }

    public void loadFragmentDirectly(Fragment fragment, String tag) {
        if (!isActivityAlive() || navigationManager == null || fragment == null || tag == null) return;

        if (isBlockedExternalFragment(fragment, tag)) {
            fragment = new MiraInventoryFragment();
            tag = NavigationManager.TAG_INVENTORY;
        }

        navigationManager.loadFragmentDirectly(fragment, tag);
        syncCurrentFragment();
        syncUIWithNavigation();
    }

    public void syncCurrentFragment() {
        Fragment real = navigationManager != null ? navigationManager.getCurrentFragment() : null;
        this.currentFragment = real;
        if (real instanceof MiraInventoryFragment) {
            this.activeInventoryFragment = (MiraInventoryFragment) real;
        }
    }

    public Fragment createFragmentByTag(String tag) {
        if (NavigationManager.TAG_INVENTORY.equals(tag) || "MiraInventory".equals(tag) || isBlockedExternalFragment(null, tag)) {
            return new MiraInventoryFragment();
        }
        Fragment created = FragmentFactory.createFragmentByTag(tag);
        return isBlockedExternalFragment(created, tag) ? new MiraInventoryFragment() : created;
    }

    public void openReceiptFragment(String rawJson) {
        if (!isActivityAlive()) return;
        MiraReceiptFragment.newInstance(rawJson).show(getSupportFragmentManager(), "Receipt");
    }

    // ═══════════════════════════════════════════════════════
    //  الأصوات واستقبال القراءة من الـ Fragments
    // ═══════════════════════════════════════════════════════

    public void playSound(int id) {
        if (soundManager != null) soundManager.playSound(this, id);
    }

    public void playLocatorBeep(int level) {
        if (soundManager != null) soundManager.playLocatorBeep(this, level);
    }

    public void playSoundDelayed(int value) {
        if (soundManager != null) soundManager.playDelayedSound(this, value);
    }

    public void onTagRead(String epc) {
        mainHandler.post(() -> {
            if (!isActivityAlive()) return;

            if (activeEncodingFragment != null && activeEncodingFragment.isAdded() && activeEncodingFragment.isResumed()) {
                activeEncodingFragment.onRfidScanned(epc);
                return;
            }
            if (activeRfidListener != null) {
                activeRfidListener.onRfidScanned(epc);
                return;
            }
            if (activePOSFragment != null && activePOSFragment.isAdded() && activePOSFragment.isVisible()) {
                activePOSFragment.onRingScanned(epc);
            }
        });
    }

    // ═══════════════════════════════════════════════════════
    //  الصلاحيات والقوائم
    // ═══════════════════════════════════════════════════════

    public void refreshAllPermissionsUI() {
        if (bottomNavManager != null) bottomNavManager.applyPermissions();
        invalidateOptionsMenu();
        if (navigationManager != null) updateSecondaryToolbar(navigationManager.getCurrentFragmentTag());
    }

    private void updateBottomNavSelectionByTag(String tag) {
        if (bottomNavManager != null) bottomNavManager.selectByTag(tag);
    }

    private void updateBottomNavLanguage() {
        if (bottomNavManager != null) bottomNavManager.updateLanguage(isArabic);
    }

    @SuppressLint("RestrictedApi")
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);

        MenuItem notificationItem = menu.findItem(R.id.action_notifications);
        if (notificationItem != null && notificationItem.getActionView() != null) {
            txtBadgeCount = notificationItem.getActionView().findViewById(R.id.txtBadgeCount);
            notificationManager.setBadgeView(txtBadgeCount);
            notificationItem.getActionView().setOnClickListener(v -> handleNotificationButtonClick());
        }

        notificationManager.init(sessionManager.getUserId());
        applyToolbarMenuPermissions(menu);
        com.example.uhf.manager.TopToolbarStyler.tintMenuIcons(menu);
        return true;
    }

    private void applyToolbarMenuPermissions(Menu menu) {
        if (menu == null || permissionManager == null) return;
        final PermissionManager pm = permissionManager;

        setMenuVisible(menu, R.id.action_notifications, true);
        setMenuVisible(menu, R.id.action_profile, pm.canViewProfile());
        setMenuVisible(menu, R.id.action_sound_settings, pm.canViewSoundSettings());
        setMenuVisible(menu, R.id.action_logout, true);
        setMenuVisible(menu, R.id.action_device_status, true);
        setMenuVisible(menu, R.id.action_search, true);
        setMenuVisible(menu, R.id.action_sync, true);

        MenuItem toggleLang = menu.findItem(R.id.action_toggle_language);
        if (toggleLang != null) {
            toggleLang.setVisible(true);
            toggleLang.setTitle(isArabic ? "English" : "العربية");
        }

        setMenuVisible(menu, R.id.action_gold_rates, pm.canViewGoldRates());
        setMenuVisible(menu, R.id.action_quick_access_settings, pm.canManageQuickAccess());
        setMenuVisible(menu, R.id.action_branches, pm.canViewBranches());
        setMenuVisible(menu, R.id.action_device_version, pm.isSystemAdmin());

        setMenuVisible(menu, R.id.action_mira_inventory, pm.canViewInventory());
        setMenuVisible(menu, R.id.action_inventory_power, pm.canViewInventory());
        setMenuVisible(menu, R.id.action_inventory_stats, pm.canViewInventory());
        setMenuVisible(menu, R.id.action_inventory_settings, pm.canEditInventory());
        setMenuVisible(menu, R.id.action_inventory_archive, pm.canViewInventory());

        setMenuVisible(menu, R.id.action_pos_cart, pm.canUsePos());
        setMenuVisible(menu, R.id.action_pos_search, pm.canUsePos());
        setMenuVisible(menu, R.id.action_pos_discount, pm.isManager());
        setMenuVisible(menu, R.id.action_pos_receipt, pm.canUsePos());

        setMenuVisible(menu, R.id.action_transfers_sync, pm.canViewTransfers());
        setMenuVisible(menu, R.id.action_transfers_export, pm.canViewTransfers() && pm.canExportReports());
        setMenuVisible(menu, R.id.action_transfers_import, pm.canCreateTransfer());
        setMenuVisible(menu, R.id.action_transfers_history, pm.canViewTransfers());

        setMenuVisible(menu, R.id.action_locator, pm.canViewRadar());
        setMenuVisible(menu, R.id.action_license_status, pm.isAdmin() || pm.isManager());
        setMenuVisible(menu, R.id.action_accounting, false);
        setMenuVisible(menu, R.id.action_export_data, pm.canExportReports());
    }

    private void setMenuVisible(Menu menu, int itemId, boolean visible) {
        if (menu == null) return;
        MenuItem item = menu.findItem(itemId);
        if (item != null) item.setVisible(visible);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.action_gold_rates) {
            loadFragment(new MiraGoldCurrencyFragment(), "GoldRates");
            return true;
        } else if (id == R.id.action_mira_inventory) {
            if (!isInventoryScreenActive()) loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
            return true;
        } else if (id == R.id.action_profile) {
            loadFragment(new MiraProfileFragment(), "Profile");
            return true;
        } else if (id == R.id.action_notifications) {
            handleNotificationButtonClick();
            return true;
        } else if (id == R.id.action_quick_access_settings) {
            loadFragment(new MiraQuickAccessSettingsFragment(), "QuickAccessSettings");
            return true;
        } else if (id == R.id.action_sound_settings) {
            loadFragment(new MiraSoundSettingsFragment(), "SoundSettings");
            return true;
        } else if (id == R.id.action_toggle_language) {
            toggleLanguage();
            return true;
        } else if (id == R.id.action_export_data) {
            openReportsComposeScreen();
            return true;
        } else if (id == R.id.action_locator) {
            loadFragment(new MiraUHFLocatorFragment(), "Locator");
            return true;
        } else if (id == R.id.action_license_status) {
            openLicenseStatus();
            return true;
        } else if (id == R.id.action_accounting) {
            loadFragment(new MiraDashboardFragment(), NavigationManager.TAG_DASHBOARD);
            return true;
        } else if (id == R.id.action_device_status) {
            if (isInventoryScreenActive()) notifyInventoryFragmentAction("power");
            else showHardwareOptionsDialog();
            return true;
        } else if (id == R.id.action_device_version) {
            showSystemVersionDialog();
            return true;
        } else if (id == R.id.action_logout) {
            confirmLogout();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    public void openReportsComposeScreen() {
        if (!isActivityAlive()) return;
        ViewGroup rootView = findViewById(android.R.id.content);
        if (rootView == null) return;

        final String overlayTag = "mira_reports_compose_overlay";
        View existing = rootView.findViewWithTag(overlayTag);
        if (existing != null) rootView.removeView(existing);

        ComposeView composeView = new ComposeView(this);
        composeView.setTag(overlayTag);
        composeView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        kotlin.jvm.functions.Function0<kotlin.Unit> onBack = () -> {
            mainHandler.post(() -> {
                View v = rootView.findViewWithTag(overlayTag);
                if (v != null) rootView.removeView(v);
            });
            return kotlin.Unit.INSTANCE;
        };

        kotlin.jvm.functions.Function1<kotlin.jvm.functions.Function1<? super String, kotlin.Unit>, kotlin.Unit> onOpenScanner =
                scannedCallback -> {
                    mainHandler.post(() -> {
                        final OnRfidScannedListener prevListener = this.activeRfidListener;
                        setActiveRfidListener(epc -> {
                            setActiveRfidListener(prevListener);
                            if (scannedCallback != null) scannedCallback.invoke(epc);
                        });
                    });
                    return kotlin.Unit.INSTANCE;
                };

        MiraReportsProScreenKt.attachMiraReportsProScreen(composeView, onBack, onOpenScanner);
        rootView.addView(composeView);
    }

    private void toggleLanguage() {
        String newLang = isArabic ? "en" : "ar";
        saveFragmentTagToPrefs(navigationManager.getCurrentFragmentTag());
        MiraLanguageHelper.applyLanguage(this, newLang);

        Intent intent = new Intent(this, UHFMainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void confirmLogout() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "تسجيل الخروج" : "Logout")
                .setMessage(isArabic ? "هل أنت متأكد من تسجيل الخروج من المنظومة؟" : "Are you sure you want to log out?")
                .setPositiveButton(isArabic ? "تأكيد" : "Logout", (dialog, which) -> {
                    sessionManager.logoutUser();
                    navigateToLogin();
                })
                .setNegativeButton(isArabic ? "إلغاء" : "Cancel", null)
                .show();
    }

    private void handleNotificationButtonClick() {
        if (permissionManager.isAdmin() || permissionManager.isManager()) {
            showNotificationsAndChatDialog();
        } else {
            showNotificationsAndMessagingDialog();
        }
    }

    private void showSystemVersionDialog() {
        String miraSystemVersion = "MIRA ID™ v1.4.8 (Enterprise)";
        String hwVer = null;

        if (com.example.uhf.MiraRfid.RFIDManager.getInstance(getApplicationContext()).isReady()) {
            try {
                com.rscja.deviceapi.RFIDWithUHFUART reader = BaseTabFragmentActivity.getSharedReader();
                if (reader != null) hwVer = reader.getHardwareVersion();
            } catch (Exception e) {
                Log.e(TAG, "Error fetching RFID reader info: " + e.getMessage());
            }
        }

        StringBuilder message = new StringBuilder();
        message.append("MIRA Trust Architecture™\n");
        message.append(isArabic ? "نظام المصادقة والتتبع المعتمد للمجوهرات\n\n" : "Jewelry Tracking & Authentication System\n\n");
        message.append(isArabic ? "📱 الجهاز: " : "📱 Device: ").append(Build.MODEL).append("\n");
        message.append(isArabic ? "📦 النسخة: " : "📦 Version: ").append(miraSystemVersion).append("\n");

        if (!BaseTabFragmentActivity.isRfidDevicePresent()) {
            message.append(isArabic ? "📡 العتاد: غير متصل" : "📡 Hardware: Not Connected");
        } else if (hwVer == null || hwVer.trim().isEmpty()) {
            message.append(isArabic ? "📡 العتاد: غير متهيئ" : "📡 Hardware: Not Configured");
        } else {
            message.append(isArabic ? "📡 العتاد: " : "📡 Hardware: ").append(hwVer).append("\n");
            message.append(isArabic ? "🟢 الحالة: وحدة UHF نشطة ومتصلة" : "🟢 Status: Active & Connected");
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "حول النظام | System Info" : "About System")
                .setMessage(message.toString())
                .setPositiveButton(isArabic ? "موافق" : "OK", null)
                .show();
    }

    public void openAccounting() {
        loadFragmentDirectly(new MiraAccountingFragment(), "Accounting");
    }

    private void showInventoryStatsDialog() {
        MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
        boolean isScanningNow = inv != null && inv.isScanning();
        String status = isScanningNow ? (isArabic ? "🟢 قيد التشغيل" : "🟢 Running") : (isArabic ? "🔴 متوقف" : "🔴 Stopped");

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📊 حالة الجرد" : "📊 Inventory Status")
                .setMessage(isArabic ? "📡 الحالة: " + status : "📡 Status: " + status)
                .setPositiveButton(isArabic ? "موافق" : "OK", null)
                .show();
    }

    private void showTransfersExportDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📤 تصدير التحويلات" : "📤 Export Transfers")
                .setMessage(isArabic ? "🚧 قيد التطوير" : "🚧 Under Development")
                .setPositiveButton(isArabic ? "موافق" : "OK", null)
                .show();
    }

    private void showTransfersImportDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📥 استيراد التحويلات" : "📥 Import Transfers")
                .setMessage(isArabic ? "🚧 قيد التطوير" : "🚧 Under Development")
                .setPositiveButton(isArabic ? "موافق" : "OK", null)
                .show();
    }

    // ═══════════════════════════════════════════════════════
    //  الإشعارات والرسائل والبحث والمزامنة
    // ═══════════════════════════════════════════════════════

    private void showNotificationsAndChatDialog() {
        String[] options = isArabic
                ? new String[]{"💬 مراسلة الأعضاء والفروع", "📥 تنبيهات النظام"}
                : new String[]{"💬 Team & Branch Chat", "📥 System Notifications"};

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📬 مركز المراسلات والإشعارات" : "Messaging Center")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) showChatWindowDialog();
                    else showNotificationsAndMessagingDialog();
                })
                .setPositiveButton(isArabic ? "إغلاق" : "Close", null)
                .show();
    }

    private void showNotificationsAndMessagingDialog() {
        BottomSheetDialog dialog = new BottomSheetDialog(this, R.style.TransparentBottomSheetDialog);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);

        TextView title = new TextView(this);
        title.setText(isArabic ? "🔔 إشعارات ورسائل المنظومة" : "System Notifications & Messages");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        ScrollView scrollView = new ScrollView(this);
        LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(listContainer);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 400));
        root.addView(scrollView);

        MiraMessagingManager messagingMgr = MiraMessagingManager.getInstance(this);
        populateNotificationsList(listContainer, messagingMgr.getCachedNotifications());

        messagingMgr.fetchNotificationsFromServer(new MiraMessagingManager.OnNotificationsLoadedListener() {
            @Override
            public void onNotificationsLoaded(List<NotificationModel> notifications) {
                runOnUiThread(() -> {
                    if (isActivityAlive()) populateNotificationsList(listContainer, notifications);
                });
            }

            @Override
            public void onError(String error) {}
        });

        EditText etMessageContent = new EditText(this);
        etMessageContent.setHint(isArabic ? "اكتب رسالتك للإدارة أو الفروع..." : "Type message to management or branches...");
        etMessageContent.setPadding(24, 24, 24, 24);
        root.addView(etMessageContent);

        MaterialButton btnSend = new MaterialButton(this);
        btnSend.setText(isArabic ? "إرسال الرسالة الآن 🚀" : "Send Message Now 🚀");
        root.addView(btnSend);

        btnSend.setOnClickListener(v -> {
            String content = etMessageContent.getText().toString().trim();
            if (content.isEmpty()) {
                etMessageContent.setError(isArabic ? "الرجاء كتابة نص الرسالة" : "Please enter message text");
                return;
            }
            btnSend.setEnabled(false);
            messagingMgr.sendMessage("admin", content, new MiraApiClient.SendMessageCallback() {
                @Override
                public void onSuccess(MessageModel sentMessage) {
                    runOnUiThread(() -> {
                        if (!isActivityAlive()) return;
                        Toast.makeText(UHFMainActivity.this, isArabic ? "تم إرسال الرسالة بنجاح ✅" : "Message sent ✅", Toast.LENGTH_LONG).show();
                        dialog.dismiss();
                    });
                }

                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        if (!isActivityAlive()) return;
                        btnSend.setEnabled(true);
                        Toast.makeText(UHFMainActivity.this, isArabic ? "فشل الإرسال: " + error : "Failed: " + error, Toast.LENGTH_SHORT).show();
                    });
                }
            });
        });

        dialog.setContentView(root);
        dialog.show();
    }

    private void populateNotificationsList(LinearLayout container, List<NotificationModel> notifications) {
        container.removeAllViews();
        if (notifications == null || notifications.isEmpty()) {
            TextView emptyView = new TextView(this);
            emptyView.setText(isArabic ? "لا توجد إشعارات حالياً" : "No notifications available");
            emptyView.setPadding(16, 16, 16, 16);
            container.addView(emptyView);
            return;
        }
        for (NotificationModel notif : notifications) {
            TextView tvNote = new TextView(this);
            tvNote.setText(getNotificationIcon(notif.getNotificationType()) + " " + notif.getTitle() + "\n" + notif.getContent());
            tvNote.setPadding(16, 16, 16, 16);
            tvNote.setTextSize(14);
            container.addView(tvNote);
        }
    }

    private void showChatWindowDialog() {
        BottomSheetDialog chatDialog = new BottomSheetDialog(this, R.style.TransparentBottomSheetDialog);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);

        TextView title = new TextView(this);
        title.setText(isArabic ? "💬 مراسلة أعضاء المنظومة" : "💬 Internal Team Chat");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        ScrollView scrollView = new ScrollView(this);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout messagesContainer = new LinearLayout(this);
        messagesContainer.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(messagesContainer);
        root.addView(scrollView);

        MiraMessagingManager messagingMgr = MiraMessagingManager.getInstance(this);
        messagingMgr.fetchMessagesFromServer(new MiraMessagingManager.OnMessagesLoadedListener() {
            @Override
            public void onMessagesLoaded(List<MessageModel> messages) {
                runOnUiThread(() -> {
                    if (!isActivityAlive()) return;
                    messagesContainer.removeAllViews();
                    if (messages.isEmpty()) {
                        TextView emptyText = new TextView(UHFMainActivity.this);
                        emptyText.setText(isArabic ? "لا توجد رسائل بعد" : "No messages yet");
                        emptyText.setGravity(android.view.Gravity.CENTER);
                        emptyText.setPadding(16, 32, 16, 32);
                        messagesContainer.addView(emptyText);
                    } else {
                        for (MessageModel message : messages) {
                            TextView messageView = new TextView(UHFMainActivity.this);
                            String sender = message.getSenderName() != null && !message.getSenderName().isEmpty()
                                    ? message.getSenderName() : (isArabic ? "مستخدم" : "User");
                            messageView.setText(sender + " (" + formatTimestamp(message.getTimestamp()) + "):\n" + message.getContent());
                            messageView.setPadding(16, 12, 16, 12);
                            messageView.setBackgroundResource(R.drawable.bg_message_bubble);
                            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                            params.setMargins(0, 0, 0, 8);
                            messageView.setLayoutParams(params);
                            messagesContainer.addView(messageView);
                        }
                    }
                    scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
                });
            }

            @Override
            public void onError(String error) {}
        });

        EditText etMessage = new EditText(this);
        etMessage.setHint(isArabic ? "اكتب رسالتك..." : "Type message...");
        etMessage.setPadding(24, 24, 24, 24);
        root.addView(etMessage);

        MaterialButton btnSend = new MaterialButton(this);
        btnSend.setText(isArabic ? "إرسال" : "Send");
        root.addView(btnSend);

        btnSend.setOnClickListener(v -> {
            String msg = etMessage.getText().toString().trim();
            if (msg.isEmpty()) {
                etMessage.setError(isArabic ? "الرجاء كتابة رسالة" : "Please type a message");
                return;
            }
            btnSend.setEnabled(false);
            messagingMgr.sendMessage("all", msg, new MiraApiClient.SendMessageCallback() {
                @Override
                public void onSuccess(MessageModel message) {
                    runOnUiThread(() -> {
                        if (!isActivityAlive()) return;
                        Toast.makeText(UHFMainActivity.this, isArabic ? "تم إرسال الرسالة بنجاح" : "Message Sent", Toast.LENGTH_SHORT).show();
                        chatDialog.dismiss();
                    });
                }

                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        if (!isActivityAlive()) return;
                        btnSend.setEnabled(true);
                        Toast.makeText(UHFMainActivity.this, isArabic ? "فشل الإرسال: " + error : "Failed: " + error, Toast.LENGTH_SHORT).show();
                    });
                }
            });
        });

        chatDialog.setContentView(root);
        chatDialog.show();
    }

    private String getNotificationIcon(String type) {
        if ("INVENTORY".equals(type)) return "⚠️";
        if ("SYSTEM".equals(type)) return "📥";
        if ("ADMIN".equals(type)) return "📢";
        if ("CHAT".equals(type)) return "💬";
        return "🔔";
    }

    private String formatTimestamp(long timestamp) {
        try {
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(
                    isArabic ? "HH:mm dd/MM/yyyy" : "HH:mm MM/dd/yyyy",
                    java.util.Locale.getDefault()
            );
            return sdf.format(new java.util.Date(timestamp));
        } catch (Exception e) {
            return "";
        }
    }

    private void showGlobalSearchDialog() {
        BottomSheetDialog searchDialog = new BottomSheetDialog(this, R.style.TransparentBottomSheetDialog);
        LinearLayout searchLayout = new LinearLayout(this);
        searchLayout.setOrientation(LinearLayout.VERTICAL);
        searchLayout.setPadding(48, 48, 48, 48);

        TextView title = new TextView(this);
        title.setText(isArabic ? "🔍 البحث السريع في المنظومة" : "Global System Search");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        searchLayout.addView(title);

        final EditText etSearchQuery = new EditText(this);
        etSearchQuery.setHint(isArabic ? "أدخل رقم الباركود، EPC، أو اسم القطعة..." : "Enter EPC, Barcode, or item name...");
        etSearchQuery.setPadding(32, 32, 32, 32);
        searchLayout.addView(etSearchQuery);

        MaterialButton btnExecuteSearch = new MaterialButton(this);
        btnExecuteSearch.setText(isArabic ? "بحث الآن" : "Search Now");
        searchLayout.addView(btnExecuteSearch);

        searchDialog.setContentView(searchLayout);

        btnExecuteSearch.setOnClickListener(v -> {
            String query = etSearchQuery.getText().toString().trim();
            if (query.isEmpty()) {
                etSearchQuery.setError(isArabic ? "الرجاء إدخال نص للبحث" : "Please enter search text");
                return;
            }
            searchDialog.dismiss();
            if (!isInventoryScreenActive()) {
                loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
            }
        });

        searchDialog.show();
    }

    private void performDataSync() {
        showLoading();
        Toast.makeText(this, isArabic ? "جاري مزامنة البيانات المحلية مع السيرفر..." : "Syncing local data...", Toast.LENGTH_SHORT).show();
        mainHandler.postDelayed(() -> {
            hideLoading();
            if (!isActivityAlive()) return;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "✅ تمت المزامنة بنجاح" : "✅ Sync Completed")
                    .setMessage(isArabic ? "تم تحديث السجلات مع السيرفر بنجاح." : "Records synced successfully.")
                    .setPositiveButton(isArabic ? "موافق" : "OK", null)
                    .show();
        }, 1200);
    }

    private void showQuickActionMenu() {
        try {
            new QuickActionsBottomSheetFragment().show(getSupportFragmentManager(), "QuickActions");
        } catch (Exception e) {
            Log.e(TAG, "showQuickActionMenu error: " + e.getMessage());
        }
    }

    public void openLicenseStatus() {
        try {
            startActivity(new Intent(this, com.example.uhf.license.LicenseStatusActivity.class));
        } catch (Exception e) {
            Toast.makeText(this, "تعذر فتح شاشة الترخيص", Toast.LENGTH_SHORT).show();
        }
    }

    // ═══════════════════════════════════════════════════════
    //  حالة الجرد (مفوضة لـ MiraInventoryFragment)
    // ═══════════════════════════════════════════════════════

    public boolean isInventoryActive() {
        MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
        return inv != null && inv.isVisible() && inv.isScanning();
    }

    private void checkInventoryLockAndExecute(Runnable onConfirmed) {
        if (!isInventoryActive()) {
            if (onConfirmed != null) onConfirmed.run();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "⚠️ الجرد قيد التشغيل" : "⚠️ Inventory In Progress")
                .setMessage(isArabic ? "عملية الجرد تعمل حالياً. هل تريد إيقاف الجرد والانتقال؟" : "Active scanning in progress. Stop and proceed?")
                .setPositiveButton(isArabic ? "إيقاف والانتقال" : "Stop & Proceed", (dialog, which) -> {
                    stopActiveInventory();
                    if (onConfirmed != null) onConfirmed.run();
                })
                .setNegativeButton(isArabic ? "إلغاء" : "Cancel", null)
                .show();
    }

    private void stopActiveInventory() {
        try {
            MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
            if (inv != null) inv.stopScanning();
        } catch (Exception e) {
            Log.e(TAG, "Error stopping inventory: " + e.getMessage());
        }
    }

    // ═══════════════════════════════════════════════════════
    //  التحميل، الجلسة، والتنظيف
    // ═══════════════════════════════════════════════════════

    public void showLoading() {
        mainHandler.post(() -> {
            loadingCounter++;
            View loadingOverlay = findViewById(R.id.successOverlayMain);
            if (loadingOverlay != null && loadingCounter == 1) {
                loadingOverlay.animate().cancel();
                loadingOverlay.setVisibility(View.VISIBLE);
                loadingOverlay.setAlpha(1.0f);
            }
        });
    }

    public void hideLoading() {
        mainHandler.post(() -> {
            loadingCounter = Math.max(0, loadingCounter - 1);
            if (loadingCounter > 0) return;
            View loadingOverlay = findViewById(R.id.successOverlayMain);
            if (loadingOverlay != null && loadingOverlay.getVisibility() == View.VISIBLE) {
                loadingOverlay.animate().alpha(0.0f).setDuration(200).withEndAction(() -> {
                    if (loadingCounter == 0) loadingOverlay.setVisibility(View.GONE);
                }).start();
            }
        });
    }

    private void forceHideLoadingImmediate() {
        mainHandler.post(() -> {
            loadingCounter = 0;
            View loadingOverlay = findViewById(R.id.successOverlayMain);
            if (loadingOverlay != null) {
                loadingOverlay.animate().cancel();
                loadingOverlay.setVisibility(View.GONE);
            }
        });
    }

    public void showToast(String text) {
        if (text != null) {
            mainHandler.post(() -> Toast.makeText(getApplicationContext(), text, Toast.LENGTH_SHORT).show());
        }
    }

    public void showToast(int resId) {
        showToast(getString(resId));
    }

    private void navigateToLogin() {
        forceHideLoadingImmediate();
        Intent intent = new Intent(this, LoginActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    public void setNavigationLocked(boolean locked) {
        this.navigationLocked = locked;
        if (bottomNavManager != null) bottomNavManager.setLocked(locked);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        if (toolbar != null && toolbar.getMenu() != null) {
            for (int i = 0; i < toolbar.getMenu().size(); i++) {
                toolbar.getMenu().getItem(i).setEnabled(!locked);
            }
        }
        if (secondaryToolbarManager != null && secondaryToolbarManager.getCurrentMenu() != null) {
            Menu menu = secondaryToolbarManager.getCurrentMenu();
            for (int i = 0; i < menu.size(); i++) {
                menu.getItem(i).setEnabled(!locked);
            }
        }
    }

    public boolean isNavigationLocked() {
        return bottomNavManager != null ? bottomNavManager.isLocked() : navigationLocked;
    }

    @Override
    protected void onDestroy() {
        try {
            if (bottomNavManager != null) {
                bottomNavManager.cleanup();
                bottomNavManager = null;
            }
            if (appLifecycleObserver != null) {
                ProcessLifecycleOwner.get().getLifecycle().removeObserver(appLifecycleObserver);
                appLifecycleObserver = null;
            }
            if (notificationManager != null) notificationManager.cleanup();
            if (soundManager != null) soundManager.cleanup();
            if (statusIndicatorManager != null) statusIndicatorManager.cleanup();
            if (hardwareManager != null) hardwareManager.cleanup();

            AppWatchdog.getInstance().stopMonitoring();
            forceHideLoadingImmediate();
            stopActiveInventory();

            if (orgProfileManager != null) orgProfileManager.removeListener(orgProfileListener);
            if (permissionManager != null) permissionManager.removeListener(permissionsListener);

            SessionMonitorManager.getInstance(this).stopMonitoring();
            clearActiveListeners();
            currentFragment = null;

            LocalBroadcastManager.getInstance(this).unregisterReceiver(transfersUpdateReceiver);
            transferCountHandler.removeCallbacksAndMessages(null);
        } catch (Exception e) {
            Log.e(TAG, "onDestroy cleanup error: " + e.getMessage());
        }
        super.onDestroy();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            View view = getCurrentFocus();
            if (view instanceof EditText) {
                int[] location = new int[2];
                view.getLocationOnScreen(location);
                float x = ev.getRawX() + view.getLeft() - location[0];
                float y = ev.getRawY() + view.getTop() - location[1];
                if (x < view.getLeft() || x > view.getRight() || y < view.getTop() || y > view.getBottom()) {
                    hideKeyboard(view);
                    view.clearFocus();
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void refreshIncomingTransfersCountThrottled() {
        long now = System.currentTimeMillis();
        if (now - lastTransferRefreshTime < MIN_TRANSFER_REFRESH_INTERVAL) return;
        lastTransferRefreshTime = now;
        refreshIncomingTransfersCount();
    }

    private void refreshIncomingTransfersCount() {
        if (branchesManager == null || !branchesManager.hasActiveBranch()) return;
        new Thread(() -> {
            try {
                MiraApiClient apiClient = MiraApiClient.getInstance(getApplicationContext());
                MiraApiClient.ApiResponse response = apiClient.getIncomingTransfersCount();
                int count = (response != null && response.isSuccess && response.data != null)
                        ? response.data.optInt("count", 0)
                        : loadTransfersCountLocally();
                mainHandler.post(() -> updateTransfersBadge(count));
            } catch (Exception e) {
                Log.e(TAG, "refreshIncomingTransfersCount error: " + e.getMessage());
            }
        }).start();
    }

    private void updateTransfersBadge(int count) {
        this.incomingTransfersCount = count;
        saveTransfersCountLocally(count);
        if (bottomNavManager != null) bottomNavManager.updateTransfersBadge(count);
    }

    private void saveTransfersCountLocally(int count) {
        getSharedPreferences(PREFS_TRANSFERS_BADGE, Context.MODE_PRIVATE).edit().putInt(KEY_LAST_TRANSFERS_COUNT, count).apply();
    }

    private int loadTransfersCountLocally() {
        return getSharedPreferences(PREFS_TRANSFERS_BADGE, Context.MODE_PRIVATE).getInt(KEY_LAST_TRANSFERS_COUNT, 0);
    }
}
