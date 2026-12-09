package com.fongmi.android.tv.repair;

import androidx.annotation.NonNull;

import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.Prefers;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.annotations.SerializedName;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * E接口（easy321.top）公开的接口清单。
 *
 * <p>该站点是给 TVBox / OK影视 用的配置接口目录，每一条就是一份点播配置的订阅地址。
 * 官网 {@code /api/} 页面把清单直接放在 {@code data-copy} 属性里，不需要登录或 App，
 * 因此这里按页面解析；解析结果缓存到本地，站点改版或断网时退回缓存。</p>
 */
public final class EasyInterfaceSource {

    private static final String TAG = "repair";
    public static final String PAGE = "https://easy321.top/api/";
    private static final String CACHE_KEY = "easy_interface_cache";
    private static final long TTL = 6 * 60 * 60 * 1000L;
    private static final Pattern ITEM = Pattern.compile("data-copy=\"([^\"]+)\"[^>]*>\\s*<span[^>]*>(?:<b>)?([^<]+)");

    private EasyInterfaceSource() {
    }

    public static final class Entry {

        @SerializedName("name")
        private String name = "";
        @SerializedName("url")
        private String url = "";

        public Entry() {
        }

        public Entry(String name, String url) {
            this.name = name == null ? "" : name;
            this.url = url == null ? "" : url;
        }

        @NonNull
        public String getName() {
            return name;
        }

        @NonNull
        public String getUrl() {
            return url;
        }

        @NonNull
        public String getHost() {
            try {
                String host = android.net.Uri.parse(url).getHost();
                return host == null ? url : host;
            } catch (Exception e) {
                return url;
            }
        }
    }

    private static final class Cache {

        long at;
        List<Entry> items = new ArrayList<>();
    }

    /** 先读缓存（6 小时内直接返回），过期后重新抓取；抓取失败仍返回旧缓存。 */
    public static List<Entry> list() {
        Cache cache = read();
        if (cache != null && !cache.items.isEmpty() && System.currentTimeMillis() - cache.at < TTL) return cache.items;        try {
            List<Entry> items = parse(OkHttp.string(PAGE));
            if (!items.isEmpty()) {
                write(items);
                return items;
            }
        } catch (Exception e) {
            com.github.catvod.crawler.SpiderDebug.log(TAG, "fetch easy interfaces failed: %s", e.toString());
        }
        return cache == null ? Collections.emptyList() : cache.items;
    }

    static List<Entry> parse(String html) {
        List<Entry> items = new ArrayList<>();
        if (html == null) return items;
        Matcher matcher = ITEM.matcher(html);
        while (matcher.find()) {
            String url = unescape(matcher.group(1)).trim();
            String name = unescape(matcher.group(2)).trim();
            if (url.isEmpty() || name.isEmpty()) continue;
            if (items.stream().anyMatch(item -> item.getUrl().equals(url))) continue;
            items.add(new Entry(name, url));
        }
        return items;
    }

    private static String unescape(String text) {
        return text.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
    }

    private static Cache read() {
        try {
            String json = Prefers.getString(CACHE_KEY);
            if (json == null || json.isEmpty()) return null;
            JsonElement parsed = Json.parse(json);
            if (!parsed.isJsonObject()) return null;
            JsonObject object = parsed.getAsJsonObject();
            Cache cache = new Cache();
            cache.at = object.has("at") ? object.get("at").getAsLong() : 0;
            JsonArray array = object.getAsJsonArray("items");
            if (array == null) return null;
            for (JsonElement element : array) {
                if (!element.isJsonObject()) continue;
                JsonObject item = element.getAsJsonObject();
                cache.items.add(new Entry(Json.safeString(item, "name"), Json.safeString(item, "url")));
            }
            return cache;
        } catch (Exception e) {
            return null;
        }
    }

    private static void write(List<Entry> items) {
        try {
            JsonObject object = new JsonObject();
            object.addProperty("at", System.currentTimeMillis());
            JsonArray array = new JsonArray();
            for (Entry entry : items) {
                JsonObject item = new JsonObject();
                item.addProperty("name", entry.getName());
                item.addProperty("url", entry.getUrl());
                array.add(item);
            }
            object.add("items", array);
            Prefers.put(CACHE_KEY, object.toString());
        } catch (Exception ignored) {
        }
    }
}