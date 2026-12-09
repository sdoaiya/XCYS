package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import androidx.media3.common.C;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;
import com.bumptech.glide.request.transition.Transition;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Constant;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.bean.Channel;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Epg;
import com.fongmi.android.tv.bean.EpgData;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.databinding.ActivityLiveBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.android.tv.impl.LiveListener;
import com.fongmi.android.tv.impl.PassListener;
import com.fongmi.android.tv.model.LiveViewModel;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.Source;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.LiveEpgSetting;
import com.fongmi.android.tv.setting.LiveSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.ui.adapter.ChannelAdapter;
import com.fongmi.android.tv.ui.adapter.EpgDataAdapter;
import com.fongmi.android.tv.ui.adapter.GroupAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.ui.custom.PlayerOsdController;
import com.fongmi.android.tv.ui.dialog.HistoryDialog;
import com.fongmi.android.tv.ui.dialog.LiveDialog;
import com.fongmi.android.tv.ui.dialog.PassDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.utils.EpgReminder;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Traffic;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * 双端 LiveActivity 公共基类（大件下沉一期）：承载逐字节相同（含签名一致）的方法与声明一致的公共字段。

 * 逐字节相同方法引用的 binding id / R 资源在两端必然存在且兼容（否则两端各自编译不过），上移安全。

 * flavor 差异（TV 焦点 / 触摸手势）、重载陷阱与类型不一致的成员留在子类。
 */

public abstract class BaseLiveActivity extends PlaybackActivity {


    protected int count;

    protected int failedLineStart = -1;

    protected ActivityLiveBinding mBinding;

    protected Channel mChannel;

    protected ChannelAdapter mChannelAdapter;

    protected EpgDataAdapter mEpgDataAdapter;

    protected Group mGroup;

    protected GroupAdapter mGroupAdapter;

    protected List<Group> mHides;

    protected Observer<Epg> mObserveEpg;

    protected Observer<Result> mObserveUrl;

    protected PlayerOsdController mOsd;

    protected String mPlaybackKey;

    protected Runnable mR1;

    protected Runnable mR2;

    protected Runnable mR3;

    protected LiveViewModel mViewModel;

    protected boolean retriedDynamicUrl;



    protected void checkNext() { throw new UnsupportedOperationException("not overridden"); }

    protected Callback getCallback() { throw new UnsupportedOperationException("not overridden"); }

    protected void hideControl() { throw new UnsupportedOperationException("not overridden"); }

    protected void hideInfo() { throw new UnsupportedOperationException("not overridden"); }

    protected void hideUI() { throw new UnsupportedOperationException("not overridden"); }

    protected void nextChannel() { throw new UnsupportedOperationException("not overridden"); }

    protected void setInfo() { throw new UnsupportedOperationException("not overridden"); }

    protected void showInfo() { throw new UnsupportedOperationException("not overridden"); }

    protected void showProgress() { throw new UnsupportedOperationException("not overridden"); }

    protected void showUI() { throw new UnsupportedOperationException("not overridden"); }


    protected void addKeep(Channel item) {
        getKeep().add(item);
        Keep keep = new Keep();
        keep.setKey(item.getName());
        keep.setType(1);
        keep.save();
    }


    protected void applyLiveEpg(String url) {
        LiveEpgSetting.putUrl(url);
        getLive();
    }


    protected MediaMetadata buildMetadata() {
        String artist = mBinding.widget.play.getText().toString();
        return PlayerManager.buildMetadata(mChannel.getShow(), artist, mChannel.getLogo());
    }


    protected void checkEnded() {
        if (player().isLive()) {
            checkNext();
        } else {
            nextChannel();
        }
    }


    protected void checkLive() {
        if (isEmpty()) {
            LiveConfig.get().init().load(getCallback());
        } else {
            getLive();
        }
    }


    protected void checkPlay() {
        if (player().isPlaying()) onPaused();
        else onPlay();
    }


    protected void fetch() {
        if (mChannel == null) return;
        LiveConfig.get().setKeep(mChannel);
        mViewModel.getUrl(mChannel);
        player().clear();
        player().stop();
        showProgress();
    }


    protected void fetch(EpgData item) {
        if (mChannel == null) return;
        mViewModel.getUrl(mChannel, item);
        player().clear();
        player().stop();
        hideUI();
    }


    protected Live getHome() {
        return LiveConfig.get().getHome();
    }


    protected Group getKeep() {
        return mGroupAdapter.get(0);
    }


    protected void getLive() {
        mBinding.control.action.home.setText(LiveConfig.isOnly() ? getString(R.string.live_refresh) : getHome().getName());
        LiveEpgSetting.apply(getHome());
        mViewModel.parse(getHome());
        showProgress();
    }


    protected void hideProgress() {
        mBinding.progress.getRoot().setVisibility(View.GONE);
        App.removeCallbacks(mR2);
        Traffic.reset();
    }


    protected boolean isEmpty() {
        return getIntent().getBooleanExtra("empty", true);
    }


