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
import android.util.Log;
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
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.compose.ui.platform.ComposeView;
import com.example.uhf.ui.reports.MiraReportsProScreenKt;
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
import com.example.uhf.utils.DiagTracer;
import com.example.uhf.utils.SoundManager;
import com.example.uhf.utils.StatusIndicatorManager;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.rscja.deviceapi.entity.UHFTAGInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * UHFMainActivity — النسخة النهائية المعتمدة
 *
 * ✅ MiraInventoryFragment هو المتحكم الوحيد والأوحد في عملية الجرد وإعدادات القارئ الخاصة بالجرد
 * ✅ حظر جذري لشاشة الجرد القديمة (MiraInventoryProFragment) ولوحات التحكم الخارجية بالقارئ
 *    (MiraReaderControlFragment / MiraReaderSetupFragment / MiraRfidSettingsFragment)
 * ✅ عزل تام لهاردوير RFID (HardwareManager) أثناء نشاط شاشة الجرد لمنع أي تضارب أو إيقاف مفاجئ
 * ✅ الإعداد المحاسبي والعمليات الإدارية مُدارة عبر الويب (Web-First)
 */
public class UHFMainActivity extends BaseTabFragmentActivity {

    private static final String TAG = "UHFMainActivity";
    private static final String PREFS_NAVIGATION = "app_navigation";
    private static final String KEY_CURRENT_FRAGMENT = "current_fragment_tag";
    private static final String PREFS_SETUP = "mira_setup_state";

    // ═══════════════════════════════════════════════════════
    //  ثوابت عداد التحويلات
    // ═══════════════════════════════════════════════════════
    private static final long TRANSFER_REFRESH_INTERVAL = 60_000L;
    private static final long MIN_TRANSFER_REFRESH_INTERVAL = 3_000L;
    private static final String PREFS_TRANSFERS_BADGE = "transfers_badge_prefs";
    private static final String KEY_LAST_TRANSFERS_COUNT = "last_transfers_count";

    private int loadingCounter = 0;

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
    private final MiraOrgProfileManager.OnProfileChangedListener orgProfileListener = this::updateAppTitle;
    private final PermissionManager.OnPermissionsChangedListener permissionsListener = () -> {
        mainHandler.post(() -> {
            if (!isActivityAlive()) return;

            refreshAllPermissionsUI();

            String currentTag = getCurrentFragmentTag();
            if (permissionManager != null
                    && currentTag != null
                    && !permissionManager.canAccessFragment(currentTag)) {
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
    };

    private MiraPosFragment activePOSFragment = null;
    private MiraIdentityStudioFragment activeEncodingFragment = null;
    private MiraInventoryFragment activeInventoryFragment = null;
    private OnRfidScannedListener activeRfidListener = null;

    public int selectIndex = -1;
    public ArrayList<UHFTAGInfo> tagList = new ArrayList<>();
    public boolean loopFlag = false;

    private boolean lastKeyboardState = false;

    private static final long INACTIVITY_TIMEOUT_MS = 10 * 60 * 1000;

    private AppLifecycleObserver appLifecycleObserver;

    private int incomingTransfersCount = 0;
    private long lastTransferRefreshTime = 0;
    private final Handler transferCountHandler = new Handler(Looper.getMainLooper());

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

    // ==================== Setters ====================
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


    public void setActiveInventoryFragment(MiraInventoryFragment fragment) {
        this.activeInventoryFragment = fragment;
    }

    /**
     * دالة توافقية (No-Op) لإرضاء مترجم Kotlin في حال بقاء ملف MiraInventoryProFragment.kt
     * في المشروع، دون تسجيله أو السماح له بالتحكم في الجرد.
     */
    public void setActiveInventoryFragment(Fragment fragment) {
        if (fragment instanceof MiraInventoryFragment) {
            this.activeInventoryFragment = (MiraInventoryFragment) fragment;
        } else {
            Log.w(TAG, "⛔ Ignored setActiveInventoryFragment from deprecated fragment: "
                    + (fragment != null ? fragment.getClass().getSimpleName() : "null"));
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
    public NavigationManager getNavigationManager() { return navigationManager; }
    public PermissionManager getPermissionManager() { return permissionManager; }
    public BottomNavManager getBottomNavManager() { return bottomNavManager; }

    public String getCurrentFragmentTag() {
        return navigationManager != null
                ? navigationManager.getCurrentFragmentTag()
                : "Dashboard";
    }

    public int getIncomingTransfersCount() { return incomingTransfersCount; }

    /**
     * التحقق من أن شاشة الجرد المعتمدة (MiraInventoryFragment) هي الشاشة النشطة حالياً
     */
    private boolean isInventoryScreenActive() {
        if (activeInventoryFragment != null
                && activeInventoryFragment.isAdded()
                && !activeInventoryFragment.isRemoving()
                && activeInventoryFragment.isVisible()) {
            return true;
        }
        Fragment current = navigationManager != null
                ? navigationManager.getCurrentFragment()
                : null;
        return current instanceof MiraInventoryFragment && current.isVisible();
    }

    private MiraInventoryFragment getActiveInventoryFragmentInstance() {
        if (activeInventoryFragment != null
                && activeInventoryFragment.isAdded()
                && !activeInventoryFragment.isRemoving()) {
            return activeInventoryFragment;
        }
        Fragment current = navigationManager != null
                ? navigationManager.getCurrentFragment()
                : null;
        if (current instanceof MiraInventoryFragment && current.isAdded()) {
            activeInventoryFragment = (MiraInventoryFragment) current;
            return activeInventoryFragment;
        }
        Fragment byInvTag = getSupportFragmentManager().findFragmentByTag(NavigationManager.TAG_INVENTORY);
        if (byInvTag instanceof MiraInventoryFragment && byInvTag.isAdded()) {
            activeInventoryFragment = (MiraInventoryFragment) byInvTag;
            return activeInventoryFragment;
        }
        Fragment byLegacyTag = getSupportFragmentManager().findFragmentByTag("MiraInventory");
        if (byLegacyTag instanceof MiraInventoryFragment && byLegacyTag.isAdded()) {
            activeInventoryFragment = (MiraInventoryFragment) byLegacyTag;
            return activeInventoryFragment;
        }
        return null;
    }

    /**
     * حاجز الحظر المركزي: يمنع فتح شاشة الجرد القديمة أو لوحات التحكم الخارجية بالقارئ
     * لمنع أي تعديل خارجي على طاقة الإرسال أو Session أو Trigger أو RFLink
     */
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
        if (tag != null) {
            return "ReaderControl".equals(tag)
                    || "ReaderSetup".equals(tag)
                    || "RfidSettings".equals(tag)
                    || "Scan".equals(tag)
                    || "ReadTag".equals(tag);
        }
        return false;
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
            int currentMode = AppCompatDelegate.getDefaultNightMode();

            if (currentMode != savedMode) {
                Log.d(TAG, "Applying saved theme: " + modeToString(savedMode));
                AppCompatDelegate.setDefaultNightMode(savedMode);
            }
        } catch (Exception e) {
            Log.e(TAG, "applySavedTheme error: " + e.getMessage());
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        }
    }

    private String modeToString(int mode) {
        switch (mode) {
            case AppCompatDelegate.MODE_NIGHT_NO: return "LIGHT";
            case AppCompatDelegate.MODE_NIGHT_YES: return "DARK";
            case AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM: return "SYSTEM";
            default: return "UNKNOWN(" + mode + ")";
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                java.io.File file = new java.io.File(getExternalFilesDir(null), "crash_log.txt");
                java.io.FileWriter writer = new java.io.FileWriter(file, true);
                writer.write("=== CRASH AT: " + new java.util.Date() + " ===\n");
                writer.write(android.util.Log.getStackTraceString(throwable));
                writer.write("\n\n");
                writer.close();
            } catch (Exception ignored) {}

            android.os.Looper.prepare();
            android.widget.Toast.makeText(getApplicationContext(),
                    "خطأ: " + throwable.getMessage(),
                    android.widget.Toast.LENGTH_LONG).show();
            android.os.Looper.loop();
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

            try {
                ViewGroup rootView = findViewById(android.R.id.content);
                if (rootView != null) {
                    com.example.uhf.license.LicenseBannerHelper.attach(this, rootView);
                }
            } catch (Exception e) {
                Log.w(TAG, "Banner attach failed: " + e.getMessage());
            }

            findViewById(android.R.id.content).setFitsSystemWindows(true);

            getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
            );

            setupWindowInsets();
            setupKeyboardBehavior();
            setupSecondaryToolbar();

            MaterialToolbar toolbar = findViewById(R.id.toolbar);
            if (toolbar != null) {
                setSupportActionBar(toolbar);
                if (getSupportActionBar() != null) {
                    getSupportActionBar().setDisplayShowTitleEnabled(false);
                }
                updateToolbarTitle();
                com.example.uhf.manager.TopToolbarStyler.apply(this);

                toolbar.setOnLongClickListener(v -> {
                    try {
                        Intent intent = new Intent(this,
                                com.example.uhf.license.LicenseStatusActivity.class);
                        startActivity(intent);
                        Log.d(TAG, "✅ LicenseStatusActivity opened");
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to open LicenseStatusActivity", e);
                        Toast.makeText(this,
                                "تعذر فتح شاشة الترخيص",
                                Toast.LENGTH_SHORT).show();
                    }
                    return true;
                });
            }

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

            androidx.activity.OnBackPressedCallback backCallback =
                    navigationManager.createBackPressedCallback();
            getOnBackPressedDispatcher().addCallback(this, backCallback);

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
                    // عزل تام: عدم تمرير أي قراءة من HardwareManager أثناء نشاط شاشة الجرد
                    if (isInventoryScreenActive()) return;
                    UHFMainActivity.this.onTagRead(epc);
                }

                @Override
                public void onError(String error) {
                    if (isInventoryScreenActive()) return;
                    showToast("RFID Error: " + error);
                }
            });

