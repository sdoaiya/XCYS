package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityDownloadBinding;
import com.fongmi.android.tv.databinding.ItemDownloadFolderBinding;
import com.fongmi.android.tv.databinding.ItemDownloadTaskBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.download.DownloadService;
import com.fongmi.android.tv.download.DownloadSecrets;
import com.fongmi.android.tv.download.DownloadTask;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DownloadActivity extends AppCompatActivity {
    private ActivityDownloadBinding binding;
    private final DownloadAdapter adapter = new DownloadAdapter();
    private final FolderAdapter folderAdapter = new FolderAdapter();
    private List<DownloadTask> tasks = Collections.emptyList();
    private String selectedTitle;
    private int filter = R.id.chip_download_all;

    public static void start(Context context) {
        context.startActivity(new Intent(context, DownloadActivity.class));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityDownloadBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> navigateBack());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                navigateBack();
            }
        });
        binding.pauseAll.setOnClickListener(v -> DownloadService.pauseAll(this));
        binding.resumeAll.setOnClickListener(v -> DownloadService.resumeAll(this));
        binding.taskList.setLayoutManager(new LinearLayoutManager(this));
        if (binding.taskList.getAdapter() != folderAdapter) binding.taskList.setAdapter(folderAdapter);
        binding.taskList.setHasFixedSize(true);
        binding.filters.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (!checkedIds.isEmpty()) {
                filter = checkedIds.get(0);
                showTasks();
            }
        });
        AppDatabase.get().getDownloadTaskDao().observeAll().observe(this, values -> {
            tasks = values == null ? Collections.emptyList() : values;
            updateSummary();
            showTasks();
        });
    }

    private void updateSummary() {
        int active = 0;
        int completed = 0;
        for (DownloadTask task : tasks) {
            if (isActive(task.state)) active++;
            if ("COMPLETED".equals(task.state)) completed++;
        }
        binding.activeCount.setText(String.valueOf(active));
        binding.completedCount.setText(String.valueOf(completed));
        binding.taskCount.setText(getResources().getQuantityString(R.plurals.download_task_count, tasks.size(), tasks.size()));
    }

    private void showTasks() {
        if (selectedTitle != null) {
            showEpisodes();
            return;
        }
        showFolders();
    }

    private void showFolders() {
        Map<String, DownloadFolder> grouped = new LinkedHashMap<>();
        for (DownloadTask task : tasks) {
            DownloadFolder folder = grouped.computeIfAbsent(task.title, DownloadFolder::new);
            folder.add(task, matchesFilter(task.state));
        }
        List<DownloadFolder> filtered = new ArrayList<>();
        for (DownloadFolder folder : grouped.values()) {
            if (folder.filteredCount > 0) filtered.add(folder);
        }
        binding.toolbar.setTitle(R.string.download_title);
        binding.taskList.setAdapter(folderAdapter);
        folderAdapter.submitList(filtered);
        showEmptyState(filtered.isEmpty());
    }

    private void showEpisodes() {
        List<DownloadTask> filtered = new ArrayList<>();
        for (DownloadTask task : tasks) {
            if (selectedTitle.equals(task.title) && matchesFilter(task.state)) filtered.add(task);
        }
        if (selectedTitle.isEmpty()) binding.toolbar.setTitle(R.string.download_unknown_title);
        else binding.toolbar.setTitle(selectedTitle);
        if (binding.taskList.getAdapter() != adapter) binding.taskList.setAdapter(adapter);
        adapter.submitList(filtered);
        showEmptyState(filtered.isEmpty());
    }

    private void showEmptyState(boolean empty) {
        binding.taskList.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.emptyState.setText(tasks.isEmpty() ? R.string.download_empty : R.string.download_filter_empty);
    }

    private boolean matchesFilter(String state) {
        return filter == R.id.chip_download_active ? isActive(state)
                : filter == R.id.chip_download_completed ? "COMPLETED".equals(state)
                : filter == R.id.chip_download_failed ? "FAILED".equals(state) : true;
    }

    private void navigateBack() {
        if (selectedTitle == null) {
            finish();
            return;
        }
        selectedTitle = null;
        showTasks();
    }

    private boolean isActive(String state) {
        return "QUEUED".equals(state) || "RESOLVING".equals(state) || "DOWNLOADING".equals(state);
    }

    private int stateLabel(String state) {
        return switch (state) {
            case "RESOLVING" -> R.string.download_resolving;
            case "DOWNLOADING" -> R.string.download_downloading;
            case "PAUSED" -> R.string.download_paused;
            case "COMPLETED" -> R.string.download_completed;
            case "FAILED" -> R.string.download_failed;
            default -> R.string.download_queued;
        };
    }

    private void showActions(DownloadTask task) {
        boolean completed = "COMPLETED".equals(task.state);
        boolean paused = "PAUSED".equals(task.state) || "FAILED".equals(task.state);
        int action = completed ? R.string.download_play : paused ? ("FAILED".equals(task.state) ? R.string.download_retry : R.string.download_resume) : R.string.download_pause;
        new AlertDialog.Builder(this).setTitle(task.episodeName)
                .setItems(new String[]{getString(action), getString(R.string.download_delete)}, (dialog, which) -> {
                    if (which == 1) {
                        new AlertDialog.Builder(this).setMessage(R.string.download_delete_confirm)
                                .setNegativeButton(R.string.dialog_negative, null)
                                .setPositiveButton(R.string.dialog_positive, (d, w) -> DownloadService.delete(this, task.id)).show();
                    } else if (completed) {
                        if (task.mime != null && (task.mime.contains("mpegurl") || task.mime.contains("dash+xml"))) {
                            try {
                                String url = DownloadSecrets.decrypt(task.sourceUrl);
                                java.lang.reflect.Type type = new TypeToken<Map<String, String>>() {}.getType();
                                Map<String, String> headers = App.gson().fromJson(DownloadSecrets.decrypt(task.sourceHeaders), type);
                                VideoActivity.download(this, task.id, url, task.title + " · " + task.episodeName, task.mime, headers);
                            } catch (Exception error) {
                                Toast.makeText(this, R.string.download_file_missing, Toast.LENGTH_SHORT).show();
                            }
                        } else {
                            File file = DownloadService.completedFile(task);
                            if (file != null && file.isFile()) VideoActivity.file(this, file.getAbsolutePath());
                            else Toast.makeText(this, R.string.download_file_missing, Toast.LENGTH_SHORT).show();
                        }
                    } else if (paused) DownloadService.resume(this, task.id);
                    else DownloadService.pause(this, task.id);
                }).show();
    }

    private final class DownloadAdapter extends ListAdapter<DownloadTask, DownloadHolder> {
        private DownloadAdapter() {
            super(new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull DownloadTask oldItem, @NonNull DownloadTask newItem) {
                    return oldItem.id.equals(newItem.id);
                }

                @Override
                public boolean areContentsTheSame(@NonNull DownloadTask oldItem, @NonNull DownloadTask newItem) {
                    return oldItem.updatedAt == newItem.updatedAt && oldItem.downloaded == newItem.downloaded
                            && oldItem.total == newItem.total && oldItem.state.equals(newItem.state)
                            && oldItem.error.equals(newItem.error) && oldItem.title.equals(newItem.title)
                            && oldItem.episodeName.equals(newItem.episodeName);
                }
            });
        }

        @NonNull
        @Override
        public DownloadHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new DownloadHolder(ItemDownloadTaskBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull DownloadHolder holder, int position) {
            DownloadTask task = getItem(position);
            ItemDownloadTaskBinding item = holder.binding;
            item.title.setText(task.episodeName.isEmpty() ? task.title : task.episodeName);
            item.episode.setVisibility(View.GONE);
            item.state.setText(stateLabel(task.state));
            setStateStyle(item.state, task.state);
            boolean completed = "COMPLETED".equals(task.state);
            boolean knownProgress = task.total > 0 && !completed;
            item.progress.setIndeterminate(isActive(task.state) && !knownProgress);
            int progress = completed ? 100 : knownProgress
                    ? (int) Math.min(isActive(task.state) ? 99 : 100, Math.round((double) task.downloaded * 100 / task.total)) : 0;
            item.progress.setProgressCompat(progress, false);
            String downloaded = Formatter.formatFileSize(DownloadActivity.this, task.downloaded);
            if (task.total > 0) item.size.setText(getString(R.string.download_size_pair, downloaded, Formatter.formatFileSize(DownloadActivity.this, task.total)));
            else if (task.downloaded > 0) item.size.setText(getString(R.string.download_size_downloaded, downloaded));
            else item.size.setText(R.string.download_size_waiting);
            boolean failed = "FAILED".equals(task.state) && task.error != null && !task.error.isEmpty();
            item.error.setText(task.error);
            item.error.setVisibility(failed ? View.VISIBLE : View.GONE);
            holder.itemView.setOnClickListener(v -> showActions(task));
        }
    }

    private final class FolderAdapter extends ListAdapter<DownloadFolder, FolderHolder> {
        private FolderAdapter() {
            super(new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull DownloadFolder oldItem, @NonNull DownloadFolder newItem) {
                    return oldItem.key.equals(newItem.key);
                }

                @Override
                public boolean areContentsTheSame(@NonNull DownloadFolder oldItem, @NonNull DownloadFolder newItem) {
                    return oldItem.sameContent(newItem);
                }
            });
        }

        @NonNull
        @Override
        public FolderHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new FolderHolder(ItemDownloadFolderBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull FolderHolder holder, int position) {
            DownloadFolder folder = getItem(position);
            ItemDownloadFolderBinding item = holder.binding;
            if (folder.key.isEmpty()) item.title.setText(R.string.download_unknown_title);
            else item.title.setText(folder.key);
            item.cached.setText(getString(R.string.download_folder_cached, folder.completed, folder.count));
            item.status.setVisibility(folder.active > 0 ? View.VISIBLE : View.GONE);
            if (folder.active > 0) item.status.setText(getString(R.string.download_folder_active, folder.active));
            item.progress.setVisibility(folder.active > 0 ? View.VISIBLE : View.GONE);
            item.progress.setIndeterminate(folder.active > 0 && (folder.totalBytes == 0 || folder.unknownActive));
            int progress = folder.count > 0 && folder.completed == folder.count ? 100
                    : folder.totalBytes > 0 ? (int) Math.min(99, Math.round((double) folder.downloadedBytes * 100 / folder.totalBytes)) : 0;
            item.progress.setProgressCompat(progress, false);
            String downloaded = Formatter.formatFileSize(DownloadActivity.this, folder.downloadedBytes);
            if (folder.totalBytes > 0) item.size.setText(getString(R.string.download_size_pair, downloaded, Formatter.formatFileSize(DownloadActivity.this, folder.totalBytes)));
            else if (folder.downloadedBytes > 0) item.size.setText(getString(R.string.download_size_downloaded, downloaded));
            else item.size.setText(R.string.download_size_waiting);
            holder.itemView.setOnClickListener(v -> {
                selectedTitle = folder.key;
                showTasks();
            });
        }
    }

    private static final class DownloadFolder {
        private final String key;
        private int count;
        private int filteredCount;
        private int completed;
        private int active;
        private long downloadedBytes;
        private long totalBytes;
        private long updatedAt;
        private boolean unknownActive;

        private DownloadFolder(String key) {
            this.key = key;
        }

        private void add(DownloadTask task, boolean matchesFilter) {
            count++;
            if (matchesFilter) filteredCount++;
            if ("COMPLETED".equals(task.state)) completed++;
            if ("QUEUED".equals(task.state) || "RESOLVING".equals(task.state) || "DOWNLOADING".equals(task.state)) {
                active++;
                if (task.total <= 0) unknownActive = true;
            }
            downloadedBytes += task.downloaded;
            if (task.total > 0) totalBytes += task.total;
            updatedAt = Math.max(updatedAt, task.updatedAt);
        }

        private boolean sameContent(DownloadFolder other) {
            return count == other.count && filteredCount == other.filteredCount && completed == other.completed && active == other.active
                    && downloadedBytes == other.downloadedBytes && totalBytes == other.totalBytes
                    && updatedAt == other.updatedAt && unknownActive == other.unknownActive;
        }
    }

    private final class FolderHolder extends RecyclerView.ViewHolder {
        private final ItemDownloadFolderBinding binding;

        private FolderHolder(ItemDownloadFolderBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    private final class DownloadHolder extends RecyclerView.ViewHolder {
        private final ItemDownloadTaskBinding binding;

        private DownloadHolder(ItemDownloadTaskBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }

    private void setStateStyle(TextView view, String state) {
        int background = "COMPLETED".equals(state) ? R.color.theme_green_surface
                : "FAILED".equals(state) ? R.color.download_error_surface : R.color.download_state_surface;
        int foreground = "COMPLETED".equals(state) ? R.color.theme_green_dark
                : "FAILED".equals(state) ? R.color.download_error : R.color.download_state;
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(getColor(background));
        pill.setCornerRadius(getResources().getDisplayMetrics().density * 20);
        view.setBackground(pill);
        view.setTextColor(getColor(foreground));
        view.setBackgroundTintList(ColorStateList.valueOf(getColor(background)));
    }
}
