package com.fongmi.android.tv.utils;

import android.os.SystemClock;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 本地包有效源探测：真实打一次 homeContent，成功 = 无异常且返回分类或列表。
 * 与 UI 解耦——Listener 全部回调在主线程，对话框关掉也能继续跑完并落盘（recordTest）。
 */
public class SourceTester {

    /** 并发线程数：太少测一轮要几分钟，太多会打爆部分源站的限流。 */
    private static final int CONCURRENCY = 8;
    /** 单站硬超时：spider 卡在网络层时 OkHttp 可能长挂，超时立即 cancel 记失败。 */
    private static final long TIMEOUT_MS = 20_000;
    /** 整轮硬上限：只防极端情况下无限排队/卡死，正常 100+ 源远达不到。 */
    private static final long TOTAL_TIMEOUT_MS = 3 * 60_000;
    private static final long POLL_MS = 500;

    /** 探测任务：startedAt=0 表示还在队列里，不能用单站超时误杀。 */
    private static final class Probe {

        final Site site;
        volatile long startedAt;

        Probe(Site site) {
            this.site = site;
        }
    }

    public interface Listener {
        void onProgress(int done, int total, String name, boolean ok, String error);

        void onComplete(int okCount, int total, List<LocalPackageManager.Manifest.Item> items);
    }

    public static void test(List<Site> sites, Listener listener) {
        if (sites.isEmpty()) {
            App.post(() -> listener.onComplete(0, 0, new ArrayList<>()));
            return;
        }
        int total = sites.size();
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(CONCURRENCY, total));
        ExecutorCompletionService<LocalPackageManager.Manifest.Item> service = new ExecutorCompletionService<>(pool);
        // 按完成序收结果：前面的站卡住不会拖累后面站的回报；超时的单独记失败。
        Map<Future<LocalPackageManager.Manifest.Item>, Probe> pending = new HashMap<>();
        long now = SystemClock.elapsedRealtime();
        for (Site site : sites) {
            Probe probe = new Probe(site);
            Future<LocalPackageManager.Manifest.Item> future = service.submit(probe(probe));
            pending.put(future, probe);
        }
        Task.execute(() -> collect(service, pool, pending, listener));
    }

    private static void collect(ExecutorCompletionService<LocalPackageManager.Manifest.Item> service, ExecutorService pool, Map<Future<LocalPackageManager.Manifest.Item>, Probe> pending, Listener listener) {
        List<LocalPackageManager.Manifest.Item> results = new ArrayList<>();
        int done = 0, ok = 0;
        int total = pending.size();
        long deadline = SystemClock.elapsedRealtime() + TOTAL_TIMEOUT_MS;
        App.post(() -> listener.onProgress(0, total, "", false, ""));
        // 收集线程被中断（如进程关闭 executor shutdownNow）时立即停，否则 poll 会无阻塞
        // 连续抛 InterruptedException 造成 100% CPU 自旋
        while (done < total && !pending.isEmpty() && !Thread.currentThread().isInterrupted() && SystemClock.elapsedRealtime() < deadline) {
            Future<LocalPackageManager.Manifest.Item> future = poll(service);
            if (future != null) {
                Probe probe = pending.remove(future);
                // 已按超时记过失败的迟到结果（cancel 后仍会入队），直接丢弃
                if (probe == null) continue;
                LocalPackageManager.Manifest.Item item = itemOf(future, probe.site);
                done++;
                if (item.ok) ok++;
                results.add(item);
                report(listener, done, total, item);
                continue;
            }
            long now = SystemClock.elapsedRealtime();
            for (Future<LocalPackageManager.Manifest.Item> expired : new ArrayList<>(pending.keySet())) {
                Probe probe = pending.get(expired);
                long started = probe == null ? 0 : probe.startedAt;
                // 还在队列里（started=0）不算单站超时，交给整轮硬上限；否则 100+ 源时
                // 后面的源还没轮到就被误判失败，本地包会把好源批量剔掉。
                if (started == 0 || now - started <= TIMEOUT_MS) continue;
                pending.remove(expired);
                expired.cancel(true);
                LocalPackageManager.Manifest.Item item = failed(probe.site, ResUtil.getString(R.string.local_pkg_test_timeout));
                done++;
                results.add(item);
                report(listener, done, total, item);
            }
        }
        // 整轮超时/线程中断时，把仍在队列里的任务统一记失败，保证 items 数量=total，
        // 否则对话框里剩下的行会永远停在“检测中”。
        String timeout = ResUtil.getString(R.string.local_pkg_test_timeout);
        for (Map.Entry<Future<LocalPackageManager.Manifest.Item>, Probe> entry : new ArrayList<>(pending.entrySet())) {
            entry.getKey().cancel(true);
            results.add(failed(entry.getValue().site, timeout));
            done++;
        }
        pending.clear();
        pool.shutdownNow();
        int okCount = ok;
        App.post(() -> listener.onComplete(okCount, total, results));
    }

    private static Future<LocalPackageManager.Manifest.Item> poll(ExecutorCompletionService<LocalPackageManager.Manifest.Item> service) {
        try {
            return service.poll(POLL_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static void report(Listener listener, int done, int total, LocalPackageManager.Manifest.Item item) {
        App.post(() -> listener.onProgress(done, total, item.name, item.ok, item.error));
    }

    private static Callable<LocalPackageManager.Manifest.Item> probe(Probe probe) {
        return () -> {
            probe.startedAt = SystemClock.elapsedRealtime();
            Site site = probe.site;
            long start = probe.startedAt;
            boolean success = false;
            String error = "";
            try {
                Result result = SiteApi.homeContent(site);
                success = result != null && (!result.getTypes().isEmpty() || !result.getList().isEmpty());
                if (!success) error = ResUtil.getString(R.string.local_pkg_test_empty_result);
            } catch (Throwable e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            LocalPackageManager.Manifest.Item item = new LocalPackageManager.Manifest.Item();
            item.key = site.getKey();
            item.name = site.getName();
            item.ok = success;
            item.cost = SystemClock.elapsedRealtime() - start;
            item.error = error;
            return item;
        };
    }

    private static LocalPackageManager.Manifest.Item itemOf(Future<LocalPackageManager.Manifest.Item> future, Site site) {
        try {
            return future.get();
        } catch (CancellationException | ExecutionException | InterruptedException e) {
            return failed(site, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static LocalPackageManager.Manifest.Item failed(Site site, String error) {
        LocalPackageManager.Manifest.Item item = new LocalPackageManager.Manifest.Item();
        item.key = site.getKey();
        item.name = site.getName();
        item.ok = false;
        item.cost = TIMEOUT_MS;
        item.error = error;
        return item;
    }
}
