package com.fongmi.android.tv.ui.dialog;

import android.text.TextUtils;
import android.view.LayoutInflater;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogDanmakuBlockBinding;
import com.fongmi.android.tv.utils.DanmakuBlockStore;
import com.fongmi.android.tv.utils.Notify;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.List;

/** 弹幕屏蔽词编辑：每行一个关键词，contains 匹配（忽略大小写），对 JSON 弹幕在解析时过滤。 */
public class DanmakuBlockDialog extends BaseAlertDialog {

    private DialogDanmakuBlockBinding binding;

    public static void show(androidx.fragment.app.FragmentActivity activity) {
        new DanmakuBlockDialog().show(activity.getSupportFragmentManager(), null);
    }

    @Override
    protected ViewBinding getBinding() {
        return binding = DialogDanmakuBlockBinding.inflate(LayoutInflater.from(requireContext()));
    }

    @Override
    protected MaterialAlertDialogBuilder getBuilder() {
        // getBinding() must run first: onCreateDialog() calls this before initView(), so a bare
        // binding.getRoot() dereferences null and crashes any restore of this dialog.
        return new MaterialAlertDialogBuilder(requireActivity(), R.style.ThemeOverlay_XCTV_DarkDialog).setView(getBinding().getRoot());
    }

    @Override
    protected void initView() {
        binding.input.setText(String.join("\n", DanmakuBlockStore.get()));
        binding.positive.setOnClickListener(view -> onSave());
        binding.negative.setOnClickListener(view -> dismiss());
    }

    private void onSave() {
        TextInputEditText input = binding.input;
        String text = input.getText() == null ? "" : input.getText().toString();
        List<String> words = new ArrayList<>();
        for (String line : text.split("\n")) if (!TextUtils.isEmpty(line.trim())) words.add(line.trim());
        DanmakuBlockStore.save(words);
        Notify.show(R.string.danmaku_block_saved);
        dismiss();
    }
}
