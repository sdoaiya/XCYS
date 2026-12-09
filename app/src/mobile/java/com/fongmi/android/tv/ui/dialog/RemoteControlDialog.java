package com.fongmi.android.tv.ui.dialog;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.databinding.DialogRemoteControlBinding;
import com.fongmi.android.tv.server.ServerAuth;
import com.fongmi.android.tv.utils.Notify;
import com.github.catvod.net.OkHttp;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.Response;

/**
 * 手机遥控面板：DPAD + 返回/菜单 + 音量，经 /action?do=key 发到选中的 TV 端。
 * 指令用对端 token 做 HMAC 签名（signedQuery），未配对的设备会收到 401 并提示。
 */
public class RemoteControlDialog extends BaseBottomSheetDialog {

    private static final String TAG = "remote_control";

    private DialogRemoteControlBinding binding;
    private Device device;

    public static RemoteControlDialog create() {
        return new RemoteControlDialog();
    }

    public RemoteControlDialog device(Device device) {
        this.device = device;
        return this;
    }

    public void show(FragmentActivity activity) {
        if (activity.getSupportFragmentManager().isStateSaved()) return;
        if (activity.getSupportFragmentManager().findFragmentByTag(TAG) == null) show(activity.getSupportFragmentManager(), TAG);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return binding = DialogRemoteControlBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        if (device != null) binding.title.setText(device.getName());
    }

    @Override
    protected void initEvent() {
        binding.up.setOnClickListener(view -> send("up"));
        binding.down.setOnClickListener(view -> send("down"));
        binding.left.setOnClickListener(view -> send("left"));
        binding.right.setOnClickListener(view -> send("right"));
        binding.ok.setOnClickListener(view -> send("ok"));
        binding.back.setOnClickListener(view -> send("back"));
        binding.menu.setOnClickListener(view -> send("menu"));
        binding.volUp.setOnClickListener(view -> send("vol_up"));
        binding.volDown.setOnClickListener(view -> send("vol_down"));
        binding.mute.setOnClickListener(view -> send("mute"));
    }

    private void send(String key) {
        if (device == null) return;
        String url = device.getIp() + "/action?do=key&key=" + key;
        if (!TextUtils.isEmpty(device.getToken())) url = url + "&" + ServerAuth.signedQuery(device.getToken());
        OkHttp.newCall(OkHttp.client(3), url).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, java.io.IOException e) {
                Notify.show(R.string.remote_send_failed);
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                response.body().close();
                // 401 = 未配对或 token 失效；其余响应（含 200）视为送达
                if (response.code() == 401) Notify.show(R.string.remote_send_failed);
            }
        });
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
