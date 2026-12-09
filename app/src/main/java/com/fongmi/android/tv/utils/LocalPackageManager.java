package com.fongmi.android.tv.utils;

import android.text.TextUtils;
import android.util.Log;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.setting.Setting;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipFile;
import java.util.concurrent.atomic.AtomicLong;

public class LocalPackageManager {

    private static final String DIR = "TV/localpkg";
    private static final Object WRITE_LOCK = new Object();
    private static final Map<String, AtomicLong> generations = new ConcurrentHashMap<>();

    private static AtomicLong generation(String url) {
        AtomicLong value = generations.get(url);
        if (value != null) return value;
        AtomicLong created = new AtomicLong();
        AtomicLong previous = generations.putIfAbsent(url, created);
        return previous == null ? created : previous;
    }

    public static class Manifest {
        @SerializedName("url") public String url;
        @SerializedName("name") public String name;
        @SerializedName("time") public long time;
        @SerializedName("testTime") public long testTime;
        @SerializedName("jsonMd5") public String jsonMd5;
        @SerializedName("configMd5") public String configMd5;
        @SerializedName("contentType") public String contentType;
        @SerializedName("localFirst") public boolean localFirst;
        @SerializedName("localModeSet") public boolean localModeSet;
        @SerializedName("okCount") public int okCount;
        @SerializedName("totalCount") public int totalCount;
        @SerializedName("stale") public boolean stale;
        @SerializedName("sites")
        public List<Item> sites = new ArrayList<>();
        @SerializedName("excludedSiteKeys")
        public List<String> excludedSiteKeys = new ArrayList<>();

        public static class Item {
            @SerializedName("key") public String key;
            @SerializedName("name") public String name;
            @SerializedName("ok") public boolean ok;
            @SerializedName("cost") public long cost;
            @SerializedName("error") public String error;
        }
    }

    private static File dir(String url) {
        return new File(Path.root(), DIR + "/" + Util.md5(url));
    }

    private static File configFile(String url) {
        return new File(dir(url), "config.json");
    }

    private static File manifestFile(String url) {
        return new File(dir(url), "manifest.json");
    }

    /** 本地优先按配置 URL 独立记录；在线加载失败时仍会尝试快照兜底。 */
    public static boolean isLocalMode(String url) {
        if (TextUtils.isEmpty(url)) return false;
        synchronized (WRITE_LOCK) {
            if (!exists(url)) return false;
            Manifest manifest = info(url);
            if (manifest == null) return false;
            if (!manifest.localModeSet) {
                manifest.localFirst = Setting.isLocalPackage();
                manifest.localModeSet = true;
                write(manifestFile(url), App.gson().toJson(manifest));
            }
            return manifest.localFirst;
        }
    }

    public static boolean setLocalMode(String url, boolean value) {
        if (TextUtils.isEmpty(url)) return false;
        synchronized (WRITE_LOCK) {
            if (!exists(url)) return false;
            Manifest manifest = info(url);
            if (manifest == null) return false;
            manifest.localFirst = value;
            manifest.localModeSet = true;
            return write(manifestFile(url), App.gson().toJson(manifest));
        }
    }

    /**
     * 已生成 = config 与 manifest 校验和匹配，且配置引用的所有本地 jar 文件真实存在。
     * 半成品（生成中断、jar 被清理）一律算未生成。结果缓存 2 秒，写路径主动失效。
     */
    public static boolean exists(String url) {
        if (TextUtils.isEmpty(url)) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        long[] cached = existsCache.get(url);
        if (cached != null && now - cached[0] < 2_000) return cached[1] == 1;
        boolean result = existsDirect(url);
        existsCache.put(url, new long[]{now, result ? 1 : 0});
        return result;
    }

    private static boolean existsDirect(String url) {
        File config = configFile(url);
        if (!Path.exists(config) || !Path.exists(manifestFile(url))) return false;
        Manifest manifest = info(url);
        if (manifest == null) return false;
        if (!TextUtils.isEmpty(manifest.configMd5) && !manifest.configMd5.equalsIgnoreCase(Util.md5(read(config)))) return false;
        if ("text".equalsIgnoreCase(manifest.contentType)) return config.length() > 0;
        return jarsPresent(url);
    }

