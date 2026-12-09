package com.fongmi.android.tv.ui.dialog;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

/** 手机端 OSD：触摸取消即可关，无焦点处理；公共实现在 BasePlayerOsdDialog。 */
public final class PlayerOsdDialog extends BasePlayerOsdDialog {

    public static void show(Fragment fragment, String[] items, boolean[] checked, Callback callback) {
        for (Fragment child : fragment.getChildFragmentManager().getFragments()) {
            if (child instanceof PlayerOsdDialog) return;
        }
        PlayerOsdDialog dialog = new PlayerOsdDialog();
        dialog.setItems(items, checked, callback);
        dialog.show(fragment.getChildFragmentManager(), PlayerOsdDialog.class.getSimpleName());
    }
}
