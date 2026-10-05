package com.fongmi.android.tv.api;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.collection.ArrayMap;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Danmaku;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.setting.DanmakuSetting;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Trans;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import okhttp3.Call;
import okhttp3.Response;

public class DanmakuApi {

    private static final String TAG = DanmakuApi.class.getSimpleName();
    private static final DanmakuSearchGeneration GENERATIONS = new DanmakuSearchGeneration();
    private static final int MAX_ATTEMPTS = 3;
    private static final long RETRY_DELAY_MS = 5000;

    public static boolean canSearch() {
        return DanmakuSetting.isLoad() && DanmakuSetting.isAuto() && !TextUtils.isEmpty(DanmakuSetting.getEffectiveApiUrl());
    }

    public static Call newCall(String name, String episode) {
        return newCall(name, episode, TAG);
    }

    public static Call newCall(String name, String episode, String tag) {
        OkHttp.cancel(tag);
        name = Trans.t2s(name);
        episode = Trans.t2s(episode);
        String url = DanmakuSetting.getEffectiveApiUrl();
        if (url.contains("{name}") || url.contains("{episode}")) {
            return OkHttp.newCall(url.replace("{name}", name).replace("{episode}", episode), tag);
        } else {
            ArrayMap<String, String> params = new ArrayMap<>();
            params.put("name", name);
            params.put("episode", episode);
            return OkHttp.newCall(url, OkHttp.toBody(params), tag);
        }
    }

    public static void search(String name, String episode, String context, Supplier<String> currentContext, Consumer<Danmaku> found) {
        DanmakuSearchGeneration.Token token = GENERATIONS.begin(context);
        request(name, episode, token, currentContext, found, 0);
    }

    // 源方弹幕后端常是配置拉起的本地服务（如 jar 自带引擎绑定 127.0.0.1:1314），播放时可能仍在启动窗口；
    // 失败或无匹配时按代次守卫延迟重试，避免一次 500 就让整个播放会话没有弹幕。
    private static void request(String name, String episode, DanmakuSearchGeneration.Token token, Supplier<String> currentContext, Consumer<Danmaku> found, int attempt) {
        newCall(name, episode).enqueue(new Callback() {
            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                Danmaku first = null;
                try {
                    List<Danmaku> items = Danmaku.arrayFrom(response.body().string());
                    if (!items.isEmpty()) first = items.get(0);
                } catch (Exception ignored) {
                }
                final Danmaku match = first;
                if (match != null) {
                    match.setUrl(toContentUrl(match.getUrl()));
                    App.post(() -> {
                        if (GENERATIONS.isCurrent(token, currentContext.get())) found.accept(match);
                    });
                    return;
                }
                scheduleRetry(name, episode, token, currentContext, found, attempt);
            }

            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                scheduleRetry(name, episode, token, currentContext, found, attempt);
            }
        });
    }

    /**
     * Match-style danmaku endpoints (aowu: .../danmu?name=&epid=) return episode candidates whose
     * url is the episode PAGE, not a danmaku payload. The danmaku file comes from re-querying the
     * same route with ?url=<episode page>, which serves Bilibili-style XML.
     */
    private static String toContentUrl(String candidateUrl) {
        if (TextUtils.isEmpty(candidateUrl) || candidateUrl.startsWith("file:")) return candidateUrl;
        String api = DanmakuSetting.getEffectiveApiUrl();
        if (api.startsWith("proxy://")) api = api.substring("proxy://".length());
        int schemeEnd = api.indexOf("://");
        if (schemeEnd < 0) return candidateUrl;
        int pathStart = api.indexOf('/', schemeEnd + 3);
        String origin = pathStart < 0 ? api : api.substring(0, pathStart);
        String path = pathStart < 0 ? "" : api.substring(pathStart);
        String route = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        if (!route.endsWith("/danmu")) return candidateUrl;
        return origin + route + "?url=" + android.net.Uri.encode(candidateUrl);
    }

    private static void scheduleRetry(String name, String episode, DanmakuSearchGeneration.Token token, Supplier<String> currentContext, Consumer<Danmaku> found, int attempt) {
        if (attempt >= MAX_ATTEMPTS - 1) return;
        App.post(() -> {
            if (GENERATIONS.isCurrent(token, currentContext.get())) request(name, episode, token, currentContext, found, attempt + 1);
        }, RETRY_DELAY_MS * (attempt + 1));
    }

    public static void cancel(String tag) {
        OkHttp.cancel(tag);
    }

    public static void cancel() {
        GENERATIONS.invalidate();
        cancel(TAG);
    }
}
