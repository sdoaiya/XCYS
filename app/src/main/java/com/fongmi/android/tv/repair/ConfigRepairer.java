package com.fongmi.android.tv.repair;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.Decoder;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Json;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 检测 E接口 里的候选配置是否可用。
 *
 * <p>适配性判定分两层：先按应用自身的解码器解析（支持明文 / base64 / 十六进制 AES 配置），
 * 要求含 {@code sites}；再挑一个"不依赖 jar"的站点真实打一次 homeContent。jar 类站点
 * 需要执行第三方代码，未切换前不加载，只按解析结果算"可解析"。</p>
 */
public final class ConfigRepairer {

    private static final String TAG = "repair";
    private static final long PROBE_TIMEOUT_MS = 15_000L;
    private static final long AUTO_CHECK_GAP_MS = 10 * 60 * 1000L;
    private static final ExecutorService PROBE = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "repair-probe");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile long lastAutoCheck;

    private ConfigRepairer() {
    }

    public static final class TestResult {

        public final EasyInterfaceSource.Entry entry;
        public final boolean ok;
        public final int sites;
        public final boolean probed;
        public final boolean probeOk;
        public final long cost;
        public final String error;

        TestResult(EasyInterfaceSource.Entry entry, boolean ok, int sites, boolean probed, boolean probeOk, long cost, String error) {
            this.entry = entry;
            this.ok = ok;
            this.sites = sites;
            this.probed = probed;
            this.probeOk = probeOk;
            this.cost = cost;
            this.error = error;
        }
    }

    public static TestResult test(EasyInterfaceSource.Entry entry) {
        long start = System.currentTimeMillis();
        try {
            String json = Decoder.getJson(entry.getUrl(), TAG);
            JsonElement parsed = Json.parse(json);
            if (!parsed.isJsonObject()) return fail(entry, start, "不是点播配置");
            JsonObject object = parsed.getAsJsonObject();
            JsonArray sites = object.getAsJsonArray("sites");
            int count = sites == null ? 0 : sites.size();
            if (count == 0) return fail(entry, start, "未提供站点");
            Site probe = probeTarget(sites);
            if (probe == null) return new TestResult(entry, true, count, false, false, System.currentTimeMillis() - start, "");
            boolean ok = probe(probe);
            return new TestResult(entry, true, count, true, ok, System.currentTimeMillis() - start, ok ? "" : "首站探测失败");
        } catch (Exception e) {
            return fail(entry, start, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    /** 只挑不依赖 jar、api 是普通网址的站点，避免在用户选择前执行第三方代码。 */
    private static Site probeTarget(JsonArray sites) {
        for (JsonElement element : sites) {
            if (!element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            if (!Json.safeString(object, "jar").isEmpty()) continue;
            Site site = Site.objectFrom(element, "");
            if (site.getApi().startsWith("http") && site.getJar().isEmpty()) return site;
        }
        return null;
    }

    private static boolean probe(Site site) {
        Future<Result> future = PROBE.submit(() -> SiteApi.homeContent(site));
        try {
            Result result = future.get(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            return result != null && (!result.getTypes().isEmpty() || !result.getList().isEmpty());
        } catch (Exception e) {
            future.cancel(true);
            return false;
        }
    }

    private static TestResult fail(EasyInterfaceSource.Entry entry, long start, String error) {
        return new TestResult(entry, false, 0, false, false, System.currentTimeMillis() - start, error == null ? "" : error);
    }

    /**
     * 在线源加载失败后的自动兜底：后台扫一遍 E接口。若此时仍没有任何可用站点
     * （冷启动彻底失败、也没有本地包/上次配置可回退），直接把检测通过的接口切过去，
     * 避免用户停在空白首页；若已有兜底源则不打断。限流 10 分钟，避免反复打源站。
     */
    public static void autoCheck(String failedUrl) {
        long now = System.currentTimeMillis();
        if (now - lastAutoCheck < AUTO_CHECK_GAP_MS) return;
        lastAutoCheck = now;
        // 冷启动时网络（尤其 DoH）可能还没就绪，第一次抓清单/探测容易全失败；
        // 稍等片刻再扫，失败后隔一段时间重试，最多 3 轮。
        Task.schedule(() -> Task.execute(() -> scan(failedUrl, 0)), 4, TimeUnit.SECONDS);
    }

    private static void scan(String failedUrl, int attempt) {
        if (!VodConfig.get().getSites().isEmpty()) return;
        List<EasyInterfaceSource.Entry> entries = EasyInterfaceSource.list();
        int checked = 0;
        for (EasyInterfaceSource.Entry entry : entries) {
            if (entry.getUrl().equals(failedUrl)) continue;
            if (++checked > 6) break;
            TestResult result = test(entry);
            if (result.ok && (!result.probed || result.probeOk)) {
                SpiderDebug.log(TAG, "auto repair candidate %s -> %s", entry.getName(), entry.getUrl());
                App.post(() -> apply(failedUrl, entry));
                return;
            }
        }
        if (attempt < 2) {
            Task.schedule(() -> Task.execute(() -> scan(failedUrl, attempt + 1)), 12, TimeUnit.SECONDS);
        } else {
            App.post(() -> {
                if (VodConfig.get().getSites().isEmpty()) Notify.show(R.string.repair_auto_none);
            });
        }
    }

    private static void apply(String failedUrl, EasyInterfaceSource.Entry entry) {
        // 期间用户已换源或兜底源已恢复：不要覆盖用户的选择。
        if (!failedUrl.equals(VodConfig.get().getConfig().getUrl())) return;
        if (!VodConfig.get().getSites().isEmpty()) return;
        // 不在切换前落库：加载成功时 BaseConfig 会自行 update()，失败则保持原配置。
        Config config = Config.create(0).url(entry.getUrl()).name(entry.getName());
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                Notify.show(ResUtil.getString(R.string.repair_auto_switched, entry.getName()));
            }
        });
    }
}