package com.fongmi.android.tv.follow;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.FollowUpdate;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.EpisodeCount;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 追更检测：对收藏的剧拉一次详情，解析最新总集数并与上次记录比较。
 *
 * <p>只信任"详情里有剧集信息"的结果：源失效、spider 异常或详情为空时保留上次数据并标记
 * {@code failed}，追更页照常显示旧状态，不会因为一次请求失败把更新记录清空。</p>
 *
 * <p>检测限并发 3、单条整体限时、整页限时，避免打开追更页时对几十个源同时开火。</p>
 */
public final class FollowChecker {

    private static final String TAG = "follow";
    private static final int WORKERS = 3;
    private static final long STALE_MS = 10 * 60 * 1000L;
    private static final long SINGLE_STALE_MS = 24 * 60 * 60 * 1000L;
    private static final long FAILED_RETRY_MS = 60 * 1000L;
    private static final long TOTAL_TIMEOUT_MS = 75 * 1000L;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(WORKERS, runnable -> {
        Thread thread = new Thread(runnable, "follow-check");
        thread.setDaemon(true);
        return thread;
    });

    public interface Listener {

        void onUpdate(FollowUpdate update);

        void onDone();
    }

    private FollowChecker() {
    }

    public static void check(List<Keep> keeps, boolean force, Listener listener) {
        Task.execute(() -> {
            List<Callable<FollowUpdate>> tasks = new ArrayList<>();
            for (Keep keep : keeps) {
                FollowUpdate state = FollowUpdate.find(keep.getCid(), keep.getKey());
                if (!force && fresh(state)) continue;
                tasks.add(() -> fetch(keep, state));
            }
            ExecutorCompletionService<FollowUpdate> completion = new ExecutorCompletionService<>(POOL);
            for (Callable<FollowUpdate> task : tasks) completion.submit(task);
            long deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS;
            for (int i = 0; i < tasks.size(); i++) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) break;
                try {
                    Future<FollowUpdate> future = completion.poll(remaining, TimeUnit.MILLISECONDS);
                    if (future == null) break;
                    FollowUpdate update = future.get();
                    if (update == null) continue;
                    // 检测期间用户取消了收藏：不要再写一条孤儿更新记录，否则重新收藏时会
                    // 继承旧的"已读集数"，把真正的新集角标吃掉。
                    if (Keep.find(update.getCid(), update.getKey()) == null) continue;
                    update.save();
                    App.post(() -> listener.onUpdate(update));
                } catch (Exception e) {
                    SpiderDebug.log(TAG, "check failed: %s", e.toString());
                }
            }
            App.post(listener::onDone);
        });
    }

    private static boolean fresh(FollowUpdate state) {
        if (state == null) return false;
        // 单片/电影不会有"新集"，没必要每次打开都重新拉一次详情；连载才按短周期复检。
        // 只有 1 集的连载仍以文案为准，不能按集数误判成电影。
        boolean serial = state.getEpisodes() > 1 || EpisodeCount.isSerialRemarks(state.getRemarks());
        long ttl = state.isFailed() ? FAILED_RETRY_MS : serial ? STALE_MS : SINGLE_STALE_MS;
        return System.currentTimeMillis() - state.getCheckedAt() < ttl;
    }

    private static FollowUpdate fetch(Keep keep, FollowUpdate previous) {
        FollowUpdate update = previous == null ? new FollowUpdate() : previous;
        update.setKey(keep.getKey());
        update.setCid(keep.getCid());
        try {
            Result result = SiteApi.detailContent(keep.getSiteKey(), keep.getVodId());
            Vod vod = result.getVod();
            if (vod == null || (vod.getId().isEmpty() && vod.getName().isEmpty())) throw new IllegalStateException("empty detail");
            // 以详情文案（"更新至第48集"）为准：剧集列表常混入预告/花絮，数量会多一两集，
            // 拿它当总集数会算错未看集数。文案里没有数字时才退回列表长度。
            int latest = EpisodeCount.fromRemarks(vod.getRemarks());
            if (latest <= 0) for (Flag flag : vod.getFlags()) latest = Math.max(latest, flag.getEpisodes().size());
            long now = System.currentTimeMillis();
            if (latest <= 0 && previous != null) {
                // 详情这次没带回任何集数信息（源返回残缺数据）：保留上次的总集数/已读进度，
                // 不能把 48 集和进度一起清成 0。
                update.setFailed(false);
                update.setCheckedAt(now);
                SpiderDebug.log(TAG, "check key=%s no episodes, keep previous %d", keep.getKey(), previous.getEpisodes());
                return update;
            }
            update.setRemarks(vod.getRemarks());
            update.setEpisodes(latest);
            // 第一次检测没有基线可比较，直接把当前值记为已读，避免整页都是"新集"角标。
            if (previous == null) update.setSeenEpisodes(latest);
            else if (latest < update.getSeenEpisodes()) update.setSeenEpisodes(latest);
            update.setFailed(false);
            update.setCheckedAt(now);
            SpiderDebug.log(TAG, "check key=%s remarks=%s episodes=%d", keep.getKey(), vod.getRemarks(), latest);
        } catch (Throwable e) {
            update.setFailed(true);
            update.setCheckedAt(System.currentTimeMillis());
            SpiderDebug.log(TAG, "check key=%s failed: %s", keep.getKey(), e.toString());
        }
        return update;
    }
}