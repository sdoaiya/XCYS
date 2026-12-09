package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RelativeLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.FragmentActivity;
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
import com.fongmi.android.tv.api.DanmakuApi;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Sub;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityVideoBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.download.DownloadSecrets;
import com.fongmi.android.tv.download.DownloadService;
import com.fongmi.android.tv.download.DownloadTask;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.playback.PlaybackEventCollector;
import com.fongmi.android.tv.player.PlayerHelper;
import com.fongmi.android.tv.player.PlayerManager;
import com.fongmi.android.tv.player.lut.LutPreset;
import com.fongmi.android.tv.player.lut.LutSetting;
import com.fongmi.android.tv.player.lut.LutStore;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.fongmi.android.tv.setting.PlayerButtonSetting;
import com.fongmi.android.tv.setting.PlayerSetting;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.setting.SiteBlockSetting;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.ui.adapter.EpisodeAdapter;
import com.fongmi.android.tv.ui.adapter.FlagAdapter;
import com.fongmi.android.tv.ui.adapter.ParseAdapter;
import com.fongmi.android.tv.ui.adapter.QualityAdapter;
import com.fongmi.android.tv.ui.adapter.QuickAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.AudioStageController;
import com.fongmi.android.tv.ui.custom.CustomMovement;
import com.fongmi.android.tv.ui.custom.CustomSeekView;
import com.fongmi.android.tv.ui.custom.PlayerOsdController;
import com.fongmi.android.tv.ui.dialog.ChapterDialog;
import com.fongmi.android.tv.ui.dialog.ControlDialog;
import com.fongmi.android.tv.ui.dialog.DanmakuDialog;
import com.fongmi.android.tv.ui.dialog.PlayerEngineDialog;
import com.fongmi.android.tv.ui.dialog.QuickSearchDialog;
import com.fongmi.android.tv.ui.dialog.SpeedSettingDialog;
import com.fongmi.android.tv.ui.dialog.SubtitleSettingDialog;
import com.fongmi.android.tv.ui.dialog.TitleDialog;
import com.fongmi.android.tv.ui.dialog.TrackDialog;
import com.fongmi.android.tv.utils.Clock;
import com.fongmi.android.tv.utils.FileChooser;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Sniffer;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.Traffic;
import com.fongmi.android.tv.utils.Util;
import com.github.catvod.crawler.SpiderDebug;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * 双端 VideoActivity 公共基类（大件下沉一期）：承载逐字节相同（含签名一致）的方法与声明一致的公共字段。

 * 逐字节相同方法引用的 binding id / R 资源在两端必然存在且兼容（否则两端各自编译不过），上移安全。

 * flavor 差异（TV 焦点 / 触摸手势）、重载陷阱与类型不一致的成员留在子类。
 */

public abstract class BaseVideoActivity extends PlaybackActivity {


    protected boolean autoMode;

    protected boolean detailHealthRecorded;

    protected long detailStartTime;

    protected boolean fullscreen;

    protected boolean initAuto;

    protected Map<String, View> mActionButtons;

    protected AudioStageController mAudio;

    protected ActivityVideoBinding mBinding;

    protected List<String> mBroken;

    protected Clock mClock;

    protected EpisodeAdapter mEpisodeAdapter;

    protected FlagAdapter mFlagAdapter;

    protected ViewGroup.LayoutParams mFrameParams;

    protected History mHistory;

    protected Observer<Result> mObserveDetail;

    protected Observer<Result> mObservePlayer;

    protected Observer<Result> mObserveSearch;

    protected PlayerOsdController mOsd;

    protected ParseAdapter mParseAdapter;

    protected QualityAdapter mQualityAdapter;

    protected QuickAdapter mQuickAdapter;

    protected QuickSearchDialog mQuickSearchDialog;

    protected Runnable mR1;

    protected Runnable mR2;

    protected Runnable mR3;

    protected Runnable mR4;

    protected SiteViewModel mViewModel;

    protected boolean pendingLutImport;

    protected String playHealthKey;

    protected boolean playHealthRecorded;

    protected long playerStartTime;

    protected String preloadContext;

