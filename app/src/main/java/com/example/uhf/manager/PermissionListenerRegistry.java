package com.example.uhf.manager;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * سجل مستقل لإدارة مستمعي تغيّر الصلاحيات ونمط المحاسبة وإشعار الواجهات بأمان.
 */
public final class PermissionListenerRegistry {

    private static final String TAG = "PermissionListeners";
    private final CopyOnWriteArrayList<PermissionManager.OnPermissionsChangedListener> listeners =
            new CopyOnWriteArrayList<>();

    public void add(PermissionManager.OnPermissionsChangedListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void remove(PermissionManager.OnPermissionsChangedListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public void clear() {
        listeners.clear();
    }

    public void notifyAllListeners() {
        if (listeners.isEmpty()) {
            return;
        }
        Runnable task = () -> {
            for (PermissionManager.OnPermissionsChangedListener listener : listeners) {
                try {
                    listener.onPermissionsChanged();
                } catch (Exception e) {
                    Log.e(TAG, "Listener callback failed: " + e.getMessage());
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            new Handler(Looper.getMainLooper()).post(task);
        }
    }
}
