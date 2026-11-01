# 影视仓接口助手 V3.3（纯原生正式版 · TVBox / Biecuile(.bcl)双生态导出 & 影院级全屏直播）

本项目是将原单文件 WebView 套壳实现彻底重构并深度增强而成的 **100% 纯原生 Android 正式版工程**（Kotlin + Jetpack Compose Material 3 + Media3 ExoPlayer + 四层物理隔离线程池 + OkHttp + Room + WorkManager）。

* **完整安全与架构深度审计白皮书**：请参阅 [`docs/AUDIT_AND_ARCHITECTURE_REPORT.md`](docs/AUDIT_AND_ARCHITECTURE_REPORT.md)
* **预编译正式版 APK 下载**：请前往本仓库 [Releases](../../releases) 页面下载最新已签名 `YscHelper-v3.3.0-release.apk`（仅约 2.7 MB，支持影视仓 `.json` 与 Biecuile `.bcl` 双格式导出、影院级全屏直播与局域网推送，支持直接覆盖升级）

---

## 一、V3.3 新增：Biecuile（别催了 / langhuan）`.bcl` 影视源格式复制与导出

1. **严格对齐 `langhuan` v1 参数规范（`BiecuileExporter`）**
   - 原生支持导出与复制 `{"app": "langhuan", "version": 1, "sources": [...], "exportedAt": "yyyy-MM-dd'T'HH:mm:ss.SSSSSS"}` 格式；
   - 自动将已验证去重的极速单仓按实测延迟由低到高排列，完整写入 16 位微秒级唯一 `id`、`type: "tvbox"`、实测 `latencyMs`、站点规模 `movieCount`、`checkedAt` 毫秒时间戳，以及全部认证保留字段（`username`/`password`/`token`/`userId`/`homeSite`/`icon`），对无备注名称的接口自动提取域名（如 `raw.liucn.cc`）作为显示名；
   - **一键复制 + 原生 `.bcl` 文件导出 + 局域网直下**：「影视源」页提供专属 **`复制BCL`** 与 **`导出.bcl`** 按钮（采用 `application/octet-stream` SAF 通道，确保各品牌 ROM 严格保留 `.bcl` 后缀不追加 `.json`），同时局域网服务新增 `/vod.bcl` 附件下载端点。

---

## 二、V3.2 影院级直播全屏显示优化与多仓树交互修复

1. **影院级全窗口原生直播引擎（`LivePlayerDialog` 全面重构升级）**
   - **零重建无黑屏真全屏沉浸模式**：由受限浮动 `Dialog` 升级为根窗口全屏挂载，配合 `configChanges` 原地横竖屏无缝切换（0 毫秒 Activity 不销毁、ExoPlayer 不断流）、`WindowInsetsControllerCompat` 自动隐藏状态栏/导航栏并延伸至刘海区边缘；
   - **650ms 极速起播 + 国内地方台非 IDR 流兼容**：定制 `DefaultLoadControl` 低延迟起播缓冲（较默认 2500ms 提速近 4 倍），开启 `FLAG_ALLOW_NON_IDR_KEYFRAMES` 消除地方台 MPEG-TS 首屏黑屏等待，启用 `setEnableDecoderFallback(true)` 解码器容错回退与换台保帧防白闪；
   - **显示效果增强与全屏手势 OSD**：移除原生点播进度条遮挡，配备 **3.5s 自动隐藏渐变 OSD**、三档画面比例（**适应比例 / 铺满裁剪 / 拉伸全屏**）、三档显示风格（**原画直出 / 影院深邃 / 夜间护眼**）、全屏**左滑无级调亮度 / 右滑调音量**实时浮层、实时帧率与编码（`HEVC` / `H.264`）显示；
   - **故障自动换源 + 竖屏边看边选台抽屉**：当前源异常自动秒切同台备用源，竖屏下半屏内置分组频道列表，边看直播边秒切任意频道。
2. **彻底修复「影视源」多仓展开与收起失效问题（`VodTreeFilter`）**
   - 根治 `仅看可用` 等筛选态下 `autoExpandedIds` 锁死覆盖用户展开状态以及筛选「多仓」时子线路被清空的双重缺陷；单个多仓点击展开/收起、「全部展开」、「全部收起」在任意筛选组合下 100% 即时生效。

---

## 二、V3.1 直播源极速并发引擎与局域网推送

