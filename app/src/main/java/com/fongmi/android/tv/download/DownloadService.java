package com.fongmi.android.tv.download;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.ui.activity.DownloadActivity;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Task;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.Set;
import java.io.InterruptedIOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionService;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

public final class DownloadService extends Service {
    private static final String ACTION_PAUSE = "download.pause";
    private static final String ACTION_RESUME = "download.resume";
    private static final String ACTION_DELETE = "download.delete";
    private static final String EXTRA_ID = "id";
    private static final int NOTIFICATION_ID = Notify.ID + 20;
    private static final ConcurrentHashMap<String, Boolean> CANCELLED = new ConcurrentHashMap<>();
    private static final Set<String> RESUME_PENDING = ConcurrentHashMap.newKeySet();
    private static final Set<String> ACTIVE = ConcurrentHashMap.newKeySet();

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "download-worker");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService transfers = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "download-transfer");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean destroyed;

    public static void enqueueEpisodes(Context context, int configId, String siteKey, String vodId, String title,
                                       String flag, List<Episode> episodes, boolean useParse) {
        Task.execute(() -> {
            long now = System.currentTimeMillis();
            for (Episode episode : episodes) {
                if (episode == null || TextUtils.isEmpty(episode.getUrl())) continue;
                DownloadTask task = new DownloadTask();
                task.id = UUID.randomUUID().toString();
                task.title = title == null ? "" : title;
                task.episodeName = episode.getName();
                task.siteKey = siteKey == null ? "" : siteKey;
                task.vodId = vodId == null ? "" : vodId;
                task.flag = flag == null ? "" : flag;
                try {
                    task.episodeUrl = DownloadSecrets.encrypt(episode.getUrl());
                } catch (Exception error) {
                    continue;
                }
                task.state = "QUEUED";
                task.configId = configId;
                task.total = -1;
                task.createdAt = now++;
                task.updatedAt = task.createdAt;
                task.useParse = useParse;
                task.source = task.id + extension(episode.getUrl());
                AppDatabase.get().getDownloadTaskDao().insertIgnore(task);
            }
            start(context);
        });
    }

    public static void start(Context context) {
        Intent intent = new Intent(context, DownloadService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ContextCompat.startForegroundService(context, intent);
        else context.startService(intent);
    }

    public static void pause(Context context, String id) {
        Task.execute(() -> {
            DownloadTask task = AppDatabase.get().getDownloadTaskDao().find(id);
            if (task == null || "COMPLETED".equals(task.state)) return;
            CANCELLED.put(id, true);
            task.state = "PAUSED";
            task.updatedAt = System.currentTimeMillis();
            AppDatabase.get().getDownloadTaskDao().update(task);
        });
    }

    public static void resume(Context context, String id) {
        Task.execute(() -> {
            DownloadTask task = AppDatabase.get().getDownloadTaskDao().find(id);
            if (task == null || "COMPLETED".equals(task.state)) return;
            // 旧工作线程可能仍在收尾：挂起恢复意图，等线程退出后再入队，避免双线程写同一文件。
            if (ACTIVE.contains(id)) {
                RESUME_PENDING.add(id);
                return;
            }
            CANCELLED.remove(id);
            task.state = "QUEUED";
            task.error = "";
            task.updatedAt = System.currentTimeMillis();
            AppDatabase.get().getDownloadTaskDao().update(task);
            start(context);
        });
    }

    public static void pauseAll(Context context) {
        Task.execute(() -> {
            for (DownloadTask task : AppDatabase.get().getDownloadTaskDao().getAll()) {
                if (!"COMPLETED".equals(task.state) && !"CANCELED".equals(task.state)) {
                    CANCELLED.put(task.id, true);
                    task.state = "PAUSED";
                    task.updatedAt = System.currentTimeMillis();
                    AppDatabase.get().getDownloadTaskDao().update(task);
                }
            }
        });
    }

    public static void resumeAll(Context context) {
        Task.execute(() -> {
            for (DownloadTask task : AppDatabase.get().getDownloadTaskDao().getAll()) {
                if (!("PAUSED".equals(task.state) || "FAILED".equals(task.state))) continue;
                if (ACTIVE.contains(task.id)) {
                    // 与单项恢复保持同一所有权规则：旧线程退出前只记录恢复意图。
                    RESUME_PENDING.add(task.id);
                    continue;
                }
                CANCELLED.remove(task.id);
                task.state = "QUEUED";
                task.error = "";
                task.updatedAt = System.currentTimeMillis();
                AppDatabase.get().getDownloadTaskDao().update(task);
            }
            start(context);
        });
    }

    public static void delete(Context context, String id) {
        CANCELLED.put(id, true);
        Task.execute(() -> {
            long deadline = System.currentTimeMillis() + 15000;
            while (ACTIVE.contains(id) && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            DownloadTask task = AppDatabase.get().getDownloadTaskDao().find(id);
            if (task != null) {
                deleteTaskFiles(context, task);
                AppDatabase.get().getDownloadTaskDao().delete(id);
            }
            CANCELLED.remove(id);
        });
    }

    private static void deleteTaskFiles(Context context, DownloadTask task) {
        delete(new File(directory(context, task.title), task.source + ".part"));
        delete(new File(directory(context, task.title), task.source));
        delete(new File(directory(context), task.source + ".part"));
        delete(new File(directory(context), task.source));
        AdaptiveDownloadCache.delete(task.id, task.title);
    }

    public static File completedFile(DownloadTask task) {
        if (task == null || TextUtils.isEmpty(task.source)) return null;
        File file = new File(directory(null, task.title), task.source);
        if (file.isFile()) return file;
        File legacy = new File(directory(null), task.source);
        if (legacy.isFile()) {
            moveLegacyFile(legacy, file);
            if (file.isFile()) return file;
            return legacy;
        }
        return file;
    }

    private static File directory(Context context) {
        Context app = context == null ? App.get() : context.getApplicationContext();
        File directory = new File(app.getFilesDir(), "downloads");
        if (!directory.isDirectory()) directory.mkdirs();
        return directory;
    }

    static File directory(Context context, String title) {
        Context app = context == null ? App.get() : context.getApplicationContext();
        String name = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim().replaceAll("[. ]+$", "");
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) name = "未命名视频";
        if (name.codePointCount(0, name.length()) > 80) name = name.substring(0, name.offsetByCodePoints(0, 80)).trim();
        if (name.isEmpty()) name = "未命名视频";
        File directory = new File(new File(app.getFilesDir(), "downloads"), name);
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) throw new IllegalStateException("无法创建视频下载目录");
        return directory;
    }

    private static void moveLegacyFile(File legacy, File grouped) {
        if (!legacy.isFile() || grouped.exists()) return;
        File parent = grouped.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        legacy.renameTo(grouped);
    }

    private static void delete(File file) {
        if (file.exists()) file.delete();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Notify.createChannel();
        startForegroundCompat(notification(null));
        worker.execute(this::drain);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String action = intent.getAction();
            String id = intent.getStringExtra(EXTRA_ID);
            if (id != null && (ACTION_PAUSE.equals(action) || ACTION_RESUME.equals(action) || ACTION_DELETE.equals(action))) {
                Task.execute(() -> handleAction(action, id));
                if (ACTION_RESUME.equals(action)) worker.execute(this::drain);
            }
        }
        worker.execute(this::drain);
        return START_NOT_STICKY;
    }

    private void handleAction(String action, String id) {
        DownloadTask task = AppDatabase.get().getDownloadTaskDao().find(id);
        if (task == null) return;
        if (ACTION_DELETE.equals(action)) {
            CANCELLED.put(id, true);
            while (ACTIVE.contains(id)) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            task = AppDatabase.get().getDownloadTaskDao().find(id);
            if (task == null) {
                CANCELLED.remove(id);
                return;
            }
            deleteTaskFiles(this, task);
            AppDatabase.get().getDownloadTaskDao().delete(id);
            CANCELLED.remove(id);
        } else if (ACTION_PAUSE.equals(action)) {
            CANCELLED.put(id, true);
            if (!"COMPLETED".equals(task.state)) task.state = "PAUSED";
            task.updatedAt = System.currentTimeMillis();
            AppDatabase.get().getDownloadTaskDao().update(task);
        } else if (!"COMPLETED".equals(task.state)) {
            CANCELLED.remove(id);
            task.state = "QUEUED";
            task.error = "";
            task.updatedAt = System.currentTimeMillis();
            AppDatabase.get().getDownloadTaskDao().update(task);
        }
    }

    private void drain() {
        try {
            // Room forbids main-thread access; recover any tasks left mid-flight by a previous process here.
            AppDatabase.get().getDownloadTaskDao().recoverInterrupted();
            CompletionService<Void> completion = new ExecutorCompletionService<>(transfers);
            int active = 0;
            int idle = 0;
            while (!destroyed) {
                while (!destroyed && active < 2) {
                    DownloadTask task = next();
                    if (task == null) break;
                    idle = 0;
                    ACTIVE.add(task.id);
                    try {
                        task.state = "RESOLVING";
                        task.error = "";
                        task.updatedAt = System.currentTimeMillis();
                        save(task);
                        completion.submit(() -> {
                            process(task);
                            return null;
                        });
                        active++;
                    } catch (RuntimeException error) {
                        ACTIVE.remove(task.id);
                        task.state = "PAUSED";
                        save(task);
                        break;
                    }
                }
                if (active > 0) {
                    completion.take().get();
                    active--;
                    continue;
                }
                if (idle >= 10) break;
                idle++;
                try {
                    Thread.sleep(200);
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (Throwable error) {
            if (!isExpectedInterruption(error)) {
                com.github.catvod.crawler.SpiderDebug.log("download", "worker stopped: %s", error.toString());
            }
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private DownloadTask next() {
        for (DownloadTask task : AppDatabase.get().getDownloadTaskDao().getAll()) {
            if ("QUEUED".equals(task.state) && !ACTIVE.contains(task.id)) return task;
        }
        return null;
    }

    private void process(DownloadTask task) {
        BooleanSupplier cancelled = () -> destroyed || CANCELLED.containsKey(task.id);
        try {
            task.state = "RESOLVING";
            task.error = "";
            save(task);
            DownloadResolver.Source source = DownloadResolver.resolve(task, cancelled);
            if (!source.adaptiveType.isEmpty()) {
                task.mime = source.adaptiveType;
                String sourceHeaders = App.gson().toJson(source.headers);
                boolean sameSource = false;
                try {
                    sameSource = source.url.equals(DownloadSecrets.decrypt(task.sourceUrl))
                            && sourceHeaders.equals(DownloadSecrets.decrypt(task.sourceHeaders));
                } catch (Exception ignored) {
                }
                if (!sameSource) AdaptiveDownloadCache.delete(task.id, task.title);
                if (!(task.id + ".adaptive").equals(task.source)) {
                    File previousPart = new File(directory(this), task.source + ".part");
                    File previousFile = new File(directory(this), task.source);
                    delete(previousPart);
                    delete(previousFile);
                    delete(new File(directory(this, task.title), task.source + ".part"));
                    delete(new File(directory(this, task.title), task.source));
                }
                task.sourceUrl = DownloadSecrets.encrypt(source.url);
                task.sourceHeaders = DownloadSecrets.encrypt(sourceHeaders);
                task.source = task.id + ".adaptive";
                save(task);
                AdaptiveDownloadTransfer.run(task, source.url, source.headers, source.adaptiveType, current -> {
                    current.updatedAt = System.currentTimeMillis();
                    save(current);
                    updateNotification(current);
                }, cancelled);
            } else {
                if ((task.id + ".adaptive").equals(task.source)) {
                    AdaptiveDownloadCache.delete(task.id, task.title);
                    task.source = task.id + extension(source.url);
                    task.downloaded = 0;
                    task.total = -1;
                    task.etag = "";
                    task.lastModified = "";
                }
                task.mime = "";
                task.sourceUrl = "";
                task.sourceHeaders = "";
                save(task);
                File part = new File(directory(this, task.title), task.source + ".part");
                File completed = new File(directory(this, task.title), task.source);
                moveLegacyFile(new File(directory(this), task.source + ".part"), part);
                moveLegacyFile(new File(directory(this), task.source), completed);
                DownloadTransfer.run(task, source.url, source.headers, part, completed, current -> {
                    current.updatedAt = System.currentTimeMillis();
                    save(current);
                    updateNotification(current);
                }, cancelled);
            }
            task.state = "COMPLETED";
            if (task.total > 0 && TextUtils.isEmpty(task.mime)) task.downloaded = task.total;
            else if (task.total <= 0) task.total = task.downloaded;
            task.updatedAt = System.currentTimeMillis();
            save(task);
            ensureHistory(task);
        } catch (Throwable error) {
            task.updatedAt = System.currentTimeMillis();
            if (isExpectedInterruption(error) || cancelled.getAsBoolean()) task.state = "PAUSED";
            else {
                task.state = "FAILED";
                task.error = message(error);
                com.github.catvod.crawler.SpiderDebug.log("download", "task=%s failed: %s", task.id, error.toString());
            }
            save(task);
        } finally {
            ACTIVE.remove(task.id);
            // 恢复意图在旧线程退出后兑现：移除取消标记并重新入队，此时才安全让新线程领取。
            if (RESUME_PENDING.remove(task.id)) {
                CANCELLED.remove(task.id);
                task.state = "QUEUED";
                task.error = "";
                task.updatedAt = System.currentTimeMillis();
                save(task);
            } else {
                CANCELLED.remove(task.id);
            }
        }
    }

    private void save(DownloadTask task) {
        AppDatabase.get().getDownloadTaskDao().update(task);
    }

    /**
     * 下载完成自动入历史：历史页/追更页可直接看到并续播该下载剧集。按 task.configId 精确
     * 读写（用户可能已切换配置）；episodeUrl 解密回原始 URL 以便历史匹配剧集列表，失败存空。
     */
    private void ensureHistory(DownloadTask task) {
        if (TextUtils.isEmpty(task.siteKey) || TextUtils.isEmpty(task.vodId)) return;
        Task.execute(() -> {
            try {
                String key = task.siteKey + AppDatabase.SYMBOL + task.vodId;
                History history = AppDatabase.get().getHistoryDao().find(task.configId, key);
                if (history == null) {
                    history = new History();
                    history.setCid(task.configId);
                    history.setKey(key);
                    history.setVodName(task.title);
                    history.setVodFlag(task.flag);
                }
                String episodeUrl = "";
                try {
                    episodeUrl = DownloadSecrets.decrypt(task.episodeUrl);
                } catch (Throwable ignored) {
                }
                history.setVodRemarks(task.episodeName);
                history.setEpisodeUrl(episodeUrl);
                history.setCreateTime(System.currentTimeMillis());
                AppDatabase.get().getHistoryDao().insertOrUpdate(history);
            } catch (Throwable e) {
                com.github.catvod.crawler.SpiderDebug.log("download", "ensureHistory failed: " + e);
            }
        });
    }

    private void updateNotification(DownloadTask task) {
        androidx.core.app.NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification(task));
    }

    private Notification notification(DownloadTask task) {
        String title = task == null ? getString(R.string.download_title) : task.title + " · " + task.episodeName;
        String text = task == null ? getString(R.string.download_queued) : getString(R.string.download_downloading);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, Notify.DEFAULT)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, DownloadActivity.class), pendingFlags()))
                .setOngoing(task != null)
                .setSilent(true);
        if (task != null && task.total > 0) builder.setProgress((int) Math.min(Integer.MAX_VALUE, task.total), (int) Math.min(Integer.MAX_VALUE, task.downloaded), false);
        return builder.build();
    }

    private int pendingFlags() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE : PendingIntent.FLAG_UPDATE_CURRENT;
    }

    private void startForegroundCompat(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIFICATION_ID, notification);
    }

    private static String extension(String url) {
        try {
            String path = okhttp3.HttpUrl.parse(url).encodedPath();
            int dot = path.lastIndexOf('.');
            if (dot >= 0 && dot < path.length() - 1) {
                String ext = path.substring(dot).toLowerCase(java.util.Locale.ROOT);
                if (ext.matches("\\.(mp4|mkv|webm|ts|flv|avi|mov|m4v|mp3|m4a|ogg|flac)")) return ext;
            }
        } catch (Exception ignored) {
        }
        return ".media";
    }

    private static boolean isExpectedInterruption(Throwable error) {
        Throwable current = unwrap(error);
        return current instanceof InterruptedException
                || current instanceof InterruptedIOException
                || current instanceof CancellationException
                || Thread.currentThread().isInterrupted();
    }

    private static String message(Throwable error) {
        Throwable current = unwrap(error);
        String value = current.getMessage();
        if (value != null && !value.trim().isEmpty()) return value.trim();
        return "下载失败，请重试";
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof ExecutionException || current instanceof CompletionException)
                && current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        worker.shutdownNow();
        transfers.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
