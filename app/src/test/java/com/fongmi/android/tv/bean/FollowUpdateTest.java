package com.fongmi.android.tv.bean;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class FollowUpdateTest {

    @Test
    public void newEpisodesCountsOnlyUnacknowledged() {
        FollowUpdate update = new FollowUpdate();
        update.setEpisodes(48);
        update.setSeenEpisodes(45);
        assertEquals(3, update.getNewEpisodes());
        update.acknowledge();
        assertEquals(0, update.getNewEpisodes());
    }

    @Test
    public void newEpisodesNeverNegative() {
        FollowUpdate update = new FollowUpdate();
        update.setEpisodes(12);
        update.setSeenEpisodes(48);
        assertEquals(0, update.getNewEpisodes());
    }

    @Test
    public void episodeCountsAreClamped() {
        FollowUpdate update = new FollowUpdate();
        update.setEpisodes(-5);
        update.setSeenEpisodes(-1);
        assertEquals(0, update.getEpisodes());
        assertEquals(0, update.getSeenEpisodes());
    }
}