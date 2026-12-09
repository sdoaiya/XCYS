package com.fongmi.android.tv.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.catvod.crawler.SpiderDebug;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class Task {

    private static final int CORES = Runtime.getRuntime().availableProcessors();
    private static final int QUEUE_CAPACITY = 128;
    // 池饱和时任务被拒：必须把已包装的 FutureTask 置为取消态，否则调用方拿到的 Future 永不完成，
    // 只能白等超时（工作根本没跑）；纯 execute 的任务无 Future 可取消，仅记日志。
    private static final RejectedExecutionHandler REJECT_HANDLER = (r, e) -> {
        SpiderDebug.log("task", "rejected task from pool=%s", e.toString());
        if (r instanceof FutureTask<?> future) future.cancel(false);
    };
    private static final ListeningExecutorService executor = MoreExecutors.listeningDecorator(new ThreadPoolExecutor(Math.max(2, CORES), Math.max(2, CORES), 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(QUEUE_CAPACITY), REJECT_HANDLER));
    private static final ListeningExecutorService largeExecutor = MoreExecutors.listeningDecorator(new ThreadPoolExecutor(Math.max(4, CORES * 2), Math.max(4, CORES * 2), 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(QUEUE_CAPACITY), REJECT_HANDLER));
    private static final ListeningExecutorService serialExecutor = MoreExecutors.listeningDecorator(new ThreadPoolExecutor(1, 1, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(QUEUE_CAPACITY), REJECT_HANDLER));
    private static final ScheduledExecutorService scheduler = new ScheduledThreadPoolExecutor(1, REJECT_HANDLER);

    public static ListeningExecutorService executor() {
        return executor;
    }

    public static ListeningExecutorService largeExecutor() {
        return largeExecutor;
    }

    public static ScheduledExecutorService scheduler() {
        return scheduler;
    }

    public static Future<?> submit(Runnable task) {
        return executor.submit(task);
    }

    public static Future<?> submitLarge(Runnable task) {
        return largeExecutor.submit(task);
    }

    public static void execute(Runnable task) {
        executor.execute(task);
    }

    public static void executeSerial(Runnable task) {
        serialExecutor.execute(task);
    }

    public static void schedule(Runnable task, long delay, TimeUnit unit) {
        scheduler.schedule(task, delay, unit);
    }

    /** 同步执行并强制超时：spider 卡死或线程崩溃被 Guard 吞掉时，调用方在超时后拿到异常而不是永远等待。 */
    public static <T> T call(Callable<T> callable, long timeout, TimeUnit unit) throws Exception {
        try {
            return FluentFuture.from(largeExecutor().submit(callable)).withTimeout(timeout, unit, scheduler).get(timeout + 1, unit);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }

    public static <T> FutureCallback<T> callback(Consumer<T> onSuccess) {
        return callback(onSuccess, null);
    }

    public static <T> FutureCallback<T> callback(Consumer<T> onSuccess, @Nullable Consumer<Throwable> onFailure) {
        return new FutureCallback<>() {
            @Override
            public void onSuccess(T result) {
                onSuccess.accept(result);
            }

            @Override
            public void onFailure(@NonNull Throwable error) {
                if (onFailure != null) onFailure.accept(error);
            }
        };
    }
}
