package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.DialogFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.AdapterPlayerOsdBinding;
import com.fongmi.android.tv.databinding.DialogPlayerOsdBinding;
import com.fongmi.android.tv.utils.ResUtil;

import java.util.Arrays;

/**
 * 点播 OSD 开关列表对话框的双端公共实现。布局已下沉 main；flavor 只保留各自差异：
 * TV 端（触摸不可取消、焦点管理、更高的面板）、手机端（触摸取消、无焦点处理）。
 */
public abstract class BasePlayerOsdDialog extends DialogFragment {

    protected DialogPlayerOsdBinding binding;
    protected OptionAdapter adapter;
    private String[] items;
    private boolean[] checked;
    private Callback callback;

    public interface Callback {

        void onApply(boolean[] checked);
    }

    protected void setItems(String[] items, boolean[] checked, Callback callback) {
        this.items = items == null ? new String[0] : Arrays.copyOf(items, items.length);
        this.checked = checked == null ? new boolean[0] : Arrays.copyOf(checked, checked.length);
        this.callback = callback;
    }

    protected boolean cancelOnTouchOutside() {
        return true;
    }

    /** 竖屏下面板高度占屏比；TV 端留更多空间给遥控器焦点导航。 */
    protected float portraitHeightRatio() {
        return 0.66f;
    }

    /** 对话框创建后的 flavor 补充设置（如 TV 端的 show 监听做首行聚焦）。 */
    protected void onDialogCreated(Dialog dialog) {
    }

    /** 行内控件的 flavor 补充绑定（如 TV 端的焦点链固定）。 */
    protected void onBindRow(ViewHolder holder) {
    }

    /** 勾选切换后的 flavor 补充动作（如 TV 端把焦点留在当前行）。 */
    protected void onToggled(int position) {
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        binding = DialogPlayerOsdBinding.inflate(LayoutInflater.from(requireContext()));
        Dialog dialog = new Dialog(requireContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(binding.getRoot());
        dialog.setCanceledOnTouchOutside(cancelOnTouchOutside());
        if (items == null) items = new String[0];
        if (checked == null) checked = new boolean[0];
        initView();
        binding.close.setOnClickListener(view -> dismiss());
        onDialogCreated(dialog);
        return dialog;
    }

    @Override
    public void onStart() {
        super.onStart();
        Dialog dialog = getDialog();
        Window window = dialog == null ? null : dialog.getWindow();
        if (window == null) return;
        int screenWidth = ResUtil.getScreenWidth(requireContext());
        int screenHeight = ResUtil.getScreenHeight(requireContext());
        boolean land = ResUtil.isLand(requireContext());
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = (int) (screenWidth * (land ? 0.56f : 0.92f));
        params.height = (int) (screenHeight * (land ? 0.9f : portraitHeightRatio()));
        params.dimAmount = 0.58f;
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.getDecorView().setPadding(0, 0, 0, 0);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setAttributes(params);
        window.setLayout(params.width, params.height);
    }

    private void initView() {
        adapter = new OptionAdapter();
        binding.recycler.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recycler.setItemAnimator(null);
        binding.recycler.setAdapter(adapter);
    }

    private void notifyChanged() {
        Callback apply = callback;
        if (apply != null) apply.onApply(Arrays.copyOf(checked, checked.length));
    }

    protected void postFocusFirst() {
        binding.recycler.post(() -> {
            if (adapter != null) focusRow(0);
            else binding.recycler.requestFocus();
        });
    }

    protected void focusRow(int position) {
        if (position < 0 || adapter == null || position >= adapter.getItemCount()) {
            binding.recycler.requestFocus();
            return;
        }
        binding.recycler.post(() -> requestFocus(position, true));
    }

    private void requestFocus(int position, boolean allowScroll) {
        RecyclerView.ViewHolder viewHolder = binding.recycler.findViewHolderForAdapterPosition(position);
        if (!(viewHolder instanceof ViewHolder holder)) {
            if (allowScroll) {
                RecyclerView.LayoutManager layoutManager = binding.recycler.getLayoutManager();
                if (layoutManager instanceof LinearLayoutManager manager) manager.scrollToPositionWithOffset(position, binding.recycler.getPaddingTop());
                else binding.recycler.scrollToPosition(position);
                binding.recycler.post(() -> requestFocus(position, false));
            }
            return;
        }
        if (!holder.binding.visible.requestFocus()) binding.recycler.requestFocus();
    }

    protected class OptionAdapter extends RecyclerView.Adapter<ViewHolder> {

        OptionAdapter() {
            setHasStableIds(true);
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(AdapterPlayerOsdBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            boolean visible = checked[position];
            holder.binding.name.setText(items[position]);
            holder.binding.name.setAlpha(visible ? 1f : 0.55f);
            holder.binding.visible.setImageResource(visible ? R.drawable.ic_player_button_visible : R.drawable.ic_player_button_hidden);
            holder.binding.visible.setContentDescription(getString(visible ? R.string.setting_show : R.string.setting_hide));
            holder.binding.visible.setSelected(visible);
            holder.binding.visible.setActivated(visible);
            holder.binding.root.setOnClickListener(view -> toggle(holder.getBindingAdapterPosition()));
            holder.binding.visible.setOnClickListener(view -> toggle(holder.getBindingAdapterPosition()));
            onBindRow(holder);
        }

        @Override
        public int getItemCount() {
            return Math.min(items.length, checked.length);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        private void toggle(int position) {
            if (position == RecyclerView.NO_POSITION || position < 0 || position >= getItemCount()) return;
            checked[position] = !checked[position];
            notifyItemChanged(position);
            onToggled(position);
            notifyChanged();
        }
    }

    protected static class ViewHolder extends RecyclerView.ViewHolder {

        protected final AdapterPlayerOsdBinding binding;

        ViewHolder(AdapterPlayerOsdBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