1. **生产者-消费者边拉边测多线程流水线（提速 4x ~ 7x）**
   - 打破传统「先等全部列表下载完、再开始测流」的两阶段木桶阻塞：12 路爬虫线程并发拉取 M3U/TXT 列表（内置 GitHub Raw `2.5s` 超时自动切换 CDN 镜像加速），最快到达的列表立刻解析推入无锁通道，最高 **64 个流探测工作线程** 0 等待全速开测；
   - **每 750ms 实时渐进式渲染**：启动抓取约 1.5 秒即可在界面看到已测通的央视/卫视频道并立即点击试播，无需等全量扫完。
2. **四大网络层加速与防阻塞机制**
   - **同源死网关自动熔断（`HostCircuitBreaker`）**：省市移动/联通 IPTV 常有数十个频道共用同一网关 `IP:Port`；连续 4 次网络超时且 0 成功时自动触发熔断，后续同源死链 `<1ms` 秒跳；
   - **同台优选配额（`FAST_TURBO` 模式）**：同一标准频道（如 `CCTV-1`）实测满 3 条可用高清源后自动跳过冗余镜像，算力集中覆盖全部分组；
   - **公网 IPv6 栈实时感知（`NetworkCapabilityDetector`）**：在纯 IPv4 Wi-Fi 下自动零耗时跳过字面量 `[2409:...]` 纯 IPv6 源，消除数百次无效超时；
   - **高并发 TTL 安全 DNS 缓存 + HTTP `Range` 微采样**：`SafeSsrfDns` 内置 120s 正向缓存与 20s 负缓存，配合 `Range: bytes=0-12287` 分片微采样大幅降低带宽与首包耗时。
3. **内置 Jetpack Media3 ExoPlayer 原生直播试播器（`LivePlayerDialog`）**
   - 任意可用频道右侧点击 **「▶ 播放」** 即刻弹窗硬解试播（复用防 SSRF 连接池与 TVBox 标准 `User-Agent` 规避防盗链 403）；
   - 支持 **同台多条备用源一键秒切**、**上一台 / 下一台** 快速换台、实时展示真实视频解码分辨率（如 `1920×1080` / `3840×2160`）、横竖屏全屏切换、一键加入导出列表，以及异常时一键唤起外部播放器（VLC / MX / 影视仓）兜底。
4. **局域网一键推送电视 / 盒子订阅微服务（`LocalLanShareServer`）**
   - 任务页一键开启局域网 HTTP 订阅服务（默认 `:9898`），客厅电视盒子的影视仓/TVBox 直接填入 `http://192.168.x.x:9898/vod.json` 或 `/live.m3u` 即可免 U 盘隔空同步；导出 M3U 自动注入 EPG 电子节目单表头与 `tvg-logo` 台标。

1. **全新「📺 直播源」多线程真流检测与智能优选模块（`com.ysc.helper.live`）**
   - **M3U + 影视仓 `#genre#` TXT 双格式全兼容**：并发拉取内置公开 IPTV 仓库、用户粘贴的订阅链接以及影视单仓内嵌 `lives` 链接（自动拆分 `#` 多备用源与 `$备注`）；
   - **8 大标准频道分组与同台归一化**：自动归类 `央视频道`、`卫视频道`、`港澳台频道`、`影视频道`、`少儿动漫`、`体育纪实`、`地方频道`、`其他频道`，并将 `CCTV1高清` / `CCTV-1 综合` 归一化为标准 `CCTV-1`；
   - **真流协议深度实测（非仅看 HTTP 200）**：流式采样前 48KB 立即主动断流（绝不挂死在无限直播流），识别 HLS Master（提取 `BANDWIDTH` 与 `RESOLUTION` 并校验子流）、HLS Media（抽检首个分片测算真实吞吐码率）、HTTP-FLV（`FLV` 魔数头）、MPEG-TS（`0x47` 同步包）与 fMP4，精准拦截返回 200 的防盗链 HTML 网页；
   - **「选择最优」(`toggleBest`) 与「全组优选」**：每个分组支持全选复选框与一键 **「选择最优」**（同一标准频道仅保留 1 条码率最高、首包延迟 TTFB 最低的可用源）；
   - **双格式一键导出**：底部常驻已选计数栏，支持系统 SAF 导出标准 `.m3u` 文件、一键复制 M3U 文本或影视仓 `#genre#` TXT 文本。

