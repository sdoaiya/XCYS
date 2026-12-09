package com.fongmi.android.tv.db.dao;

import androidx.room.Dao;
import androidx.room.Query;

import com.fongmi.android.tv.bean.FollowUpdate;

import java.util.List;

@Dao
public abstract class FollowUpdateDao extends BaseDao<FollowUpdate> {

    @Query("SELECT * FROM FollowUpdate WHERE cid = :cid")
    public abstract List<FollowUpdate> find(int cid);

    @Query("SELECT * FROM FollowUpdate WHERE cid = :cid AND `key` = :key")
    public abstract FollowUpdate find(int cid, String key);

    @Query("DELETE FROM FollowUpdate WHERE cid = :cid AND `key` = :key")
    public abstract void delete(int cid, String key);

    @Query("DELETE FROM FollowUpdate WHERE cid = :cid")
    public abstract void delete(int cid);

    @Query("DELETE FROM FollowUpdate")
    public abstract void deleteAll();
}