    /** 校验 config.json 里 spider、site.jar、live.jar 引用的本地文件都在，缺一个就算包不完整。 */
    private static boolean jarsPresent(String url) {
        try {
            JsonObject object = Json.parse(read(configFile(url))).getAsJsonObject();
            List<String> refs = new ArrayList<>();
            if (object.has("spider") && object.get("spider").isJsonPrimitive()) refs.add(object.get("spider").getAsString());
            if (object.has("sites") && object.get("sites").isJsonArray())
                for (JsonElement element : object.getAsJsonArray("sites")) {
                    JsonObject site = element.getAsJsonObject();
                    if (site.has("jar") && site.get("jar").isJsonPrimitive()) refs.add(site.get("jar").getAsString());
                }
            if (object.has("lives") && object.get("lives").isJsonArray())
                for (JsonElement element : object.getAsJsonArray("lives")) {
                    JsonObject live = element.getAsJsonObject();
                    if (live.has("jar") && live.get("jar").isJsonPrimitive()) refs.add(live.get("jar").getAsString());
                }
            for (String ref : refs) {
                if (!ref.startsWith("file://")) continue;
                String[] parts = ref.split(";", 3);
                String path = parts[0].substring("file://".length());
                File jar = new File(Path.root(), path);
                if (!validJar(jar)) return false;
                if (parts.length == 3) {
                    if ("md5".equalsIgnoreCase(parts[1])) {
                        if (!parts[2].equalsIgnoreCase(Util.md5(jar))) return false;
                    } else if ("sha256".equalsIgnoreCase(parts[1])) {
                        if (!Util.equalsSha256(jar, parts[2])) return false;
                    } else {
                        return false;
                    }
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Manifest info(String url) {
        if (TextUtils.isEmpty(url)) return null;
        File file = manifestFile(url);
        if (!Path.exists(file)) return null;
        try {
            return parseManifest(read(file), url);
        } catch (Exception e) {
            return null;
        }
    }

    public static String readConfig(String url) {
        // 半成品快照一律不供本地读取：返回空让调用方走在线，避免加载指向缺失 jar 的配置。
        if (TextUtils.isEmpty(url) || !exists(url)) return "";
        return read(configFile(url));
    }

    public static void delete(String url) {
        if (TextUtils.isEmpty(url)) return;
        synchronized (WRITE_LOCK) {
            generation(url).incrementAndGet();
            invalidate(url);
            Path.clear(dir(url));
        }
    }

    public static boolean recordTest(String url, String expectedJsonMd5, List<Manifest.Item> items) {
        synchronized (WRITE_LOCK) {
            invalidate(url);
            if (!exists(url)) return false;
            Manifest manifest = info(url);
            if (manifest == null || !TextUtils.equals(expectedJsonMd5, manifest.jsonMd5)) return false;
            manifest.sites = items;
            manifest.totalCount = items.size();
            manifest.okCount = 0;
            for (Manifest.Item item : items) if (item.ok) manifest.okCount++;
            manifest.testTime = System.currentTimeMillis();
            if (TextUtils.isEmpty(manifest.configMd5)) manifest.configMd5 = Util.md5(read(configFile(url)));
            return write(manifestFile(url), App.gson().toJson(manifest));
        }
    }

    /** Only test source entries that are present in this device's local package. */
    public static List<Site> filterSitesForPackage(String url, List<Site> candidates) {
        List<Site> filtered = new ArrayList<>();
        try {
            JsonObject object = Json.parse(read(configFile(url))).getAsJsonObject();
            if (!object.has("sites") || !object.get("sites").isJsonArray()) return filtered;
            Set<String> keys = new HashSet<>();
            for (JsonElement element : object.getAsJsonArray("sites")) {
                JsonObject site = element.getAsJsonObject();
                if (site.has("key") && site.get("key").isJsonPrimitive()) keys.add(site.get("key").getAsString());
            }
            for (Site site : candidates) if (site != null && keys.contains(site.getKey())) filtered.add(site);
        } catch (Exception ignored) {
        }
        return filtered;
    }

    /** Remove a failed source from this device's package, without changing the online config. */
    public static boolean removeFailedSite(String url, String siteKey, String siteName) {
        synchronized (WRITE_LOCK) {
            return removeFailedSiteLocked(url, siteKey, siteName, true);
        }
    }

    /**
     * 批量剔除探测失败的源：只改当前包的 config.json，不写入 excludedSiteKeys。
     * 线上配置下次更新时这些源会随新内容自然回归并重新探测，避免一次瞬时失败被永久屏蔽。
     */
    public static int pruneFailedSites(String url, List<Manifest.Item> items) {
        int pruned = 0;
        synchronized (WRITE_LOCK) {
            invalidate(url);
            if (!exists(url)) return 0;
            for (Manifest.Item item : items) {
                if (item == null || item.ok || TextUtils.isEmpty(item.key)) continue;
                if (removeFailedSiteLocked(url, item.key, item.name, false)) pruned++;
            }
        }
        return pruned;
    }

    private static boolean removeFailedSiteLocked(String url, String siteKey, String siteName, boolean persistExclusion) {
        if (TextUtils.isEmpty(url) || TextUtils.isEmpty(siteKey) || !exists(url)) return false;
        String previousConfig = read(configFile(url));
        Manifest manifest = info(url);
        if (manifest == null || manifest.sites == null) return false;
        boolean failedResult = false;
        for (Manifest.Item item : manifest.sites) {
            if (item != null && !item.ok && (siteKey.equals(item.key) || TextUtils.isEmpty(item.key) && TextUtils.equals(siteName, item.name))) {
                failedResult = true;
                break;
            }
        }
        if (!failedResult) return false;
        try {
            JsonObject object = Json.parse(previousConfig).getAsJsonObject();
            if (!object.has("sites") || !object.get("sites").isJsonArray()) return false;
            JsonArray sites = object.getAsJsonArray("sites");
            if (sites.size() <= 1) return false;
            int index = -1;
            for (int i = 0; i < sites.size(); i++) {
                JsonObject site = sites.get(i).getAsJsonObject();
                if (site.has("key") && siteKey.equals(site.get("key").getAsString())) {
                    index = i;
                    break;
                }
            }
            if (index < 0) return false;
            sites.remove(index);
            String nextConfig = object.toString();
            String previousConfigMd5 = TextUtils.isEmpty(manifest.configMd5) ? Util.md5(previousConfig) : manifest.configMd5;
            manifest.configMd5 = previousConfigMd5;
            String previousManifest = App.gson().toJson(manifest);
            manifest.configMd5 = "pending";
            if (!write(manifestFile(url), App.gson().toJson(manifest))) return false;
            if (!write(configFile(url), nextConfig)) {
                manifest.configMd5 = previousConfigMd5;
                write(manifestFile(url), previousManifest);
                return false;
            }
            if (persistExclusion) {
                if (manifest.excludedSiteKeys == null) manifest.excludedSiteKeys = new ArrayList<>();
                if (!manifest.excludedSiteKeys.contains(siteKey)) manifest.excludedSiteKeys.add(siteKey);
            }
            for (int i = manifest.sites.size() - 1; i >= 0; i--) {
                Manifest.Item item = manifest.sites.get(i);
                if (item != null && (siteKey.equals(item.key) || TextUtils.isEmpty(item.key) && TextUtils.equals(siteName, item.name))) manifest.sites.remove(i);
            }
            manifest.totalCount = manifest.sites.size();
            manifest.okCount = 0;
            for (Manifest.Item item : manifest.sites) if (item != null && item.ok) manifest.okCount++;
            manifest.configMd5 = Util.md5(nextConfig);
            if (!write(manifestFile(url), App.gson().toJson(manifest))) {
                write(configFile(url), previousConfig);
                write(manifestFile(url), previousManifest);
                invalidate(url);
                return false;
            }
            invalidate(url);
            return exists(url);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 配置加载成功后异步快照：保存明文配置 + 落地爬虫 jar + 重写 file:// 引用。
     * 以 jsonMd5 判重，内容未变化时跳过。
     */
    public static void snapshotAsync(Config config, String json) {
        if (config == null || TextUtils.isEmpty(config.getUrl()) || TextUtils.isEmpty(json)) return;
        String url = config.getUrl();
        // 监听契约：所有退出路径都必须回调一次，否则对话框的"生成"会永远停在 busy
        if (url.startsWith("file")) {
            notifySnapshotDone(url, false);
            return;
        }
        long generation = generation(url).get();
        String jsonMd5 = Util.md5(json);
        synchronized (WRITE_LOCK) {
            if (generation(url).get() != generation) return;
            Manifest old = info(url);
            // 内容没变但包不完整（jar 被清理/历史半成品）也要重写，否则永远带病运行。
            if (old != null && jsonMd5.equals(old.jsonMd5) && exists(url)) {
                notifySnapshotDone(url, true);
                return;
            }
        }
        Task.executeSerial(() -> {
            boolean ok;
            try {
                snapshot(config, json, jsonMd5, generation);
                ok = exists(url);
                if (!ok) Log.e("localpkg", "snapshot finished without a complete package");
            } catch (Throwable e) {
                String type = causeType(e);
                Log.e("localpkg", "snapshot failed [" + type + "]");
                com.github.catvod.crawler.SpiderDebug.log("localpkg", "snapshot failed [" + type + "]");
                ok = false;
            }
            notifySnapshotDone(url, ok);
        });
    }

    private static final Map<String, Boolean> refreshing = new ConcurrentHashMap<>();
    /** 强制刷新撞上已有刷新时，把回调挂起，等同一次刷新结束后一起通知，避免调用方永远等不到结果。 */
    private static final Map<String, List<RefreshCallback>> pendingRefresh = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastRefresh = new ConcurrentHashMap<>();
    private static final Map<String, Long> retryAfter = new ConcurrentHashMap<>();
    private static final Map<String, Long> staleCheckAt = new ConcurrentHashMap<>();
    private static final Set<String> staleChecking = new ConcurrentHashMap().newKeySet();
    /** exists() 结果短 TTL 缓存：exists 要全文 md5 config + 逐 jar 校验，弹窗一次渲染会查 5-6 次，
     *  测试进度每 tick 都重渲染，不缓存的话 TV 主线程会持续吃文件 IO。写路径一律主动失效。 */
    private static final Map<String, long[]> existsCache = new ConcurrentHashMap<>();

    private static void invalidate(String url) {
        if (url != null) existsCache.remove(url);
    }

    /** 快照完成通知：ok=快照已落地（含内容未变化跳过的情况）；false=生成失败。 */
    public interface SnapshotCallback {
        void onDone(boolean ok);
    }

    /** 刷新结果：success=线上拉取且快照校验通过；changed=快照被重写（内容有更新）。 */
    public interface RefreshCallback {
        void onFinished(boolean success, boolean changed);
    }

    private static volatile SnapshotCallback listener;
    private static volatile String listenerUrl;

    /** 对话框等场景监听一次快照完成；快照结束（完成/跳过/失败）后自动清除。 */
    public static void setSnapshotListener(String url, SnapshotCallback callback) {
        listenerUrl = callback == null ? null : url;
        listener = callback;
    }

    private static void notifySnapshotDone(String url, boolean ok) {
        if (!TextUtils.equals(listenerUrl, url)) return;
        SnapshotCallback callback = listener;
        listener = null;
        listenerUrl = null;
        if (callback != null) App.post(() -> callback.onDone(ok));
    }

    /**
     * 本地包模式的后台保鲜：活源的配置和 jar 会持续轮换，冻结的快照会过期导致播放地址失效。
     * 本地秒开之后在后台拉取在线最新配置，内容有变化才重写快照，并通过 onRefreshed 让调用方
     * 用新快照热重载一次；内容未变或离线拉取失败时静默结束。
     */
    public static void refreshAsync(Config config, Runnable onRefreshed) {
        refreshAsyncInternal(config, onRefreshed == null ? null : (success, changed) -> {
            if (success && changed) onRefreshed.run();
        }, false);
    }

    /**
     * 强制刷新本地包：跳过频率限制，用于用户手动触发的"更新包"操作。
     * 无论成败都会回调（success=false 表示线上拉取失败），调用方据此区分"更新失败/已是最新/已更新"。
     */
    public static void forceRefreshAsync(Config config, RefreshCallback onFinished) {
        refreshAsyncInternal(config, onFinished, true);
    }

    /**
     * 本地包是否过期（线上配置已更新）。以持久的 manifest.stale 为准，
     * 同时按 5 分钟节流异步比对线上 jsonMd5 并回写标记。
     */
    public static boolean isStale(String url) {
        if (TextUtils.isEmpty(url) || !exists(url)) return false;
        Manifest manifest = info(url);
        if (manifest == null || manifest.jsonMd5 == null || manifest.testTime == 0) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        Long last = staleCheckAt.get(url);
        if ((last == null || now - last >= 300_000) && staleChecking.add(url)) {
            staleCheckAt.put(url, now);
            checkStaleAsync(url, manifest.jsonMd5);
        }
        return manifest.stale;
    }

    /**
     * 异步检查本地包是否过期：线上 md5 与本地不同 → stale=true，相同 → 清标记。
     * 回写持有 WRITE_LOCK，与 recordTest/snapshot 等写路径互斥，避免 last-writer-wins 丢更新。
     */
    private static void checkStaleAsync(String url, String localJsonMd5) {
        Task.executeSerial(() -> {
            try {
                String json = com.fongmi.android.tv.api.Decoder.getJson(com.fongmi.android.tv.utils.UrlUtil.convert(url), "localpkg");
                if (TextUtils.isEmpty(json)) return;
                boolean stale = !Util.md5(json).equals(localJsonMd5);
                synchronized (WRITE_LOCK) {
                    if (!exists(url)) return;
                    Manifest manifest = info(url);
                    if (manifest == null || !TextUtils.equals(localJsonMd5, manifest.jsonMd5)) return;
                    if (manifest.stale != stale) {
                        manifest.stale = stale;
                        write(manifestFile(url), App.gson().toJson(manifest));
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                staleChecking.remove(url);
            }
        });
    }

    private static void refreshAsyncInternal(Config config, RefreshCallback onFinished, boolean force) {
        if (config == null || TextUtils.isEmpty(config.getUrl())) return;
        String url = config.getUrl();
        // file:// 配置没有"线上"可拉，强制路径直接按失败回调，避免调用方悬挂等待
        if (url.startsWith("file")) {
            if (force && onFinished != null) App.post(() -> onFinished.onFinished(false, false));
            return;
        }
        long generation = generation(url).get();
        long now = android.os.SystemClock.elapsedRealtime();
        Long retry = retryAfter.get(url);
        Long last = lastRefresh.get(url);
        if (!force) {
            if (retry != null && now < retry) return;
            if (last != null && now - last < 60_000) return;
        }
        if (refreshing.putIfAbsent(url, Boolean.TRUE) != null) {
            // 已有刷新在跑：强制刷新把回调排队，刷新结束时按同一次结果统一回调。
            if (force && onFinished != null) pendingRefresh.computeIfAbsent(url, key -> Collections.synchronizedList(new ArrayList<>())).add(onFinished);
            return;
        }
        Task.executeSerial(() -> {
            boolean changed = false;
            boolean success = false;
            try {
                String json = com.fongmi.android.tv.api.Decoder.getJson(com.fongmi.android.tv.utils.UrlUtil.convert(url), "localpkg");
                if (!TextUtils.isEmpty(json)) {
                    String jsonMd5 = Util.md5(json);
                    Manifest old = info(url);
                    changed = old == null || !jsonMd5.equals(old.jsonMd5) || !exists(url);
                    if (changed) snapshot(config, json, jsonMd5, generation);
                    success = !changed || exists(url);
                    // 内容一致 = 线上无更新，清掉可能误标的过期标记
                    if (!changed && old != null && old.stale) {
                        old.stale = false;
                        write(manifestFile(url), App.gson().toJson(old));
                    }
                }
            } catch (Throwable e) {
                Log.w("localpkg", "refresh failed [" + causeType(e) + "]");
                com.github.catvod.crawler.SpiderDebug.log("localpkg", "refresh failed [" + causeType(e) + "]");
            } finally {
                long finished = android.os.SystemClock.elapsedRealtime();
                if (success) {
                    lastRefresh.put(url, finished);
                    retryAfter.remove(url);
                } else {
                    retryAfter.put(url, finished + 10_000);
                }
                refreshing.remove(url);
            }
            if (onFinished == null) {
                finishPendingRefresh(url, success, changed);
                return;
            }
            boolean ok = success;
            boolean ch = changed;
            if (ok && ch) App.post(() -> onFinished.onFinished(true, true));
            else if (force) {
                // 强制路径无论成败（含内容未变/拉取失败）都回调，由调用方按 success/changed 分流收尾
                App.post(() -> onFinished.onFinished(ok, ch));
            }
            finishPendingRefresh(url, ok, ch);
        });
    }

    private static void finishPendingRefresh(String url, boolean success, boolean changed) {
        List<RefreshCallback> callbacks = pendingRefresh.remove(url);
        if (callbacks == null) return;
        synchronized (callbacks) {
            for (RefreshCallback callback : callbacks) App.post(() -> callback.onFinished(success, changed));
        }
    }

    private static void snapshot(Config config, String json, String jsonMd5, long expectedGeneration) throws Exception {
        if (!Json.isObj(json)) {
            snapshotText(config, json, jsonMd5, expectedGeneration);
            return;
        }
        JsonObject object = Json.parse(json).getAsJsonObject();
        // depot 型配置（urls 数组）实际生效的是子配置，子配置自己会快照，这里跳过壳。
        // 点播快照含 sites，独立直播配置含 lives；两者都可作为失效时的本地兜底。
        boolean hasSites = object.has("sites") && object.get("sites").isJsonArray();
        boolean hasLives = object.has("lives") && object.get("lives").isJsonArray();
        if (!hasSites && !hasLives) return;
        String url = config.getUrl();
        Manifest old = info(url);
        if (hasSites) applyExcludedSites(object, old);
        String key = Util.md5(url);
        File dir = dir(url);
        dir.mkdirs();
        if (object.has("spider") && object.get("spider").isJsonPrimitive())
            object.addProperty("spider", rewriteJar(url, object.get("spider").getAsString(), dir, key));
        if (hasSites) {
            for (JsonElement element : object.getAsJsonArray("sites")) {
                JsonObject site = element.getAsJsonObject();
                if (site.has("jar") && site.get("jar").isJsonPrimitive()) {
                    String jar = site.get("jar").getAsString();
                    if (!TextUtils.isEmpty(jar) && !jar.startsWith("assets")) site.addProperty("jar", rewriteJar(url, jar, dir, key));
                }
            }
        }
        if (hasLives) {
            for (JsonElement element : object.getAsJsonArray("lives")) {
                JsonObject live = element.getAsJsonObject();
                if (live.has("jar") && live.get("jar").isJsonPrimitive()) {
                    String jar = live.get("jar").getAsString();
                    if (!TextUtils.isEmpty(jar) && !jar.startsWith("assets")) live.addProperty("jar", rewriteJar(url, jar, dir, key));
                }
            }
        }
        synchronized (WRITE_LOCK) {
            if (generation(url).get() != expectedGeneration) throw new java.io.IOException("snapshot cancelled");
            Manifest manifest = info(url);
            if (manifest == null) {
                manifest = new Manifest();
                manifest.localModeSet = true;
            }
            String previousConfig = read(configFile(url));
            String previousManifest = Path.exists(manifestFile(url)) ? read(manifestFile(url)) : "";
            if (hasSites) applyExcludedSites(object, manifest);
            String configJson = object.toString();
            if (!TextUtils.isEmpty(manifest.jsonMd5) && !jsonMd5.equals(manifest.jsonMd5)) {
                manifest.testTime = 0;
                manifest.okCount = 0;
                manifest.totalCount = 0;
                if (manifest.sites == null) manifest.sites = new ArrayList<>();
                manifest.sites.clear();
            }
            manifest.url = url;
            manifest.name = config.getDesc();
            manifest.time = System.currentTimeMillis();
            manifest.stale = false;
            manifest.jsonMd5 = jsonMd5;
            manifest.contentType = "json";
            String configMd5 = Util.md5(configJson);
            manifest.configMd5 = "pending";
            if (!write(manifestFile(url), App.gson().toJson(manifest))) throw new java.io.IOException("local manifest prepare failed");
            if (!write(configFile(url), configJson)) {
                restoreSnapshot(url, previousConfig, previousManifest);
                throw new java.io.IOException("local config write failed");
            }
            manifest.configMd5 = configMd5;
            if (!write(manifestFile(url), App.gson().toJson(manifest))) {
                restoreSnapshot(url, previousConfig, previousManifest);
                throw new java.io.IOException("local manifest commit failed");
            }
            cleanupUnusedJars(url, object);
            invalidate(url);
        }
    }

    /** Keep text/M3U live lists too, so a failed upstream URL can fall back to the last parsed list. */
    private static void snapshotText(Config config, String content, String contentMd5, long expectedGeneration) throws Exception {
        String url = config.getUrl();
        synchronized (WRITE_LOCK) {
            if (generation(url).get() != expectedGeneration) throw new java.io.IOException("snapshot cancelled");
            Manifest manifest = info(url);
            if (manifest == null) {
                manifest = new Manifest();
                manifest.localModeSet = true;
            }
            String previousConfig = read(configFile(url));
            String previousManifest = Path.exists(manifestFile(url)) ? read(manifestFile(url)) : "";
            if (!TextUtils.isEmpty(manifest.jsonMd5) && !contentMd5.equals(manifest.jsonMd5)) {
                manifest.testTime = 0;
                manifest.okCount = 0;
                manifest.totalCount = 0;
                if (manifest.sites == null) manifest.sites = new ArrayList<>();
                manifest.sites.clear();
            }
            manifest.url = url;
            manifest.name = config.getDesc();
            manifest.time = System.currentTimeMillis();
            manifest.stale = false;
            manifest.jsonMd5 = contentMd5;
            manifest.contentType = "text";
            manifest.configMd5 = "pending";
            if (!write(manifestFile(url), App.gson().toJson(manifest))) throw new java.io.IOException("local manifest prepare failed");
            if (!write(configFile(url), content)) {
                restoreSnapshot(url, previousConfig, previousManifest);
                throw new java.io.IOException("local config write failed");
            }
            manifest.configMd5 = Util.md5(content);
            if (!write(manifestFile(url), App.gson().toJson(manifest))) {
                restoreSnapshot(url, previousConfig, previousManifest);
                throw new java.io.IOException("local manifest commit failed");
            }
            File[] jars = dir(url).listFiles((parent, name) -> name.endsWith(".jar"));
            if (jars != null) for (File jar : jars) jar.delete();
            invalidate(url);
        }
    }

    private static void restoreSnapshot(String url, String previousConfig, String previousManifest) {
        invalidate(url);
        if (!TextUtils.isEmpty(previousManifest) && !TextUtils.isEmpty(previousConfig)) {
            write(configFile(url), previousConfig);
            write(manifestFile(url), previousManifest);
        } else {
            Path.clear(dir(url));
        }
    }

    private static void applyExcludedSites(JsonObject object, Manifest manifest) {
        if (manifest == null || manifest.excludedSiteKeys == null || manifest.excludedSiteKeys.isEmpty()) return;
        JsonArray sites = object.getAsJsonArray("sites");
        if (sites == null || sites.isEmpty()) return;
        Set<String> excluded = new HashSet<>(manifest.excludedSiteKeys);
        JsonArray kept = new JsonArray();
        for (JsonElement element : sites) {
            JsonObject site = element.getAsJsonObject();
            String key = site.has("key") && site.get("key").isJsonPrimitive() ? site.get("key").getAsString() : "";
            if (!excluded.contains(key)) kept.add(element);
        }
        if (kept.isEmpty() && sites.size() > 0) throw new IllegalStateException("all package sources are excluded");
        object.add("sites", kept);
    }

    private static void cleanupUnusedJars(String url, JsonObject object) {
        Set<String> referenced = new HashSet<>();
        List<String> refs = new ArrayList<>();
        if (object.has("spider") && object.get("spider").isJsonPrimitive()) refs.add(object.get("spider").getAsString());
        if (object.has("sites") && object.get("sites").isJsonArray()) {
            for (JsonElement element : object.getAsJsonArray("sites")) {
                JsonObject site = element.getAsJsonObject();
                if (site.has("jar") && site.get("jar").isJsonPrimitive()) refs.add(site.get("jar").getAsString());
            }
        }
        if (object.has("lives") && object.get("lives").isJsonArray()) {
            for (JsonElement element : object.getAsJsonArray("lives")) {
                JsonObject live = element.getAsJsonObject();
                if (live.has("jar") && live.get("jar").isJsonPrimitive()) refs.add(live.get("jar").getAsString());
            }
        }
        File packageDir = dir(url);
        for (String ref : refs) {
            if (!ref.startsWith("file://")) continue;
            String path = ref.substring("file://".length()).split(";", 2)[0];
            File jar = new File(Path.root(), path);
            if (packageDir.equals(jar.getParentFile())) referenced.add(jar.getName());
        }
        File[] files = packageDir.listFiles((parent, name) -> name.endsWith(".jar"));
        if (files != null) for (File file : files) if (!referenced.contains(file.getName())) file.delete();
    }

    /** 把 jar 落地到本地包目录，返回 file:// 引用（带 md5，Path.local/JarLoader 原生支持）。 */
    private static String rewriteJar(String base, String jar, File dir, String key) throws Exception {
        String[] parts = splitHash(jar);
        String url = parts[0];
        if (url.startsWith("assets") || url.startsWith("file")) return jar;
        String resolved = UrlUtil.resolve(base, url);
        String name = Util.md5(resolved) + ".jar";
        File target = new File(dir, name);
        // 之前中断的下载会留下 0 字节/半个 zip，绝不能当成品复用，删掉重来。
        if (Path.exists(target) && !validJar(target)) target.delete();
        if (!Path.exists(target)) {
            File cached = Path.jar(resolved);
            if (Path.exists(cached) && validJar(cached)) {
                copy(cached, target);
            } else {
                try {
                    Download.create(resolved, target).get();
                } catch (Exception e) {
                    Log.e("localpkg", "jar transfer failed [" + causeType(e) + "]");
                    throw e;
                }
            }
        }
        if (!Path.exists(target) || !validJar(target)) {
            Log.e("localpkg", "jar missing or invalid after transfer");
            throw new Exception("jar download failed");
        }
        return "file://" + DIR + "/" + key + "/" + name + ";md5;" + Util.md5(target);
    }

    private static String causeType(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause.getClass().getSimpleName();
    }

    /** jar/dex 容器本质是 zip：非空且以 PK 魔数开头才算有效，挡住中断下载留下的残片。 */
    private static boolean validJar(File file) {
        if (file == null || !file.isFile() || file.length() <= 4) return false;
        try (ZipFile zip = new ZipFile(file)) {
            return zip.entries().hasMoreElements();
        } catch (Exception e) {
            return false;
        }
    }

    private static String[] splitHash(String jar) {
        String[] sha = jar.split(";sha256;", 2);
        if (sha.length > 1) return new String[]{sha[0], "sha256", sha[1].trim()};
        String[] md5 = jar.split(";md5;", 2);
        if (md5.length > 1) return new String[]{md5[0], "md5", md5[1].trim()};
        return new String[]{jar, "", ""};
    }

    private static String read(File file) {
        try (InputStream is = new FileInputStream(file)) {
            byte[] bytes = new byte[(int) file.length()];
            int count = 0;
            while (count < bytes.length) {
                int read = is.read(bytes, count, bytes.length - count);
                if (read < 0) break;
                count += read;
            }
            return new String(bytes, 0, count, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean write(File file, String content) {
        File parent = file.getParentFile();
        File temp = new File(parent, file.getName() + ".tmp-" + Thread.currentThread().getId());
        try {
            if (!parent.isDirectory() && !parent.mkdirs()) return false;
            try (FileOutputStream fos = new FileOutputStream(temp)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!temp.renameTo(file)) throw new java.io.IOException("atomic rename failed");
            return true;
        } catch (Exception e) {
            temp.delete();
            com.github.catvod.crawler.SpiderDebug.log("localpkg", "write failed: " + e.getMessage());
            return false;
        }
    }

    private static void copy(File source, File target) throws Exception {
        try (InputStream is = new FileInputStream(source); FileOutputStream fos = new FileOutputStream(target)) {
            byte[] bytes = new byte[16384];
            int count;
            while ((count = is.read(bytes)) != -1) fos.write(bytes, 0, count);
        }
    }

    /** 设备上是否存在可当点播用的完整本地包（主线程可调用；结果缓存 2 秒）。 */
    public static boolean hasAnyPackage() {
        for (Manifest item : list()) {
            if (item == null || TextUtils.isEmpty(item.url)) continue;
            // 只认完整包：半成品（缺 jar、config 与 manifest 不匹配）不能挡住启动重试。
            if (hasSites(item.url)) return true;
        }
        return false;
    }

    /** 本地包是否是点播配置（含至少一个 sites），避免把纯直播包或空站配置当点播兜底。 */
    public static boolean hasSites(String url) {
        if (!exists(url)) return false;
        try {
            JsonObject object = Json.parse(read(configFile(url))).getAsJsonObject();
            return object.has("sites") && object.get("sites").isJsonArray() && object.getAsJsonArray("sites").size() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static List<Manifest> list() {
        File root = new File(Path.root(), DIR);
        File[] dirs = root.listFiles(File::isDirectory);
        List<Manifest> items = new ArrayList<>();
        if (dirs == null) return items;
        for (File dir : dirs) {
            File file = new File(dir, "manifest.json");
            if (!Path.exists(file)) continue;
            try {
                Manifest item = parseManifest(read(file), "");
                if (item != null && !TextUtils.isEmpty(item.url)) items.add(item);
            } catch (Exception ignored) {
            }
        }
        return items;
    }

    private static Manifest parseManifest(String json, String url) {
        JsonObject object = Json.parse(json).getAsJsonObject();
        Manifest manifest;
        if (object.has("sites")) {
            manifest = App.gson().fromJson(object, Manifest.class);
            manifest.sites = parseItems(object.getAsJsonArray("sites"), false);
        } else {
            // Earlier release builds serialized obfuscated field names; decode that shape once
            // so existing on-device packages survive the stable-name format migration.
            manifest = new Manifest();
            manifest.time = longValue(object, "a");
            manifest.testTime = longValue(object, "b");
            manifest.jsonMd5 = stringValue(object, "c");
            manifest.okCount = intValue(object, "d");
            manifest.totalCount = intValue(object, "e");
            manifest.sites = parseItems(object.has("f") ? object.getAsJsonArray("f") : null, true);
            if (object.has("g") && object.get("g").isJsonArray())
                manifest.excludedSiteKeys = App.gson().fromJson(object.get("g"), new TypeToken<List<String>>() {}.getType());
        }
        if (TextUtils.isEmpty(manifest.url)) manifest.url = url;
        return manifest;
    }

    private static List<Manifest.Item> parseItems(JsonArray array, boolean legacy) {
        List<Manifest.Item> items = new ArrayList<>();
        if (array == null) return items;
        for (JsonElement element : array) {
            if (!element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            Manifest.Item item = new Manifest.Item();
            if (!legacy) {
                item.key = stringValue(object, "key");
                item.name = stringValue(object, "name");
                item.ok = booleanValue(object, "ok");
                item.cost = longValue(object, "cost");
                item.error = stringValue(object, "error");
            } else if (object.has("c") && object.get("c").isJsonPrimitive() && object.get("c").getAsJsonPrimitive().isBoolean()) {
                item.key = stringValue(object, "a");
                item.name = stringValue(object, "b");
                item.ok = booleanValue(object, "c");
                item.cost = longValue(object, "d");
                item.error = stringValue(object, "e");
            } else {
                item.name = stringValue(object, "a");
                item.ok = booleanValue(object, "b");
                item.cost = longValue(object, "c");
                item.error = stringValue(object, "d");
            }
            items.add(item);
        }
        return items;
    }

    private static String stringValue(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static long longValue(JsonObject object, String key) {
        try {
            return object.has(key) ? object.get(key).getAsLong() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int intValue(JsonObject object, String key) {
        try {
            return object.has(key) ? object.get(key).getAsInt() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean booleanValue(JsonObject object, String key) {
        try {
            return object.has(key) && object.get(key).getAsBoolean();
        } catch (Exception e) {
            return false;
        }
    }

    /** 设置行摘要：只显示生成状态和当前播放源模式，探测计数显示在“测试有效源”行。 */
    public static String summary(String url, android.content.Context context) {
        android.content.res.Resources res = context.getResources();
        // manifest 在但包不完整（jar 缺失/半成品）同样按未生成显示，与实际可用性一致。
        Manifest manifest = exists(url) ? info(url) : null;
        if (manifest == null) return res.getString(R.string.local_pkg_none);
        String mode = res.getString(isLocalMode(url) ? R.string.local_pkg_mode_local : R.string.local_pkg_mode_online);
        return res.getString(R.string.local_pkg_generated_short, mode);
    }

    public static int[] testCounts(String url) {
        Manifest manifest = info(url);
        return manifest == null ? new int[2] : new int[]{manifest.okCount, manifest.totalCount};
    }
}
