package com.fongmi.android.tv.bean;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.utils.UrlUtil;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;

public class Danmaku {

    @SerializedName("name")
    private String name;
    @SerializedName("url")
    private String url;

    private boolean selected;

    public static List<Danmaku> arrayFrom(String str) {
        List<Danmaku> items = App.gson().fromJson(str, new TypeToken<List<Danmaku>>() {}.getType());
        if (items == null || items.isEmpty()) items = fromWrapped(str);
        return items == null ? Collections.emptyList() : items;
    }

    private static List<Danmaku> fromWrapped(String str) {
        try {
            com.google.gson.JsonObject root = App.gson().fromJson(str, com.google.gson.JsonObject.class);
            if (root == null) return null;
            for (String key : new String[]{"list", "data", "danmus", "danmaku", "items", "result"}) {
                if (root.has(key) && root.get(key).isJsonArray()) {
                    List<Danmaku> items = App.gson().fromJson(root.get(key), new TypeToken<List<Danmaku>>() {}.getType());
                    if (items != null && !items.isEmpty()) return items;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static Danmaku from(String path) {
        Danmaku danmaku = new Danmaku();
        danmaku.setName(path);
        danmaku.setUrl(path);
        return danmaku;
    }

    public static Danmaku empty() {
        return new Danmaku();
    }

    public String getName() {
        return TextUtils.isEmpty(name) ? getUrl() : name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getUrl() {
        return TextUtils.isEmpty(url) ? "" : url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    public boolean isEmpty() {
        return getUrl().isEmpty();
    }

    public String getRealUrl() {
        return UrlUtil.convert(getUrl().startsWith("/") ? "file:/" + getUrl() : getUrl());
    }

    @Override
    public boolean equals(@Nullable Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Danmaku it)) return false;
        return getUrl().equals(it.getUrl());
    }

    @NonNull
    @Override
    public String toString() {
        return App.gson().toJson(this);
    }
}