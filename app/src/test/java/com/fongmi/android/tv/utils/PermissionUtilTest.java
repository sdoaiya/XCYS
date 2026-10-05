package com.fongmi.android.tv.utils;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PermissionUtilTest {

    @Test
    public void blocksExtensionPermissionLaunchWithoutBlockingLocalFilesOrOtherIntents() {
        StackTraceElement[] extension = {new StackTraceElement("com.github.catvod.spider.AwInit", "checkPermission", "AwInit.java", 727)};
        StackTraceElement[] host = {new StackTraceElement("com.fongmi.android.tv.utils.PermissionUtil", "requestFile", "PermissionUtil.java", 58)};
        String appSettings = "android.settings.MANAGE_APP_ALL_FILES_ACCESS_PERMISSION";
        String allSettings = "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION";

        assertTrue(PermissionUtil.shouldBlockFileSettings(appSettings, extension));
        assertTrue(PermissionUtil.shouldBlockFileSettings(allSettings, extension));
        assertFalse(PermissionUtil.shouldBlockFileSettings(appSettings, host));
        assertFalse(PermissionUtil.shouldBlockFileSettings(allSettings, host));
        assertFalse(PermissionUtil.shouldBlockFileSettings("android.intent.action.VIEW", extension));
        assertFalse(PermissionUtil.shouldBlockFileSettings(null, extension));
    }
}
