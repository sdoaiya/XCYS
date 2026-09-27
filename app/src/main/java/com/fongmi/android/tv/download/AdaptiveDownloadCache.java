package com.fongmi.android.tv.download;

import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.FileDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.okhttp.OkHttpDataSource;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.db.AppDatabase;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.Request;

public final class AdaptiveDownloadCache {
    private static final Map<String, SimpleCache> CACHES = new HashMap<>();

    private AdaptiveDownloadCache() {
    }

    static synchronized SimpleCache get(String id, String title) {
        SimpleCache cache = CACHES.get(id);
        if (cache != null) return cache;
        File directory = directory(id, title);
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IllegalStateException("无法创建分段下载目录");
        cache = new SimpleCache(directory, new NoOpCacheEvictor(), new StandaloneDatabaseProvider(App.get()));
        CACHES.put(id, cache);
        return cache;
    }

    static CacheDataSource.Factory downloading(String id, String title, Map<String, String> headers, HttpUrl origin) {
        Call.Factory calls = request -> {
            Request tagged = request.newBuilder().tag(HttpUrl.class, origin).build();
            return DownloadTransfer.client().newCall(tagged);
        };
        OkHttpDataSource.Factory upstream = new OkHttpDataSource.Factory(calls);
        Map<String, String> safeHeaders = new HashMap<>();
        if (headers != null) headers.forEach((name, value) -> {
            if (name != null && value != null && !DownloadTransfer.ownedHeader(name)) safeHeaders.put(name, value);
        });
        upstream.setDefaultRequestProperties(safeHeaders);
        return new CacheDataSource.Factory().setCache(get(id, title)).setUpstreamDataSourceFactory(upstream);
    }

    public static CacheDataSource.Factory playing(String id) {
        DownloadTask task = AppDatabase.get().getDownloadTaskDao().find(id);
        String title = task == null ? "" : task.title;
        DataSource.Factory localOnly = new FileDataSource.Factory();
        return new CacheDataSource.Factory().setCache(get(id, title)).setUpstreamDataSourceFactory(localOnly)
                .setCacheWriteDataSinkFactory(null).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR);
    }

    public static synchronized void delete(String id, String title) {
        SimpleCache cache = CACHES.remove(id);
        if (cache != null) cache.release();
        delete(directory(id, title));
        delete(legacyDirectory(id));
    }

    private static File directory(String id, String title) {
        File directory = new File(DownloadService.directory(App.get(), title), ".adaptive-" + id);
        File legacy = legacyDirectory(id);
        if (!directory.exists() && legacy.exists()) legacy.renameTo(directory);
        return directory;
    }

    private static File legacyDirectory(String id) {
        return new File(new File(App.get().getFilesDir(), "adaptive-downloads"), id);
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }
}
