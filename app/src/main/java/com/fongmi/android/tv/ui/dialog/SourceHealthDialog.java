package com.fongmi.android.tv.ui.dialog;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.LayoutInflater;

import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.databinding.DialogSourceHealthBinding;
import com.fongmi.android.tv.utils.LocalPackageManager;
import com.fongmi.android.tv.setting.SiteHealthStore;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.SourceTester;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 源体检仪表盘：全源健康画像（SiteHealthStore 被动统计）+ 主动探测（SourceTester 并发
 * homeContent）。行在打开时一次性构建、测试中就地更新文本，不做全量重建，TV 焦点零扰动。
 *
 * <p>这是全应用唯一的探测入口：本地包对话框的「测源」也打开这里（限定为包内源），
 * 探测完成后在同一处写回本地包 manifest 并剔除失效源，避免两个入口各打一遍源站。</p>
 */
public class SourceHealthDialog extends BaseAlertDialog {

    private DialogSourceHealthBinding binding;
    private final Map<String, MaterialTextView> details = new HashMap<>();
    private List<Site> sites;
    private boolean testing;
    private String packageUrl;
    private Runnable onPruned;

    public static void show(FragmentActivity activity) {
        new SourceHealthDialog().show(activity.getSupportFragmentManager(), null);
    }

