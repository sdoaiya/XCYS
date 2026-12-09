package com.fongmi.android.tv.utils;

import android.app.Activity;
import android.os.SystemClock;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.github.catvod.bean.Doh;
import com.github.catvod.net.OkHttp;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * DoH 不可达时的用户提示。DoH 一旦失联，所有域名解析都要走它而整体失败，App 表现是
 * “任何网络操作都超时”，界面上却看不出原因，只能提示用户去设置里换掉这条 DNS。
 *
 * 两端的设置页形态不同（手机端是首页的一个 Tab，TV 端是独立 Activity），所以这里只给出
 * 明确的位置说明，不做跨端跳转。
 */
public final class DohHealth {

    // OkDns 在每次解析成功后会把上报标记复位，DoH 时好时坏时（播放中大量并发请求）会
    // 反复触发失败回调；同一条 DoH 在这个窗口内只提示一次，避免弹窗叠成风暴。
    private static final long REPEAT_INTERVAL_MS = 10 * 60 * 1000;
    // 冷启动前几秒网络/DNS 尚未就绪，偶发失败很常见：连续失败到阈值且过了启动窗口才提示，
    // 否则一进应用就弹「DNS 无法访问」，而实际上重试一下就好了。
    private static final int FAILURE_THRESHOLD = 3;
    private static final long FAILURE_WINDOW_MS = 90 * 1000;
    private static final long STARTUP_GRACE_MS = 8 * 1000;

    private static volatile String lastKey;
    private static volatile long lastShownAt;
    private static volatile boolean showing;
    private static volatile long startedAt;
    private static volatile int failures;
    private static volatile long firstFailureAt;

    private DohHealth() {
    }

    public static void register() {
        startedAt = SystemClock.elapsedRealtime();
        OkHttp.dns().setListener((doh, hostname, error) -> App.post(() -> notify(doh)));
    }

    private static void notify(Doh doh) {
        String key = doh.getName() + "|" + doh.getUrl();
        long now = SystemClock.elapsedRealtime();
        if (!key.equals(lastKey) || now - firstFailureAt > FAILURE_WINDOW_MS) {
            lastKey = key;
            failures = 0;
            firstFailureAt = now;
        }
        failures++;
        if (now - startedAt < STARTUP_GRACE_MS) return;
        if (failures < FAILURE_THRESHOLD) return;
        if (lastShownAt != 0 && now - lastShownAt < REPEAT_INTERVAL_MS) return;
        if (showing) return;
        lastShownAt = now;
        failures = 0;
        String name = doh.getName().isEmpty() ? doh.getUrl() : doh.getName();
        String message = App.get().getString(R.string.doh_failure_message, name);
        Activity activity = App.activity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            Notify.show(message);
            return;
        }
        showing = true;
        try {
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.doh_failure_title)
                    .setMessage(message)
                    .setPositiveButton(R.string.dialog_positive, null)
                    .setOnDismissListener(dialog -> showing = false)
                    .show();
        } catch (Throwable e) {
            // show() 失败（如窗口失效）或 dismiss 回调不会到来时复位标志，否则之后所有 DoH 故障提示被永久吞掉。
            showing = false;
            Notify.show(message);
        }
    }
}
