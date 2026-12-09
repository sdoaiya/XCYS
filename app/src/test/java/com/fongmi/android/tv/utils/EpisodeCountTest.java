package com.fongmi.android.tv.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class EpisodeCountTest {

    @Test
    public void remarksWithUnit() {
        assertEquals(48, EpisodeCount.fromRemarks("更新至第48集"));
        assertEquals(48, EpisodeCount.fromRemarks("第48集"));
        assertEquals(36, EpisodeCount.fromRemarks("全36集"));
        assertEquals(12, EpisodeCount.fromRemarks("全12话"));
        assertEquals(312, EpisodeCount.fromRemarks("更新至312集"));
    }

    @Test
    public void remarksPreferLastCount() {
        assertEquals(24, EpisodeCount.fromRemarks("更新至第12集/共24集"));
        assertEquals(8, EpisodeCount.fromRemarks("第2季更新至第8集"));
    }

    @Test
    public void remarksWithoutEpisodeInfo() {
        assertEquals(0, EpisodeCount.fromRemarks("HD"));
        assertEquals(0, EpisodeCount.fromRemarks("正片"));
        assertEquals(0, EpisodeCount.fromRemarks("蓝光1080P"));
        assertEquals(0, EpisodeCount.fromRemarks("第2季"));
        assertEquals(0, EpisodeCount.fromRemarks(""));
        assertEquals(0, EpisodeCount.fromRemarks(null));
    }

    @Test
    public void remarksWithoutUnitButUpdating() {
        assertEquals(48, EpisodeCount.fromRemarks("更新至48"));
        assertEquals(20, EpisodeCount.fromRemarks("连载中 20"));
    }

    @Test
    public void episodeName() {
        assertEquals(6, EpisodeCount.fromEpisodeName("第6集"));
        assertEquals(6, EpisodeCount.fromEpisodeName("EP06"));
        assertEquals(6, EpisodeCount.fromEpisodeName("06"));
        assertEquals(120, EpisodeCount.fromEpisodeName("第120话"));
        assertEquals(0, EpisodeCount.fromEpisodeName("预告"));
        assertEquals(0, EpisodeCount.fromEpisodeName(null));
    }
}