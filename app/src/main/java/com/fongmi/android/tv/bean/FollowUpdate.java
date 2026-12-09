package com.fongmi.android.tv.bean;

import androidx.annotation.NonNull;
import androidx.room.Entity;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.db.AppDatabase;
import com.google.gson.annotations.SerializedName;

/**
 * 一部收藏剧的更新检测结果。追更页据此判断"有没有新集"：
 * {@code episodes} 是最近一次检测到的总集数，{@code seenEpisodes} 是用户上次点开该剧时
 * 看到的总集数，两者之差就是未消化的新集数。
 */
@Entity(primaryKeys = {"cid", "key"})
public class FollowUpdate {

    @NonNull
    @SerializedName("key")
    private String key = "";
    @SerializedName("cid")
    private int cid;
    @SerializedName("remarks")
    private String remarks = "";
    @SerializedName("episodes")
    private int episodes;
    @SerializedName("seenEpisodes")
    private int seenEpisodes;
    @SerializedName("checkedAt")
    private long checkedAt;
    @SerializedName("failed")
    private boolean failed;

    public static FollowUpdate find(int cid, String key) {
        return AppDatabase.get().getFollowUpdateDao().find(cid, key);
    }

    public static void delete(int cid, String key) {
        AppDatabase.get().getFollowUpdateDao().delete(cid, key);
    }

    public static void delete(int cid) {
        AppDatabase.get().getFollowUpdateDao().delete(cid);
    }

    public static void deleteAll() {
        AppDatabase.get().getFollowUpdateDao().deleteAll();
    }

    @NonNull
    public String getKey() {
        return key;
    }

    public void setKey(@NonNull String key) {
        this.key = key;
    }

    public int getCid() {
        return cid;
    }

    public void setCid(int cid) {
        this.cid = cid;
    }

    public String getRemarks() {
        return remarks == null ? "" : remarks;
    }

    public void setRemarks(String remarks) {
        this.remarks = remarks == null ? "" : remarks;
    }

    public int getEpisodes() {
        return episodes;
    }

    public void setEpisodes(int episodes) {
        this.episodes = Math.max(0, episodes);
    }

    public int getSeenEpisodes() {
        return seenEpisodes;
    }

    public void setSeenEpisodes(int seenEpisodes) {
        this.seenEpisodes = Math.max(0, seenEpisodes);
    }

    public long getCheckedAt() {
        return checkedAt;
    }

    public void setCheckedAt(long checkedAt) {
        this.checkedAt = checkedAt;
    }

    public boolean isFailed() {
        return failed;
    }

    public void setFailed(boolean failed) {
        this.failed = failed;
    }

    /** 等用户点开该剧后才清零：追更页的角标表示"还没消化的新集"。 */
    public int getNewEpisodes() {
        return Math.max(0, episodes - seenEpisodes);
    }

    public void acknowledge() {
        seenEpisodes = episodes;
    }

    public void save() {
        AppDatabase.get().getFollowUpdateDao().insertOrUpdate(this);
    }

    @Override
    public String toString() {
        return App.gson().toJson(this);
    }
}