2. **任务面板批量粘贴与「⚡ 仅验证输入」极速直测**
   - 新增多行批量地址粘贴框（按行解析，自动忽略空行与 `#` 注释行，同时兼容纯 URL 与 `名称,URL` 格式）；
   - 支持 **「仅验证输入」** 模式：跳过全网页面爬取，直接对输入地址执行多线程并发验证与递归多仓展开。

3. **中途停止优雅保留已完成结果（Graceful Partial Retention）**
   - 无论在「影视源」递归探测还是「直播源」视频流实测过程中点击停止，引擎均会立即中断未完成 Socket 连接，同时完整保留、排序、导出并归档已完成测速的节点与频道。

4. **全层级速度优先排序与双类型统一历史归档**
   - 影视源树形结果在根层及所有子仓层级递归执行 `RepoTreeSorter.orderTree`（可用排前、延迟升序），扫描完成自动聚焦「仅看可用」；
   - 「历史」页统一归档 **影视源（蓝标）** 与 **直播源（绿标）** 快照（Room v2 + GZIP 压缩，最多保留 30 份），点击「加载」直达对应面板恢复完整现场。

---

## 二、核心底层架构优势

1. **零 WebView 纯原生 UI（Jetpack Compose + Material 3）**
   - 四大主板块（`任务` / `影视源` / `直播源` / `历史`）全部使用扁平化可视窗口 `LazyColumn` 虚拟列表渲染，百级多仓与数百直播频道 60fps 丝滑滚动。

2. **四层物理隔离多线程引擎（`ThreadPoolManager`）**
   - `scrapeExecutor`：并发抓取聚合页面与直播源订阅列表；
   - `probeIoExecutor`（支持 UI 动态调节 4~32 线程）：调度多仓递归与直播流并发采样；
   - `cpuParseExecutor`：专职处理词法注释剥离、M3U/TXT 解析、图片隐写 `**` Base64 提取与 CatVod `2423` AES-128-CBC 解密；
   - `networkDispatcherExecutor` + OkHttp 连接池：复用 TCP/TLS 握手，支持 Single-Flight 去重共享与毫秒级取消。

3. **纵深安全防护（`UrlSecurityValidator` + `SafeSsrfDns` + `SafeRedirectInterceptor`）**
   - 全链路拦截回环、私网、云元数据（`169.254.169.254`）、CGNAT 及 IPv4-mapped IPv6，防御 DNS Rebinding 与 301/302 重定向绕过；
   - 原生支持中文域名 IDN Punycode 转换与代理前缀智能还原；
   - 明文 `http://` 与明文 `spider` JAR 插件风险显式提示，支持「严格仅允许 HTTPS」一键加固。

---

## 三、目录结构

```text
YscHelperAndroid/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/libs.versions.toml
└── app/
    ├── build.gradle.kts                              # versionCode 300 / versionName 3.0.0-native
    ├── proguard-rules.pro                            # R8 序列化器与网络库混淆保护规则
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── java/com/ysc/helper/
        │   │   ├── YscApplication.kt                 # 全局单例（影视探测引擎 + 直播探测引擎 + 线程池）
        │   │   ├── MainActivity.kt                   # 原生 Compose Activity + JSON/M3U 双 SAF 导出
        │   │   ├── model/Models.kt                   # V3.0 领域模型、递归速度排序器与直播快照模型
        │   │   ├── live/                             # V3.0 直播源子系统（种子库、M3U/TXT解析优选、真流采样引擎）
        │   │   ├── security/UrlSecurityValidator.kt  # URL 规范化、IDN、代理清洗、SSRF 防护
        │   │   ├── parser/TvBoxPayloadParser.kt      # JSON/注释/隐写(**)/AES(2423)/批量行与内嵌 lives 解析
        │   │   ├── network/                          # 防 DNS Rebinding、安全重定向与 48KB 直播流前缀采样器
        │   │   ├── engine/                           # 多线程池管理器、Single-Flight 引擎与部分结果保留
        │   │   ├── data/                             # Room v2 双类型历史数据库 + DataStore + GZIP 快照仓库
        │   │   ├── worker/BackgroundScanWorker.kt    # WorkManager 后台巡检 Worker
        │   │   ├── viewmodel/MainViewModel.kt        # V3.0 四板块统一响应式状态管理
        │   │   └── ui/                               # 任务页、影视源页、全新直播源页、双类型历史页
        │   └── res/
        └── test/java/com/ysc/helper/                 # 17 项核心安全、协议解密、直播流解析与优选单元测试
```

---

## 四、构建与测试

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease
```