    /** 本地包视角：只测包内源，体检完成后写回 manifest 并剔除失效源。 */
    public static void showLocal(FragmentActivity activity, String packageUrl, Runnable onPruned) {
        SourceHealthDialog dialog = new SourceHealthDialog();
        dialog.packageUrl = packageUrl;
        dialog.onPruned = onPruned;
        dialog.show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogSourceHealthBinding.inflate(LayoutInflater.from(requireContext()));
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        // getBinding() must run first: onCreateDialog() calls this before initView(), so a bare
        // binding.getRoot() dereferences null and crashes any restore of this dialog.
        return new MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_XCTV_DarkDialog).setView(getBinding().getRoot());
    }

    @Override
    protected void initView() {
        setWidth(0.72f);
        // 手机 360x640dp：标题/说明/入口/按钮合计约 170dp，内容区若固定 520dp 会把底部按钮顶出屏幕，
        // 「开始体检」就点不到了。按屏高留出余量，桌面/电视仍可拿到 520dp。
        binding.contentScroll.setMaxHeight(Math.max(ResUtil.dp2px(160), Math.min(ResUtil.dp2px(520), (int) (ResUtil.getScreenHeight(requireContext()) * 0.40f))));
        sites = isLocalMode()
                ? LocalPackageManager.filterSitesForPackage(packageUrl, VodConfig.get().getSites())
                : VodConfig.get().getSites().stream().filter(site -> !site.isEmpty()).toList();
        binding.summary.setText(getString(isLocalMode() ? R.string.health_local_count : R.string.health_site_count, sites.size()));
        binding.positive.setText(isLocalMode() ? R.string.health_test_prune : R.string.health_start);
        render();
    }

    private boolean isLocalMode() {
        return packageUrl != null;
    }

    @Override
    protected void initEvent() {
        binding.negative.setOnClickListener(view -> dismiss());
        binding.positive.setOnClickListener(view -> startTest());
        binding.repair.setOnClickListener(view -> InterfaceRepairDialog.show(requireActivity()));
    }

    private void render() {
        binding.content.removeAllViews();
        details.clear();
        for (Site site : sites) {
            LinearLayoutCompat root = row();
            root.setTag(site.getKey());
            LinearLayoutCompat heading = header(root);
            heading.addView(text(site.getName(), 14, R.color.dialog_dark_on_surface, true), stretch());
            String stats = SiteHealthStore.describe(site);
            MaterialTextView detail = text(stats.isEmpty() ? getString(R.string.health_site_unknown) : stats, 12, R.color.dialog_dark_on_surface_variant, false);
            heading.addView(detail, wrap());
            binding.content.addView(root);
            details.put(site.getKey(), detail);
        }
    }

    private void startTest() {
        if (testing || sites.isEmpty()) {
            if (!testing && sites.isEmpty()) Notify.show(R.string.local_pkg_test_no_sources);
            return;
        }
        testing = true;
        binding.positive.setEnabled(false);
        binding.summary.setText(getString(R.string.health_testing, 0, sites.size()));
        SourceTester.test(sites, new SourceTester.Listener() {
            @Override
            public void onProgress(int done, int total, String name, boolean ok, String error) {
                // name 为空是开场哨（0/total），此时没有行可更新；对话框关闭后回调仍在继续，
                // Fragment 已脱离时不能再碰 getString/binding。
                if (name.isEmpty() || !isAdded()) return;
                binding.summary.setText(getString(R.string.health_testing, done, total));
                MaterialTextView detail = detailByName(name);
                if (detail == null) return;
                detail.setText(ok ? getString(R.string.health_site_pass) : getString(R.string.health_site_fail, error));
                detail.setTextColor(color(ok ? R.color.dialog_dark_primary : R.color.download_error));
            }

            @Override
            public void onComplete(int ok, int total, List<LocalPackageManager.Manifest.Item> items) {
                testing = false;
                // 本地包的写回/剔源不依赖对话框界面，关闭后也要完成（与 SourceTester 的"关掉也落盘"一致）。
                if (isLocalMode()) prune(ok, total, items);
                if (!isAdded()) return;
                binding.positive.setEnabled(true);
                binding.summary.setText(getString(R.string.health_done, ok, total));
                // 完成后补上耗时明细（onProgress 回调不带 cost，只有这里拿得到全量结果）
                for (LocalPackageManager.Manifest.Item item : items) {
                    MaterialTextView detail = detailByName(item.name);
                    if (detail == null) continue;
                    detail.setText(item.ok ? getString(R.string.health_site_ok, item.cost) : getString(R.string.health_site_fail, item.error));
                    detail.setTextColor(color(item.ok ? R.color.dialog_dark_primary : R.color.download_error));
                }
            }
        });
    }

    /** 本地包视角：把这一轮结果写回 manifest，并剔除失效源（与本地包对话框原来的测源行为一致）。 */
    private void prune(int ok, int total, List<LocalPackageManager.Manifest.Item> items) {
        LocalPackageManager.Manifest manifest = LocalPackageManager.info(packageUrl);
        String jsonMd5 = manifest == null ? "" : manifest.jsonMd5;
        boolean saved = LocalPackageManager.recordTest(packageUrl, jsonMd5, items);
        int pruned = saved ? LocalPackageManager.pruneFailedSites(packageUrl, items) : 0;
        Notify.show(saved ? ResUtil.getString(R.string.health_prune_done, ok, total, pruned) : ResUtil.getString(R.string.local_pkg_test_save_failed));
        if (onPruned != null) onPruned.run();
    }

    private MaterialTextView detailByName(String name) {
        for (Site site : sites) if (site.getName().equals(name)) return details.get(site.getKey());
        return null;
    }

    private LinearLayoutCompat row() {
        LinearLayoutCompat root = new LinearLayoutCompat(requireContext());
        root.setOrientation(LinearLayoutCompat.VERTICAL);
        root.setPadding(dp(10), dp(9), dp(10), dp(9));
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(LinearLayoutCompat.LayoutParams.MATCH_PARENT, LinearLayoutCompat.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(4);
        root.setLayoutParams(params);
        return root;
    }

    private LinearLayoutCompat header(LinearLayoutCompat root) {
        LinearLayoutCompat header = new LinearLayoutCompat(requireContext());
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayoutCompat.HORIZONTAL);
        root.addView(header, new LinearLayoutCompat.LayoutParams(LinearLayoutCompat.LayoutParams.MATCH_PARENT, LinearLayoutCompat.LayoutParams.WRAP_CONTENT));
        return header;
    }

    private MaterialTextView text(String value, int size, int colorRes, boolean bold) {
        MaterialTextView view = new MaterialTextView(requireContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color(colorRes));
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private LinearLayoutCompat.LayoutParams stretch() {
        return new LinearLayoutCompat.LayoutParams(0, LinearLayoutCompat.LayoutParams.WRAP_CONTENT, 1);
    }

    private LinearLayoutCompat.LayoutParams wrap() {
        return new LinearLayoutCompat.LayoutParams(LinearLayoutCompat.LayoutParams.WRAP_CONTENT, LinearLayoutCompat.LayoutParams.WRAP_CONTENT);
    }

    private int color(int res) {
        return ContextCompat.getColor(requireContext(), res);
    }

    private int dp(int value) {
        return ResUtil.dp2px(value);
    }
}
