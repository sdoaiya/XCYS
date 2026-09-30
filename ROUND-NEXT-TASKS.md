# 下一轮任务清单

- [x] 详情页收藏入口：手机端详情头部加入收藏胶囊；复用 `onKeep` / `checkKeepImg` 同步收藏状态，控件 ID 使用 `keepPill*` 避免与控制层 include 冲突。
- [x] 收藏入口交互实机验收：MuMu 64 位安装后进入「主角」详情，胶囊由「收藏」切换为「已收藏」，再次点击恢复「收藏」，测试后恢复原状态。证据见 `ui-verify/exit-phone-kept.xml` 和 `exit-phone-unkept.xml`。
- [x] TV 设置页卡片式：Leanback 主设置页五个分组已加非焦点分组卡片；原控件 ID、selector 与焦点顺序保留。
- [x] 下载方案：详见 [DOWNLOAD-PLAN.md](DOWNLOAD-PLAN.md)，含 P0 播放解析复用验证、Room v39、加密 headers、前台单队列、可靠 Range 续传、任务 UI、分期估时和验收标准。
- [x] 构建与静态核验：手机端/Leanback debug 与 release 均构建成功；Leanback XML 可解析，34 个 binding ID 与基线一致且 focusable 数量未变；MuMu ADB 已连通，两个 release APK 均原位安装成功。
- [x] MuMu 启动退出修复：同一 release APK 使用 `--abi armeabi-v7a` 时复现 `EXIT_SELF/status=1`，使用 `--abi arm64-v8a` 原位安装后恢复。手机和 TV 各连续三次冷启动通过，随后数分钟操作期间两个进程均存活；保留应用数据。详见 `ui-verify/EXIT-SELF-FIX.md`。
- [x] TV 设置页实机验收：五组卡片布局已进入页面查看，方向键从内容配置跨组移动到「增强功能」且焦点可见。截图见 `ui-verify/exit-tv-settings.png`。