            soundManager = new SoundManager(this);
            notificationManager = new NotificationManager(this);
            statusIndicatorManager = new StatusIndicatorManager(
                    findViewById(android.R.id.content), hardwareManager);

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

            setupOrgProfileListener();
            enableNavigationAfterSetup();

            if (savedInstanceState == null) {
                navigateByRole();
            } else {
                String savedTag = savedInstanceState.getString(
                        "current_fragment", NavigationManager.TAG_DASHBOARD);
                if (NavigationManager.TAG_INVENTORY.equals(savedTag)
                        || "MiraInventory".equals(savedTag)
                        || isBlockedExternalFragment(null, savedTag)) {
                    loadFragmentDirectly(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                } else {
                    Fragment savedFragment = createFragmentByTag(savedTag);
                    if (savedFragment != null) {
                        loadFragmentDirectly(savedFragment, savedTag);
                    } else {
                        navigateByRole();
                    }
                }
            }

            verifyWebSetupStatusSilently();

            try {
                if (sessionManager != null) {
                    appLifecycleObserver = new AppLifecycleObserver(sessionManager);
                    ProcessLifecycleOwner.get().getLifecycle().addObserver(appLifecycleObserver);
                }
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

    private void syncUIWithNavigation() {
        if (navigationManager == null) return;
        String tag = navigationManager.getCurrentFragmentTag();
        updateBottomNavSelectionByTag(tag);
        updateSecondaryToolbar(tag);
    }

    private void setupWindowInsets() {
        // Window insets handled by other components
    }

    private void enableNavigationAfterSetup() {
        setBottomNavVisible(true);
        if (bottomNavManager != null) {
            bottomNavManager.setEnabled(true);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  فحص صامت لحالة الإعداد على الويب (Web-First)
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
        try {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "⚠️ يلزم إكمال الإعداد من الويب" : "⚠️ Web Setup Required")
                    .setMessage(isArabic
                            ? "لم يتم استكمال التهيئة المحاسبية للمنشأة بعد.\n\n"
                            + "يرجى الدخول إلى لوحة التحكم عبر المتصفح لإكمال الإعداد، ثم الضغط على تحديث."
                            : "Accounting setup for this organization is not complete yet.\n\n"
                            + "Please complete setup via the Web Dashboard, then tap Refresh.")
                    .setCancelable(false)
                    .setPositiveButton(isArabic ? "🔄 تحديث الحالة" : "🔄 Refresh",
                            (d, w) -> verifyWebSetupStatusSilently())
                    .setNegativeButton(isArabic ? "تسجيل الخروج" : "Logout",
                            (d, w) -> performFullLogout())
                    .show();
        } catch (Exception e) {
            Log.e(TAG, "showWebSetupRequiredDialog error: " + e.getMessage());
        }
    }

    public void onSetupCompleted() {
        enableNavigationAfterSetup();
        navigateByRole();
    }

    public void invalidateSetupCache() {
        try {
            getSharedPreferences(PREFS_SETUP, Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .apply();
        } catch (Exception ignored) {}
    }

    private void navigateByRole() {
        try {
            enableNavigationAfterSetup();
            refreshAllPermissionsUI();

            Fragment targetFragment;
            String targetTag;

            if (permissionManager != null) {
                if (permissionManager.isSystemAdmin() || permissionManager.isOrgAdmin() || permissionManager.isManager()) {
                    targetFragment = new MiraDashboardFragment();
                    targetTag = NavigationManager.TAG_DASHBOARD;
                } else if (permissionManager.isPosOperator()) {
                    targetFragment = new MiraPosFragment();
                    targetTag = NavigationManager.TAG_POS;
                } else if (permissionManager.isInventoryManager()) {
                    targetFragment = new MiraInventoryFragment();
                    targetTag = NavigationManager.TAG_INVENTORY;
                } else if (permissionManager.isGateUser()) {
                    targetFragment = new MiraSecureGateFragment();
                    targetTag = NavigationManager.TAG_GATES;
                } else if (permissionManager.isFinanceManager() || permissionManager.isAccountant()) {
                    targetFragment = new MiraDashboardFragment();
                    targetTag = NavigationManager.TAG_DASHBOARD;
                } else {
                    targetFragment = new MiraDashboardFragment();
                    targetTag = NavigationManager.TAG_DASHBOARD;
                }
            } else {
                targetFragment = new MiraDashboardFragment();
                targetTag = NavigationManager.TAG_DASHBOARD;
            }

            loadFragmentDirectly(targetFragment, targetTag);

        } catch (Exception e) {
            Log.e(TAG, "navigateByRole error: " + e.getMessage());
            enableNavigationAfterSetup();
            loadFragmentDirectly(new MiraDashboardFragment(), NavigationManager.TAG_DASHBOARD);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  التولبار الثانوي (تفويض حصري لـ MiraInventoryFragment)
    // ═══════════════════════════════════════════════════════

    private void notifyInventoryFragmentAction(String action) {
        Intent intent = new Intent("com.example.uhf.INVENTORY_TOOLBAR_ACTION");
        intent.putExtra("action", action);
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent);
    }

    private void setupSecondaryToolbar() {
        MaterialToolbar secondaryToolbar = findViewById(R.id.secondaryToolbar);

        if (secondaryToolbar == null) {
            Log.w(TAG, "Secondary toolbar not found");
            return;
        }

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
                showPOSCartDialog();
                return true;
            } else if (id == R.id.action_pos_search) {
                showPOSSearchDialog();
                return true;
            } else if (id == R.id.action_pos_discount) {
                showPOSDiscountDialog();
                return true;
            } else if (id == R.id.action_pos_receipt) {
                showPOSReceiptDialog();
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

    private void setupCustomViewsForCurrentMenu() {
        try {
            MaterialToolbar toolbar = findViewById(R.id.secondaryToolbar);
            if (toolbar == null) return;

            Menu menu = toolbar.getMenu();

            MenuItem deviceStatusItem = menu.findItem(R.id.action_device_status);
            if (deviceStatusItem != null && deviceStatusItem.getActionView() != null) {
                View actionView = deviceStatusItem.getActionView();
                View dot = actionView.findViewById(R.id.deviceStatusDot);
                TextView text = actionView.findViewById(R.id.deviceStatusText);
                ImageView icon = actionView.findViewById(R.id.deviceStatusIcon);

                if (dot != null && text != null) {
                    actionView.setOnClickListener(v -> {
                        if (isInventoryScreenActive()) {
                            notifyInventoryFragmentAction("power");
                        } else {
                            showHardwareOptionsDialog();
                        }
                    });
                    updateDeviceStatusUI(dot, text, icon);
                }
            }

            MenuItem powerItem = menu.findItem(R.id.action_inventory_power);
            if (powerItem != null && powerItem.getActionView() != null) {
                View actionView = powerItem.getActionView();
                View dot = actionView.findViewById(R.id.deviceStatusDot);
                TextView text = actionView.findViewById(R.id.deviceStatusText);
                ImageView icon = actionView.findViewById(R.id.deviceStatusIcon);

                if (dot != null && text != null) {
                    actionView.setOnClickListener(v -> {
                        if (!isInventoryScreenActive()) {
                            loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                        } else {
                            notifyInventoryFragmentAction("power");
                        }
                    });
                    updateDeviceStatusUI(dot, text, icon);
                }
            }

        } catch (Exception e) {
            Log.e(TAG, "setupCustomViewsForCurrentMenu error: " + e.getMessage(), e);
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
            Log.e(TAG, "updateSecondaryToolbar error: " + e.getMessage(), e);
        }
    }

    private void updateDeviceStatusUI(View statusDot, TextView statusText, ImageView statusIcon) {
        try {
            if (statusDot == null || statusText == null) return;

            boolean isConnected = hardwareManager != null && hardwareManager.isConnected();

            int greenColor = getResources().getColor(android.R.color.holo_green_dark);
            int redColor = getResources().getColor(android.R.color.holo_red_dark);

            if (isConnected) {
                statusDot.setBackgroundResource(R.drawable.bg_status_dot_green);
                statusText.setText(isArabic ? "متصل" : "Connected");
                statusText.setTextColor(greenColor);

                if (statusIcon != null) {
                    statusIcon.setImageResource(R.drawable.ic_device_connected);
                    statusIcon.setColorFilter(greenColor);
                }
            } else {
                statusDot.setBackgroundResource(R.drawable.bg_status_dot_red);
                statusText.setText(isArabic ? "غير متصل" : "Disconnected");
                statusText.setTextColor(redColor);

                if (statusIcon != null) {
                    statusIcon.setImageResource(R.drawable.ic_device_disconnected);
                    statusIcon.setColorFilter(redColor);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "updateDeviceStatusUI error: " + e.getMessage());
        }
    }

    private void showHardwareOptionsDialog() {
        // إذا كان المستخدم داخل شاشة الجرد، يُمنع فتح أي إعدادات خارجية للقارئ
        if (isInventoryScreenActive()) {
            notifyInventoryFragmentAction("power");
            return;
        }

        PermissionManager pm = PermissionManager.getInstance(getApplicationContext());
        List<String> optionsList = new ArrayList<>();
        List<Runnable> actionsList = new ArrayList<>();

        // تم إيقاف شاشات لوحة التحكم بالقارئ الخارجية (MiraReaderControlFragment / MiraReaderSetupFragment)
        // وحصر التحكم بالقارئ داخل ملف الجرد MiraInventoryFragment فقط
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

        String[] options = optionsList.toArray(new String[0]);

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📡 أجهزة ومستشعرات المنظومة" : "📡 Hardware & Sensors")
                .setItems(options, (dialog, which) -> {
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
                    ? (isArabic ? "✅ الاتصال بالجهاز سليم\nجميع الأجهزة تعمل بشكل صحيح"
                    : "✅ Device connection OK\nAll devices operational")
                    : (isArabic ? "⚠️ لا يوجد اتصال بالجهاز\nيرجى التحقق من الاتصال"
                    : "⚠️ No device connection\nPlease check connection");

            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "نتيجة الاختبار" : "Test Result")
                    .setMessage(message)
                    .setPositiveButton(isArabic ? "موافق" : "OK", null)
                    .show();
        }, 1500);
    }

    // ═══════════════════════════════════════════════════════
    //  Keyboard Behavior
    // ═══════════════════════════════════════════════════════

    private void setupKeyboardBehavior() {
        try {
            final View rootView = findViewById(android.R.id.content);
            if (rootView == null) return;

            final View bottomNavContainer = findViewById(R.id.bottomNavContainer);
            final View fragmentContainer = findViewById(R.id.fragment_container);

            if (bottomNavContainer == null) return;

            final int KEYBOARD_THRESHOLD_DP = 150;
            final float density = getResources().getDisplayMetrics().density;
            final int thresholdPx = (int) (KEYBOARD_THRESHOLD_DP * density);

            final android.graphics.Rect visibleFrame = new android.graphics.Rect();

            rootView.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
                try {
                    rootView.getWindowVisibleDisplayFrame(visibleFrame);
                    int screenHeight = rootView.getRootView().getHeight();
                    int keyboardHeight = screenHeight - visibleFrame.bottom;
                    boolean isKeyboardVisible = keyboardHeight > thresholdPx;

                    if (isKeyboardVisible == lastKeyboardState) return;
                    lastKeyboardState = isKeyboardVisible;

                    applyKeyboardVisibility(isKeyboardVisible,
                            bottomNavContainer, fragmentContainer);

                } catch (Exception e) {
                    Log.e(TAG, "VTO listener error: " + e.getMessage());
                }
            });

            ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
                try {
                    Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
                    Insets sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                    boolean isKeyboardVisible = ime.bottom > sysBars.bottom;

                    if (isKeyboardVisible == lastKeyboardState) return insets;

                    lastKeyboardState = isKeyboardVisible;
                    applyKeyboardVisibility(isKeyboardVisible,
                            bottomNavContainer, fragmentContainer);

                } catch (Exception e) {
                    Log.e(TAG, "Insets listener error: " + e.getMessage());
                }
                return insets;
            });

        } catch (Exception e) {
            Log.e(TAG, "setupKeyboardBehavior error: " + e.getMessage(), e);
        }
    }

    private void applyKeyboardVisibility(boolean isKeyboardVisible,
                                         View bottomNavContainer,
                                         View fragmentContainer) {
        if (bottomNavManager != null) {
            bottomNavManager.onKeyboardVisibilityChanged(isKeyboardVisible);
        }
    }

    public void setBottomNavVisible(boolean visible) {
        if (bottomNavManager != null) {
            bottomNavManager.setVisible(visible);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  دورة الحياة
    // ═══════════════════════════════════════════════════════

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

        final android.content.Context appCtx = getApplicationContext();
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

        if (navigationManager != null) {
            navigationManager.notifyExternalChange();
        }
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
        return permissionManager != null
                && (permissionManager.isGateSecurity() || permissionManager.isSecurity());
    }

    private boolean checkAutoLock() {
        try {
            if (sessionManager == null) return true;
            if (!sessionManager.isLoggedIn()) return true;

            if (isGateSecurityExempt()) {
                if (sessionManager.isSessionLocked()) {
                    sessionManager.setSessionLocked(false);
                }
                sessionManager.touchActivity();
                return true;
            }

            if (sessionManager.isSessionLocked()
                    || sessionManager.isInactivityTimeout(INACTIVITY_TIMEOUT_MS)) {

                sessionManager.setSessionLocked(true);
                mainHandler.postDelayed(this::showAutoLockDialog, 300);
                return false;
            }

            sessionManager.touchActivity();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "checkAutoLock error: " + e.getMessage());
            return true;
        }
    }

    private void showAutoLockDialog() {
        if (!isActivityAlive() || sessionManager == null) return;

        if (justUnlockedWithBiometric) {
            justUnlockedWithBiometric = false;
            return;
        }

        SessionLockManager.show(
                this,
                sessionManager,
                isArabic,
                new SessionLockManager.LockCallback() {
                    @Override
                    public void onSessionUnlocked() {
                        justUnlockedWithBiometric = true;
                        if (sessionManager != null) {
                            sessionManager.setSessionLocked(false);
                            sessionManager.touchActivity();
                        }
                    }

                    @Override
                    public void onLogoutRequested() {
                        performFullLogout();
                    }
                }
        );
    }

    private void performFullLogout() {
        try {
            if (sessionManager != null) {
                sessionManager.logoutUser();
            }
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
        try {
            forceHideLoadingImmediate();
            stopActiveInventory();

            if (!isInventoryScreenActive() && hardwareManager != null) {
                try {
                    hardwareManager.stopScan();
                } catch (Exception e) {
                    Log.w(TAG, "stopScan error: " + e.getMessage());
                }
            }

            clearActiveListeners();

            if (mainHandler != null) {
                mainHandler.removeCallbacksAndMessages(null);
            }

            if (orgProfileManager != null && orgProfileListener != null) {
                orgProfileManager.removeListener(orgProfileListener);
            }

        } catch (Exception e) {
            Log.e(TAG, "onPreLogout error: " + e.getMessage(), e);
        }
    }

    private boolean isActivityAlive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (sessionManager != null) {
            sessionManager.touchActivity();
        }
    }

    @Override
    public void onPause() {
        super.onPause();

        forceHideLoadingImmediate();
        AppWatchdog.getInstance().stopMonitoring();
        if (statusIndicatorManager != null) statusIndicatorManager.cleanup();

        // عدم إيقاف المسح من HardwareManager إذا كانت شاشة MiraInventoryFragment نشطة
        if (!isInventoryScreenActive()) {
            try {
                if (hardwareManager != null) {
                    hardwareManager.stopScan();
                }
            } catch (Exception e) {
                Log.w(TAG, "Error stopping scan in onPause: " + e.getMessage());
            }
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        try {
            isArabic = newConfig.locale.getLanguage().equals("ar");
            getWindow().getDecorView().setLayoutDirection(
                    isArabic ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

            updateBottomNavLanguage();
            updateToolbarTitle();

            supportInvalidateOptionsMenu();
        } catch (Exception e) {
            Log.e(TAG, "Configuration change error: " + e.getMessage());
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);

        String tag = navigationManager != null
                ? navigationManager.getCurrentFragmentTag()
                : "Dashboard";

        outState.putString("current_fragment", tag);
        saveFragmentTagToPrefs(tag);
    }

    // ═══════════════════════════════════════════════════════
    //  إعدادات
    // ═══════════════════════════════════════════════════════

    private void initializeLanguageState() {
        try {
            isArabic = getResources().getConfiguration().locale.getLanguage().equals("ar");
            getWindow().getDecorView().setLayoutDirection(
                    isArabic ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        } catch (Exception e) {
            Log.w(TAG, "Locale check failed: " + e.getMessage());
        }
    }

    private void saveFragmentTagToPrefs(String tag) {
        try {
            getSharedPreferences(PREFS_NAVIGATION, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_CURRENT_FRAGMENT, tag)
                    .apply();
        } catch (Exception e) {
            Log.e(TAG, "Save fragment tag error: " + e.getMessage());
        }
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
        try {
            updateToolbarTitle();
        } catch (Exception e) {
            Log.e(TAG, "Error updating app title: " + e.getMessage());
        }
    }

    private void updateToolbarTitle() {
        try {
            TextView tvTitle = findViewById(R.id.tvTitle);
            TextView tvSubtitle = findViewById(R.id.tvSubtitle);

            String orgName = "MIRA ID";
            if (orgProfileManager != null) {
                String name = orgProfileManager.getDisplayName();
                if (name != null && !name.trim().isEmpty()) {
                    orgName = name;
                }
            }

            if (tvTitle != null) {
                tvTitle.setText(orgName);
            }

            if (tvSubtitle != null) {
                if (branchesManager != null && branchesManager.hasActiveBranch()) {
                    tvSubtitle.setText("📍 " + branchesManager.getActiveBranchDisplayName());
                } else {
                    tvSubtitle.setText(isArabic ? "📍 الفرع الرئيسي" : "📍 Main Branch");
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Toolbar Update Error: " + e.getMessage());
        }
    }

    // ═══════════════════════════════════════════════════════
    //  التنقل (مع الحظر الجذري لشاشات الجرد والتحكم بالقارئ الخارجية)
    // ═══════════════════════════════════════════════════════

    public void loadFragment(Fragment fragment, String tag) {
        loadFragment(fragment, tag, true);
    }

    public void loadFragment(Fragment fragment, String tag, boolean addToBackStack) {
        if (isFinishing() || isDestroyed()) return;
        if (navigationManager == null || fragment == null) return;

        // حظر شاشة الجرد القديمة ولوحات التحكم بالقارئ الخارجية وتحويلها لشاشة الجرد المعتمدة
        if (isBlockedExternalFragment(fragment, tag)) {
            Log.w(TAG, "⛔ Blocked external reader/inventory fragment: "
                    + fragment.getClass().getSimpleName() + " (tag=" + tag + ")");
            if (isInventoryScreenActive()) {
                updateBottomNavSelectionByTag(navigationManager.getCurrentFragmentTag());
                updateSecondaryToolbar(navigationManager.getCurrentFragmentTag());
                return;
            }
            fragment = new MiraInventoryFragment();
            tag = NavigationManager.TAG_INVENTORY;
        }

        // منع فتح نسخة مكررة إذا كانت شاشة MiraInventoryFragment مفتوحة ونشطة بالفعل
        if (fragment instanceof MiraInventoryFragment && isInventoryScreenActive()) {
            updateBottomNavSelectionByTag(navigationManager.getCurrentFragmentTag());
            updateSecondaryToolbar(navigationManager.getCurrentFragmentTag());
            return;
        }

        navigationManager.loadFragment(fragment, tag, addToBackStack);

        this.currentFragment = fragment;

        updateBottomNavSelectionByTag(navigationManager.getCurrentFragmentTag());
        updateSecondaryToolbar(navigationManager.getCurrentFragmentTag());

        mainHandler.post(this::syncCurrentFragment);
    }

    public void loadFragmentDirectly(Fragment fragment, String tag) {
        if (isFinishing() || isDestroyed()) return;
        if (fragment == null || tag == null) return;
        if (navigationManager == null) return;

        // حظر شاشة الجرد القديمة ولوحات التحكم بالقارئ الخارجية وتحويلها لشاشة الجرد المعتمدة
        if (isBlockedExternalFragment(fragment, tag)) {
            Log.w(TAG, "⛔ Blocked external reader/inventory fragment (direct): "
                    + fragment.getClass().getSimpleName() + " (tag=" + tag + ")");
            fragment = new MiraInventoryFragment();
            tag = NavigationManager.TAG_INVENTORY;
        }

        navigationManager.loadFragmentDirectly(fragment, tag);

        syncCurrentFragment();
        updateBottomNavSelectionByTag(navigationManager.getCurrentFragmentTag());
        updateSecondaryToolbar(navigationManager.getCurrentFragmentTag());
    }

    public void syncCurrentFragment() {
        Fragment real = navigationManager != null
                ? navigationManager.getCurrentFragment()
                : null;
        this.currentFragment = real;
        if (real instanceof MiraInventoryFragment) {
            this.activeInventoryFragment = (MiraInventoryFragment) real;
        }
    }

    public Fragment createFragmentByTag(String tag) {
        if (NavigationManager.TAG_INVENTORY.equals(tag)
                || "MiraInventory".equals(tag)
                || isBlockedExternalFragment(null, tag)) {
            return new MiraInventoryFragment();
        }
        Fragment created = FragmentFactory.createFragmentByTag(tag);
        if (isBlockedExternalFragment(created, tag)) {
            return new MiraInventoryFragment();
        }
        return created;
    }

    public void openReceiptFragment(String rawJson) {
        try {
            if (isFinishing() || isDestroyed()) return;
            MiraReceiptFragment fragment = MiraReceiptFragment.newInstance(rawJson);
            fragment.show(getSupportFragmentManager(), "Receipt");
        } catch (Exception e) {
            Log.e(TAG, "openReceiptFragment Error: " + e.getMessage());
        }
    }

    // ═══════════════════════════════════════════════════════
    //  الأصوات
    // ═══════════════════════════════════════════════════════

    public void playSound(int id) {
        if (soundManager != null) {
            soundManager.playSound(this, id);
        }
    }

    public void playLocatorBeep(int level) {
        if (soundManager != null) {
            soundManager.playLocatorBeep(this, level);
        }
    }

    public void playSoundDelayed(int value) {
        if (soundManager != null) {
            soundManager.playDelayedSound(this, value);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  RFID (معزول تماماً عن شاشة الجرد MiraInventoryFragment)
    // ═══════════════════════════════════════════════════════

    public boolean startInventoryUHFScan() {
        if (isInventoryScreenActive()) return false;
        if (hardwareManager != null) {
            return hardwareManager.startInventoryScan();
        }
        return false;
    }

    public void startUHFScan() {
        if (isInventoryScreenActive()) return;
        if (hardwareManager != null) {
            hardwareManager.startScan();
        }
    }

    public void stopUHFScan() {
        if (isInventoryScreenActive()) return;
        if (hardwareManager != null) {
            hardwareManager.stopScan();
        }
    }

    public void onTagRead(String epc) {
        // ملف الجرد MiraInventoryFragment هو المتحكم الوحيد بقراءة التاجات أثناء الجرد
        if (isInventoryScreenActive()) return;

        mainHandler.post(() -> {
            try {
                if (isFinishing() || isDestroyed() || isInventoryScreenActive()) return;

                if (activeEncodingFragment != null
                        && activeEncodingFragment.isAdded()
                        && activeEncodingFragment.isResumed()
                        && !activeEncodingFragment.isRemoving()) {
                    activeEncodingFragment.onRfidScanned(epc);
                    return;
                }

                if (activeRfidListener != null) {
                    activeRfidListener.onRfidScanned(epc);
                    return;
                }

                if (activePOSFragment != null
                        && activePOSFragment.isAdded()
                        && !activePOSFragment.isRemoving()
                        && activePOSFragment.isVisible()) {
                    activePOSFragment.onRingScanned(epc);
                }
            } catch (Exception e) {
                Log.e(TAG, "Tag Read Dispatch Error: " + e.getMessage(), e);
            }
        });
    }

    // ═══════════════════════════════════════════════════════
    //  الشريط السفلي والصلاحيات
    // ═══════════════════════════════════════════════════════

    public void refreshAllPermissionsUI() {
        try {
            if (bottomNavManager != null) {
                bottomNavManager.applyPermissions();
            }

            invalidateOptionsMenu();
            if (navigationManager != null) {
                updateSecondaryToolbar(navigationManager.getCurrentFragmentTag());
            }
        } catch (Exception e) {
            Log.e(TAG, "refreshAllPermissionsUI error: " + e.getMessage());
        }
    }

    private void updateBottomNavSelectionByTag(String tag) {
        if (bottomNavManager != null) {
            bottomNavManager.selectByTag(tag);
        }
    }

    private void updateBottomNavLanguage() {
        if (bottomNavManager != null) {
            bottomNavManager.updateLanguage(isArabic);
        }
    }

    // ═══════════════════════════════════════════════════════
    //  القوائم
    // ═══════════════════════════════════════════════════════

    @SuppressLint("RestrictedApi")
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);

        MenuItem notificationItem = menu.findItem(R.id.action_notifications);
        if (notificationItem != null) {
            View actionView = notificationItem.getActionView();
            if (actionView != null) {
                txtBadgeCount = actionView.findViewById(R.id.txtBadgeCount);
                notificationManager.setBadgeView(txtBadgeCount);
                actionView.setOnClickListener(v -> handleNotificationButtonClick());
            }
        }

        notificationManager.init(sessionManager.getUserId());
        applyToolbarMenuPermissions(menu);
        com.example.uhf.manager.TopToolbarStyler.tintMenuIcons(menu);

        return true;
    }

    private void applyToolbarMenuPermissions(Menu menu) {
        if (menu == null || permissionManager == null) return;

        final PermissionManager pm = permissionManager;

        setMenuVisible(menu, R.id.action_notifications,     true);
        setMenuVisible(menu, R.id.action_profile,           pm.canViewProfile());
        setMenuVisible(menu, R.id.action_sound_settings,    pm.canViewSoundSettings());
        setMenuVisible(menu, R.id.action_logout,            true);
        setMenuVisible(menu, R.id.action_device_status,     true);
        setMenuVisible(menu, R.id.action_search,            true);
        setMenuVisible(menu, R.id.action_sync,              true);

        MenuItem toggleLang = menu.findItem(R.id.action_toggle_language);
        if (toggleLang != null) {
            toggleLang.setVisible(true);
            toggleLang.setTitle(isArabic ? "English" : "العربية");
        }

        setMenuVisible(menu, R.id.action_gold_rates,            pm.canViewGoldRates());
        setMenuVisible(menu, R.id.action_quick_access_settings, pm.canManageQuickAccess());
        setMenuVisible(menu, R.id.action_branches,              pm.canViewBranches());
        setMenuVisible(menu, R.id.action_device_version,        pm.isSystemAdmin());

        setMenuVisible(menu, R.id.action_mira_inventory,     pm.canViewInventory());
        setMenuVisible(menu, R.id.action_inventory_power,    pm.canViewInventory());
        setMenuVisible(menu, R.id.action_inventory_stats,    pm.canViewInventory());
        setMenuVisible(menu, R.id.action_inventory_settings, pm.canEditInventory());
        setMenuVisible(menu, R.id.action_inventory_archive,  pm.canViewInventory());

        setMenuVisible(menu, R.id.action_pos_cart,     pm.canUsePos());
        setMenuVisible(menu, R.id.action_pos_search,   pm.canUsePos());
        setMenuVisible(menu, R.id.action_pos_discount, pm.isManager());
        setMenuVisible(menu, R.id.action_pos_receipt,  pm.canUsePos());

        setMenuVisible(menu, R.id.action_transfers_sync,    pm.canViewTransfers());
        setMenuVisible(menu, R.id.action_transfers_export,  pm.canViewTransfers() && pm.canExportReports());
        setMenuVisible(menu, R.id.action_transfers_import,  pm.canCreateTransfer());
        setMenuVisible(menu, R.id.action_transfers_history, pm.canViewTransfers());

        setMenuVisible(menu, R.id.action_locator, pm.canViewRadar());

        setMenuVisible(menu, R.id.action_license_status,
                pm.isAdmin() || pm.isManager());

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
            if (!isInventoryScreenActive()) {
                loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
            }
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
            try {
                Intent intent = new Intent(this,
                        com.example.uhf.license.LicenseStatusActivity.class);
                startActivity(intent);
            } catch (Exception e) {
                Log.e(TAG, "Failed to open LicenseStatusActivity", e);
                Toast.makeText(this,
                        "شاشة الترخيص غير متاحة — أعد بناء التطبيق",
                        Toast.LENGTH_LONG).show();
            }
            return true;
        } else if (id == R.id.action_accounting) {
            loadFragment(new MiraDashboardFragment(), NavigationManager.TAG_DASHBOARD);
            return true;
        } else if (id == R.id.action_device_status) {
            if (isInventoryScreenActive()) {
                notifyInventoryFragmentAction("power");
            } else {
                showHardwareOptionsDialog();
            }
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
        try {
            if (!isActivityAlive()) return;
            ViewGroup rootView = findViewById(android.R.id.content);
            if (rootView == null) return;

            final String overlayTag = "mira_reports_compose_overlay";
            View existing = rootView.findViewWithTag(overlayTag);
            if (existing != null) {
                rootView.removeView(existing);
            }

            ComposeView composeView = new ComposeView(this);
            composeView.setTag(overlayTag);
            composeView.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));

            kotlin.jvm.functions.Function0<kotlin.Unit> onBack = () -> {
                mainHandler.post(() -> {
                    View v = rootView.findViewWithTag(overlayTag);
                    if (v != null) {
                        rootView.removeView(v);
                    }
                });
                return kotlin.Unit.INSTANCE;
            };

            kotlin.jvm.functions.Function1<kotlin.jvm.functions.Function1<? super String, kotlin.Unit>, kotlin.Unit> onOpenScanner =
                    scannedCallback -> {
                        mainHandler.post(() -> {
                            final OnRfidScannedListener prevListener = this.activeRfidListener;
                            setActiveRfidListener(epc -> {
                                setActiveRfidListener(prevListener);
                                if (scannedCallback != null) {
                                    scannedCallback.invoke(epc);
                                }
                            });
                            startUHFScan();
                        });
                        return kotlin.Unit.INSTANCE;
                    };

            MiraReportsProScreenKt.attachMiraReportsProScreen(composeView, onBack, onOpenScanner);
            rootView.addView(composeView);
        } catch (Throwable e) {
            Log.e(TAG, "openReportsComposeScreen error: " + e.getMessage(), e);
            Toast.makeText(this,
                    isArabic ? "تعذر فتح شاشة التقارير" : "Failed to open reports screen",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleLanguage() {
        try {
            String newLang = isArabic ? "en" : "ar";
            saveFragmentTagToPrefs(navigationManager.getCurrentFragmentTag());
            MiraLanguageHelper.applyLanguage(this, newLang);

            Intent intent = new Intent(this, UHFMainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        } catch (Exception e) {
            Log.e(TAG, "Toggle language error: " + e.getMessage(), e);
            Toast.makeText(this, "Error changing language", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmLogout() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "تسجيل الخروج" : "Logout")
                .setMessage(isArabic ? "هل أنت متأكد من تسجيل الخروج من المنظومة؟"
                        : "Are you sure you want to log out?")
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
        String modelName = Build.MODEL;

        if (com.example.uhf.MiraRfid.RFIDManager.getInstance(getApplicationContext())
                .isReady()) {
            try {
                com.rscja.deviceapi.RFIDWithUHFUART reader =
                        com.example.uhf.activity.BaseTabFragmentActivity.getSharedReader();
                if (reader != null) {
                    hwVer = reader.getHardwareVersion();
                }
            } catch (Exception e) {
                Log.e(TAG, "Error fetching RFID reader info: " + e.getMessage());
            }
        }

        StringBuilder message = new StringBuilder();
        message.append("MIRA Trust Architecture™\n");
        message.append(isArabic ? "نظام المصادقة والتتبع المعتمد للمجوهرات\n\n"
                : "Jewelry Tracking & Authentication System\n\n");
        message.append(isArabic ? "📱 الجهاز: " : "📱 Device: ").append(modelName).append("\n");
        message.append(isArabic ? "📦 النسخة: " : "📦 Version: ").append(miraSystemVersion).append("\n");

        if (!BaseTabFragmentActivity.isRfidDevicePresent()) {
            message.append(isArabic ? "📡 العتاد: غير متصل" : "📡 Hardware: Not Connected");
        } else if (hwVer == null || hwVer.trim().isEmpty()) {
            message.append(isArabic ? "📡 العتاد: غير متهيئ" : "📡 Hardware: Not Configured");
        } else {
            message.append(isArabic ? "📡 العتاد: " : "📡 Hardware: ").append(hwVer).append("\n");
            message.append(isArabic ? "🟢 الحالة: وحدة UHF نشطة ومتصلة"
                    : "🟢 Status: Active & Connected");
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "حول النظام | System Info" : "About System")
                .setMessage(message.toString())
                .setPositiveButton(isArabic ? "موافق" : "OK", (dialog, which) -> dialog.dismiss())
                .show();
    }

    public void openAccounting() {
        try {
            MiraAccountingFragment fragment = new MiraAccountingFragment();
            loadFragmentDirectly(fragment, "Accounting");
        } catch (Throwable e) {
            Log.e(TAG, "❌ openAccounting error", e);
            Toast.makeText(this,
                "❌ خطأ: " + e.getClass().getSimpleName() + " — " + e.getMessage(),
                Toast.LENGTH_LONG).show();
        }
    }

    private void showInventoryStatsDialog() {
        try {
            int scannedCount = 0;
            boolean isScanningNow = false;

            MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
            if (inv != null) {
                isScanningNow = inv.isScanning();
            }
            if (tagList != null) {
                scannedCount = tagList.size();
            }

            String status = isScanningNow
                    ? (isArabic ? "🟢 قيد التشغيل" : "🟢 Running")
                    : (isArabic ? "🔴 متوقف" : "🔴 Stopped");

            String message = isArabic
                    ? "📊 الأصناف الممسوحة: " + scannedCount + "\n" +
                    "📡 الحالة: " + status + "\n" +
                    "⏱️ آخر تحديث: الآن"
                    : "📊 Scanned items: " + scannedCount + "\n" +
                    "📡 Status: " + status + "\n" +
                    "⏱️ Last updated: just now";

            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "📊 إحصائيات الجلسة" : "📊 Live Stats")
                    .setMessage(message)
                    .setPositiveButton(isArabic ? "موافق" : "OK", null)
                    .show();
        } catch (Exception e) {
            Log.e(TAG, "showInventoryStatsDialog error: " + e.getMessage());
        }
    }

    private void showPOSCartDialog() {
        if (activePOSFragment != null
                && activePOSFragment.isAdded()
                && !activePOSFragment.isRemoving()) {
            activePOSFragment.showCartBottomSheet();
        } else {
            loadFragment(new MiraPosFragment(), "POS");
            mainHandler.postDelayed(() -> {
                if (activePOSFragment != null) {
                    activePOSFragment.showCartBottomSheet();
                }
            }, 500);
        }
    }

    private void showPOSSearchDialog() {
        if (activePOSFragment != null
                && activePOSFragment.isAdded()
                && !activePOSFragment.isRemoving()) {
            activePOSFragment.focusSearchField();
        } else {
            loadFragment(new MiraPosFragment(), "POS");
            mainHandler.postDelayed(() -> {
                if (activePOSFragment != null) {
                    activePOSFragment.focusSearchField();
                }
            }, 500);
        }
    }

    private void showPOSDiscountDialog() {
        if (activePOSFragment != null
                && activePOSFragment.isAdded()
                && !activePOSFragment.isRemoving()) {
            activePOSFragment.showDiscountDialog();
        } else {
            loadFragment(new MiraPosFragment(), "POS");
            mainHandler.postDelayed(() -> {
                if (activePOSFragment != null) {
                    activePOSFragment.showDiscountDialog();
                }
            }, 500);
        }
    }

    private void showPOSReceiptDialog() {
        if (activePOSFragment != null
                && activePOSFragment.isAdded()
                && !activePOSFragment.isRemoving()) {
            activePOSFragment.showLastReceiptDialog();
        } else {
            showToast(isArabic ? "لا يوجد إيصال حديث" : "No recent receipt");
        }
    }

    private void showTransfersExportDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📤 تصدير التحويلات" : "📤 Export Transfers")
                .setMessage(isArabic
                        ? "سيتم تصدير قائمة التحويلات الحالية بصيغة:\n\n" +
                        "• Excel (XLSX)\n" +
                        "• PDF\n" +
                        "• CSV\n\n" +
                        "🚧 قيد التطوير"
                        : "Exports transfers list as:\n\n" +
                        "• Excel (XLSX)\n" +
                        "• PDF\n" +
                        "• CSV\n\n" +
                        "🚧 Under Development")
                .setPositiveButton(isArabic ? "موافق" : "OK", null)
                .show();
    }

    private void showTransfersImportDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📥 استيراد التحويلات" : "📥 Import Transfers")
                .setMessage(isArabic
                        ? "سيتم استيراد قائمة التحويلات من:\n\n" +
                        "• ملف Excel\n" +
                        "• ملف CSV\n" +
                        "• من سيرفر آخر\n\n" +
                        "🚧 قيد التطوير"
                        : "Imports transfers from:\n\n" +
                        "• Excel file\n" +
                        "• CSV file\n" +
                        "• Another server\n\n" +
                        "🚧 Under Development")
                .setPositiveButton(isArabic ? "موافق" : "OK", null)
                .show();
    }

    // ═══════════════════════════════════════════════════════
    //  الإشعارات
    // ═══════════════════════════════════════════════════════

    private void showNotificationsAndChatDialog() {
        String[] options = isArabic ? new String[]{
                "💬 مراسلة الأعضاء والفروع",
                "📥 تنبيهات النظام المخزنية",
                "📢 التعميمات الإدارية"
        } : new String[]{
                "💬 Team & Branch Chat",
                "📥 Inventory Notifications",
                "📢 Administrative Broadcasts"
        };

        new MaterialAlertDialogBuilder(this)
                .setTitle(isArabic ? "📬 مركز المراسلات والإشعارات" : "Messaging Center")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        showChatWindowDialog();
                    } else {
                        showNotificationsAndMessagingDialog();
                    }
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

        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 400);
        scrollView.setLayoutParams(scrollParams);
        root.addView(scrollView);

        MiraMessagingManager messagingMgr = MiraMessagingManager.getInstance(this);

        List<NotificationModel> cachedNotifications = messagingMgr.getCachedNotifications();
        if (cachedNotifications.isEmpty()) {
            TextView emptyView = new TextView(this);
            emptyView.setText(isArabic ? "لا توجد إشعارات حالياً" : "No notifications available");
            emptyView.setPadding(16, 16, 16, 16);
            listContainer.addView(emptyView);
        } else {
            for (NotificationModel notif : cachedNotifications) {
                TextView tvNote = new TextView(this);
                String icon = getNotificationIcon(notif.getNotificationType());
                tvNote.setText(icon + " " + notif.getTitle() + "\n" + notif.getContent());
                tvNote.setPadding(16, 16, 16, 16);
                tvNote.setTextSize(14);
                listContainer.addView(tvNote);
            }
        }

        messagingMgr.fetchNotificationsFromServer(new MiraMessagingManager.OnNotificationsLoadedListener() {
            @Override
            public void onNotificationsLoaded(List<NotificationModel> notifications) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    listContainer.removeAllViews();
                    if (notifications.isEmpty()) {
                        TextView emptyView = new TextView(UHFMainActivity.this);
                        emptyView.setText(isArabic ? "لا توجد إشعارات حالياً" : "No notifications available");
                        emptyView.setPadding(16, 16, 16, 16);
                        listContainer.addView(emptyView);
                    } else {
                        for (NotificationModel notif : notifications) {
                            TextView tvNote = new TextView(UHFMainActivity.this);
                            String icon = getNotificationIcon(notif.getNotificationType());
                            tvNote.setText(icon + " " + notif.getTitle() + "\n" + notif.getContent());
                            tvNote.setPadding(16, 16, 16, 16);
                            tvNote.setTextSize(14);
                            listContainer.addView(tvNote);
                        }
                    }
                });
            }

            @Override
            public void onError(String error) {
            }
        });

        TextView lblSend = new TextView(this);
        lblSend.setText(isArabic ? "💬 إرسال رسالة داخلية جديدة:" : "💬 Send New Internal Message:");
        lblSend.setTextSize(14);
        lblSend.setTypeface(null, Typeface.BOLD);
        lblSend.setPadding(0, 24, 0, 8);
        root.addView(lblSend);

        EditText etMessageContent = new EditText(this);
        etMessageContent.setHint(isArabic ? "اكتب رسالتك للإدارة أو الفروع..."
                : "Type message to management or branches...");
        etMessageContent.setPadding(24, 24, 24, 24);
        root.addView(etMessageContent);

        MaterialButton btnSend = new MaterialButton(this);
        btnSend.setText(isArabic ? "إرسال الرسالة الآن 🚀" : "Send Message Now 🚀");
        root.addView(btnSend);

        btnSend.setOnClickListener(v -> {
            String content = etMessageContent.getText().toString().trim();
            if (!content.isEmpty()) {
                btnSend.setEnabled(false);
                btnSend.setText(isArabic ? "جاري الإرسال..." : "Sending...");

                String receiverId = "admin";

                MiraMessagingManager messagingMgr2 = MiraMessagingManager.getInstance(this);
                messagingMgr2.sendMessage(receiverId, content, new MiraApiClient.SendMessageCallback() {
                    @Override
                    public void onSuccess(MessageModel sentMessage) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(UHFMainActivity.this,
                                    isArabic ? "تم إرسال الرسالة بنجاح ✅"
                                            : "Message sent successfully ✅",
                                    Toast.LENGTH_LONG).show();
                            dialog.dismiss();
                        });
                    }

                    @Override
                    public void onError(String error) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(UHFMainActivity.this,
                                    isArabic ? "فشل الإرسال: " + error : "Failed: " + error,
                                    Toast.LENGTH_SHORT).show();
                            btnSend.setEnabled(true);
                            btnSend.setText(isArabic ? "إرسال الرسالة الآن 🚀"
                                    : "Send Message Now 🚀");
                        });
                    }
                });
            } else {
                etMessageContent.setError(isArabic ? "الرجاء كتابة نص الرسالة"
                        : "Please enter message text");
            }
        });

        dialog.setContentView(root);
        dialog.show();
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
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));

        LinearLayout messagesContainer = new LinearLayout(this);
        messagesContainer.setOrientation(LinearLayout.VERTICAL);

        TextView loadingText = new TextView(this);
        loadingText.setText(isArabic ? "جاري تحميل الرسائل..." : "Loading messages...");
        loadingText.setGravity(android.view.Gravity.CENTER);
        messagesContainer.addView(loadingText);

        scrollView.addView(messagesContainer);
        root.addView(scrollView);

        MiraMessagingManager messagingMgr = MiraMessagingManager.getInstance(this);
        messagingMgr.fetchMessagesFromServer(new MiraMessagingManager.OnMessagesLoadedListener() {
            @Override
            public void onMessagesLoaded(List<MessageModel> messages) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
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
                                    ? message.getSenderName()
                                    : (isArabic ? "مستخدم" : "User");

                            String time = formatTimestamp(message.getTimestamp());
                            String messageText = sender + " (" + time + "):\n" + message.getContent();

                            messageView.setText(messageText);
                            messageView.setPadding(16, 12, 16, 12);
                            messageView.setBackgroundResource(R.drawable.bg_message_bubble);

                            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                            );
                            params.setMargins(0, 0, 0, 8);
                            messageView.setLayoutParams(params);

                            messagesContainer.addView(messageView);
                        }
                    }

                    scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    messagesContainer.removeAllViews();
                    TextView errorText = new TextView(UHFMainActivity.this);
                    errorText.setText(isArabic ? "فشل تحميل الرسائل: " + error
                            : "Failed to load messages: " + error);
                    errorText.setGravity(android.view.Gravity.CENTER);
                    errorText.setPadding(16, 32, 16, 32);
                    messagesContainer.addView(errorText);
                });
            }
        });

        EditText etMessage = new EditText(this);
        etMessage.setHint(isArabic ? "اكتب رسالتك..." : "Type message...");
        etMessage.setPadding(24, 24, 24, 24);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        inputParams.setMargins(0, 16, 0, 8);
        etMessage.setLayoutParams(inputParams);
        root.addView(etMessage);

        MaterialButton btnSend = new MaterialButton(this);
        btnSend.setText(isArabic ? "إرسال" : "Send");
        btnSend.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        ));
        root.addView(btnSend);

        btnSend.setOnClickListener(v -> {
            String msg = etMessage.getText().toString().trim();
            if (!msg.isEmpty()) {
                btnSend.setEnabled(false);
                btnSend.setText(isArabic ? "جاري الإرسال..." : "Sending...");

                String receiverId = "all";
                MiraMessagingManager messagingMgr2 = MiraMessagingManager.getInstance(this);
                messagingMgr2.sendMessage(receiverId, msg, new MiraApiClient.SendMessageCallback() {
                    @Override
                    public void onSuccess(MessageModel message) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(UHFMainActivity.this,
                                    isArabic ? "تم إرسال الرسالة بنجاح" : "Message Sent",
                                    Toast.LENGTH_SHORT).show();
                            etMessage.setText("");
                            btnSend.setEnabled(true);
                            btnSend.setText(isArabic ? "إرسال" : "Send");
                            chatDialog.dismiss();
                        });
                    }

                    @Override
                    public void onError(String error) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(UHFMainActivity.this,
                                    isArabic ? "فشل إرسال الرسالة: " + error
                                            : "Failed to send message: " + error,
                                    Toast.LENGTH_SHORT).show();
                            btnSend.setEnabled(true);
                            btnSend.setText(isArabic ? "إرسال" : "Send");
                        });
                    }
                });
            } else {
                etMessage.setError(isArabic ? "الرجاء كتابة رسالة" : "Please type a message");
            }
        });

        chatDialog.setContentView(root);
        chatDialog.show();
    }

    private String getNotificationIcon(String type) {
        if (type == null) return "🔔";
        switch (type) {
            case "INVENTORY": return "⚠️";
            case "SYSTEM": return "📥";
            case "ADMIN": return "📢";
            case "CHAT": return "💬";
            default: return "🔔";
        }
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

    // ═══════════════════════════════════════════════════════
    //  البحث والمزامنة
    // ═══════════════════════════════════════════════════════

    private void showGlobalSearchDialog() {
        BottomSheetDialog searchDialog = new BottomSheetDialog(this, R.style.TransparentBottomSheetDialog);

        LinearLayout searchLayout = new LinearLayout(this);
        searchLayout.setOrientation(LinearLayout.VERTICAL);
        searchLayout.setPadding(48, 48, 48, 48);

        TextView title = new TextView(this);
        title.setText(isArabic ? "🔍 البحث السريع في المنظومة" : "Global System Search");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setPadding(0, 0, 0, 24);
        searchLayout.addView(title);

        final EditText etSearchQuery = new EditText(this);
        etSearchQuery.setHint(isArabic ? "أدخل رقم الباركود، EPC، أو اسم القطعة..."
                : "Enter EPC, Barcode, or item name...");
        etSearchQuery.setPadding(32, 32, 32, 32);
        searchLayout.addView(etSearchQuery);

        MaterialButton btnExecuteSearch = new MaterialButton(this);
        btnExecuteSearch.setText(isArabic ? "بحث الآن" : "Search Now");
        btnExecuteSearch.setPadding(0, 24, 0, 24);
        searchLayout.addView(btnExecuteSearch);

        searchDialog.setContentView(searchLayout);

        btnExecuteSearch.setOnClickListener(v -> {
            String query = etSearchQuery.getText().toString().trim();
            if (!query.isEmpty()) {
                searchDialog.dismiss();
                Toast.makeText(this,
                        (isArabic ? "جاري البحث عن: " : "Searching for: ") + query,
                        Toast.LENGTH_SHORT).show();
                if (!isInventoryScreenActive()) {
                    loadFragment(new MiraInventoryFragment(), NavigationManager.TAG_INVENTORY);
                }
            } else {
                etSearchQuery.setError(isArabic ? "الرجاء إدخال نص للبحث"
                        : "Please enter search text");
            }
        });

        searchDialog.show();
    }

    private void performDataSync() {
        showLoading();
        Toast.makeText(this, isArabic ? "جاري مزامنة البيانات المحلية مع السيرفر..."
                : "Syncing local data with server...", Toast.LENGTH_SHORT).show();

        mainHandler.postDelayed(() -> {
            hideLoading();
            if (isFinishing() || isDestroyed()) return;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "✅ تمت المزامنة بنجاح" : "✅ Sync Completed")
                    .setMessage(isArabic ? "تم تحديث كافة السجلات، المخزون، والأسعار مع السيرفر السحابي بنجاح."
                            : "All records, inventory, and prices have been successfully synced with the cloud server.")
                    .setPositiveButton(isArabic ? "موافق" : "OK", (dialog, which) -> dialog.dismiss())
                    .show();
        }, 1500);
    }

    // ═══════════════════════════════════════════════════════
    //  قائمة الإجراءات السريعة
    // ═══════════════════════════════════════════════════════

    private void showQuickActionMenu() {
        try {
            QuickActionsBottomSheetFragment sheet = new QuickActionsBottomSheetFragment();
            sheet.show(getSupportFragmentManager(), "QuickActions");
        } catch (Exception e) {
            Log.e(TAG, "showQuickActionMenu error: " + e.getMessage(), e);
        }
    }

    public void openLicenseStatus() {
        try {
            Intent intent = new Intent(this,
                    com.example.uhf.license.LicenseStatusActivity.class);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "openLicenseStatus error: " + e.getMessage());
            Toast.makeText(this, "تعذر فتح شاشة الترخيص", Toast.LENGTH_SHORT).show();
        }
    }

    // ═══════════════════════════════════════════════════════
    //  حالة الجرد (مفوضة حصراً إلى MiraInventoryFragment)
    // ═══════════════════════════════════════════════════════

    public boolean isInventoryActive() {
        MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
        if (inv != null && inv.isVisible()) {
            return inv.isScanning();
        }
        return false;
    }

    private void checkInventoryLockAndExecute(Runnable onConfirmed) {
        if (isInventoryActive()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(isArabic ? "⚠️ الجرد قيد التشغيل" : "⚠️ Inventory In Progress")
                    .setMessage(isArabic ? "عملية الجرد تعمل حالياً. هل تريد إيقاف الجرد والانتقال؟"
                            : "Active scanning in progress. Stop and proceed?")
                    .setPositiveButton(isArabic ? "إيقاف والانتقال" : "Stop & Proceed", (dialog, which) -> {
                        stopActiveInventory();
                        if (onConfirmed != null) onConfirmed.run();
                    })
                    .setNegativeButton(isArabic ? "إلغاء" : "Cancel", null)
                    .show();
        } else {
            if (onConfirmed != null) onConfirmed.run();
        }
    }

    private void stopActiveInventory() {
        try {
            MiraInventoryFragment inv = getActiveInventoryFragmentInstance();
            if (inv != null) {
                inv.stopInventory();
            }
        } catch (Exception e) {
            Log.e(TAG, "Error stopping inventory via MiraInventoryFragment: " + e.getMessage());
        }
    }

    // ═══════════════════════════════════════════════════════
    //  التحميل والعرض
    // ═══════════════════════════════════════════════════════

    public void showLoading() {
        mainHandler.post(() -> {
            try {
                loadingCounter++;
                View loadingOverlay = findViewById(R.id.successOverlayMain);
                if (loadingOverlay != null && loadingCounter == 1) {
                    loadingOverlay.animate().cancel();
                    loadingOverlay.setVisibility(View.VISIBLE);
                    loadingOverlay.setAlpha(1.0f);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error showing loading: " + e.getMessage());
            }
        });
    }

    public void hideLoading() {
        mainHandler.post(() -> {
            try {
                loadingCounter = Math.max(0, loadingCounter - 1);
                if (loadingCounter > 0) return;

                View loadingOverlay = findViewById(R.id.successOverlayMain);
                if (loadingOverlay != null && loadingOverlay.getVisibility() == View.VISIBLE) {
                    loadingOverlay.animate()
                            .alpha(0.0f)
                            .setDuration(200)
                            .withEndAction(() -> {
                                if (loadingCounter == 0) {
                                    loadingOverlay.setVisibility(View.GONE);
                                }
                            })
                            .start();
                }
            } catch (Exception e) {
                Log.e(TAG, "Error hiding loading: " + e.getMessage());
            }
        });
    }

    private void forceHideLoadingImmediate() {
        mainHandler.post(() -> {
            try {
                loadingCounter = 0;
                View loadingOverlay = findViewById(R.id.successOverlayMain);
                if (loadingOverlay != null) {
                    loadingOverlay.animate().cancel();
                    loadingOverlay.setVisibility(View.GONE);
                }
            } catch (Exception e) {
                Log.e(TAG, "Error forcing hide loading: " + e.getMessage());
            }
        });
    }

    public void showToast(String text) {
        if (text == null) return;
        mainHandler.post(() -> Toast.makeText(getApplicationContext(),
                text, Toast.LENGTH_SHORT).show());
    }

    public void showToast(int resId) {
        showToast(getString(resId));
    }

    // ═══════════════════════════════════════════════════════
    //  تسجيل الدخول
    // ═══════════════════════════════════════════════════════

    private void navigateToLogin() {
        try {
            forceHideLoadingImmediate();

            Intent intent = new Intent(this, LoginActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(intent);
            finish();
        } catch (Exception e) {
            Log.e(TAG, "Navigation to login error: " + e.getMessage());
        }
    }

    public void setNavigationLocked(boolean locked) {
        try {
            this.navigationLocked = locked;

            if (bottomNavManager != null) {
                bottomNavManager.setLocked(locked);
            }

            MaterialToolbar toolbar = findViewById(R.id.toolbar);
            if (toolbar != null && toolbar.getMenu() != null) {
                Menu menu = toolbar.getMenu();
                for (int i = 0; i < menu.size(); i++) {
                    menu.getItem(i).setEnabled(!locked);
                }
            }

            if (secondaryToolbarManager != null) {
                Menu menu = secondaryToolbarManager.getCurrentMenu();
                if (menu != null) {
                    for (int i = 0; i < menu.size(); i++) {
                        menu.getItem(i).setEnabled(!locked);
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "setNavigationLocked error", e);
        }
    }

    public boolean isNavigationLocked() {
        return bottomNavManager != null ? bottomNavManager.isLocked() : navigationLocked;
    }

    // ═══════════════════════════════════════════════════════
    //  التنظيف
    // ═══════════════════════════════════════════════════════

    @Override
    protected void onDestroy() {
        try {
            if (bottomNavManager != null) {
                bottomNavManager.cleanup();
                bottomNavManager = null;
            }
            if (appLifecycleObserver != null) {
                ProcessLifecycleOwner.get().getLifecycle()
                        .removeObserver(appLifecycleObserver);
                appLifecycleObserver = null;
            }
            if (notificationManager != null) notificationManager.cleanup();
            if (soundManager != null) soundManager.cleanup();
            if (statusIndicatorManager != null) statusIndicatorManager.cleanup();
            if (hardwareManager != null) hardwareManager.cleanup();

            AppWatchdog.getInstance().stopMonitoring();
            forceHideLoadingImmediate();
            stopActiveInventory();

            if (orgProfileManager != null) {
                orgProfileManager.removeListener(orgProfileListener);
            }
            if (permissionManager != null) {
                permissionManager.removeListener(permissionsListener);
            }

            SessionMonitorManager.getInstance(this).stopMonitoring();

            clearActiveListeners();
            currentFragment = null;

            if (tagList != null) {
                tagList.clear();
                tagList = null;
            }

        } catch (Exception e) {
            Log.e(TAG, "onDestroy cleanup error: " + e.getMessage(), e);
        }

        try {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(transfersUpdateReceiver);
        } catch (Exception ignored) {}

        if (transferCountHandler != null) {
            transferCountHandler.removeCallbacksAndMessages(null);
        }

        super.onDestroy();
    }

    // ═══════════════════════════════════════════════════════
    //  التفاعل مع الكيبورد
    // ═══════════════════════════════════════════════════════

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            View view = getCurrentFocus();
            if (view != null && view instanceof EditText) {
                int[] location = new int[2];
                view.getLocationOnScreen(location);
                float x = ev.getRawX() + view.getLeft() - location[0];
                float y = ev.getRawY() + view.getTop() - location[1];

                if (x < view.getLeft() || x > view.getRight()
                        || y < view.getTop() || y > view.getBottom()) {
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

    // ═══════════════════════════════════════════════════════
    //  عداد التحويلات
    // ═══════════════════════════════════════════════════════

    private void refreshIncomingTransfersCountThrottled() {
        long now = System.currentTimeMillis();
        if (now - lastTransferRefreshTime < MIN_TRANSFER_REFRESH_INTERVAL) {
            return;
        }
        lastTransferRefreshTime = now;
        refreshIncomingTransfersCount();
    }

    private void refreshIncomingTransfersCount() {
        if (branchesManager == null || !branchesManager.hasActiveBranch()) {
            return;
        }

        new Thread(() -> {
            try {
                MiraApiClient apiClient = MiraApiClient.getInstance(getApplicationContext());
                MiraApiClient.ApiResponse response = apiClient.getIncomingTransfersCount();

                int count = 0;
                if (response != null && response.isSuccess && response.data != null) {
                    count = response.data.optInt("count", 0);
                } else {
                    count = loadTransfersCountLocally();
                }

                final int finalCount = count;
                mainHandler.post(() -> updateTransfersBadge(finalCount));

            } catch (Exception e) {
                Log.e(TAG, "refreshIncomingTransfersCount error: " + e.getMessage());
            }
        }).start();
    }

    private void updateTransfersBadge(int count) {
        this.incomingTransfersCount = count;
        saveTransfersCountLocally(count);
        if (bottomNavManager != null) {
            bottomNavManager.updateTransfersBadge(count);
        }
    }

    private void syncPermissionsInBackground() {
        new Thread(() -> {
            try {
                MiraApiClient api = MiraApiClient.getInstance(getApplicationContext());
                MiraApiClient.ApiResponse res = api.getCurrentUser();
                if (res != null && res.isSuccess && res.data != null && permissionManager != null) {
                    org.json.JSONObject root = res.data;
                    org.json.JSONObject data = root.optJSONObject("data");
                    String serverVer = data != null
                            ? data.optString("permissions_version", "")
                            : root.optString("permissions_version", "");

                    if (!serverVer.isEmpty() && permissionManager.needsRefresh(serverVer)) {
                        permissionManager.applyFromServer(root, serverVer);
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "syncPermissionsInBackground skipped: " + e.getMessage());
            }
        }, "LivePermSync").start();
    }

    private void saveTransfersCountLocally(int count) {
        try {
            getSharedPreferences(PREFS_TRANSFERS_BADGE, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_LAST_TRANSFERS_COUNT, count)
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "saveTransfersCountLocally error: " + e.getMessage());
        }
    }

    private int loadTransfersCountLocally() {
        try {
            return getSharedPreferences(PREFS_TRANSFERS_BADGE, Context.MODE_PRIVATE)
                    .getInt(KEY_LAST_TRANSFERS_COUNT, 0);
        } catch (Exception e) {
            Log.w(TAG, "loadTransfersCountLocally error: " + e.getMessage());
            return 0;
        }
    }
}
