package com.fongmi.android.tv.utils;

import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.github.catvod.utils.Prefers;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 弹幕屏蔽词：每行一个关键词的 contains 匹配（忽略大小写），存于全局 prefs。 */
public class DanmakuBlockStore {

    private static final String KEY = "danmaku_block_words";
    private static final Type TYPE = new TypeToken<List<String>>() {}.getType();

    public static List<String> get() {
        List<String> words = App.gson().fromJson(Prefers.getString(KEY), TYPE);
        return words == null ? new ArrayList<>() : words;
    }

    public static void save(List<String> words) {
        List<String> clean = new ArrayList<>();
        for (String word : words) if (!TextUtils.isEmpty(word = word.trim())) clean.add(word);
        Prefers.put(KEY, App.gson().toJson(clean));
    }

    public static boolean blocked(String text) {
        if (TextUtils.isEmpty(text)) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String word : get()) if (lower.contains(word.toLowerCase(Locale.ROOT))) return true;
        return false;
    }
}