    protected boolean useParse;



    protected void checkKeepImg() { throw new UnsupportedOperationException("not overridden"); }

    protected void checkSearch(boolean force) { throw new UnsupportedOperationException("not overridden"); }

    protected void chooseLutDir() { throw new UnsupportedOperationException("not overridden"); }

    protected void chooseLutFile() { throw new UnsupportedOperationException("not overridden"); }

    protected void enterFullscreen() { throw new UnsupportedOperationException("not overridden"); }

    protected Episode getEpisode() { throw new UnsupportedOperationException("not overridden"); }

    protected void hideControl() { throw new UnsupportedOperationException("not overridden"); }

    protected void initParse() { throw new UnsupportedOperationException("not overridden"); }

    protected void loadDownloadedDetail() { throw new UnsupportedOperationException("not overridden"); }

    protected void nextFlag(int position) { throw new UnsupportedOperationException("not overridden"); }

    protected void nextParse(int position) { throw new UnsupportedOperationException("not overridden"); }

    protected void onRefresh() { throw new UnsupportedOperationException("not overridden"); }

    protected void setText(Vod item) { throw new UnsupportedOperationException("not overridden"); }

    protected void setText(TextView view, int resId, String text) { throw new UnsupportedOperationException("not overridden"); }

    protected void showEmpty() { throw new UnsupportedOperationException("not overridden"); }

    protected void updateVod(Vod item) { throw new UnsupportedOperationException("not overridden"); }


    protected void addActionButton(String id, View view) {
        mActionButtons.put(id, view);
    }


    protected void autoCleanDownloaded() {
        if (!isDownloadedPlayback() || isDownloadedPlaylistPlayback() || !Setting.isAutoCleanDownloaded()) return;
        String id = getIntent().getStringExtra("downloadId");
        if (TextUtils.isEmpty(id)) return;
        Task.execute(() -> {
            DownloadService.delete(App.get(), id);
            App.post(() -> Notify.show(R.string.download_auto_cleaned));
        });
    }


    protected void beginPlayHealth() {
        playHealthKey = getKey();
        playHealthRecorded = false;
    }


    protected MediaMetadata buildMetadata() {
        String title = mHistory.getVodName();
        String episode = getEpisode().getName();
        boolean empty = episode.isEmpty() || title.equals(episode);
        String artist = empty ? "" : episode;
        return PlayerManager.buildMetadata(title, artist, mHistory.getVodPic());
    }


    protected void checkEnded(boolean notify) {
        checkNext(notify);
    }


    protected void checkFlag() {
        int position = isGone(mBinding.flag) ? -1 : mFlagAdapter.getPosition();
        if (position == mFlagAdapter.getItemCount() - 1) checkSearch(false);
        else nextFlag(position);
    }


    protected void checkNext() {
        checkNext(true);
    }

    protected void checkNext(boolean notify) {
        throw new UnsupportedOperationException("not overridden");
    }


    protected void checkParse() {
        int position = mParseAdapter.getPosition();
        boolean last = position == mParseAdapter.getItemCount() - 1;
        boolean pass = position == 0 || last;
        if (last) initParse();
        if (pass) checkFlag();
        else nextParse(position);
    }


    protected History createHistory(Vod item) {
        History history = new History();
        history.setKey(getHistoryKey());
        history.setCid(VodConfig.getCid());
        history.setVodName(item.getName());
        history.findEpisode(item.getFlags());
        return history;
    }


    protected void createKeep() {
        Keep keep = new Keep();
        keep.setKey(getHistoryKey());
        keep.setCid(VodConfig.getCid());
        keep.setVodPic(mHistory.getVodPic());
        keep.setVodName(mHistory.getVodName());
        keep.setSiteName(getSite().getName());
        keep.setCreateTime(System.currentTimeMillis());
        keep.save();
    }


    public static void downloadEpisodes(Activity activity, DownloadTask task, ArrayList<String> episodeIds) {
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("key", SiteApi.PUSH);
        intent.putExtra("id", "download:" + task.id);
        intent.putExtra("name", task.title);
        intent.putExtra("mark", task.episodeName);
        intent.putExtra("downloadId", task.id);
        intent.putStringArrayListExtra("downloadEpisodeIds", episodeIds);
        activity.startActivity(intent);
    }


