package com.fongmi.android.tv.ui.fragment;

import android.content.Intent;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.FragmentSettingPlayerBinding;
import com.fongmi.android.tv.impl.BufferListener;
import com.fongmi.android.tv.impl.SpeedListener;
import com.fongmi.android.tv.impl.UaListener;
import com.fongmi.android.tv.player.mpv.MpvConfigStore;
import com.fongmi.android.tv.setting.DecodeSetting;
import com.fongmi.android.tv.setting.PlaybackPerformanceSetting;
import com.fongmi.android.tv.setting.PlayerButtonSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.base.BaseFragment;
import com.fongmi.android.tv.ui.dialog.BufferDialog;
import com.fongmi.android.tv.ui.dialog.CodecCapabilityDialog;
import com.fongmi.android.tv.ui.dialog.MpvConfigDialog;
import com.fongmi.android.tv.ui.dialog.PlaybackPerformanceDialog;
import com.fongmi.android.tv.ui.dialog.PlayerButtonConfigDialog;
import com.fongmi.android.tv.ui.dialog.PlayerOsdDialog;
import com.fongmi.android.tv.ui.dialog.PreloadDialog;
import com.fongmi.android.tv.ui.dialog.SpeedDialog;
import com.fongmi.android.tv.ui.dialog.UaDialog;
import com.fongmi.android.tv.utils.ResUtil;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.DecimalFormat;

public class SettingPlayerFragment extends BaseFragment implements UaListener, BufferListener, SpeedListener {

    private FragmentSettingPlayerBinding mBinding;
    private DecimalFormat format;
    private String[] background;
    private String[] caption;
    private String[] render;
    private String[] scale;
    private String[] kernel;

    public static SettingPlayerFragment newInstance() {
        return new SettingPlayerFragment();
    }

    private String getSwitch(boolean value) {
        return getString(value ? R.string.setting_on : R.string.setting_off);
    }

    @Override
    protected ViewBinding getBinding(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
        return mBinding = FragmentSettingPlayerBinding.inflate(inflater, container, false);
    }

    @Override
    protected void initView() {
        format = new DecimalFormat("0.#");
        mBinding.uaText.setText(Setting.getUa());
        mBinding.osdText.setText(getOsdText(ResUtil.getStringArray(R.array.select_player_osd)));
        mBinding.playerButtonsText.setText(getString(R.string.player_button_config_summary, PlayerButtonSetting.getVisibleCount(), PlayerButtonSetting.getTotalCount()));
        mBinding.speedText.setText(format.format(PlayerSetting.getSpeed()));
        mBinding.bufferText.setText(String.valueOf(PlayerSetting.getBuffer()));
        mBinding.caption.setVisibility(PlayerSetting.hasCaption() ? View.VISIBLE : View.GONE);
        mBinding.scaleText.setText((scale = ResUtil.getStringArray(R.array.select_scale))[PlayerSetting.getScale()]);
        mBinding.renderText.setText((render = ResUtil.getStringArray(R.array.select_render))[PlayerSetting.getRender()]);
        mBinding.captionText.setText((caption = ResUtil.getStringArray(R.array.select_caption))[PlayerSetting.isCaption() ? 1 : 0]);
        mBinding.backgroundText.setText((background = ResUtil.getStringArray(R.array.select_background))[PlayerSetting.getBackground()]);
        mBinding.kernelText.setText((kernel = ResUtil.getStringArray(R.array.select_player_kernel))[PlayerSetting.getPlayer()]);
        mBinding.mpvConfigText.setText(MpvConfigStore.summary());
        mBinding.preloadText.setText(getSwitch(PreloadSetting.isPreload()));
        mBinding.preloadThreadsText.setText(String.valueOf(PreloadSetting.getPreloadThreads()));
        mBinding.preloadSizeText.setText(PreloadSetting.getPreloadSizeMb() + " MB");
        mBinding.preloadTimeText.setText(String.valueOf(PreloadSetting.getPreloadTimeSeconds()));
        setPreloadVisible();
        setDecodeVisible();
        setDecodeText();
        PlaybackPerformanceSetting.ensureInitialized();
        setPerformanceText();
    }

