package com.fongmi.android.tv.utils;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;

import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import androidx.lifecycle.LifecycleOwner;

import com.fongmi.android.tv.impl.PermissionCallback;
import com.permissionx.guolindev.PermissionMediator;
import com.permissionx.guolindev.PermissionX;

import java.util.function.Consumer;

public class PermissionUtil {

    public static boolean shouldBlockFileSettings(Intent intent) {
        boolean blocked = shouldBlockFileSettings(intent.getAction(), Thread.currentThread().getStackTrace());
        if (blocked) Log.w("PermissionUtil", "Blocked automatic all-files settings launch from a video source extension");
        return blocked;
    }

    static boolean shouldBlockFileSettings(String action, StackTraceElement[] stack) {
        if (!Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION.equals(action)
                && !Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION.equals(action)) return false;
        for (StackTraceElement frame : stack) {
            if (frame.getClassName().startsWith("com.github.catvod.spider.")) return true;
        }
        return false;
    }

    public static void requestAudio(FragmentActivity activity, Consumer<Boolean> callback) {
        if (isGranted(activity, Manifest.permission.RECORD_AUDIO)) callback.accept(true);
        else post(activity, () -> PermissionX.init(activity).permissions(Manifest.permission.RECORD_AUDIO).request(new PermissionCallback(callback)));
    }

    public static void requestFile(FragmentActivity activity, Consumer<Boolean> callback) {
        if (hasFilePermission(activity, canRequestAllFiles(activity))) callback.accept(true);
        else post(activity, () -> requestFile(activity, null, callback));
    }

    public static void requestFile(Fragment fragment, Consumer<Boolean> callback) {
        FragmentActivity activity = fragment.requireActivity();
        if (hasFilePermission(activity, canRequestAllFiles(activity))) callback.accept(true);
        else post(fragment, () -> requestFile(activity, fragment, callback));
    }

    public static void requestNotify(FragmentActivity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (isGranted(activity, PermissionX.permission.POST_NOTIFICATIONS)) return;
        post(activity, () -> PermissionX.init(activity).permissions(PermissionX.permission.POST_NOTIFICATIONS).request(new PermissionCallback()));
    }

    private static void requestFile(FragmentActivity activity, Fragment fragment, Consumer<Boolean> callback) {
        if (canRequestAllFiles(activity)) {
            requestAllFiles(activity, callback);
            return;
        }
        PermissionMediator mediator = fragment == null ? PermissionX.init(activity) : PermissionX.init(fragment);
        mediator.permissions(storagePermission()).request(new PermissionCallback(callback));
    }

    /**
     * The MANAGE_EXTERNAL_STORAGE flow cannot go through PermissionX alone: on API 30+ its
     * result chain stays silent when the user returns from the settings screen without the
     * grant and no explain callback is registered, which left callers waiting forever. Launch
     * the settings page directly and re-check the real grant on the next resume.
     */
    private static void requestAllFiles(FragmentActivity activity, Consumer<Boolean> callback) {
        if (hasAllFiles()) {
            callback.accept(true);
            return;
        }
        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + activity.getPackageName()));
        if (!resolves(activity, intent)) intent = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
        try {
            activity.startActivity(intent);
        } catch (Throwable e) {
            callback.accept(false);
            return;
        }
        awaitAllFiles(activity, callback);
    }

    private static void awaitAllFiles(FragmentActivity activity, Consumer<Boolean> callback) {
        Lifecycle lifecycle = activity.getLifecycle();
        lifecycle.addObserver(new LifecycleEventObserver() {
            @Override
            public void onStateChanged(LifecycleOwner source, Lifecycle.Event event) {
                if (event == Lifecycle.Event.ON_RESUME) {
                    lifecycle.removeObserver(this);
                    activity.getWindow().getDecorView().post(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        callback.accept(hasAllFiles());
                    });
                } else if (event == Lifecycle.Event.ON_DESTROY) {
                    lifecycle.removeObserver(this);
                }
            }
        });
    }

    private static boolean canRequestAllFiles(FragmentActivity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        Uri uri = Uri.parse("package:" + activity.getPackageName());
        Intent app = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri);
        Intent all = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
        return resolves(activity, app) || resolves(activity, all);
    }

    private static boolean hasAllFiles() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager();
    }

    private static boolean hasFilePermission(FragmentActivity activity, boolean requestAllFiles) {
        return hasAllFiles() || (!requestAllFiles && hasStoragePermission(activity));
    }

    private static boolean hasStoragePermission(FragmentActivity activity) {
        // Legacy storage is not grantable on 33+: READ_EXTERNAL_STORAGE is declared with
        // maxSdkVersion=32, so anything short of "all files access" means no shared-storage access.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return false;
        return isGranted(activity, storagePermission());
    }

    private static String storagePermission() {
        return Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q ? Manifest.permission.WRITE_EXTERNAL_STORAGE : Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private static boolean isGranted(FragmentActivity activity, String permission) {
        return PermissionX.isGranted(activity, permission);
    }

    private static boolean resolves(FragmentActivity activity, Intent intent) {
        return intent.resolveActivity(activity.getPackageManager()) != null;
    }

    private static void post(FragmentActivity activity, Runnable runnable) {
        post(activity, null, runnable);
    }

    private static void post(Fragment fragment, Runnable runnable) {
        post(fragment.requireActivity(), fragment, runnable);
    }

    private static void post(FragmentActivity activity, Fragment fragment, Runnable runnable) {
        activity.getWindow().getDecorView().post(() -> {
            if (activity.isFinishing() || activity.isDestroyed() || fragment != null && !fragment.isAdded()) return;
            Lifecycle lifecycle = fragment == null ? activity.getLifecycle() : fragment.getLifecycle();
            if (lifecycle.getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) runnable.run();
            else lifecycle.addObserver(new LifecycleEventObserver() {
                @Override
                public void onStateChanged(LifecycleOwner source, Lifecycle.Event event) {
                    if (event == Lifecycle.Event.ON_RESUME) {
                        lifecycle.removeObserver(this);
                        post(activity, fragment, runnable);
                    } else if (event == Lifecycle.Event.ON_DESTROY) {
                        lifecycle.removeObserver(this);
                    }
                }
            });
        });
    }
}
