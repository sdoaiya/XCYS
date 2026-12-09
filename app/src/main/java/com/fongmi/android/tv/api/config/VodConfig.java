package com.fongmi.android.tv.api.config;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.CspWarmup;
import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.loader.BaseLoader;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Parse;
import com.fongmi.android.tv.bean.Rule;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.repair.ConfigRepairer;
import com.fongmi.android.tv.setting.CustomCspSetting;
import com.fongmi.android.tv.utils.LocalPackageManager;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.web.ext.WebHomeExtensionRegistry;
import com.github.catvod.bean.Doh;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

public class VodConfig extends BaseConfig {

    private static final String TAG = VodConfig.class.getSimpleName();

    private Site home;
    private String wall;
    private Parse parse;
    private List<Doh> doh;
    private List<Rule> rules;
    private List<Site> sites;
    private List<String> ads;
    private List<String> flags;
    private List<String> allowedOrigins;
    private List<Parse> parses;

    public static VodConfig get() {
        return Loader.INSTANCE;
    }

    public static int getCid() {
        return get().getConfig().getId();
    }

    public static String getUrl() {
        return get().getConfig().getUrl();
    }

    public static String getDesc() {
        return get().getConfig().getDesc();
    }

    public static int getHomeIndex() {
        return get().getSites().indexOf(get().getHome());
    }

    public static boolean hasParse() {
        return !get().getParses().isEmpty();
    }

    public static void load(Config config, Callback callback) {
        get().clear().config(config).load(callback);
    }

    public void setForceLocal(boolean value) {
        this.forceLocal = value;
    }

    public VodConfig init() {
        return config(Config.vod());
    }

    public VodConfig config(Config config) {
        this.config = config;
        return this;
    }

    public VodConfig clear() {
        ads = null;
        doh = null;
        home = null;
        wall = null;
        parse = null;
        sites = null;
        flags = null;
        rules = null;
        parses = null;
        allowedOrigins = null;
        WebHomeExtensionRegistry.get().setGlobalSources(null, "");
        BaseLoader.get().clear();
        RuleConfig.get().invalidate();
        return this;
    }

    @Override
    protected String getTag() {
        return TAG;
    }

    @Override
    protected Config defaultConfig() {
        return Config.vod();
    }

    @Override
    protected void postEvent() {
        super.postEvent();
        ConfigEvent.vod();
    }

    @Override
    protected void load(Config config) throws Throwable {
        String json = null;
        boolean local = false;
        if (forceLocal || LocalPackageManager.isLocalMode(config.getUrl())) {
            json = LocalPackageManager.readConfig(config.getUrl());
            local = !TextUtils.isEmpty(json);
        }
        forceLocal = false;
        if (local) {
            try {
                applyJson(config, json, true);
                localRead = true;
                return;
            } catch (Throwable e) {
                // 本地快照内容根本不是 JSON（例如把 401/HTML 页面当成配置存了下来）才清理；
                // 合法的本地包即使线上失效也不能删，用户还要靠它继续播放。
                SpiderDebug.log(TAG, e);
                if (!Json.isObj(json)) LocalPackageManager.delete(config.getUrl());
                localBrokenUrls.add(config.getUrl());
                localRead = false;
            }
        }
        json = Decoder.getJson(UrlUtil.convert(config.getUrl()), TAG);
        localRead = false;
        applyJson(config, json, false);
    }

    private void applyJson(Config config, String json, boolean local) throws Throwable {
        JsonObject object = Json.parse(json).getAsJsonObject();
        checkJson(config, object);
        if (!local && object.has("sites")) LocalPackageManager.snapshotAsync(config, json);
        // 本地包模式下后台保鲜：活源的配置/jar 会轮换，冻结的旧快照会让播放地址失效；
        // 秒开之后拉在线最新，有变化就重写快照并用新快照热重载一次。
        if (local && object.has("sites")) LocalPackageManager.refreshAsync(config, () -> {
            Notify.show(R.string.local_pkg_refreshed);
            load(config, new Callback());
        });
    }

    @Override
    protected boolean isLoaded() {
        return !getSites().isEmpty();
    }