    @Override
    protected void initEvent() {
        mBinding.toolbar.setNavigationOnClickListener(view -> ((com.fongmi.android.tv.ui.activity.HomeActivity) requireActivity()).change(1));
        mBinding.osd.setOnClickListener(this::onOsd);
        mBinding.playerButtons.setOnClickListener(view -> PlayerButtonConfigDialog.show(this, this::setPlayerButtonsText));
        mBinding.mpvConfig.setOnClickListener(view -> MpvConfigDialog.show(this, () -> mBinding.mpvConfigText.setText(MpvConfigStore.summary())));
        mBinding.kernel.setOnClickListener(this::onKernel);
        mBinding.codec.setOnClickListener(view -> CodecCapabilityDialog.show(requireActivity(), null));
        mBinding.ua.setOnClickListener(this::onUa);
        mBinding.scale.setOnClickListener(this::onScale);
        mBinding.speed.setOnClickListener(this::onSpeed);
        mBinding.buffer.setOnClickListener(this::onBuffer);
        mBinding.preload.setOnClickListener(this::setPreload);
        mBinding.preloadThreads.setOnClickListener(view -> PreloadDialog.show(requireActivity(), PreloadDialog.THREADS));
        mBinding.preloadSize.setOnClickListener(view -> PreloadDialog.show(requireActivity(), PreloadDialog.SIZE));
        mBinding.preloadTime.setOnClickListener(view -> PreloadDialog.show(requireActivity(), PreloadDialog.TIME));
        mBinding.render.setOnClickListener(this::setRender);
        mBinding.caption.setOnClickListener(this::setCaption);
        mBinding.caption.setOnLongClickListener(this::onCaption);
        mBinding.background.setOnClickListener(this::onBackground);
        mBinding.performance.setOnClickListener(view -> onPerformance());
        mBinding.tunnel.setOnClickListener(this::setTunnel);
        mBinding.aac.setOnClickListener(this::setAAC);
        mBinding.audioPrefer.setOnClickListener(this::setAudioPrefer);
        mBinding.videoPrefer.setOnClickListener(this::setVideoPrefer);
        mBinding.audioPassThrough.setOnClickListener(this::setAudioPassThrough);
        mBinding.dolbyVisionOutput.setOnClickListener(this::setDolbyVisionOutput);
    }

    private void onPerformance() {
        PlaybackPerformanceDialog.show(this, this::setPerformanceText);
    }

    private void setPerformanceText() {
        mBinding.performanceText.setText(PlaybackPerformanceSetting.getSummary());
    }

    private void onOsd(View view) {
        String[] items = ResUtil.getStringArray(R.array.select_player_osd);
        PlayerOsdDialog.show(this, items, getOsdChecked(), checked -> {
            setOsdChecked(checked);
            mBinding.osdText.setText(getOsdText(items));
        });
    }

    private boolean[] getOsdChecked() {
        return new boolean[]{PlayerSetting.isOsdTitle(), PlayerSetting.isOsdResolution(), PlayerSetting.isOsdTime(), PlayerSetting.isOsdProgress(), PlayerSetting.isOsdTraffic(), PlayerSetting.isOsdMini(), PlayerSetting.isOsdDiagnostics()};
    }

    private void setOsdChecked(boolean[] checked) {
        PlayerSetting.putOsdTitle(checked[0]);
        PlayerSetting.putOsdResolution(checked[1]);
        PlayerSetting.putOsdTime(checked[2]);
        PlayerSetting.putOsdProgress(checked[3]);
        PlayerSetting.putOsdTraffic(checked[4]);
        PlayerSetting.putOsdMini(checked[5]);
        PlayerSetting.putOsdDiagnostics(checked[6]);
    }

    private void setPlayerButtonsText() {
        mBinding.playerButtonsText.setText(getString(R.string.player_button_config_summary, PlayerButtonSetting.getVisibleCount(), PlayerButtonSetting.getTotalCount()));
    }

    private String getOsdText(String[] items) {
        boolean[] checked = getOsdChecked();
        StringBuilder builder = new StringBuilder();
        // checked is always 7 entries while items follows the active locale's array; a backup
        // restored from another language could enable the last toggle before the array catches
        // up, so clamp instead of trusting the lengths to agree.
        for (int i = 0; i < Math.min(checked.length, items.length); i++) {
            if (!checked[i]) continue;
            if (builder.length() > 0) builder.append(" / ");
            builder.append(items[i]);
        }
        return builder.length() == 0 ? getString(R.string.setting_off) : builder.toString();
    }

