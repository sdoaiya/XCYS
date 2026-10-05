package com.fongmi.android.tv.player.exo;

import android.os.Looper;

import androidx.media3.common.MediaItem;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.exoplayer.source.preload.PreCacheHelper;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.player.engine.PlaySpec;
import com.fongmi.android.tv.setting.PreloadSetting;
import com.github.catvod.net.OkHttp;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Pre-caches the next direct-play episode into the shared EXO disk cache. */
public final class ExoNextEpisodePreloader {

    private PreCacheHelper helper;
    private ThreadPoolExecutor executor;

    public boolean preload(PlaySpec spec, int kernel) {
        release();
        if (spec == null || spec.getUrl() == null || !PreloadSetting.isPreload(kernel)) return false;
        MediaItem item = ExoUtil.getMediaItem(spec.checkUa(), 1);
        OkHttpDataSource.Factory http = new OkHttpDataSource.Factory(OkHttp.player());
        http.setDefaultRequestProperties(spec.getHeaders());
        DefaultDataSource.Factory upstream = new DefaultDataSource.Factory(App.get(), http);
        int threads = PreloadSetting.getPreloadThreads(kernel);
        if (executor == null) {
            executor = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
            executor.allowCoreThreadTimeOut(true);
        } else {
            if (threads > executor.getMaximumPoolSize()) executor.setMaximumPoolSize(threads);
            executor.setCorePoolSize(threads);
            executor.setMaximumPoolSize(threads);
        }
        helper = new PreCacheHelper.Factory(App.get(), MediaSourceFactory.getExoCache(), upstream, Looper.getMainLooper())
                .setDownloadExecutor(executor)
                .create(item);
        helper.preCache(0, PreloadSetting.getPreloadDurationMs(kernel));
        return true;
    }

    public void release() {
        if (helper != null) helper.release(false);
        helper = null;
    }
}