    public static void download(Activity activity, String taskId, String url, String name, String format, Map<String, String> headers) {
        Intent intent = new Intent(activity, VideoActivity.class);
        intent.putExtra("key", SiteApi.PUSH);
        intent.putExtra("id", "download:" + taskId);
        intent.putExtra("downloadUrl", url);
        intent.putExtra("name", name);
        intent.putExtra("downloadId", taskId);
        intent.putExtra("downloadFormat", format);
        intent.putExtra("downloadHeaders", App.gson().toJson(headers));
        activity.startActivity(intent);
    }


    protected String getDanmakuContext() {
        if (isDownloadedPlayback() || mHistory == null || getEpisode() == null) return "";
        return getKey() + "\n" + getId() + "\n" + getFlag().getFlag() + "\n" + getEpisode().getUrl();
    }


    protected void getDetail() {
        if (isDownloadedPlaylistPlayback()) {
            loadDownloadedDetail();
            return;
        }
        detailStartTime = System.currentTimeMillis();
        detailHealthRecorded = false;
        SpiderDebug.log("video-flow", "detail start key=%s id=%s name=%s", getKey(), getId(), getName());
        mViewModel.detailContent(getKey(), getId());
    }


    protected Flag getFlag() {
        return mFlagAdapter.getActivated();
    }


    protected String getHistoryKey() {
        String id = isDownloadedPlayback() ? "download:" + getIntent().getStringExtra("downloadId") : getId();
        return getKey().concat(AppDatabase.SYMBOL).concat(id).concat(AppDatabase.SYMBOL) + VodConfig.getCid();
    }


    protected String getId() {
        return Objects.toString(getIntent().getStringExtra("id"), "");
    }


    protected String getKey() {
        return Objects.toString(getIntent().getStringExtra("key"), "");
    }


    protected String getMark() {
        return Objects.toString(getIntent().getStringExtra("mark"), "");
    }


    protected String getName() {
        return Objects.toString(getIntent().getStringExtra("name"), "");
    }


    protected String getPic() {
        return Objects.toString(getIntent().getStringExtra("pic"), "");
    }


    protected int getScale() {
        return mHistory != null && mHistory.getScale() != -1 ? mHistory.getScale() : PlayerSetting.getScale();
    }


    protected Site getSite() {
        return VodConfig.get().getSite(getKey());
    }


    protected boolean hasInitialPreview() {
        return !getName().isEmpty() || !getPic().isEmpty();
    }


    protected void invalidatePreload() {
        preloadContext = null;
        if (mViewModel != null) mViewModel.cancelPreload();
        if (service() != null) player().clearNextPreload();
    }


    protected boolean isAdaptiveDownload(DownloadTask task) {
        return task.mime != null && (task.mime.contains("mpegurl") || task.mime.contains("dash+xml"));
    }


    protected boolean isAutoMode() {
        return autoMode;
    }


    protected boolean isDownloadedPlayback() {
        return !TextUtils.isEmpty(getIntent().getStringExtra("downloadId"));
    }


    protected boolean isDownloadedPlaylistPlayback() {
        return getIntent().getStringArrayListExtra("downloadEpisodeIds") != null;
    }


    protected boolean isFromCollect() {
        return getIntent().getBooleanExtra("collect", false);
    }


    protected boolean isFullscreen() {
        return fullscreen;
    }


    protected boolean isInitAuto() {
        return initAuto;
    }


    protected boolean isPass(Site item) {
        if (SiteBlockSetting.isBlocked(item)) return false;
        if (isAutoMode() && !item.isChangeable()) return false;
        return item.isSearchable();
    }


    protected boolean isPlayableDownload(DownloadTask task) {
        if (task == null || !"COMPLETED".equals(task.state)) return false;
        if (isAdaptiveDownload(task)) {
            try {
                return !TextUtils.isEmpty(DownloadSecrets.decrypt(task.sourceUrl));
            } catch (Exception ignored) {
                return false;
            }
        }
        File file = DownloadService.completedFile(task);
        return file != null && file.isFile() && file.length() > 0;
    }