    private void onKernel(View view) {
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.player_kernel).setNegativeButton(R.string.dialog_negative, null).setSingleChoiceItems(kernel, PlayerSetting.getPlayer(), (dialog, which) -> {
            mBinding.kernelText.setText(kernel[which]);
            PlayerSetting.putPlayer(which);
            setDecodeVisible();
            setDecodeText();
            dialog.dismiss();
        }).show();
    }

    private void onUa(View view) {
        UaDialog.show(this);
    }

    @Override
    public void setUa(String ua) {
        mBinding.uaText.setText(ua);
        Setting.putUa(ua);
    }

    private void setPreload(View view) {
        PreloadSetting.putPreload(!PreloadSetting.isPreload());
        mBinding.preloadText.setText(getSwitch(PreloadSetting.isPreload()));
        setPreloadVisible();
    }

    private void setPreloadVisible() {
        boolean enabled = PreloadSetting.isPreload();
        mBinding.preloadThreads.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.preloadSize.setVisibility(enabled ? View.VISIBLE : View.GONE);
        mBinding.preloadTime.setVisibility(enabled ? View.VISIBLE : View.GONE);
    }

    private void setDecodeVisible() {
        boolean exo = PlayerSetting.getPlayer() == PlayerSetting.EXO;
        boolean mpv = PlayerSetting.getPlayer() == PlayerSetting.MPV;
        mBinding.tunnel.setVisibility(exo ? View.VISIBLE : View.GONE);
        mBinding.aac.setVisibility(exo ? View.VISIBLE : View.GONE);
        mBinding.audioPrefer.setVisibility(exo ? View.VISIBLE : View.GONE);
        mBinding.videoPrefer.setVisibility(exo ? View.VISIBLE : View.GONE);
        mBinding.audioPassThrough.setVisibility(mpv ? View.VISIBLE : View.GONE);
        mBinding.dolbyVisionOutput.setVisibility(mpv ? View.VISIBLE : View.GONE);
    }

    private void setDecodeText() {
        mBinding.tunnelText.setText(getSwitch(DecodeSetting.isTunnel()));
        mBinding.aacText.setText(getSwitch(DecodeSetting.isPreferAAC()));
        mBinding.audioPreferText.setText(getSwitch(DecodeSetting.isAudioPrefer()));
        mBinding.videoPreferText.setText(getSwitch(DecodeSetting.isVideoPrefer()));
        mBinding.audioPassThroughText.setText(getSwitch(DecodeSetting.isAudioPassThrough()));
        mBinding.dolbyVisionOutputText.setText(ResUtil.getStringArray(R.array.select_dolby_vision_output)[DecodeSetting.getDolbyVisionOutputPolicy()]);
    }

    private void setTunnel(View view) {
        DecodeSetting.putTunnel(!DecodeSetting.isTunnel());
        mBinding.tunnelText.setText(getSwitch(DecodeSetting.isTunnel()));
        mBinding.renderText.setText(render[PlayerSetting.getRender()]);
    }

    private void setAAC(View view) {
        DecodeSetting.putPreferAAC(!DecodeSetting.isPreferAAC());
        mBinding.aacText.setText(getSwitch(DecodeSetting.isPreferAAC()));
    }

    private void setAudioPrefer(View view) {
        DecodeSetting.putAudioPrefer(!DecodeSetting.isAudioPrefer());
        mBinding.audioPreferText.setText(getSwitch(DecodeSetting.isAudioPrefer()));
    }

    private void setVideoPrefer(View view) {
        DecodeSetting.putVideoPrefer(!DecodeSetting.isVideoPrefer());
        mBinding.videoPreferText.setText(getSwitch(DecodeSetting.isVideoPrefer()));
    }

    private void setAudioPassThrough(View view) {
        DecodeSetting.putAudioPassThrough(!DecodeSetting.isAudioPassThrough());
        mBinding.audioPassThroughText.setText(getSwitch(DecodeSetting.isAudioPassThrough()));
    }

    private void setDolbyVisionOutput(View view) {
        int length = ResUtil.getStringArray(R.array.select_dolby_vision_output).length;
        int mode = (DecodeSetting.getDolbyVisionOutputPolicy() + 1) % length;
        DecodeSetting.putDolbyVisionOutputPolicy(mode);
        mBinding.dolbyVisionOutputText.setText(ResUtil.getStringArray(R.array.select_dolby_vision_output)[mode]);
    }

    private void onScale(View view) {
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.player_scale).setNegativeButton(R.string.dialog_negative, null).setSingleChoiceItems(scale, PlayerSetting.getScale(), (dialog, which) -> {
            mBinding.scaleText.setText(scale[which]);
            PlayerSetting.putScale(which);
            dialog.dismiss();
        }).show();
    }

    private void onSpeed(View view) {
        SpeedDialog.show(this);
    }

    @Override
    public void setSpeed(float speed) {
        mBinding.speedText.setText(format.format(speed));
        PlayerSetting.putSpeed(speed);
    }

    private void onBuffer(View view) {
        BufferDialog.show(this);
    }

    @Override
    public void setBuffer(int times) {
        mBinding.bufferText.setText(String.valueOf(times));
        PlayerSetting.putBuffer(times);
    }

    private void setRender(View view) {
        int index = (PlayerSetting.getRender() + 1) % render.length;
        mBinding.renderText.setText(render[index]);
        PlayerSetting.putRender(index);
    }

    private void setCaption(View view) {
        PlayerSetting.putCaption(!PlayerSetting.isCaption());
        mBinding.captionText.setText(caption[PlayerSetting.isCaption() ? 1 : 0]);
    }

    private boolean onCaption(View view) {
        if (PlayerSetting.isCaption()) startActivity(new Intent(Settings.ACTION_CAPTIONING_SETTINGS));
        return PlayerSetting.isCaption();
    }

    private void onBackground(View view) {
        new MaterialAlertDialogBuilder(requireActivity()).setTitle(R.string.player_background).setNegativeButton(R.string.dialog_negative, null).setSingleChoiceItems(background, PlayerSetting.getBackground(), (dialog, which) -> {
            mBinding.backgroundText.setText(background[which]);
            PlayerSetting.putBackground(which);
            dialog.dismiss();
        }).show();
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        if (!hidden) initView();
    }
}
