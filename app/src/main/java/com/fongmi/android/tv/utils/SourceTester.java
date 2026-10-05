package com.fongmi.android.tv.utils;

import android.os.SystemClock;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;

public class SourceTester {

    public interface Listener {
        void onProgress(int done, int total, String name, boolean ok, String error);

        void onComplete(int ok, int total, List<LocalPackageManager.Manifest.Item> items);
    }

    public static void test(List<Site> sites, Listener listener) {
        if (sites.isEmpty()) {
            App.post(() -> listener.onComplete(0, 0, new ArrayList<>()));
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(3);
        AtomicInteger done = new AtomicInteger();
        AtomicInteger ok = new AtomicInteger();
        int total = sites.size();
        AtomicReferenceArray<LocalPackageManager.Manifest.Item> items = new AtomicReferenceArray<>(total);
        App.post(() -> listener.onProgress(0, total, "", false, ""));
        for (int index = 0; index < total; index++) {
            int position = index;
            Site site = sites.get(index);
            pool.execute(() -> {
                long start = SystemClock.elapsedRealtime();
                boolean success = false;
                String error = "";
                try {
                    Result result = SiteApi.homeContent(site);
                    success = result != null && (!result.getTypes().isEmpty() || !result.getList().isEmpty());
                    if (!success) error = ResUtil.getString(R.string.local_pkg_test_empty_result);
                } catch (Throwable e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                long cost = SystemClock.elapsedRealtime() - start;
                if (success) ok.incrementAndGet();
                LocalPackageManager.Manifest.Item item = new LocalPackageManager.Manifest.Item();
                item.key = site.getKey();
                item.name = site.getName();
                item.ok = success;
                item.cost = cost;
                item.error = error;
                items.set(position, item);
                int count = done.incrementAndGet();
                boolean finished = count == total;
                App.post(() -> {
                    listener.onProgress(count, total, item.name, item.ok, item.error);
                    if (finished) {
                        List<LocalPackageManager.Manifest.Item> results = new ArrayList<>();
                        for (int i = 0; i < total; i++) results.add(items.get(i));
                        listener.onComplete(ok.get(), total, results);
                        pool.shutdown();
                    }
                });
            });
        }
    }
}