    protected void manageLiveEpgHistory(List<String> history) {
        if (history.isEmpty()) return;
        boolean[] checked = new boolean[history.size()];
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.live_epg_manage)
                .setMultiChoiceItems(history.toArray(new String[0]), checked, (dialog, which, value) -> checked[which] = value)
                .setNeutralButton(R.string.live_epg_clear, (dialog, which) -> LiveEpgSetting.clearHistory())
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.live_epg_delete, (dialog, which) -> {
                    List<String> selected = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) selected.add(history.get(i));
                    LiveEpgSetting.removeHistory(selected);
                }).show();
    }


    protected void nextLine(boolean show) {
        if (mChannel == null || mChannel.isOnly()) return;
        failedLineStart = -1;
        retriedDynamicUrl = false;
        mChannel.switchLine(true);
        if (show) showInfo();
        else setInfo();
        fetch();
    }


    protected void onConfig() {
        HistoryDialog.create().live().readOnly().show(this);
        hideControl();
    }


    protected void onLine() {
        nextLine(false);
    }


    protected boolean onLiveEpg() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.live_epg_hint);
        input.setText(LiveEpgSetting.getUrl());
        input.setSelection(input.length());
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.live_epg_select)
                .setView(input)
                .setNeutralButton(R.string.live_epg_history, (dialog, which) -> showLiveEpgHistory())
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.live_epg_apply, (dialog, which) -> applyLiveEpg(input.getText().toString()))
                .show();
        return true;
    }


    protected void onPaused() {
        controller().pause();
    }


    protected void onPlay() {
        controller().play();
    }


    protected void onToggle() {
        if (isVisible(mBinding.control.getRoot())) hideControl();
        else if (isVisible(mBinding.recycler)) hideUI();
        else showUI();
        hideInfo();
    }


    protected void onTrack(View view) {
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).show(this);
        hideControl();
    }


    protected void resetPass() {
        this.count = 0;
    }


    protected void setArtwork() {
        ImgUtil.load(this, mChannel.getLogo(), new CustomTarget<>() {
            @Override
            public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                mBinding.exo.setDefaultArtwork(resource);
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                mBinding.exo.setDefaultArtwork(errorDrawable);
            }
        });
    }


    protected void setDecode() {
        mBinding.control.action.decode.setText(player().getDecodeText());
    }


    protected void setEpg(boolean success) {
        if (!success && LiveEpgSetting.hasCustomXml()) Notify.show(R.string.live_epg_load_failed);
        if (mChannel != null && success) mViewModel.getEpg(mChannel);
    }


    protected void setMetadata() {
        player().setMetadata(buildMetadata());
    }


    protected void setR1Callback() {
        App.post(mR1, Constant.INTERVAL_HIDE);
    }


    protected void setR3Callback() {
        App.post(mR3, Constant.INTERVAL_HIDE);
    }


    protected void setScale(int scale) {
        LiveSetting.putScale(scale);
        mBinding.exo.setResizeMode(scale);
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }


    protected void setTrackVisible() {
        mBinding.control.action.text.setVisibility(player().haveTrack(C.TRACK_TYPE_TEXT) || player().isVod() ? View.VISIBLE : View.GONE);
        mBinding.control.action.audio.setVisibility(player().haveTrack(C.TRACK_TYPE_AUDIO) ? View.VISIBLE : View.GONE);
        mBinding.control.action.video.setVisibility(player().haveTrack(C.TRACK_TYPE_VIDEO) ? View.VISIBLE : View.GONE);
        mBinding.control.action.speed.setVisibility(player().isVod() ? View.VISIBLE : View.GONE);
    }


    protected void setTraffic() {
        Traffic.setSpeed(mBinding.progress.traffic);
        App.post(mR2, 1000);
    }


    protected void showLiveEpgHistory() {
        List<String> history = LiveEpgSetting.getHistory();
        String[] items = new String[history.size() + 1];
        items[0] = getString(R.string.live_epg_default);
        for (int i = 0; i < history.size(); i++) items[i + 1] = history.get(i);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.live_epg_history)
                .setItems(items, (dialog, which) -> applyLiveEpg(which == 0 ? "" : history.get(which - 1)))
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.live_epg_manage, (dialog, which) -> manageLiveEpgHistory(history))
                .show();
    }


    protected void startFlow() {
        if (!LiveSetting.isChange() || mChannel == null || mChannel.getUrls().isEmpty()) return;
        if (!retriedDynamicUrl) {
            retriedDynamicUrl = true;
            if (failedLineStart < 0) failedLineStart = mChannel.getIndex();
            fetch();
            return;
        }
        int next = (mChannel.getIndex() + 1) % mChannel.getUrls().size();
        if (next == failedLineStart) {
            failedLineStart = -1;
            retriedDynamicUrl = false;
            Notify.show(R.string.live_load_failed);
            return;
        }
        mChannel.setIndex(next);
        retriedDynamicUrl = false;
        showInfo();
        fetch();
    }

}
