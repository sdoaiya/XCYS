package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.FollowUpdate;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.databinding.ActivityKeepWatchingBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.follow.FollowItem;
import com.fongmi.android.tv.ui.adapter.FollowAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 追更看板：以收藏为关注列表，逐部拉详情判断有没有新集。
 *
 * <p>与历史页的职责区分：历史是"看过的记录"（全部、按时间），追更是"追的剧更到哪了"
 * （只看收藏、有未消化新集的置顶、显示未看集数）。更新状态由 {@link FollowUpdate}
 * 持久化，检测失败时保留上次结果。</p>
 */
public class KeepWatchingActivity extends BaseActivity implements FollowAdapter.OnClickListener {

    private static final Comparator<FollowItem> ORDER = (a, b) -> {
        if (a.hasNewEpisodes() != b.hasNewEpisodes()) return a.hasNewEpisodes() ? -1 : 1;
        if (a.getWatchedAt() != b.getWatchedAt()) return Long.compare(b.getWatchedAt(), a.getWatchedAt());
        return Long.compare(b.getKeptAt(), a.getKeptAt());
    };

    private ActivityKeepWatchingBinding mBinding;
    private FollowAdapter mAdapter;
    private List<Keep> mKeeps = new ArrayList<>();
    /** 每次刷新递增：旧一轮检测晚到的回调不能再改新一轮的 UI。 */
    private int loadGeneration;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, KeepWatchingActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityKeepWatchingBinding.inflate(getLayoutInflater());
    }

    @Override
    public void setSupportActionBar(@Nullable Toolbar toolbar) {
        super.setSupportActionBar(toolbar);
        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setSupportActionBar(mBinding.toolbar);
        setRecyclerView();
        load(false);
    }

    private void setRecyclerView() {
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recycler.setAdapter(mAdapter = new FollowAdapter(this));
    }

    private void load(boolean force) {
        int generation = ++loadGeneration;
        mKeeps = Keep.getVod().stream().filter(keep -> keep.getCid() == VodConfig.getCid()).toList();
        mAdapter.setChecking(true);
        render();
        FollowChecker.check(mKeeps, force, new FollowChecker.Listener() {
            @Override
            public void onUpdate(FollowUpdate update) {
                if (generation != loadGeneration || isFinishing() || isDestroyed()) return;
                render();
            }

            @Override
            public void onDone() {
                // 整页检测收尾后把"正在获取更新…"换成"暂未获取到更新信息"；差分不会因为
                // 这个标志变化而重绑，所以显式刷新一次。
                if (generation != loadGeneration || isFinishing() || isDestroyed()) return;
                mAdapter.setChecking(false);
                mAdapter.notifyDataSetChanged();
            }
        });
    }

    private void render() {
        List<FollowItem> items = mKeeps.stream()
                .map(keep -> FollowItem.of(keep, History.find(keep.getKey()), FollowUpdate.find(keep.getCid(), keep.getKey())))
                .sorted(ORDER)
                .toList();
        mAdapter.setItems(items, (hasChange) -> mBinding.progressLayout.showContent(true, mAdapter.getItemCount()));
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType().equals(RefreshEvent.Type.HISTORY)) render();
    }

    @Override
    public void onItemClick(FollowItem item) {
        // 点开即视为已消化：下次回到本页不再显示这部的 +N 角标。
        FollowUpdate update = item.getUpdate();
        if (update != null && update.getNewEpisodes() > 0) {
            update.acknowledge();
            update.save();
        }
        History history = item.getHistory();
        VideoActivity.start(this, item.getKeep().getSiteKey(), item.getKeep().getVodId(), item.getName(), item.getPic(), history == null ? "" : history.getVodRemarks());
    }

    @Override
    public void onItemLongClick(FollowItem item) {
        // 收藏入口已并入本页：长按就是取消收藏，同时清掉它的更新记录，避免残留。
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.follow_remove_title)
                .setMessage(getString(R.string.follow_remove_message, item.getName()))
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> {
                    item.getKeep().delete();
                    FollowUpdate.delete(item.getKeep().getCid(), item.getKey());
                    mKeeps = new ArrayList<>(mKeeps);
                    mKeeps.removeIf(keep -> keep.getKey().equals(item.getKey()));
                    render();
                })
                .show();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_follow, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackInvoked();
        } else if (item.getItemId() == R.id.refresh) {
            load(true);
        }
        return super.onOptionsItemSelected(item);
    }
}