    /**
     * Blocks the calling (worker) thread until the config finishes loading, for callers that
     * raced a cold start (first launch downloads config + spider jar, which takes seconds).
     * Returns false if still not loaded when the timeout elapses.
     */
    public boolean awaitLoaded(long timeoutMs) {
        long deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs;
        while (!isLoaded() && android.os.SystemClock.elapsedRealtime() < deadline) {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return isLoaded();
    }

    private Config lastGood;
    private boolean localRead;
    private boolean forceLocal;
    /** 本次进程里解析失败的本地包 URL：避免兜底时在几份坏包之间来回重试。 */
    private final Set<String> localBrokenUrls = ConcurrentHashMap.newKeySet();

    @Override
    protected void beforeLoad() {
        CspWarmup.reset();
    }

    @Override
    protected void onLoadSuccess() {
        localBrokenUrls.clear();
        lastGood = config;
        CspWarmup.schedule("vod-config-loaded");
    }

    /** 设备上最近生成、且校验完整的本地包（排除刚失败的 URL，避免反复加载同一份）。 */
    private LocalPackageManager.Manifest newestLocalPackage(String excludeUrl) {
        return LocalPackageManager.list().stream()
                .filter(item -> item != null && !TextUtils.isEmpty(item.url) && !item.url.equals(excludeUrl))
                .filter(item -> !localBrokenUrls.contains(item.url))
                .filter(item -> LocalPackageManager.hasSites(item.url))
                .max(Comparator.comparingLong(item -> item.time))
                .orElse(null);
    }

    @Override
    protected void onLoadFailed(Config failed) {
        // 在线源失败且存在本地包时，先尝试本地包兜底（localRead 防循环）。
        if (!localRead && !localBrokenUrls.contains(failed.getUrl()) && LocalPackageManager.exists(failed.getUrl())) {
            App.post(() -> {
                setForceLocal(true);
                load(failed, new Callback());
                Notify.show(R.string.local_pkg_fallback);
            });
            return;
        }
        // 当前源没有本地包，但设备上还有别的本地包（换过源/内置源后 URL 变了）：
        // 用户的要求是"在线源失效后本地包仍能用"，这里退回最近生成的本地包。
        LocalPackageManager.Manifest fallback = !localRead ? newestLocalPackage(failed.getUrl()) : null;
        if (fallback != null) {
            Config config = Config.create(0).url(fallback.url).name(TextUtils.isEmpty(fallback.name) ? fallback.url : fallback.name);
            App.post(() -> {
                setForceLocal(true);
                load(config, new Callback());
                Notify.show(R.string.local_pkg_fallback);
            });
            return;
        }
        // 在线源失效：后台去 E接口 找可用替代接口，找到后提示用户到源体检切换（10 分钟限流）。
        if (!localRead) ConfigRepairer.autoCheck(failed.getUrl());
        // load() clears in-memory sites before the async fetch; if the fetch fails the home page
        // would stay empty. Fall back to the last configuration that loaded successfully.
        Config previous = lastGood;
        if (previous == null || TextUtils.isEmpty(previous.getUrl()) || previous.getUrl().equals(failed.getUrl())) return;
        App.post(() -> load(previous, new Callback()));
    }

    private void checkJson(Config config, JsonObject object) throws Throwable {
        if (object.has("msg")) {
            throw new Exception(object.get("msg").getAsString());
        } else if (object.has("urls")) {
            parseDepot(config, object, VOD);
        } else {
            parseConfig(config, object);
        }
    }

    private void parseConfig(Config config, JsonObject object) throws Exception {
        initList(object);
        initLive(config, object);
        initWall(config, object);
        initSite(config, object);
        initParse(config, object);
        WebHomeExtensionRegistry.get().setGlobalSources(object.get("webHomeExtensions"), config.getUrl());
        config.setLogo(Json.safeString(object, "logo"));
        config.setNotice(Json.safeString(object, "notice"));
        config.setDanmaku(Json.safeString(object, "danmaku"));
    }

    @Override
    protected void initList(JsonObject object) {
        super.initList(object);
        setDoh(Doh.arrayFrom(fetchArray(object, "doh")));
        setFlags(Json.safeListString(object, "flags"));
        setAllowedOrigins(Json.safeListString(object, "allowedOrigins"));
    }

    private void initLive(Config config, JsonObject object) {
        if (Json.isEmpty(object, "lives")) return;
        Config temp = Config.find(config, LIVE).save();
        boolean sync = LiveConfig.get().needSync(config.getUrl());
        if (sync) LiveConfig.get().config(temp.update()).parse(object);
    }

    private void initWall(Config config, JsonObject object) {
        if (Json.isEmpty(object, "wallpaper")) return;
        this.wall = Json.safeString(object, "wallpaper");
        Config temp = Config.find(wall, config.getName(), WALL).save();
        boolean sync = WallConfig.get().needSync(wall);
        if (sync) WallConfig.get().config(temp.update());
    }

    private void initSite(Config config, JsonObject object) throws Exception {
        String spider = UrlUtil.resolve(config.getUrl(), Json.safeString(object, "spider"));
        BaseLoader.get().parseJar(spider, true);
        setSites(Json.safeListElement(object, "sites").stream().map(e -> Site.objectFrom(e, spider)).distinct().collect(Collectors.toCollection(ArrayList::new)));
        for (Site site : getSites()) {
            String jar = site.getJar();
            if (!TextUtils.isEmpty(jar) && !jar.startsWith("assets://")) site.setJar(UrlUtil.resolve(config.getUrl(), jar));
        }
        Map<String, Site> items = Site.findAll().stream().collect(Collectors.toMap(Site::getKey, Function.identity()));
        getSites().forEach(site -> site.sync(items.get(site.getKey())));
        CustomCspSetting.Result custom = CustomCspSetting.inject(getSites());
        if (getSites().isEmpty()) throw new Exception("点播配置未提供任何站点");
        Site home = !custom.home().isEmpty() ? custom.home() : getSites().stream().filter(item -> item.getKey().equals(config.getHome())).findFirst().orElse(getSites().isEmpty() ? new Site() : getSites().get(0));
        setHome(config, home, false);
    }

    private void initParse(Config config, JsonObject object) {
        setParses(Json.safeListElement(object, "parses").stream().map(Parse::objectFrom).distinct().collect(Collectors.toCollection(ArrayList::new)));
        setParse(config, getParses().isEmpty() ? new Parse() : getParses().stream().filter(item -> item.getName().equals(config.getParse())).findFirst().orElse(getParses().get(0)), false);
    }

    public List<Site> getSites() {
        return sites == null ? Collections.emptyList() : sites;
    }

    private void setSites(List<Site> sites) {
        this.sites = sites;
    }

    public List<Parse> getParses() {
        return parses == null ? Collections.emptyList() : parses;
    }

    private void setParses(List<Parse> parses) {
        if (!parses.isEmpty()) parses.add(0, Parse.god());
        this.parses = parses;
    }

    public List<Doh> getDoh() {
        List<Doh> items = Doh.get(App.get());
        if (doh == null) return items;
        items.removeAll(doh);
        items.addAll(doh);
        return items;
    }

    private void setDoh(List<Doh> doh) {
        this.doh = doh;
    }

    public List<Rule> getRules() {
        return rules == null ? Collections.emptyList() : rules;
    }

    @Override
    protected void setRules(List<Rule> rules) {
        this.rules = rules;
        RuleConfig.get().invalidate();
    }

    public List<Parse> getParses(int type) {
        return getParses().stream().filter(item -> item.getType() == type).toList();
    }

    public List<Parse> getParses(int type, String flag) {
        List<Parse> items = getParses(type);
        List<Parse> filter = items.stream().filter(item -> item.getExt().getFlag().contains(flag)).toList();
        return filter.isEmpty() ? items : filter;
    }

    public List<String> getFlags() {
        return flags == null ? Collections.emptyList() : flags;
    }

    private void setFlags(List<String> flags) {
        this.flags = flags;
    }

    public List<String> getAds() {
        return ads == null ? Collections.emptyList() : ads;
    }

    @Override
    protected void setAds(List<String> ads) {
        this.ads = ads;
        RuleConfig.get().invalidate();
    }

    public List<String> getAllowedOrigins() {
        return allowedOrigins == null ? Collections.emptyList() : allowedOrigins;
    }

    private void setAllowedOrigins(List<String> allowedOrigins) {
        this.allowedOrigins = allowedOrigins;
    }

    public Parse getParse() {
        return parse == null ? new Parse() : parse;
    }

    public void setParse(Parse parse) {
        setParse(getConfig(), parse, true);
    }

    public Site getHome() {
        return home == null ? new Site() : home;
    }

    public void setHome(Site site) {
        setHome(getConfig(), site, true);
        RefreshEvent.home();
    }

    public String getWall() {
        return TextUtils.isEmpty(wall) ? "" : wall;
    }

    public Parse getParse(String name) {
        return getParses().stream().filter(item -> item.getName().equals(name)).findFirst().orElse(new Parse());
    }

    public Site getSite(String key) {
        return getSites().stream().filter(item -> item.getKey().equals(key)).findFirst().orElse(new Site());
    }

    private void setParse(Config config, Parse parse, boolean save) {
        this.parse = parse;
        this.parse.setSelected(true);
        config.setParse(parse.getName());
        getParses().forEach(item -> item.setSelected(parse));
        if (save) config.save();
    }

    private void setHome(Config config, Site site, boolean save) {
        home = site;
        home.setSelected(true);
        config.setHome(home.getKey());
        if (save) config.save();
        getSites().forEach(item -> item.setSelected(home));
    }

    private static class Loader {
        static volatile VodConfig INSTANCE = new VodConfig();
    }
}
