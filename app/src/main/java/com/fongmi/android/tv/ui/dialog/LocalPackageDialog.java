package com.fongmi.android.tv.ui.dialog;

import android.content.DialogInterface;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.DialogLocalPackageBinding;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.utils.Formatters;
import com.fongmi.android.tv.utils.LocalPackageManager;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SourceTester;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

public class LocalPackageDialog extends BaseAlertDialog {

    private DialogLocalPackageBinding binding;
    private Runnable callback;
    private boolean busy;
    private boolean testing;
    private int testDone;
    private int testTotal;
    private boolean pendingSnapshot;

    public static void show(Fragment fragment, Runnable callback) {
        show(fragment.requireActivity(), callback);
    }

    public static void show(FragmentActivity activity, Runnable callback) {
        LocalPackageDialog dialog = new LocalPackageDialog();
        dialog.callback = callback;
        dialog.show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogLocalPackageBinding.inflate(getLayoutInflater());
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return new MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_XCTV_DarkDialog).setView(getBinding().getRoot());
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getDialog() == null) return;
        Window window = getDialog().getWindow();
        if (window == null) return;
        WindowManager.LayoutParams params = window.getAttributes();
        int screenWidth = ResUtil.getScreenWidth(requireContext());
        int screenHeight = ResUtil.getScreenHeight(requireContext());
        boolean land = ResUtil.isLand(requireContext());
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        params.width = (int) (screenWidth * (land ? 0.64f : 0.94f));
        params.height = land ? (int) (screenHeight * 0.82f) : WindowManager.LayoutParams.WRAP_CONTENT;
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
        ViewGroup.LayoutParams rootParams = binding.root.getLayoutParams();
        rootParams.height = land ? params.height : ViewGroup.LayoutParams.WRAP_CONTENT;
        binding.root.setLayoutParams(rootParams);
        LinearLayoutCompat.LayoutParams scrollParams = (LinearLayoutCompat.LayoutParams) binding.contentScroll.getLayoutParams();
        scrollParams.height = land ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        scrollParams.weight = land ? 1 : 0;
        binding.contentScroll.setLayoutParams(scrollParams);
        binding.contentScroll.setMaxHeight(land ? 0 : (int) (screenHeight * 0.58f));
    }

    @Override
    protected void initView() {
        render();
    }

    @Override
    protected void initEvent() {
        binding.negative.setOnClickListener(view -> dismiss());
        binding.positive.setOnClickListener(view -> dismiss());
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        if (pendingSnapshot) {
            pendingSnapshot = false;
            LocalPackageManager.setSnapshotListener(null, null);
        }
        if (callback != null) callback.run();
        super.onDismiss(dialog);
    }

    private void render() {
        String url = activeUrl();
        boolean has = LocalPackageManager.exists(url);
        LocalPackageManager.Manifest manifest = LocalPackageManager.info(url);
        binding.summary.setText(summary(has));
        binding.content.removeAllViews();
        binding.content.addView(sectionTitle(R.string.local_pkg_state));
        binding.content.addView(entryRow(getString(R.string.local_pkg_state), has && manifest != null && manifest.time > 0 ? getString(R.string.local_pkg_generated, time(manifest.time)) : getString(R.string.local_pkg_none), 0, false, null));
        // 本地包过期提示：线上有更新时显示
        if (has && manifest != null && LocalPackageManager.isStale(url)) {
            binding.content.addView(entryRow(getString(R.string.local_pkg_stale_warning), "", 0, false, null));
        }
        Config liveConfig = LiveConfig.get().getConfig();
        String liveUrl = liveConfig == null ? "" : liveConfig.getUrl();
        if (!TextUtils.isEmpty(liveUrl) && !TextUtils.equals(url, liveUrl)) {
            LocalPackageManager.Manifest liveManifest = LocalPackageManager.info(liveUrl);
            boolean liveHas = LocalPackageManager.exists(liveUrl);
            String liveState = liveHas && liveManifest != null && liveManifest.time > 0 ? getString(R.string.local_pkg_generated, time(liveManifest.time)) : getString(R.string.local_pkg_none);
            binding.content.addView(entryRow(getString(R.string.local_pkg_live_cache), liveState, 0, false, null));
            int liveAction = busy ? 0 : liveHas ? R.string.local_pkg_switch : R.string.local_pkg_generate;
            View.OnClickListener liveActionListener = null;
            if (!busy) liveActionListener = liveHas ? view -> switchMode(liveUrl) : view -> generateLive(liveConfig);
            binding.content.addView(entryRow(getString(R.string.local_pkg_live_mode), LocalPackageManager.isLocalMode(liveUrl) ? getString(R.string.local_pkg_mode_local) : getString(R.string.local_pkg_mode_online), liveAction, false, liveActionListener));
        }
        binding.content.addView(entryRow(getString(R.string.local_pkg_mode), LocalPackageManager.isLocalMode(url) ? getString(R.string.local_pkg_mode_local) : getString(R.string.local_pkg_mode_online), has ? R.string.local_pkg_switch : 0, false, has && !busy ? view -> switchMode(url) : null));
        binding.content.addView(sectionTitle(R.string.local_pkg_actions));
        binding.content.addView(entryRow(getString(R.string.local_pkg_generate), getString(R.string.local_pkg_generate_desc), R.string.local_pkg_generate, false, busy ? null : view -> generate()));
        binding.content.addView(entryRow(getString(R.string.local_pkg_update), getString(R.string.local_pkg_update_desc), R.string.local_pkg_update, false, busy || !has ? null : view -> update()));
        binding.content.addView(sourceTestRow(has, manifest));
        binding.content.addView(entryRow(getString(R.string.local_pkg_delete), getString(R.string.local_pkg_delete_desc), R.string.local_pkg_delete, true, busy || !has ? null : view -> delete()));
    }

    private String summary(boolean has) {
        if (!has) return getString(R.string.local_pkg_none);
        String url = activeUrl();
        LocalPackageManager.Manifest manifest = LocalPackageManager.info(url);
        String mode = LocalPackageManager.isLocalMode(url) ? getString(R.string.local_pkg_mode_local) : getString(R.string.local_pkg_mode_online);
        if (has && manifest != null && manifest.stale) {
            return getString(R.string.local_pkg_summary, mode, manifest.okCount, manifest.totalCount) + " · " + getString(R.string.local_pkg_stale_warning);
        }
        return mode;
    }

    private String activeUrl() {
        Config config = VodConfig.get().getConfig();
        return config == null ? "" : config.getUrl();
    }

    private void generate() {
        if (busy) return;
        Config config = VodConfig.get().getConfig();
        if (config == null || config.isEmpty()) return;
        busy = true;
        render();
        PermissionUtil.requestFile(this, granted -> {
            if (!granted) {
                busy = false;
                refresh();
                Notify.show(R.string.local_pkg_permission_required);
                return;
            }
            generateGranted(config);
        });
    }

    private void generateGranted(Config config) {
        String url = config.getUrl();
        // 本地模式下 load 直接读本地包、不触发快照——“生成”必须临时切到在线路径强制重建，
        // 完成后恢复原模式。这正是“本地包坏了要切回在线源重新生成”痛点的修复。
        boolean wasLocal = LocalPackageManager.isLocalMode(url);
        if (wasLocal) LocalPackageManager.setLocalMode(url, false);
        pendingSnapshot = true;
        // 快照是异步后台任务：必须等它真正落地（或失败）再提示，load 成功只代表配置拉取成功。
        LocalPackageManager.setSnapshotListener(url, ok -> {
            if (!pendingSnapshot) return;
            pendingSnapshot = false;
            busy = false;
            restoreMode(url, wasLocal);
            refresh();
            Notify.show(ok && LocalPackageManager.exists(url) ? R.string.local_pkg_done : R.string.local_pkg_failed);
        });
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                // 快照监听未触发但包已完整（内容未变跳过等场景）：直接按完成处理
                if (pendingSnapshot && LocalPackageManager.exists(url)) {
                    pendingSnapshot = false;
                    busy = false;
                    restoreMode(url, wasLocal);
                    Notify.show(R.string.local_pkg_done);
                    refresh();
                }
            }

            @Override
            public void error(String msg) {
                if (pendingSnapshot) {
                    pendingSnapshot = false;
                    LocalPackageManager.setSnapshotListener(null, null);
                    busy = false;
                    restoreMode(url, wasLocal);
                    refresh();
                }
                if (!msg.isEmpty()) Notify.show(msg);
            }
        });
    }

    private void restoreMode(String url, boolean wasLocal) {
        if (wasLocal) LocalPackageManager.setLocalMode(url, true);
    }

    private void update() {
        if (busy) return;
        Config config = VodConfig.get().getConfig();
        if (config == null || config.isEmpty()) return;
        busy = true;
        render();
        PermissionUtil.requestFile(this, granted -> {
            if (!granted) {
                busy = false;
                refresh();
                Notify.show(R.string.local_pkg_permission_required);
                return;
            }
            String url = config.getUrl();
            LocalPackageManager.forceRefreshAsync(config, (success, changed) -> {
                if (!success || !LocalPackageManager.exists(url)) {
                    busy = false;
                    Notify.show(R.string.local_pkg_update_failed);
                    refresh();
                    return;
                }
                if (!changed) {
                    busy = false;
                    Notify.show(R.string.local_pkg_up_to_date);
                    refresh();
                    return;
                }
                Notify.show(R.string.local_pkg_updated);
                // 快照被重写：重载拿新站点表，再后台探测一轮并自动剔除失效源
                reloadThenTest(url);
            });
        });
    }

    private void reloadThenTest(String url) {
        Config config = VodConfig.get().getConfig();
        if (config == null || config.isEmpty()) {
            busy = false;
            refresh();
            return;
        }
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                busy = false;
                refresh();
                autoTestAndPrune(url);
            }

            @Override
            public void error(String msg) {
                busy = false;
                refresh();
            }
        });
    }

    /** 后台探测本地包全部站点并自动剔除失效源；对话框关掉也能跑完，结果 Toast 通知。 */
    private void autoTestAndPrune(String url) {
        LocalPackageManager.Manifest manifest = LocalPackageManager.info(url);
        if (manifest == null) return;
        String jsonMd5 = manifest.jsonMd5;
        List<Site> sites = LocalPackageManager.filterSitesForPackage(url, VodConfig.get().getSites());
        if (sites.isEmpty()) return;
        Notify.show(R.string.local_pkg_test_bg_started);
        SourceTester.test(sites, new SourceTester.Listener() {
            @Override
            public void onProgress(int done, int total, String name, boolean ok, String error) {
            }

            @Override
            public void onComplete(int okCount, int total, List<LocalPackageManager.Manifest.Item> items) {
                boolean saved = LocalPackageManager.recordTest(url, jsonMd5, items);
                int pruned = saved ? LocalPackageManager.pruneFailedSites(url, items) : 0;
                Notify.show(ResUtil.getString(R.string.local_pkg_test_bg_done, okCount, total, pruned));
                refresh();
                if (pruned > 0 && LocalPackageManager.isLocalMode(url)) reload();
            }
        });
    }

    private void generateLive(Config config) {
        if (busy || config == null || config.isEmpty()) return;
        busy = true;
        render();
        PermissionUtil.requestFile(this, granted -> {
            if (!granted) {
                busy = false;
                refresh();
                Notify.show(R.string.local_pkg_permission_required);
                return;
            }
            String url = config.getUrl();
            pendingSnapshot = true;
            LocalPackageManager.setSnapshotListener(url, ok -> {
                if (!pendingSnapshot) return;
                pendingSnapshot = false;
                busy = false;
                refresh();
                Notify.show(ok && LocalPackageManager.exists(url) ? R.string.local_pkg_done : R.string.local_pkg_failed);
            });
            LiveConfig.load(config, new Callback() {
                @Override
                public void success() {
                    if (pendingSnapshot && LocalPackageManager.exists(url)) {
                        pendingSnapshot = false;
                        LocalPackageManager.setSnapshotListener(null, null);
                        busy = false;
                        refresh();
                        Notify.show(R.string.local_pkg_done);
                    }
                }

                @Override
                public void error(String msg) {
                    if (pendingSnapshot) {
                        pendingSnapshot = false;
                        LocalPackageManager.setSnapshotListener(null, null);
                        busy = false;
                        refresh();
                    }
                    if (msg.isEmpty()) Notify.show(R.string.local_pkg_failed);
                    else Notify.show(msg);
                }
            });
        });
    }

    private void test() {
        if (busy) return;
        String url = activeUrl();
        LocalPackageManager.Manifest testedManifest = LocalPackageManager.info(url);
        if (testedManifest == null) return;
        String testedJsonMd5 = testedManifest.jsonMd5;
        List<Site> sites = LocalPackageManager.filterSitesForPackage(url, VodConfig.get().getSites());
        if (sites.isEmpty()) {
            Notify.show(R.string.local_pkg_test_no_sources);
            return;
        }
        busy = true;
        testing = true;
        testDone = 0;
        testTotal = sites.size();
        render();
        SourceTester.test(sites, new SourceTester.Listener() {
            @Override
            public void onProgress(int done, int total, String name, boolean ok, String error) {
                testDone = done;
                testTotal = total;
                refresh();
            }

            @Override
            public void onComplete(int okCount, int total, List<LocalPackageManager.Manifest.Item> items) {
                boolean saved = LocalPackageManager.recordTest(url, testedJsonMd5, items);
                // 测完即剔：失效源从当前包移除（不永久屏蔽，线上更新后会回归复测）
                int pruned = saved ? LocalPackageManager.pruneFailedSites(url, items) : 0;
                busy = false;
                testing = false;
                // The probe can finish after the dialog was dismissed; resolve text through
                // application resources instead of Fragment.getString() on a detached Fragment.
                Notify.show(saved ? ResUtil.getString(R.string.local_pkg_test_done_pruned, okCount, total, pruned) : ResUtil.getString(R.string.local_pkg_test_save_failed));
                refresh();
                if (pruned > 0 && LocalPackageManager.isLocalMode(url)) reload();
            }
        });
    }

    private void showSources() {
        String url = activeUrl();
        Context context = requireContext();
        LinearLayoutCompat rows = new LinearLayoutCompat(context);
        rows.setOrientation(LinearLayoutCompat.VERTICAL);
        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.addView(rows, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.min(dp(520), (int) (ResUtil.getScreenHeight(context) * 0.68f))));
        AlertDialog dialog = new MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_XCTV_DarkDialog)
                .setTitle(R.string.local_pkg_sources)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        renderSourceRows(url, rows, dialog);
        dialog.show();
    }

    private void renderSourceRows(String url, LinearLayoutCompat rows, AlertDialog dialog) {
        rows.removeAllViews();
        LocalPackageManager.Manifest manifest = LocalPackageManager.info(url);
        if (manifest == null || manifest.testTime == 0 || manifest.sites == null || manifest.sites.isEmpty()) {
            rows.addView(text(getString(R.string.local_pkg_untested), 14, color(R.color.dialog_dark_on_surface_variant), false));
            return;
        }
        for (LocalPackageManager.Manifest.Item item : manifest.sites) {
            if (item == null) continue;
            LinearLayoutCompat row = rowRoot();
            LinearLayoutCompat heading = header(row);
            heading.addView(text(item.name, 14, color(item.ok ? R.color.dialog_dark_primary : R.color.download_error), true), new LinearLayoutCompat.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            String details = getString(item.ok ? R.string.local_pkg_source_available : R.string.local_pkg_source_failed)
                    + " · " + getString(R.string.local_pkg_source_cost, item.cost);
            addDetail(row, details);
            if (!TextUtils.isEmpty(item.error)) addDetail(row, getString(R.string.local_pkg_source_error, item.error));
            else if (!item.ok) addDetail(row, getString(R.string.local_pkg_test_unknown_error));
            String siteKey = sourceKey(url, item);
            if (!item.ok && !TextUtils.isEmpty(siteKey)) {
                MaterialButton remove = actionButton(R.string.local_pkg_remove_failed, false, true);
                remove.setOnClickListener(view -> new MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_XCTV_DarkDialog)
                        .setMessage(getString(R.string.local_pkg_remove_confirm, item.name))
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.local_pkg_remove_failed, (confirm, which) -> {
                            boolean wasLocal = LocalPackageManager.isLocalMode(url);
                            if (!LocalPackageManager.removeFailedSite(url, siteKey, item.name)) {
                                Notify.show(R.string.local_pkg_remove_failed_error);
                                return;
                            }
                            Notify.show(R.string.local_pkg_removed);
                            refresh();
                            renderSourceRows(url, rows, dialog);
                            if (wasLocal) reload();
                        })
                        .show());
                LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
                params.topMargin = dp(6);
                row.addView(remove, params);
            }
            rows.addView(row);
        }
    }

    private View sourceTestRow(boolean has, LocalPackageManager.Manifest manifest) {
        LinearLayoutCompat root = rowRoot();
        boolean hasResult = manifest != null && manifest.testTime > 0;
        root.setFocusable(true);
        root.setClickable(hasResult && !busy);
        if (hasResult && !busy) root.setOnClickListener(view -> showSources());
        LinearLayoutCompat heading = header(root);
        heading.addView(text(getString(R.string.local_pkg_test), 15, color(R.color.dialog_dark_on_surface), true), new LinearLayoutCompat.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MaterialButton test = actionButton(R.string.local_pkg_test_button, false, false);
        test.setEnabled(has && !busy);
        test.setOnClickListener(view -> test());
        heading.addView(test, new LinearLayoutCompat.LayoutParams(dp(92), dp(36)));
        String detail;
        if (testing) detail = getString(R.string.local_pkg_test_progress, testDone, testTotal);
        else if (hasResult) detail = getString(R.string.local_pkg_test_result, manifest.okCount, manifest.totalCount);
        else detail = getString(R.string.local_pkg_test_desc);
        addDetail(root, detail);
        return root;
    }

    private String sourceKey(String url, LocalPackageManager.Manifest.Item item) {
        if (!TextUtils.isEmpty(item.key)) return item.key;
        String key = "";
        for (Site site : LocalPackageManager.filterSitesForPackage(url, VodConfig.get().getSites())) {
            if (!TextUtils.equals(site.getName(), item.name)) continue;
            if (!TextUtils.isEmpty(key)) return "";
            key = site.getKey();
        }
        return key;
    }

    private void switchMode(String url) {
        if (!LocalPackageManager.exists(url)) {
            Notify.show(R.string.local_pkg_need_generate);
            return;
        }
        if (!LocalPackageManager.setLocalMode(url, !LocalPackageManager.isLocalMode(url))) {
            Notify.show(R.string.local_pkg_mode_failed);
            return;
        }
        if (TextUtils.equals(url, activeUrl())) {
            reload();
        } else {
            reloadLive();
        }
    }

    private void delete() {
        LocalPackageManager.delete(activeUrl());
        Notify.show(R.string.local_pkg_deleted);
        // 不能 reload：在线重载成功会再次触发自动快照，删除立即被重建。
        // 内存里已加载的配置继续可用，下次真正重新拉取配置时才会重建本地包。
        refresh();
    }

    private void reload() {
        busy = true;
        refresh();
        Config config = VodConfig.get().getConfig();
        if (config == null || config.isEmpty()) {
            done();
            return;
        }
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                done();
            }

            @Override
            public void error(String msg) {
                done();
            }
        });
    }

    private void reloadLive() {
        busy = true;
        refresh();
        Config config = LiveConfig.get().getConfig();
        if (config == null || config.isEmpty()) {
            done();
            return;
        }
        LiveConfig.load(config, new Callback() {
            @Override
            public void success() {
                done();
            }

            @Override
            public void error(String msg) {
                done();
            }
        });
    }

    private void done() {
        busy = false;
        refresh();
    }

    private void refresh() {
        if (binding == null || !isAdded()) return;
        render();
    }

    private View sectionTitle(int text) {
        MaterialTextView view = text(getString(text), 12, color(R.color.dialog_dark_on_surface_variant), true);
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = binding.content.getChildCount() == 0 ? 0 : dp(12);
        view.setLayoutParams(params);
        return view;
    }

    private View entryRow(String title, String detail, int actionText, boolean danger, View.OnClickListener listener) {
        LinearLayoutCompat root = rowRoot();
        root.setFocusable(true);
        root.setClickable(true);
        root.setOnClickListener(listener);
        LinearLayoutCompat header = header(root);
        header.addView(text(title, 15, color(R.color.dialog_dark_on_surface), true), new LinearLayoutCompat.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (actionText != 0) {
            MaterialButton action = actionButton(actionText, false, danger);
            action.setOnClickListener(listener);
            header.addView(action, new LinearLayoutCompat.LayoutParams(dp(92), dp(36)));
        }
        addDetail(root, detail);
        return root;
    }

    private LinearLayoutCompat rowRoot() {
        LinearLayoutCompat root = new LinearLayoutCompat(requireContext());
        root.setOrientation(LinearLayoutCompat.VERTICAL);
        root.setPadding(dp(10), dp(9), dp(10), dp(9));
        root.setBackground(rowBackground());
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        root.setLayoutParams(params);
        return root;
    }

    private LinearLayoutCompat header(LinearLayoutCompat root) {
        LinearLayoutCompat header = new LinearLayoutCompat(requireContext());
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayoutCompat.HORIZONTAL);
        root.addView(header, new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return header;
    }

    private void addDetail(LinearLayoutCompat root, String value) {
        MaterialTextView view = text(value, 12, color(R.color.dialog_dark_on_surface_variant), false);
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(4);
        root.addView(view, params);
    }

    private MaterialTextView text(String value, int sp, int color, boolean bold) {
        MaterialTextView view = new MaterialTextView(requireContext());
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setSingleLine(false);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private MaterialButton actionButton(int text, boolean tonal, boolean danger) {
        MaterialButton button = new MaterialButton(requireContext());
        button.setText(text);
        button.setMinWidth(0);
        button.setMinHeight(dp(36));
        button.setMinimumHeight(dp(36));
        button.setPadding(dp(6), 0, dp(6), 0);
        ColorStateList bg = ContextCompat.getColorStateList(requireContext(), tonal ? R.color.dark_dialog_tonal_button_bg : R.color.dark_dialog_outlined_button_bg);
        ColorStateList fg = danger ? ColorStateList.valueOf(color(R.color.download_error)) : ContextCompat.getColorStateList(requireContext(), tonal ? R.color.dark_dialog_tonal_button_text : R.color.dark_dialog_outlined_button_text);
        button.setBackgroundTintList(bg);
        button.setTextColor(fg);
        if (!tonal) {
            button.setStrokeColor(ContextCompat.getColorStateList(requireContext(), R.color.dark_dialog_outlined_button_stroke));
            button.setStrokeWidth(dp(1));
        }
        return button;
    }

    private Drawable rowBackground() {
        StateListDrawable state = new StateListDrawable();
        state.addState(new int[]{android.R.attr.state_focused}, rowShape(color(R.color.dialog_dark_surface_container_high), color(R.color.dialog_dark_primary)));
        state.addState(new int[]{}, rowShape(color(R.color.dialog_dark_surface_container), color(R.color.dialog_dark_outline)));
        return state;
    }

    private GradientDrawable rowShape(int fill, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setStroke(dp(1), stroke);
        drawable.setCornerRadius(dp(6));
        return drawable;
    }

    private int color(int res) {
        return ContextCompat.getColor(requireContext(), res);
    }

    private String time(long millis) {
        return Formatters.DATE.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()));
    }

    private int dp(int value) {
        return ResUtil.dp2px(value);
    }
}
