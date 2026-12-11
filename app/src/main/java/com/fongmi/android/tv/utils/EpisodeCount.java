package com.fongmi.android.tv.utils;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从站点文案里提取集数：追更的"有没有新集"完全依赖这个判断，所以只认明确带了
 * 集/话/期单位的数字（"更新至第48集"、"全36话"），没有单位时仅在"更新/连载"语境下
 * 兜底取最后一个数字，避免把"第2季""2026"误当成集数。
 */
public final class EpisodeCount {

    private static final Pattern EPISODE = Pattern.compile("(\\d{1,5})\\s*[集话話期]");
    private static final Pattern ANY = Pattern.compile("(\\d{1,5})");

    private EpisodeCount() {
    }

    /** "更新至第48集" → 48；"全36话" → 36；"HD"/"正片"/"第2季" → 0。 */
    public static int fromRemarks(String remarks) {
        if (remarks == null || remarks.isEmpty()) return 0;
        int count = last(EPISODE, remarks);
        if (count > 0) return count;
        if (!isSerial(remarks)) return 0;
        return last(ANY, remarks);
    }

    /** 已看集数取自集名（"第6集"/"EP06"/"06"），没有单位时允许直接取数字。 */
    public static int fromEpisodeName(String name) {
        if (name == null || name.isEmpty()) return 0;
        int count = last(EPISODE, name);
        return count > 0 ? count : last(ANY, name);
    }

    private static boolean isSerial(String text) {
        return text.contains("更新") || text.contains("连载") || text.contains("連載");
    }

    /** 文案是否明确表示连载中（即使当前只有 1 集，也不能按电影 24h 才复检）。 */
    public static boolean isSerialRemarks(String remarks) {
        return remarks != null && !remarks.isEmpty() && isSerial(remarks);
    }

    private static int last(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        int result = 0;
        while (matcher.find()) {
            try {
                result = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return result;
    }
}