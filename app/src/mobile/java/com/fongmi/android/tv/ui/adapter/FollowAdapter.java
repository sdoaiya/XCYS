package com.fongmi.android.tv.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterFollowCardBinding;
import com.fongmi.android.tv.follow.FollowItem;
import com.fongmi.android.tv.utils.ImgUtil;

/**
 * 追更时间线单卡：整宽一行一部收藏剧。
 *
 * <p>与历史页的区别在信息层级：历史回答"我看过什么"，这里回答"我追的剧有没有新集"。
 * 有未消化新集的行置顶并带 +N 角标，其次是最近看过的，最后是收藏了还没看的。</p>
 */
public class FollowAdapter extends BaseDiffAdapter<FollowItem, FollowAdapter.ViewHolder> {

    private final OnClickListener mListener;
    private boolean checking = true;

    public FollowAdapter(OnClickListener listener) {
        mListener = listener;
    }

    /** 检测结束后，未拿到状态的条目不能再显示"正在获取更新…"，否则像一直卡住。 */
    public void setChecking(boolean checking) {
        this.checking = checking;
    }

    public interface OnClickListener {

        void onItemClick(FollowItem item);

        void onItemLongClick(FollowItem item);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterFollowCardBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        FollowItem item = getItem(position);
        Context context = holder.binding.meta.getContext();
        ImgUtil.load(item.getName(), item.getPic(), holder.binding.image);
        holder.binding.name.setText(item.getName());
        holder.binding.meta.setText(meta(context, item));
        holder.binding.status.setText(status(context, item));
        int badge = item.getNewEpisodes();
        holder.binding.badge.setVisibility(item.hasNewEpisodes() ? View.VISIBLE : View.GONE);
        holder.binding.badge.setText(context.getString(R.string.follow_badge_new, badge));
        // 追更关心"整部剧看到哪了"，不是单集播到几分几秒：进度条按 已看集数/总集数 画，
        // 否则一集看到结尾就显示成满条，看起来像整部剧已看完。
        int total = item.getEpisodes();
        int seen = item.getWatchedEpisodes();
        boolean showProgress = item.isWatched() && total > 1 && seen > 0;
        holder.binding.progress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        if (showProgress) {
            holder.binding.progress.setMax(total);
            holder.binding.progress.setProgress(Math.min(seen, total));
        }
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
        // 长按取消收藏：收藏入口已并入追更页，这里就是删除收藏的唯一入口。
        holder.binding.getRoot().setOnLongClickListener(v -> {
            mListener.onItemLongClick(item);
            return true;
        });
    }

    private String meta(Context context, FollowItem item) {
        if (!item.isWatched()) return context.getString(R.string.follow_not_watched);
        return context.getString(R.string.follow_watch_progress, item.getHistory().getVodRemarks()) + " · " + relative(context, item.getWatchedAt());
    }

    private String status(Context context, FollowItem item) {
        if (item.isFailed()) return context.getString(R.string.follow_status_unknown);
        if (item.getUpdate() == null) return context.getString(checking ? R.string.follow_status_pending : R.string.follow_status_unknown);
        if (item.isMovie()) {
            return item.getRemarks().isEmpty() ? context.getString(R.string.follow_single) : item.getRemarks();
        }
        String latest = item.getRemarks().isEmpty() ? context.getString(R.string.follow_status_latest, item.getUpdate().getEpisodes()) : item.getRemarks();
        int unread = item.getUnreadEpisodes();
        return unread > 0 ? latest + " · " + context.getString(R.string.follow_unread, unread) : latest;
    }

    private String relative(Context context, long then) {
        long diff = System.currentTimeMillis() - then;
        if (diff < 60_000) return context.getString(R.string.follow_time_just_now);
        if (diff < 3_600_000) return context.getString(R.string.follow_time_minutes, diff / 60_000);
        if (diff < 86_400_000L) return context.getString(R.string.follow_time_hours, diff / 3_600_000);
        return context.getString(R.string.follow_time_days, diff / 86_400_000L);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterFollowCardBinding binding;

        ViewHolder(@NonNull AdapterFollowCardBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}