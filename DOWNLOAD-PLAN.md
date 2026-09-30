# 详情页下载功能方案

## 本轮决策

下载入口可以先按当前选中的剧集进入任务，但下载能力拆成两期：第一期只做 HTTP(S) 单文件（MP4、MKV、WebM 等）下载与本地回放；HLS、DASH、DRM、网页嗅探下载和公共目录导出不纳入第一期。详情页按钮只对已解析出可下载单文件 URL 的剧集启用。解析出 DRM、HLS/DASH 或不支持协议时，明确提示暂不支持，不尝试把播放缓存伪装成离线文件。

## 现有基础与缺口

- `app/src/main/java/com/fongmi/android/tv/utils/Download.java` 提供 OkHttp 流式写文件、进度与取消，但取消/错误会清空文件；没有响应码校验、持久任务状态、Range 续传和 validator 校验。它适合临时文件下载，不能直接承担离线任务队列。
- Room 数据库当前为 v38。增加 `DownloadTask` 需迁移到 v39，并按项目现有方式补迁移和 Room schema。
- `PlayerManager` 已持有解析后的 `PlaySpec`，可访问当前真实播放 URL 与 headers。代码核查确认 `ParseJob` 本身已通过 `ParseCallback` 返回解析后的 URL、headers 和来源；现有 `PlayerManager.onParseSuccess()` 再接着修改 `PlaySpec` 并调用 `setMediaItem()` 自动播放。下载接缝可直接复用 `ParseJob`，接独立回调产出下载源，不启动播放器。
- `ParseJob.setParse()` 会给 `VodConfig` 中的 `Parse` 对象写入 header/click；因此下载解析不能和当前播放解析并发跑。P0 应先确认播放器空闲时可单独解析选中 `Result`，并为一次解析提供不可变的 URL、headers、DRM、格式及剧集元数据；若下载点击发生在播放解析途中，先排队等待或提示稍后重试。这样可避免重复执行站点脚本和共享解析配置竞态。
- 播放器支持本地文件 URI/路径，下载完成文件可进入现有播放链路。`WebResourceGateway`、播放器缓存和 HLS 播放代理不是持久下载队列，也不提供 HLS 离线包。
- 已有 `Download.java` 可参考 OkHttp response body 的流式读写，但需新增可恢复的传输层，不能复用它“失败就清文件”的处理方式。

## 第一期架构

### 下载来源与入口

1. 详情页操作区提供「下载」入口，与当前收藏状态共用详情 metadata；点击时针对当前选中的剧集 `Result` 调用解析接缝。
2. 解析结果至少包含播放 URL、headers、媒体格式/DRM 信息、站点/来源标识、剧集标题、视频标题和封面。统一复制并规范化 headers，过滤禁止转发的 hop-by-hop header；不记录播放 trace、Cookie 或 token 到日志。
3. 仅接受 HTTP(S) 非播放列表媒体。请求探测使用 `HEAD`；站点不支持 HEAD 时可用 `GET Range: bytes=0-0`，仍需在实际下载响应中校验类型与长度。拒绝 DRM 和无法可靠判定的流。
4. 用户确认后创建任务并启动前台下载服务。初版用单并发 FIFO，避免一个来源触发多条站点请求，也降低内存/磁盘压力。

### 持久化模型（Room v39）

`DownloadTask` 至少记录：UUID、标题/剧集名/封面、来源站点与来源 key、格式/MIME、规范化 URL、加密 headers、状态、目标文件名、临时与成品相对路径、已接收字节、预期总字节、ETag、Last-Modified、最近错误类别、创建/更新/完成时间。

状态固定为 `QUEUED → DOWNLOADING → PAUSED | COMPLETED | FAILED | CANCELED`。用户暂停保留 `.part`；删除任务时按确认的行为一起删文件。进程被杀或设备重启后，遗留的 `DOWNLOADING` 改为 `QUEUED`，仅在应用恢复或用户打开任务页后重新调度，第一期不承诺开机静默续传。

URL 和 headers 可能包含短期令牌及 Cookie：数据库字段不写入日志；headers 用 Android Keystore 包装的密文存储，密钥失效/解密失败时任务转 FAILED 并提示重新解析。暂存和成品放应用私有 `files/downloads/`，不申请广泛存储权限；删除任务时清理对应文件。