    protected static boolean isPlayableFilePath(FragmentActivity activity, String path) {
        String value = path.replace('\\', '/');
        if (value.contains("/../") || value.endsWith("/..") || value.contains("/./")) return false;
        String lower = value.toLowerCase();
        if (lower.startsWith("/data/data/") || lower.startsWith("/data/user/")) {
            try {
                String downloads = new File(activity.getFilesDir(), "downloads").getCanonicalPath() + File.separator;
                if (!new File(path).getCanonicalPath().startsWith(downloads)) return false;
            } catch (Exception e) {
                return false;
            }
        } else if (value.startsWith("/proc/") || value.startsWith("/system/")) return false;
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".avi") || lower.endsWith(".ts") || lower.endsWith(".m3u8") || lower.endsWith(".flv") || lower.endsWith(".mp3") || lower.endsWith(".flac") || lower.endsWith(".m4a") || lower.endsWith(".wav") || lower.endsWith(".webm") || lower.endsWith(".mov") || lower.endsWith(".m2ts") || lower.endsWith(".rmvb") || lower.endsWith(".wmv") || lower.endsWith(".mpg") || lower.endsWith(".mpeg") || lower.endsWith(".media");
    }


    protected boolean isReplay() {
        return Setting.getReset() == 1;
    }


    public boolean isUseParse() {
        return useParse;
    }


    protected void loadArtwork(String url) {
        ImgUtil.load(this, url, new CustomTarget<>() {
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


    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || requestCode != 1001) return;
        PlaybackService service = service();
        var controller = controller();
        if (service == null || controller == null) return;
        PlayerHelper.onExternalResult(data, service::dispatchNext, controller::seekTo);
    }


    protected void onChapter() {
        ChapterDialog.create().player(player()).show(this);
        hideControl();
    }


    protected void onDanmaku() {
        DanmakuDialog.create().player(player()).show(this);
        hideControl();
    }


    protected void onKeep() {
        Keep keep = Keep.find(getHistoryKey());
        Notify.show(keep != null ? R.string.keep_del : R.string.keep_add);
        if (keep != null) keep.delete();
        else createKeep();
        checkKeepImg();
    }


    protected void onLutChanged() {
        setLut();
    }


    protected void onLutDir() {
        pendingLutImport = false;
        chooseLutDir();
    }


    protected void onLutImport() {
        if (!LutStore.hasUserDir()) {
            pendingLutImport = true;
            chooseLutDir();
            return;
        }
        chooseLutFile();
    }


    protected void onPaused() {
        controller().pause();
    }


    protected boolean onPlayerKernel() {
        mClock.setCallback(null);
        try {
            player().togglePlayer();
            setDecode();
        } catch (Throwable t) {
            SpiderDebug.log(t);
        }
        return true;
    }


    protected void onPlay() {
        if (mHistory != null && isEnded()) controller().seekTo(mHistory.getOpening());
        if (!player().isEmpty() && isIdle()) controller().prepare();
        controller().play();
    }


    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (isRedirect()) return;
        if (event.getType() == RefreshEvent.Type.DETAIL) getDetail();
        else if (event.getType() == RefreshEvent.Type.PLAYER) onRefresh();
        else if (event.getType() == RefreshEvent.Type.VOD) updateVod(event.getVod());
        else if (event.getType() == RefreshEvent.Type.SUBTITLE) player().setSub(Sub.from(event.getPath()));
        else if (event.getType() == RefreshEvent.Type.DANMAKU) player().setDanmaku(Danmaku.from(event.getPath()));
    }


    protected void onRepeat() {
        player().setRepeatOne(!player().isRepeatOne());
        mBinding.control.action.repeat.setSelected(player().isRepeatOne());
    }


    protected void onReplay() {
        mHistory.setPosition(C.TIME_UNSET);
        if (player().isEmpty()) onRefresh();
        else player().setMediaItem();
    }


    protected boolean onResetToggle() {
        Setting.putReset(Math.abs(Setting.getReset() - 1));
        mBinding.control.action.reset.setText(ResUtil.getStringArray(R.array.select_reset)[Setting.getReset()]);
        return true;
    }


    protected void onReset() {
        if (isReplay()) onReplay();
        else onRefresh();
    }


    protected void onTitle() {
        TitleDialog.create().player(player()).show(this);
        hideControl();
    }


    protected void onTrack(View view) {
        TrackDialog.create().type(Integer.parseInt(view.getTag().toString())).player(player()).show(this);
        hideControl();
    }


    protected void preloadNextEpisode() {
        invalidatePreload();
        if (player().getPlayerType() != PlayerSetting.EXO || !PreloadSetting.isPreload(PlayerSetting.EXO)) return;
        Episode next = mEpisodeAdapter.getNext();
        if (next == null || next.isSelected() || TextUtils.isEmpty(next.getUrl())) return;
        preloadContext = getKey() + "\n" + getFlag().getFlag() + "\n" + getEpisode().getUrl() + "\n" + next.getUrl();
        mViewModel.preloadContent(getKey(), getFlag().getFlag(), next.getUrl());
    }


    protected void recordDetailHealth(Result result, long cost) {
        if (detailHealthRecorded) return;
        detailHealthRecorded = true;
        boolean success = result != null && !result.getList().isEmpty();
        String error = result == null ? "" : result.hasMsg() ? result.getMsg() : success ? "" : "empty";
        SiteHealthStore.recordDetail(getKey(), success, cost, error);
    }


    protected void recordPlayHealth(boolean success, String error) {
        if (playHealthRecorded) return;
        playHealthRecorded = true;
        SiteHealthStore.recordPlay(TextUtils.isEmpty(playHealthKey) ? getKey() : playHealthKey, success, error);
    }


    protected Episode safeEpisode() {
        try {
            return mEpisodeAdapter == null || mEpisodeAdapter.getItemCount() == 0 ? null : getEpisode();
        } catch (Exception e) {
            return null;
        }
    }


    protected Flag safeFlag() {
        try {
            return mFlagAdapter == null || mFlagAdapter.getItemCount() == 0 ? null : getFlag();
        } catch (Exception e) {
            return null;
        }
    }


    protected void saveHistory() {
        saveHistory(false);
    }


    protected void saveHistory(boolean exit) {
        if (isDownloadedPlayback() || mHistory == null || !mHistory.canSave() || Setting.isIncognito()) return;
        History history = mHistory.copy();
        Task.execute(() -> {
            history.merge().save();
            if (exit) RefreshEvent.history();
        });
    }


    protected void setArtwork() {
        if (mHistory == null) return;
        loadArtwork(mHistory.getVodPic());
    }


    protected void setArtwork(String url) {
        if (mHistory != null) mHistory.setVodPic(url);
        loadArtwork(url);
    }


    protected void setAutoMode(boolean autoMode) {
        this.autoMode = autoMode;
    }


    protected void setDecode() {
        mBinding.control.action.decode.setText(player().getDecodeText());
        mBinding.control.action.player.setText(player().getPlayerText());
    }


    protected void setEmpty(boolean finish) {
        if (isFromCollect() || finish) {
            finish();
        } else if (getName().isEmpty()) {
            showEmpty();
        } else {
            mBinding.name.setText(getName());
            App.post(mR4, 10000);
            checkSearch(false);
        }
    }


    protected void setEnding(long ending) {
        mHistory.setEnding(ending);
        mBinding.control.action.ending.setText(ending <= 0 ? getString(R.string.play_ed) : Util.timeMs(mHistory.getEnding()));
    }


    protected void setInitAuto(boolean initAuto) {
        this.initAuto = initAuto;
    }


    protected void setLut() {
        mBinding.control.action.lut.setText(LutSetting.getButtonText());
    }


    protected void setMetadata() {
        player().setMetadata(buildMetadata());
    }


    protected void setOpening(long opening) {
        mHistory.setOpening(opening);
        mBinding.control.action.opening.setText(opening <= 0 ? getString(R.string.play_op) : Util.timeMs(mHistory.getOpening()));
    }


    protected void setPosition() {
        if (mHistory != null) player().seekTo(Math.max(mHistory.getOpening(), mHistory.getPosition()));
    }


    protected void setR1Callback() {
        App.post(mR1, Constant.INTERVAL_HIDE);
    }


    protected void setScale(int scale) {
        mHistory.setScale(scale);
        mBinding.exo.setResizeMode(scale);
        mBinding.control.action.scale.setText(ResUtil.getStringArray(R.array.select_scale)[scale]);
    }


    protected void setTitleVisible() {
        mBinding.control.action.title.setVisibility(player().haveTitle() ? View.VISIBLE : View.GONE);
        mBinding.control.action.chapter.setVisibility(player().haveChapter() ? View.VISIBLE : View.GONE);
    }


    protected void setTrackVisible() {
        mBinding.control.action.text.setVisibility(player().haveTrack(C.TRACK_TYPE_TEXT) || player().isVod() ? View.VISIBLE : View.GONE);
        mBinding.control.action.audio.setVisibility(player().haveTrack(C.TRACK_TYPE_AUDIO) ? View.VISIBLE : View.GONE);
        mBinding.control.action.video.setVisibility(player().haveTrack(C.TRACK_TYPE_VIDEO) ? View.VISIBLE : View.GONE);
    }


    public void setUseParse(boolean useParse) {
        this.useParse = useParse;
    }


    protected boolean shouldEnterFullscreen(Episode item) {
        boolean enter = !isFullscreen() && item.isSelected();
        if (enter) enterFullscreen();
        return enter;
    }


    protected void startFlow() {
        if (!getSite().isChangeable()) return;
        if (isUseParse()) checkParse();
        else checkFlag();
    }


    protected void startResolvedPlayer(Result result) {
        String downloadId = getIntent().getStringExtra("downloadId");
        String format = getIntent().getStringExtra("downloadFormat");
        if (TextUtils.isEmpty(downloadId) || (isDownloadedPlaylistPlayback() && TextUtils.isEmpty(format))) {
            startPlayer(getHistoryKey(), result, isUseParse(), getSite().getTimeout(), buildMetadata());
            return;
        }
        String sourceId = isDownloadedPlaylistPlayback() ? getIntent().getStringExtra("downloadSourceId") : downloadId;
        result.setFormat(format != null && format.contains("dash+xml")
                ? androidx.media3.common.MimeTypes.APPLICATION_MPD : androidx.media3.common.MimeTypes.APPLICATION_M3U8);
        Map<String, String> headers = App.gson().fromJson(getIntent().getStringExtra("downloadHeaders"), new com.google.gson.reflect.TypeToken<Map<String, String>>() {}.getType());
        if (headers != null) {
            if (result.getHeader().isEmpty()) result.setHeader(headers);
            else result.getHeader().putAll(headers);
        }
        startDownloadedPlayer(getHistoryKey(), result, TextUtils.isEmpty(sourceId) ? downloadId : sourceId, getSite().getTimeout(), buildMetadata());
    }


    protected void syncHistory() {
        if (isDownloadedPlayback() || mHistory == null || Setting.isIncognito()) return;
        History history = mHistory.copy();
        Task.execute(history::save);
    }


    protected void syncSpeedDisplay() {
        mBinding.control.action.speed.setText(player().getSpeedText());
    }


    protected void updateHistory(Episode item) {
        boolean sameEpisode = item.matchesName(mHistory.getEpisode());
        mHistory.setPosition(sameEpisode ? mHistory.getPosition() : C.TIME_UNSET);
        if (!sameEpisode) mHistory.setDuration(C.TIME_UNSET);
        mHistory.setVodFlag(getFlag().getFlag());
        mHistory.setVodRemarks(item.getName());
        mHistory.setEpisodeUrl(isDownloadedPlayback() ? "" : item.getUrl());
    }


    protected void updateKeep() {
        Keep keep = Keep.find(getHistoryKey());
        if (keep != null) {
            keep.setVodName(mHistory.getVodName());
            keep.setVodPic(mHistory.getVodPic());
            keep.save();
        }
    }

}
