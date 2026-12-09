package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;

import java.util.Arrays;

/** TV 端 OSD：触摸不可取消、show 后首行聚焦、勾选后焦点留在当前行、面板更高。 */
public final class PlayerOsdDialog extends BasePlayerOsdDialog {

    public static void show(FragmentActivity activity, String[] items, boolean[] checked, Callback callback) {
        for (Fragment fragment : activity.getSupportFragmentManager().getFragments()) {
            if (fragment instanceof PlayerOsdDialog) return;
        }
        PlayerOsdDialog dialog = new PlayerOsdDialog();
        dialog.setItems(items, checked, callback);
        dialog.show(activity.getSupportFragmentManager(), PlayerOsdDialog.class.getSimpleName());
    }

    @Override
    protected boolean cancelOnTouchOutside() {
        return false;
    }

    @Override
    protected float portraitHeightRatio() {
        return 0.72f;
    }

    @Override
    protected void onDialogCreated(Dialog dialog) {
        dialog.setOnShowListener(view -> postFocusFirst());
    }

    @Override
    protected void onBindRow(@NonNull ViewHolder holder) {
        holder.binding.visible.setNextFocusLeftId(R.id.visible);
        holder.binding.visible.setNextFocusRightId(R.id.visible);
    }

    @Override
    protected void onToggled(int position) {
        focusRow(position);
    }
}