### 可靠传输与文件落盘

1. 每次写入 `*.part`，周期性提交已写字节数；完成后 flush/sync，再原子 rename 为成品。
2. 续传请求使用 `Range: bytes=<offset>-`。有 ETag 时用 `If-Range: <etag>`；否则用 Last-Modified。仅当服务器返回合法 `206` 且 `Content-Range` 起点等于 offset、validator 未变化时 append。
3. 若服务器忽略 Range 返回 `200`、validator 改变、Range 响应不匹配或临时文件长度异常，清空临时文件并从头下载，不能把完整响应追加到旧文件。
4. 校验 HTTP 成功状态、Content-Length/Content-Range、写入字节数和可用磁盘空间。处理重定向后的最终 URL、超时、429/5xx、鉴权过期、空间不足及取消；错误保留已下载部分，仅在可续传时提供恢复。
5. 进度基于 long 字节值，UI 显示已下载/总量；未知总量显示已下载量，不虚报百分比。响应体以固定小缓冲区流式处理，不将媒体内容放入内存。

### 服务与界面

- 以启动下载的用户动作拉起 Android 前台 Service，显示持续通知（标题、进度、暂停/继续入口）；通知渠道、前台服务声明和 Android 版本行为应随目标 API 核查。
- 新增下载任务页：排队/下载中/暂停/失败/完成分组或状态筛选；支持暂停、继续、重试、删除、完成后本地播放。详情页点击只负责创建任务，后台状态不依赖详情 Activity 生命周期。
- 第一版只存应用私有空间；用户可在应用内播放。分享/导出到公共目录需单独使用 SAF/MediaStore，列为后续范围。

## 分期与估时

| 阶段 | 内容 | 估时 |
| --- | --- | ---: |
| P0 技术验证 | 选取代表性站点，验证 `ParseJob` 独立回调可复用选中剧集 `Result` 产出下载源、不触发播放器；覆盖 headers、重定向和不支持格式判断，并确认解析与播放不会并发争用站点配置 | 0.5–1 人天 |
| P1 单文件 MVP | 解析接缝、Room v39/迁移、私有存储、Range/validator 续传、前台服务、任务页、暂停/重试/删除、本地播放与真机验收 | 4–6 人天 |
| P2 HLS 离线 | master/media playlist 解析、variant/audio/subtitle 选择、key/map/segment 鉴权与下载、离线 playlist/URI 映射或 remux、失败恢复 | 另加 3–6 人天，需按真实站点验证 |

估时为一位熟悉项目的 Android 工程师，不含 DRM/加密源适配、公共目录导出和跨站点兼容保证。优先做 P0：如果播放解析结果依赖不可复用的一次性会话或站点脚本副作用，需要先调整范围/成本，再动 Room 和服务代码。

## 第一期开工前的验收条件

- 详情页能解析当前选中的剧集，且不自动开始播放；解析完成后正确启用/禁用下载。
- 单文件请求正确携带必要 headers；返回非 2xx、鉴权失败、空间不足时不生成假完成文件。
- 暂停后重开应用仍能从经 ETag/Last-Modified 验证的偏移继续；服务端不支持 Range 时安全重下，不损坏文件。
- 完成文件可从任务页启动现有本地播放器；删除后临时文件和成品都清除。
- Android TV 遥控器焦点操作和手机触控均可完成排队、暂停、恢复、播放与删除。
- 迁移 v38→v39 保留既有收藏/历史等数据；密钥失效时敏感头不明文回退。

## 主要风险

- 站点 URL 可能很快过期；不同来源需要 Referer、Cookie、Origin 或 User-Agent，重新续传前可能必须重新解析。
- HLS/DASH 有多轨、加密和动态 playlist；简单串接分片不能保证离线可播，因此单独处理。
- 文件体积、设备空间与前台服务生命周期影响 TV 盒子稳定性；第一期限制并发为 1，并在开始前检查剩余空间。
- 仅持有播放权限不自动意味着可长期保存或导出；功能只使用用户当前可访问的解析结果，并提供用户主动删除任务的能力。
