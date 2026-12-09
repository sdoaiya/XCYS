package com.fongmi.android.tv.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterFollowTvBinding;
import com.fongmi.android.tv.follow.FollowItem;
import com.fongmi.android.tv.utils.ImgUtil;

/**
 * 电视端追更单行：整宽卡片，遥控器上下移动。
 *
 * <p>与手机端同一套数据模型（{@link FollowItem}），信息层级：新集角标 → 剧名 → 上次看到
 * → 最新集数/未看集数 → 集数进度条。长按取消关注。</p>
 */
public class FollowTvAdapter extends BaseDiffAdapter<FollowItem, FollowTvAdapter.ViewHolder> {

    private final OnClickListener listener;
    private boolean checking = true;

    public FollowTvAdapter(OnClickListener listener) {
        this.listener = listener;
    }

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
        return new ViewHolder(AdapterFollowTvBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        FollowItem item = getItem(position);
        Context context = holder.binding.meta.getContext();
        ImgUtil.load(item.getName(), item.getPic(), holder.binding.image);
        holder.binding.name.setText(item.getName());
        holder.binding.meta.setText(meta(context, item));
        holder.binding.status.setText(status(context, item));
        holder.binding.badge.setVisibility(item.hasNewEpisodes() ? View.VISIBLE : View.GONE);
        holder.binding.badge.setText(context.getString(R.string.follow_badge_new, item.getNewEpisodes()));
        int total = item.getEpisodes();
        int seen = item.getWatchedEpisodes();
        boolean showProgress = item.isWatched() && total > 1 && seen > 0;
        holder.binding.progress.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        if (showProgress) {
            holder.binding.progress.setMax(total);
            holder.binding.progress.setProgress(Math.min(seen, total));
        }
        holder.binding.getRoot().setOnClickListener(v -> listener.onItemClick(item));
        holder.binding.getRoot().setOnLongClickListener(v -> {
            listener.onItemLongClick(item);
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
        if (item.isMovie()) return item.getRemarks().isEmpty() ? context.getString(R.string.follow_single) : item.getRemarks();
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

    public class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterFollowTvBinding binding;

        ViewHolder(@NonNull AdapterFollowTvBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
            itemView.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    v.animate().scaleX(1.04f).scaleY(1.04f).setDuration(150).start();
                    v.setTranslationZ(10f);
                    v.setSelected(true);
                } else {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
                    v.setTranslationZ(0f);
                    v.setSelected(false);
                }
            });
        }
    }
}
