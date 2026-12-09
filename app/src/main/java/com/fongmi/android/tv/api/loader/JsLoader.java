package com.fongmi.android.tv.api.loader;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.quickjs.crawler.Loader;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.SpiderNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class JsLoader {

    private final ConcurrentHashMap<String, Spider> spiders;
    private final Loader loader;
    private volatile long generation;
    private volatile String recent;

    public JsLoader() {
        spiders = new ConcurrentHashMap<>();
        loader = new Loader();
    }

    public void clear() {
        // 注册表同步清空、立即生效；destroy 基于快照异步执行（quickjs destroy 有限时等待，可能阻塞数秒）。
        generation++;
        List<Spider> stale = new ArrayList<>(spiders.values());
        Module.get().clear();
        spiders.clear();
        recent = null;
        Task.execute(() -> {
            for (Spider spider : stale) {
                try {
                    spider.destroy();
                } catch (Throwable e) {
                    SpiderDebug.log(e);
                }
            }
        });
    }

    public void setRecent(String recent) {
        this.recent = recent;
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        Spider cached = spiders.get(key);
        if (cached != null) return cached;
        long gen = generation;
        Spider spider;
        try {
            spider = loader.spider(api, BaseLoader.get().dex(jar));
            spider.siteKey = key;
            spider.init(App.get(), ext);
        } catch (Throwable e) {
            // 失败不缓存：瞬时失败可重试，缓存 SpiderNull 会让站点整会话报废。
            SpiderDebug.log(e);
            return new SpiderNull();
        }
        if (gen != generation) return spider;
        spiders.putIfAbsent(key, spider);
        return spider;
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        if (recent == null) return null;
        Spider spider = spiders.get(recent);
        return spider != null ? spider.proxy(params) : null;
    }
}
