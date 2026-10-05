package com.fongmi.android.tv.utils;

import android.content.Context;
import android.os.Process;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;

/**
 * jar 拉起的引擎子进程（pvideo-*，例如弹幕服务绑定 127.0.0.1:1314）在应用被强停或覆盖安装后
 * 会残留数秒才被系统回收；新实例的引擎抢绑固定端口失败后不再重试，弹幕等本地服务整场失效。
 * 主进程启动时清掉上一实例遗留的引擎进程，把端口让给本次会话。
 */
public final class EngineJanitor {

    private static final String ENGINE_PREFIX = "pvideo";

    public static void cleanupPreviousInstance(Context context) {
        if (!isMainProcess(context)) return;
        File[] processes = new File("/proc").listFiles(file -> isNumeric(file.getName()));
        if (processes == null) return;
        int self = Process.myPid();
        for (File process : processes) {
            try {
                int pid = Integer.parseInt(process.getName());
                if (pid == self) continue;
                String command = commandLine(pid);
                if (command.isEmpty() || !basename(command).startsWith(ENGINE_PREFIX)) continue;
                // killProcess is silently ignored for foreign uids on modern kernels but can
                // still reach other apps' processes on rooted/legacy devices; only ever touch
                // processes owned by this uid.
                if (!isOwnUid(pid)) continue;
                Process.killProcess(pid);
            } catch (Exception ignored) {
            }
        }
    }

    private static boolean isOwnUid(int pid) {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/" + pid + "/status"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("Uid:")) continue;
                String[] parts = line.split("\\s+");
                return parts.length > 1 && Integer.parseInt(parts[1].trim()) == Process.myUid();
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean isMainProcess(Context context) {
        return context.getPackageName().equals(commandLine(Process.myPid()));
    }

    private static String commandLine(int pid) {
        try (FileInputStream input = new FileInputStream(new File("/proc/" + pid + "/cmdline"))) {
            byte[] buffer = new byte[512];
            int count = input.read(buffer);
            if (count <= 0) return "";
            int end = 0;
            while (end < count && buffer[end] != 0) end++;
            return new String(buffer, 0, end, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static String basename(String command) {
        int index = command.lastIndexOf('/');
        return index >= 0 ? command.substring(index + 1) : command;
    }

    private static boolean isNumeric(String name) {
        if (name == null || name.isEmpty()) return false;
        for (int i = 0; i < name.length(); i++) if (!Character.isDigit(name.charAt(i))) return false;
        return true;
    }
}
