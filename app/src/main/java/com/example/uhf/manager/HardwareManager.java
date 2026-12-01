package com.example.uhf.manager;

import android.content.Context;
import android.util.Log;

import com.example.uhf.MiraRfid.MiraIRFIDReader;
import com.example.uhf.MiraRfid.MiraReaderSettings;
import com.example.uhf.MiraRfid.RFIDManager;
import com.example.uhf.activity.BaseTabFragmentActivity;
import com.rscja.deviceapi.RFIDWithUHFUART;

public class HardwareManager {

    private static final String TAG = "HardwareManager";

    public enum HardwareStatus {
        CONNECTED,
        CONNECTING,
        DISCONNECTED
    }

    public interface HardwareStatusListener {
        void onStatusChanged(HardwareStatus status);
        void onTagRead(String epc);
        default void onTagRead(String epc, int rssi) {
            onTagRead(epc);
        }
        void onError(String error);
    }

    // ✅ واجهة للاستماع لتغيرات الحالة
    public interface StatusChangeCallback {
        void onStatusChanged(HardwareStatus status);
    }

    private final Context appContext;
    private final RFIDManager rfidManager;
    private final MiraReaderSettings readerSettings;
    private HardwareStatusListener listener;
    private StatusChangeCallback statusChangeCallback;
    private HardwareStatus currentStatus = HardwareStatus.DISCONNECTED;
    private volatile boolean isScanning = false;

    public HardwareManager(Context context, HardwareStatusListener listener) {
        this.appContext = context != null ? context.getApplicationContext() : null;
        this.listener = listener;
        this.rfidManager = RFIDManager.getInstance(this.appContext);
        this.readerSettings = this.appContext != null ? MiraReaderSettings.getInstance(this.appContext) : null;

        if (this.rfidManager != null && this.rfidManager.isReady()) {
            this.currentStatus = HardwareStatus.CONNECTED;
        }

        setupRFIDListener();
    }

    private void setupRFIDListener() {
        if (rfidManager == null) return;

        rfidManager.setListener(new MiraIRFIDReader.OnTagReadListener() {
            @Override
            public void onTagRead(String epc, int rssi) {
                if (listener != null) {
                    listener.onTagRead(epc);
                    listener.onTagRead(epc, rssi);
                }
            }

            @Override
            public void onScanStarted() {
                Log.d(TAG, "RFID Scan Started");
                isScanning = true;
            }

            @Override
            public void onScanStopped() {
                Log.d(TAG, "RFID Scan Stopped");
                isScanning = false;
            }

            @Override
            public void onError(String error) {
                Log.e(TAG, "RFID Error: " + error);
                if (listener != null) listener.onError(error);
            }

            @Override
            public void onConnectionChanged(boolean connected) {
                if (!connected) {
                    isScanning = false;
                }
                updateStatus(connected ? HardwareStatus.CONNECTED : HardwareStatus.DISCONNECTED);
            }
        });
    }

    /**
     * ✅ تحديث الحالة + إخطار جميع المستمعين
     */
    public void updateStatus(HardwareStatus status) {
        if (status == null) return;
        if (currentStatus != status) {
            currentStatus = status;

            if (listener != null) listener.onStatusChanged(status);
            if (statusChangeCallback != null) statusChangeCallback.onStatusChanged(status);
        }
    }

    /**
     * ✅ تعيين callback لتغيرات الحالة (يُستدعى من UHFMainActivity)
     */
    public void setStatusChangeCallback(StatusChangeCallback callback) {
        this.statusChangeCallback = callback;
    }

    public HardwareStatus getCurrentStatus() {
        return currentStatus;
    }

    /**
     * ✅ التحقق من حالة الاتصال
     */
    public boolean isConnected() {
        if (currentStatus == HardwareStatus.CONNECTED) {
            return true;
        }
        return rfidManager != null && rfidManager.isReady();
    }

    /**
     * 🎯 تطبيق إعدادات الجرد (27 dBm افتراضياً) ثم بدء المسح
     */
    public boolean startInventoryScan() {
        applyModeSettingsSafe(true);
        return startScan();
    }

    /**
     * 🛒 تطبيق إعدادات البيع والتحقق POS (7 dBm افتراضياً) ثم بدء المسح
     */
    public boolean startPosScan() {
        applyModeSettingsSafe(false);
        return startScan();
    }

    private void applyModeSettingsSafe(boolean inventoryMode) {
        if (readerSettings == null) return;
        try {
            RFIDWithUHFUART reader = BaseTabFragmentActivity.getSharedReader();
            if (reader != null) {
                if (inventoryMode) {
                    readerSettings.applyForInventory(reader);
                } else {
                    readerSettings.applyForPos(reader);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "applyModeSettingsSafe warning: " + e.getMessage());
        }
    }

    public boolean startScan() {
        if (rfidManager != null) {
            try {
                boolean started = rfidManager.startScan();
                isScanning = started;
                return started;
            } catch (Exception e) {
                Log.e(TAG, "Error starting scan", e);
                isScanning = false;
            }
        }
        return false;
    }

    public void stopScan() {
        if (rfidManager != null) {
            try {
                rfidManager.stopScan();
            } catch (Exception e) {
                Log.e(TAG, "Error stopping scan", e);
            }
        }
        isScanning = false;
    }

    public boolean isScanning() {
        return isScanning;
    }

    public void cleanup() {
        isScanning = false;
        if (rfidManager != null) {
            try {
                rfidManager.stopScan();
            } catch (Exception ignored) {
            }
            rfidManager.setListener(null);
        }
        statusChangeCallback = null;
        listener = null;
    }
}
