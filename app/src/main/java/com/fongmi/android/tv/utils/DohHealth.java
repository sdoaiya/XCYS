package com.fongmi.android.tv.utils;

import android.app.Activity;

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

    private DohHealth() {
    }

    public static void register() {
        OkHttp.dns().setListener((doh, hostname, error) -> App.post(() -> notify(doh)));
    }

    private static void notify(Doh doh) {
        String name = doh.getName().isEmpty() ? doh.getUrl() : doh.getName();
        String message = App.get().getString(R.string.doh_failure_message, name);
        Activity activity = App.activity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            Notify.show(message);
            return;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.doh_failure_title)
                .setMessage(message)
                .setPositiveButton(R.string.dialog_positive, null)
                .show();
    }
}
