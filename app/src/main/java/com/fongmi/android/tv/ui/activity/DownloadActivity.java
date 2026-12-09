package com.fongmi.android.tv.ui.activity;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import android.view.MenuItem;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.databinding.ActivityDownloadBinding;
import com.fongmi.android.tv.databinding.ItemDownloadFolderBinding;
import com.fongmi.android.tv.databinding.ItemDownloadTaskBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.download.DownloadService;
import com.fongmi.android.tv.download.DownloadTask;
import com.fongmi.android.tv.utils.ResUtil;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class DownloadActivity extends AppCompatActivity {
    private ActivityDownloadBinding binding;
    private final DownloadAdapter adapter = new DownloadAdapter();
    private final FolderAdapter folderAdapter = new FolderAdapter();
    private final Map<String, long[]> speedSnapshots = new HashMap<>();
    private final Set<String> revealedFolders = new HashSet<>();
    private final Set<String> revealedTasks = new HashSet<>();
    private boolean edgeTouch;
    private boolean swipeActive;
    private final Runnable refreshAfterSwipe = () -> {
        swipeActive = false;
        showTasks();
    };
    private List<DownloadTask> tasks = Collections.emptyList();
    private String selectedTitle;
    private int filter = R.id.chip_download_all;

    public static void start(Context context) {
        context.startActivity(new Intent(context, DownloadActivity.class));
    }

    /** 工具栏菜单：看完自动删除已下载（下载页是唯一管理入口，开关放这里最贴场景）。 */
    private void setupToolbarMenu() {
        binding.toolbar.inflateMenu(R.menu.menu_download);
        MenuItem autoClean = binding.toolbar.getMenu().findItem(R.id.auto_clean);
        autoClean.setChecked(Setting.isAutoCleanDownloaded());
        binding.toolbar.setOnMenuItemClickListener(selected -> {
            if (selected.getItemId() == R.id.auto_clean) {
                Setting.putAutoCleanDownloaded(!Setting.isAutoCleanDownloaded());
                selected.setChecked(Setting.isAutoCleanDownloaded());
                Notify.show(Setting.isAutoCleanDownloaded() ? R.string.download_auto_clean_on : R.string.download_auto_clean_off);
                return true;
            }
            return false;
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityDownloadBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> navigateBack());
        setupToolbarMenu();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                navigateBack();
            }
        });
        binding.pauseAll.setOnClickListener(v -> DownloadService.pauseAll(this));
        binding.resumeAll.setOnClickListener(v -> DownloadService.resumeAll(this));
        binding.taskList.setLayoutManager(new LinearLayoutManager(this));
        binding.taskList.setItemAnimator(null);
        if (binding.taskList.getAdapter() != folderAdapter) binding.taskList.setAdapter(folderAdapter);
        binding.taskList.setHasFixedSize(true);
        setupSwipes();
        binding.filters.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (!checkedIds.isEmpty()) {
                filter = checkedIds.get(0);
                showTasks();
            }
        });
        AppDatabase.get().getDownloadTaskDao().observeAll().observe(this, values -> {
            tasks = values == null ? Collections.emptyList() : values;
            if (selectedTitle != null && tasks.stream().noneMatch(task -> selectedTitle.equals(task.title))) {
                selectedTitle = null;
            }
            updateSummary();
            if (!swipeActive) showTasks();
        });
    }

    private void setupSwipes() {
        binding.taskList.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            @Override
            public boolean onInterceptTouchEvent(@NonNull RecyclerView recyclerView, @NonNull MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) edgeTouch = ResUtil.isEdge(DownloadActivity.this, event, ResUtil.dp2px(24));
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) edgeTouch = false;
                return false;
            }
        });
        new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT) {
            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder holder, int actionState) {
                super.onSelectedChanged(holder, actionState);
                if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE) {
                    swipeActive = true;
                    binding.taskList.removeCallbacks(refreshAfterSwipe);
                } else if (swipeActive) {
                    binding.taskList.removeCallbacks(refreshAfterSwipe);
                    binding.taskList.postDelayed(refreshAfterSwipe, 300);
                }
            }

            @Override
            public int getSwipeDirs(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder holder) {
                if (edgeTouch) return 0;
                if (holder instanceof FolderHolder folderHolder) {
                    DownloadFolder folder = folderAdapter.itemAt(folderHolder.getBindingAdapterPosition());
                    if (folder == null) return 0;
                    return revealedFolders.contains(folder.key) ? ItemTouchHelper.RIGHT : ItemTouchHelper.LEFT;
                }
                if (holder instanceof DownloadHolder downloadHolder) {
                    int position = downloadHolder.getBindingAdapterPosition();
                    if (position < 0 || position >= adapter.getItemCount()) return 0;
                    DownloadTask task = adapter.itemAt(position);
                    return revealedTasks.contains(task.id) ? ItemTouchHelper.RIGHT : ItemTouchHelper.LEFT;
                }
                return 0;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder holder, int direction) {
                int position = holder.getBindingAdapterPosition();
                if (holder instanceof FolderHolder) {
                    DownloadFolder folder = folderAdapter.itemAt(position);
                    if (folder != null) {
                        if (direction == ItemTouchHelper.LEFT) revealedFolders.add(folder.key);
                        else revealedFolders.remove(folder.key);
                    }
                    if (position >= 0) folderAdapter.notifyItemChanged(position);
                } else if (holder instanceof DownloadHolder) {
                    DownloadTask task = position < 0 || position >= adapter.getItemCount() ? null : adapter.itemAt(position);
                    if (task != null) {
                        if (direction == ItemTouchHelper.LEFT) revealedTasks.add(task.id);
                        else revealedTasks.remove(task.id);
                    }
                    if (position >= 0) adapter.notifyItemChanged(position);
                }
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder from, @NonNull RecyclerView.ViewHolder to) {
                return false;
            }

            @Override
            public void onChildDraw(@NonNull Canvas canvas, @NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder holder,
                                    float dX, float dY, int actionState, boolean isCurrentlyActive) {
                if (actionState != ItemTouchHelper.ACTION_STATE_SWIPE) return;
                View card = holder instanceof FolderHolder folder ? folder.binding.card
                        : holder instanceof DownloadHolder download ? download.binding.card : holder.itemView;
                boolean open = false;
                if (holder instanceof FolderHolder folderHolder) {
                    DownloadFolder folder = folderAdapter.itemAt(folderHolder.getBindingAdapterPosition());
                    open = folder != null && revealedFolders.contains(folder.key);
                } else if (holder instanceof DownloadHolder downloadHolder) {
                    DownloadTask task = adapter.itemAt(downloadHolder.getBindingAdapterPosition());
                    open = task != null && revealedTasks.contains(task.id);
                }
                float width = ResUtil.dp2px(96);
                float offset = open ? Math.max(-width, Math.min(0, -width + dX))
                        : Math.max(-width, Math.min(0, dX));
                getDefaultUIUtil().onDraw(canvas, recyclerView, card, offset, 0, actionState, isCurrentlyActive);
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder holder) {
                View card = holder instanceof FolderHolder folder ? folder.binding.card
                        : holder instanceof DownloadHolder download ? download.binding.card : holder.itemView;
                boolean open = false;
                if (holder instanceof FolderHolder folderHolder) {
                    DownloadFolder folder = folderAdapter.itemAt(folderHolder.getBindingAdapterPosition());
                    open = folder != null && revealedFolders.contains(folder.key);
                } else if (holder instanceof DownloadHolder downloadHolder) {
                    DownloadTask task = adapter.itemAt(downloadHolder.getBindingAdapterPosition());
                    open = task != null && revealedTasks.contains(task.id);
                }
                getDefaultUIUtil().clearView(card);
                if (open) card.setTranslationX(-ResUtil.dp2px(96));
                super.clearView(recyclerView, holder);
            }

            @Override
            public float getSwipeThreshold(@NonNull RecyclerView.ViewHolder holder) {
                int width = holder.itemView.getParent() instanceof RecyclerView recyclerView
                        ? recyclerView.getWidth() : holder.itemView.getWidth();
                return Math.min(0.3f, ResUtil.dp2px(96) / (float) Math.max(1, width));
            }
        }).attachToRecyclerView(binding.taskList);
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
        binding.concurrency.setText(getString(R.string.download_concurrency_live, active));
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
        if (binding.taskList.getAdapter() != folderAdapter) binding.taskList.setAdapter(folderAdapter);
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
        binding.emptyStateText.setText(tasks.isEmpty() ? R.string.download_empty : R.string.download_filter_empty);
        binding.pauseAll.setEnabled(!tasks.isEmpty());
        binding.resumeAll.setEnabled(!tasks.isEmpty());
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
        new AlertDialog.Builder(this).setTitle(task.episodeName.isEmpty() ? task.title : task.episodeName)
                .setItems(new String[]{getString(R.string.download_view), getString(action), getString(R.string.download_delete)}, (dialog, which) -> {
                    if (which == 0) {
                        selectedTitle = task.title;
                        showTasks();
                    } else if (which == 2) {
                        new AlertDialog.Builder(this).setMessage(R.string.download_delete_confirm)
                                .setNegativeButton(R.string.dialog_negative, null)
                                .setPositiveButton(R.string.dialog_positive, (d, w) -> DownloadService.delete(this, task.id)).show();
                    } else if (completed) {
                        playTask(task);
                    } else if (paused) DownloadService.resume(this, task.id);
                    else DownloadService.pause(this, task.id);
                }).show();
    }

    private void playTask(DownloadTask task) {
        List<DownloadTask> episodes = new ArrayList<>();
        for (DownloadTask candidate : tasks) {
            if (sameSeries(task, candidate) && isPlayableDownload(candidate)) episodes.add(candidate);
        }
        if (episodes.stream().noneMatch(candidate -> task.id.equals(candidate.id))) {
            Toast.makeText(this, R.string.download_file_missing, Toast.LENGTH_SHORT).show();
            return;
        }
        episodes.sort((left, right) -> Long.compare(left.createdAt, right.createdAt));
        ArrayList<String> ids = new ArrayList<>();
        for (DownloadTask episode : episodes) ids.add(episode.id);
        VideoActivity.downloadEpisodes(this, task, ids);
    }

    private boolean sameSeries(DownloadTask current, DownloadTask candidate) {
        if (current.configId != candidate.configId || !sameText(current.siteKey, candidate.siteKey)
                || !sameText(current.flag, candidate.flag)) return false;
        if (!empty(current.vodId) && !empty(candidate.vodId)) return current.vodId.equals(candidate.vodId);
        return sameText(current.title, candidate.title);
    }

    private boolean isPlayableDownload(DownloadTask task) {
        if (!"COMPLETED".equals(task.state)) return false;
        if (isAdaptiveDownload(task)) return !empty(task.sourceUrl);
        File file = DownloadService.completedFile(task);
        return file != null && file.isFile() && file.length() > 0;
    }

    private boolean isAdaptiveDownload(DownloadTask task) {
        return task.mime != null && (task.mime.contains("mpegurl") || task.mime.contains("dash+xml"));
    }

    private boolean sameText(String left, String right) {
        return (left == null ? "" : left).equals(right == null ? "" : right);
    }

    private boolean empty(String value) {
        return value == null || value.isEmpty();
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
                            && oldItem.episodeName.equals(newItem.episodeName) && oldItem.mime.equals(newItem.mime)
                            && oldItem.source.equals(newItem.source);
                }
            });
        }

        DownloadTask itemAt(int position) {
            return position < 0 || position >= getItemCount() ? null : getItem(position);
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
            boolean adaptive = isAdaptiveDownload(task);
            String fileName = adaptive || empty(task.source) ? task.episodeName : new File(task.source).getName();
            boolean showFileName = selectedTitle != null && !empty(fileName);
            item.episode.setVisibility(showFileName ? View.VISIBLE : View.GONE);
            if (showFileName) item.episode.setText(getString(adaptive ? R.string.download_adaptive_name : R.string.download_file_name, fileName));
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
            if (isActive(task.state)) {
                long[] snap = speedSnapshots.get(task.id);
                long now = SystemClock.elapsedRealtime();
                if (snap != null && now > snap[1] && task.downloaded > snap[0]) {
                    long bps = (long) ((task.downloaded - snap[0]) * 1000.0 / (now - snap[1]));
                    item.size.setText(item.size.getText() + " · " + Formatter.formatFileSize(DownloadActivity.this, bps) + "/s");
                }
                speedSnapshots.put(task.id, new long[]{task.downloaded, now});
            } else {
                speedSnapshots.remove(task.id);
            }
            boolean failed = "FAILED".equals(task.state) && task.error != null && !task.error.isEmpty();
            item.error.setText(task.error);
            item.error.setVisibility(failed ? View.VISIBLE : View.GONE);
            item.card.setTranslationX(revealedTasks.contains(task.id) ? -ResUtil.dp2px(96) : 0);
            item.delete.setOnClickListener(v -> confirmTaskDelete(task));
            item.card.setOnClickListener(v -> {
                if (completed && selectedTitle != null) playTask(task);
                else showActions(task);
            });
            item.card.setOnLongClickListener(v -> {
                showActions(task);
                return true;
            });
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

        DownloadFolder itemAt(int position) {
            return position < 0 || position >= getItemCount() ? null : getItem(position);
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
            if (!folder.unknownActive && folder.totalBytes > 0) item.size.setText(getString(R.string.download_size_pair, downloaded, Formatter.formatFileSize(DownloadActivity.this, folder.totalBytes)));
            else if (folder.downloadedBytes > 0) item.size.setText(getString(R.string.download_size_downloaded, downloaded));
            else item.size.setText(R.string.download_size_waiting);
            item.card.setTranslationX(revealedFolders.contains(folder.key) ? -ResUtil.dp2px(96) : 0);
            item.delete.setOnClickListener(v -> confirmFolderDelete(folder));
            item.card.setOnClickListener(v -> {
                selectedTitle = folder.key;
                showTasks();
            });
        }
    }

    private void confirmFolderDelete(DownloadFolder folder) {
        new AlertDialog.Builder(this).setMessage(getString(R.string.download_folder_delete_confirm, folder.count))
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                    revealedFolders.remove(folder.key);
                    for (DownloadTask task : new ArrayList<>(tasks)) {
                        if (task.title.equals(folder.key)) DownloadService.delete(this, task.id);
                    }
                    speedSnapshots.keySet().removeIf(id -> tasks.stream().anyMatch(task -> task.id.equals(id) && task.title.equals(folder.key)));
                }).show();
    }

    private void confirmTaskDelete(DownloadTask task) {
        new AlertDialog.Builder(this).setMessage(R.string.download_delete_confirm)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (d, w) -> {
                    revealedTasks.remove(task.id);
                    DownloadService.delete(this, task.id);
                }).show();
    }

    private static final class DownloadFolder {
        private final String key;
        private int count;
        private int filteredCount;
        private int completed;
        private int active;
        private int activeFiltered;
        private int resumableFiltered;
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
                if (matchesFilter) activeFiltered++;
            }
            if (matchesFilter && ("PAUSED".equals(task.state) || "FAILED".equals(task.state))) resumableFiltered++;
            downloadedBytes += task.downloaded;
            if (task.total > 0) totalBytes += task.total;
            updatedAt = Math.max(updatedAt, task.updatedAt);
        }

        private boolean sameContent(DownloadFolder other) {
            return count == other.count && filteredCount == other.filteredCount && completed == other.completed && active == other.active
                    && activeFiltered == other.activeFiltered && resumableFiltered == other.resumableFiltered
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
        int background = "FAILED".equals(state) ? R.color.download_error_surface : R.color.download_state_surface;
        int foreground = "COMPLETED".equals(state) ? R.color.download_progress
                : "FAILED".equals(state) ? R.color.download_error : R.color.download_state;
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(getColor(background));
        pill.setCornerRadius(getResources().getDisplayMetrics().density * 20);
        view.setBackground(pill);
        view.setTextColor(getColor(foreground));
        view.setBackgroundTintList(ColorStateList.valueOf(getColor(background)));
    }
}
