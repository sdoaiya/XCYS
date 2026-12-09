package com.fongmi.android.tv.api.loader;

import android.content.Context;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.Download;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.utils.UrlUtil;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.utils.Path;
import com.github.catvod.utils.Util;

import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dalvik.system.DexClassLoader;

public class JarLoader {

    private final ConcurrentHashMap<String, DexClassLoader> loaders;
    private final ConcurrentHashMap<String, Method> methods;
    private final ConcurrentHashMap<String, Spider> spiders;
    private final ConcurrentHashMap<String, Object> locks;
    // clear 与 load/getSpider 并发时的代数计数：构建期间发生过 clear 的产物不落缓存。
    private volatile long generation;
    private volatile String recent;

    public JarLoader() {
        loaders = new ConcurrentHashMap<>();
        methods = new ConcurrentHashMap<>();
        spiders = new ConcurrentHashMap<>();
        locks = new ConcurrentHashMap<>();
    }

    public void clear() {
        // 注册表同步清空、立即生效；destroy 与 dexopt 清理基于快照异步执行。
        // 之前的整体异步清理是 fire-and-forget：换源时迟到的 clear-lambda 会销毁刚装好的新 loader、
        // 删掉新 loader 正在映射的 odex，导致热重载永久失效。
        generation++;
        List<Spider> stale = new ArrayList<>(spiders.values());
        loaders.clear();
        methods.clear();
        spiders.clear();
        recent = null;
        // per-key 锁不随 clear 失效：清空 locks 会让并发的 load() 拿到新锁对象，同 key 双加载。
        Task.execute(() -> {
            for (Spider spider : stale) {
                try {
                    spider.destroy();
                } catch (Throwable e) {
                    SpiderDebug.log(e);
                }
            }
            try {
                File optRoot = new File(App.get().getCodeCacheDir(), "dexopt");
                File[] children = optRoot.exists() ? optRoot.listFiles() : null;
                if (children == null) return;
                for (File child : children) {
                    // 新配置可能已重建同名 key 的 loader：正在使用的 odex 不能删。
                    if (loaders.containsKey(child.getName())) continue;
                    Path.clear(child);
                }
            } catch (Throwable e) {
                SpiderDebug.log(e);
            }
        });
    }

    public void setRecent(String recent) {
        this.recent = recent;
    }

    private void load(String key, File file) {
        if (Thread.interrupted()) return;
        if (!Path.exists(file) || !file.setReadOnly()) return;
        File optDir = new File(App.get().getCodeCacheDir(), "dexopt" + File.separator + key);
        if (!optDir.exists()) optDir.mkdirs();
        boolean containsProtobuf = containsProtobuf(file);
        DexClassLoader loader = new CspDexClassLoader(file.getAbsolutePath(), optDir.getAbsolutePath(), null, App.get().getClassLoader(), containsProtobuf);
        invokeInit(loader);
        invokeProxy(key, loader);
        loaders.put(key, loader);
    }

