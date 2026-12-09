package com.fongmi.android.tv.follow;

import com.fongmi.android.tv.bean.FollowUpdate;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.impl.Diffable;
import com.fongmi.android.tv.utils.EpisodeCount;

import java.util.Objects;

/** 追更页一行：收藏剧 + 观看进度 + 最新更新状态，视图只读这个模型。 */
public class FollowItem implements Diffable<FollowItem> {

    private final Keep keep;
    private final History history;
    private final FollowUpdate update;
    private final int watchedEpisodes;

    private FollowItem(Keep keep, History history, FollowUpdate update, int watchedEpisodes) {
        this.keep = keep;
        this.history = history;
        this.update = update;
        this.watchedEpisodes = watchedEpisodes;
    }

    public static FollowItem of(Keep keep, History history, FollowUpdate update) {
        return new FollowItem(keep, history, update, EpisodeCount.fromEpisodeName(history == null ? "" : history.getVodRemarks()));
    }

    public Keep getKeep() {
        return keep;
    }

    public History getHistory() {
        return history;
    }

    public FollowUpdate getUpdate() {
        return update;
    }

    public String getKey() {
        return keep.getKey();
    }

    public String getName() {
        return keep.getVodName();
    }

    public String getPic() {
        return keep.getVodPic();
    }

    public boolean isWatched() {
        return history != null;
    }

    public int getWatchedEpisodes() {
        return watchedEpisodes;
    }

    public int getEpisodes() {
        return update == null ? 0 : update.getEpisodes();
    }

    /** 还没看的集数；没有观看记录时不显示。 */
    public int getUnreadEpisodes() {
        if (update == null || watchedEpisodes <= 0) return 0;
        return Math.max(0, update.getEpisodes() - watchedEpisodes);
    }

    /** 新集角标：检测到的总集数超过用户上次点开该剧时看到的值。 */
    public boolean hasNewEpisodes() {
        return update != null && !update.isFailed() && update.getNewEpisodes() > 0;
    }

    public int getNewEpisodes() {
        return update == null ? 0 : update.getNewEpisodes();
    }

    public boolean isFailed() {
        return update != null && update.isFailed();
    }

    public boolean isMovie() {
        return update != null && update.getEpisodes() <= 1;
    }

    public String getRemarks() {
        return update == null ? "" : update.getRemarks();
    }

    public long getWatchedAt() {
        return history == null ? 0 : history.getCreateTime();
    }

    public long getKeptAt() {
        return keep.getCreateTime();
    }

    @Override
    public boolean isSameItem(FollowItem other) {
        return getKey().equals(other.getKey());
    }

    @Override
    public boolean isSameContent(FollowItem other) {
        return Objects.equals(getName(), other.getName())
                && Objects.equals(getPic(), other.getPic())
                && Objects.equals(getRemarks(), other.getRemarks())
                && getWatchedAt() == other.getWatchedAt()
                && getKeptAt() == other.getKeptAt()
                && getWatchedEpisodes() == other.getWatchedEpisodes()
                // 总集数变化必须触发重绑：它改变"未看 N 集"和角标，而不是只有新集数才影响显示。
                && getEpisodes() == other.getEpisodes()
                && getUnreadEpisodes() == other.getUnreadEpisodes()
                && getNewEpisodes() == other.getNewEpisodes()
                && isFailed() == other.isFailed()
                && (history == null || Objects.equals(history.getPosition(), other.history == null ? null : other.history.getPosition()))
                && (history == null || Objects.equals(history.getVodRemarks(), other.history == null ? null : other.history.getVodRemarks()));
    }
}