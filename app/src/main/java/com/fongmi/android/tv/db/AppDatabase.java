package com.fongmi.android.tv.db;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.bean.Backup;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Device;
import com.fongmi.android.tv.bean.EpgReminderRecord;
import com.fongmi.android.tv.bean.FollowUpdate;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Track;
import com.fongmi.android.tv.db.dao.ConfigDao;
import com.fongmi.android.tv.db.dao.DownloadTaskDao;
import com.fongmi.android.tv.download.DownloadTask;
import com.fongmi.android.tv.db.dao.DeviceDao;
import com.fongmi.android.tv.db.dao.EpgReminderDao;
import com.fongmi.android.tv.db.dao.FollowUpdateDao;
import com.fongmi.android.tv.db.dao.HistoryDao;
import com.fongmi.android.tv.db.dao.KeepDao;
import com.fongmi.android.tv.db.dao.LiveDao;
import com.fongmi.android.tv.db.dao.SiteDao;
import com.fongmi.android.tv.db.dao.TrackDao;
import com.fongmi.android.tv.utils.FileUtil;
import com.fongmi.android.tv.utils.Formatters;
import com.fongmi.android.tv.utils.Task;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.utils.Path;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@Database(entities = {Keep.class, Site.class, Live.class, Track.class, Config.class, Device.class, History.class, EpgReminderRecord.class, DownloadTask.class, FollowUpdate.class}, version = AppDatabase.VERSION)
public abstract class AppDatabase extends RoomDatabase {

    public static final int VERSION = 41;
    public static final String NAME = "tv";
    public static final String SYMBOL = "@@@";

    private static volatile AppDatabase instance;

    public static synchronized AppDatabase get() {
        if (instance == null) {
            try {
                instance = create(App.get());
                // Room opens the database lazily on first DAO access; force the open here so a
                // missing or failed migration is caught by this catch (preserve + rebuild) instead
                // of crashing later in unrelated code paths on first DAO touch.
                instance.getOpenHelper().getWritableDatabase().close();
            } catch (Throwable e) {
                preserveFailedDatabase(App.get(), e);
                App.get().deleteDatabase(NAME);
                instance = create(App.get());
            }
        }
        return instance;
    }

    private static void preserveFailedDatabase(Context context, Throwable error) {
        SpiderDebug.log(error);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        preserveDatabaseFile(context.getDatabasePath(NAME), stamp);
        preserveDatabaseFile(context.getDatabasePath(NAME + "-wal"), stamp);
        preserveDatabaseFile(context.getDatabasePath(NAME + "-shm"), stamp);
    }

    private static void preserveDatabaseFile(File source, String stamp) {
        if (source == null || !source.exists()) return;
        File target = Path.cache(source.getName() + ".failed-" + stamp);
        byte[] buffer = new byte[16384];
        try (FileInputStream is = new FileInputStream(source); FileOutputStream os = new FileOutputStream(target)) {
            int read;
            while ((read = is.read(buffer)) != -1) os.write(buffer, 0, read);
        } catch (Exception e) {
            SpiderDebug.log(e);
            Path.clear(target);
        }
    }

    private static AppDatabase create(Context context) {
        return Room.databaseBuilder(context, AppDatabase.class, NAME)
                .addMigrations(Migrations.MIGRATION_30_31)
                .addMigrations(Migrations.MIGRATION_31_32)
                .addMigrations(Migrations.MIGRATION_32_33)
                .addMigrations(Migrations.MIGRATION_33_34)
                .addMigrations(Migrations.MIGRATION_34_35)
                .addMigrations(Migrations.MIGRATION_35_36)
                .addMigrations(Migrations.MIGRATION_36_37)
                .addMigrations(Migrations.MIGRATION_37_38)
                .addMigrations(Migrations.MIGRATION_38_39)
                .addMigrations(Migrations.MIGRATION_39_40)
                .addMigrations(Migrations.MIGRATION_40_41)
                .setQueryExecutor(Task.executor())
                .setTransactionExecutor(Task.largeExecutor())
                .allowMainThreadQueries().build();
    }

    public abstract KeepDao getKeepDao();

    public abstract SiteDao getSiteDao();

    public abstract LiveDao getLiveDao();

    public abstract TrackDao getTrackDao();

    public abstract ConfigDao getConfigDao();

    public abstract DeviceDao getDeviceDao();

    public abstract HistoryDao getHistoryDao();

    public abstract EpgReminderDao getEpgReminderDao();

    public abstract DownloadTaskDao getDownloadTaskDao();

    public abstract FollowUpdateDao getFollowUpdateDao();
}