    static boolean containsProtobuf(File file) {
        if (file == null || !file.isFile()) return false;
        try (ZipFile zip = new ZipFile(file)) {
            for (java.util.Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
                String name = entries.nextElement().getName();
                if (name != null && name.startsWith("com/google/protobuf/") && name.endsWith(".class")) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private void invokeInit(DexClassLoader loader) {
        try {
            SpiderJarCompatibility.call(() -> {
                Class<?> clz = loader.loadClass("com.github.catvod.spider.Init");
                Method method = clz.getMethod("init", Context.class);
                method.invoke(null, App.get());
                return null;
            });
        } catch (Throwable e) {
            SpiderDebug.log(e);
        }
    }

    private void invokeProxy(String key, DexClassLoader loader) {
        try {
            Class<?> clz = loader.loadClass("com.github.catvod.spider.Proxy");
            Method method = clz.getMethod("proxy", Map.class);
            methods.put(key, method);
        } catch (Throwable e) {
            SpiderDebug.log(e);
        }
    }

    public void parseJar(String key, String jar) {
        if (loaders.containsKey(key)) return;
        boolean asset = jar.startsWith("assets");
        if (asset) jar = UrlUtil.convert(jar);
        Object lock = locks.computeIfAbsent(key, k -> new Object());
        synchronized (lock) {
            if (loaders.containsKey(key)) return;
            String[] texts = splitHash(jar);
            jar = texts[0];
            String hashType = texts[1];
            String hash = texts[2];
            if (asset) {
                File file = Download.create(jar, Path.jar(jar)).get();
                if (Path.exists(file) && (hash.isEmpty() || verify(file, hashType, hash))) load(key, file);
            } else if (jar.startsWith("https") || jar.startsWith("http://")) {
                File file = Download.create(jar, Path.jar(jar)).get();
                if (!Path.exists(file)) {
                    SpiderDebug.log("jar", "remote jar missing key=%s url=%s", key, jar);
                    return;
                }
                // The ecosystem treats ";md5;/;sha256;" as a cache key and published hashes drift;
                // upstream loads on mismatch, rejecting here breaks third-party configs.
                if (!hash.isEmpty() && !verify(file, hashType, hash))
                    SpiderDebug.log("jar", "hash mismatch (loaded anyway) key=%s url=%s type=%s", key, jar, hashType);
                load(key, file);
            } else if (jar.startsWith("file")) {
                if (hash.isEmpty()) {
                    SpiderDebug.log("jar", "rejected file jar without ;sha256;/;md5; key=%s url=%s", key, jar);
                    return;
                }
                File file = Path.local(jar);
                if (!Path.exists(file) || !verify(file, hashType, hash)) {
                    SpiderDebug.log("jar", "file jar missing or hash mismatch key=%s url=%s", key, jar);
                    return;
                }
                load(key, file);
            } else if (jar.startsWith("http")) {
                SpiderDebug.log("jar", "skipped unrecognized http jar key=%s url=%s", key, jar);
            } else {
                SpiderDebug.log("jar", "skipped unrecognized jar key=%s url=%s", key, jar);
            }
        }
    }

    private String[] splitHash(String jar) {
        String[] sha = jar.split(";sha256;", 2);
        if (sha.length > 1) return new String[]{sha[0], "sha256", sha[1].trim()};
        String[] md5 = jar.split(";md5;", 2);
        if (md5.length > 1) return new String[]{md5[0], "md5", md5[1].trim()};
        return new String[]{jar, "", ""};
    }

    private boolean verify(File file, String type, String hash) {
        if (file == null || !Path.exists(file) || hash == null || hash.startsWith("http")) return false;
        if ("sha256".equalsIgnoreCase(type)) return Util.equalsSha256(file, hash);
        if ("md5".equalsIgnoreCase(type)) return Util.md5(file).equalsIgnoreCase(hash);
        return false;
    }

    public DexClassLoader dex(String jar) {
        try {
            String jaKey = Util.md5(jar);
            parseJar(jaKey, jar);
            return loaders.get(jaKey);
        } catch (Throwable e) {
            SpiderDebug.log(e);
            return null;
        }
    }

    public Spider getSpider(String key, String api, String ext, String jar) {
        String jaKey = Util.md5(jar);
        String spKey = jaKey + key;
        Spider cached = spiders.get(spKey);
        if (cached != null) return cached;
        long gen = generation;
        Spider spider;
        try {
            spider = SpiderJarCompatibility.call(() -> {
                parseJar(jaKey, jar);
                DexClassLoader loader = loaders.get(jaKey);
                if (loader == null) return new SpiderNull();
                Spider created = (Spider) loader.loadClass("com.github.catvod.spider." + api.split("csp_")[1]).newInstance();
                created.siteKey = key;
                created.init(App.get(), ext);
                return created;
            });
        } catch (Throwable e) {
            // 失败不缓存：瞬时下载/类缺失可重试，缓存 SpiderNull 会让站点整会话报废。
            SpiderDebug.log(e);
            return new SpiderNull();
        }
        if (spider == null) return null;
        // 构建期间发生过 clear：产物可能基于旧 loader，先不缓存，下次调用用新状态重建。
        if (gen != generation) return spider;
        spiders.putIfAbsent(spKey, spider);
        return spider;
    }

    private DexClassLoader requireRecentLoader() {
        DexClassLoader loader = loaders.get(recent);
        if (loader == null) throw new IllegalStateException("No jar loaded for recent key: " + recent);
        return loader;
    }

    public JSONObject jsonExt(String key, LinkedHashMap<String, String> jxs, String url) throws Throwable {
        Class<?> clz = requireRecentLoader().loadClass("com.github.catvod.parser.Json" + key);
        Method method = clz.getMethod("parse", LinkedHashMap.class, String.class);
        return (JSONObject) method.invoke(null, jxs, url);
    }

    public JSONObject jsonExtMix(String flag, String key, String name, LinkedHashMap<String, HashMap<String, String>> jxs, String url) throws Throwable {
        Class<?> clz = requireRecentLoader().loadClass("com.github.catvod.parser.Mix" + key);
        Method method = clz.getMethod("parse", LinkedHashMap.class, String.class, String.class, String.class);
        return (JSONObject) method.invoke(null, jxs, name, flag, url);
    }

    public Object[] proxy(Map<String, String> params) throws Exception {
        Method method = recent != null ? methods.get(recent) : null;
        Object[] result = proxyInvoke(method, params);
        if (result != null) return result;
        return tryOthers(params);
    }

    private Object[] tryOthers(Map<String, String> p) {
        return methods.entrySet().stream().filter(e -> !e.getKey().equals(recent)).map(e -> proxyInvoke(e.getValue(), p)).filter(Objects::nonNull).findFirst().orElse(null);
    }

    private Object[] proxyInvoke(Method method, Map<String, String> params) {
        try {
            return method == null ? null : SpiderJarCompatibility.call(() -> (Object[]) method.invoke(null, params));
        } catch (Throwable e) {
            SpiderDebug.log(e);
            return null;
        }
    }
}
