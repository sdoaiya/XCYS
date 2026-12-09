package com.fongmi.android.tv.ui.dialog;

import android.graphics.Typeface;
import android.view.Gravity;
import android.view.LayoutInflater;

import androidx.appcompat.widget.LinearLayoutCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.databinding.DialogInterfaceRepairBinding;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.repair.ConfigRepairer;
import com.fongmi.android.tv.repair.EasyInterfaceSource;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 在线源修复：在线源加载失败时，从 E接口 的公开清单里找候选配置，逐个检测适配性，
 * 由用户选择是否切换。切换结果通过 {@link Config#save()} 保存在本地，即"本地覆盖"。
 */
public class InterfaceRepairDialog extends BaseAlertDialog {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3, runnable -> {
        Thread thread = new Thread(runnable, "interface-repair");
        thread.setDaemon(true);
        return thread;
    });

    private DialogInterfaceRepairBinding binding;
    private final Map<EasyInterfaceSource.Entry, MaterialTextView> details = new IdentityHashMap<>();
    private final Map<EasyInterfaceSource.Entry, MaterialButton> buttons = new IdentityHashMap<>();
    private final AtomicInteger tested = new AtomicInteger();
    private final AtomicInteger usable = new AtomicInteger();
    private int total;

    public static void show(FragmentActivity activity) {
        new InterfaceRepairDialog().show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogInterfaceRepairBinding.inflate(LayoutInflater.from(requireContext()));
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        return new MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_XCTV_DarkDialog).setView(getBinding().getRoot());
    }

    @Override
    protected void initView() {
        setWidth(0.8f);
        // 与源体检同一约束：内容区随屏高收缩，保证底部按钮在手机上可见可点。
        binding.contentScroll.setMaxHeight(Math.max(ResUtil.dp2px(160), Math.min(ResUtil.dp2px(480), (int) (ResUtil.getScreenHeight(requireContext()) * 0.40f))));
        binding.summary.setText(R.string.repair_loading);
        binding.negative.setOnClickListener(view -> dismiss());
        Task.execute(() -> {
            List<EasyInterfaceSource.Entry> entries = EasyInterfaceSource.list();
            App.post(() -> {
                if (isAdded()) render(entries);
            });
        });
    }

    private void render(List<EasyInterfaceSource.Entry> entries) {
        if (!isAdded()) return;
        binding.content.removeAllViews();
        details.clear();
        buttons.clear();
        if (entries.isEmpty()) {
            binding.summary.setText(R.string.repair_empty);
            return;
        }
        total = entries.size();
        tested.set(0);
        usable.set(0);
        binding.summary.setText(getString(R.string.repair_progress, 0, total, 0));
        String current = VodConfig.get().getConfig().getUrl();
        for (EasyInterfaceSource.Entry entry : entries) {
            LinearLayoutCompat root = row();
            LinearLayoutCompat header = new LinearLayoutCompat(requireContext());
            header.setOrientation(LinearLayoutCompat.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            root.addView(header, new LinearLayoutCompat.LayoutParams(LinearLayoutCompat.LayoutParams.MATCH_PARENT, LinearLayoutCompat.LayoutParams.WRAP_CONTENT));
            MaterialTextView name = text(entry.getName(), 14, R.color.dialog_dark_on_surface, true);
            header.addView(name, new LinearLayoutCompat.LayoutParams(0, LinearLayoutCompat.LayoutParams.WRAP_CONTENT, 1));
            MaterialButton use = useButton();
            header.addView(use, new LinearLayoutCompat.LayoutParams(ResUtil.dp2px(72), ResUtil.dp2px(34)));
            MaterialTextView detail = text(entry.getHost() + " · " + getString(R.string.repair_checking), 12, R.color.dialog_dark_on_surface_variant, false);
            detail.setPadding(0, ResUtil.dp2px(4), 0, 0);
            root.addView(detail, new LinearLayoutCompat.LayoutParams(LinearLayoutCompat.LayoutParams.MATCH_PARENT, LinearLayoutCompat.LayoutParams.WRAP_CONTENT));
            binding.content.addView(root);
            details.put(entry, detail);
            buttons.put(entry, use);
            if (entry.getUrl().equals(current)) {
                use.setText(R.string.repair_current);
                use.setEnabled(false);
                detail.setText(entry.getHost() + " · " + getString(R.string.repair_current_detail));
                bump(false);
            } else {
                test(entry);
            }
        }
    }

    private MaterialButton useButton() {
        MaterialButton button = new MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(R.string.repair_use);
        button.setTextSize(12);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setInsetLeft(0);
        button.setInsetRight(0);
        button.setPadding(0, 0, 0, 0);
        button.setEnabled(false);
        return button;
    }

    private void test(EasyInterfaceSource.Entry entry) {
        buttons.get(entry).setOnClickListener(view -> confirm(entry));
        POOL.execute(() -> {
            ConfigRepairer.TestResult result = ConfigRepairer.test(entry);
            // 检测在对话框关闭后仍会完成，回调必须确认 Fragment 还挂着；否则 getString/requireContext
            // 会抛 "not attached to a context"（2026-12-06 实机崩溃）。
            App.post(() -> {
                if (isAdded()) bind(entry, result);
            });
        });
    }

    private void bind(EasyInterfaceSource.Entry entry, ConfigRepairer.TestResult result) {
        if (!isAdded()) return;
        MaterialTextView detail = details.get(entry);
        MaterialButton use = buttons.get(entry);
        if (detail == null || use == null) return;
        String status;
        if (!result.ok) {
            status = getString(R.string.repair_fail, result.error);
            detail.setTextColor(ContextCompat.getColor(requireContext(), R.color.download_error));
        } else if (result.probed && !result.probeOk) {
            // 配置能解析、站点也在，但首站探测失败：仍允许切换，由用户实际使用确认。
            status = getString(R.string.repair_parsed_only, result.sites);
            detail.setTextColor(ContextCompat.getColor(requireContext(), R.color.dialog_dark_on_surface_variant));
        } else {
            status = getString(R.string.repair_ok, result.sites);
            detail.setTextColor(ContextCompat.getColor(requireContext(), R.color.dialog_dark_primary));
        }
        detail.setText(entry.getHost() + " · " + status + " · " + result.cost + "ms");
        use.setEnabled(result.ok);
        bump(result.ok);
    }

    private void bump(boolean ok) {
        if (ok) usable.incrementAndGet();
        int done = tested.incrementAndGet();
        if (done <= total) binding.summary.setText(getString(R.string.repair_progress, done, total, usable.get()));
    }

    private void confirm(EasyInterfaceSource.Entry entry) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.repair_confirm_title)
                .setMessage(getString(R.string.repair_confirm_message, entry.getName()))
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> switchTo(entry))
                .show();
    }

    private void switchTo(EasyInterfaceSource.Entry entry) {
        Notify.show(R.string.repair_switching);
        Config config = Config.find(entry.getUrl(), entry.getName(), 0).save();
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                Notify.show(ResUtil.getString(R.string.repair_switch_ok, entry.getName()));
                dismissAllowingStateLoss();
            }

            @Override
            public void error(String msg) {
                Notify.show(ResUtil.getString(R.string.repair_switch_fail, msg));
            }
        });
    }

    private LinearLayoutCompat row() {
        LinearLayoutCompat root = new LinearLayoutCompat(requireContext());
        root.setOrientation(LinearLayoutCompat.VERTICAL);
        int pad = ResUtil.dp2px(10);
        root.setPadding(pad, pad, pad, pad);
        LinearLayoutCompat.LayoutParams params = new LinearLayoutCompat.LayoutParams(LinearLayoutCompat.LayoutParams.MATCH_PARENT, LinearLayoutCompat.LayoutParams.WRAP_CONTENT);
        params.topMargin = ResUtil.dp2px(4);
        root.setLayoutParams(params);
        return root;
    }

    private MaterialTextView text(String value, int size, int colorRes, boolean bold) {
        MaterialTextView view = new MaterialTextView(requireContext());
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(ContextCompat.getColor(requireContext(), colorRes));
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }
}