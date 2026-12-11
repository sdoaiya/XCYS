package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.FollowUpdate;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.databinding.ActivityFollowBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.follow.FollowChecker;
import com.fongmi.android.tv.follow.FollowItem;
import com.fongmi.android.tv.ui.adapter.FollowTvAdapter;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 电视端追更看板：与手机端同一套逻辑（收藏即关注），遥控器上下浏览。
 *
 * <p>只看当前点播源的收藏：跨源收藏无法直接拉详情检测更新，和手机端保持一致。
 * 有未消化新集的置顶并显示 +N，点开即标记已读，长按取消关注。</p>
 */
public class FollowActivity extends BaseActivity implements FollowTvAdapter.OnClickListener {

    private static final Comparator<FollowItem> ORDER = (a, b) -> {
        if (a.hasNewEpisodes() != b.hasNewEpisodes()) return a.hasNewEpisodes() ? -1 : 1;
        if (a.getWatchedAt() != b.getWatchedAt()) return Long.compare(b.getWatchedAt(), a.getWatchedAt());
        return Long.compare(b.getKeptAt(), a.getKeptAt());
    };

    private ActivityFollowBinding mBinding;
    private FollowTvAdapter mAdapter;
    private List<Keep> mKeeps = new ArrayList<>();
    /** 每次刷新递增：旧一轮检测晚到的回调不能再改新一轮的 UI。 */
    private int loadGeneration;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, FollowActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityFollowBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        setRecyclerView();
        load(false);
    }

    private void setRecyclerView() {
        mBinding.recycler.setHasFixedSize(true);
        mBinding.recycler.setItemAnimator(null);
        mBinding.recycler.setLayoutManager(new LinearLayoutManager(this));
        mBinding.recycler.setAdapter(mAdapter = new FollowTvAdapter(this));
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
        if (event.getType() == RefreshEvent.Type.KEEP || event.getType() == RefreshEvent.Type.HISTORY) render();
    }

    @Override
    public void onItemClick(FollowItem item) {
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
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        // 遥控器菜单键强制刷新更新状态。
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            load(true);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
