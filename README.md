# 影视仓接口助手 V3.0（纯原生正式版 Android 工程）

本项目是将原单文件 WebView 套壳实现彻底重构并完整同步 **V3.0 全量特性**而成的 **100% 纯原生 Android 正式版工程**（Kotlin + Jetpack Compose Material 3 + 多线程池并发架构 + OkHttp + Room + WorkManager）。

* **完整安全与架构深度审计白皮书**：请参阅 [`docs/AUDIT_AND_ARCHITECTURE_REPORT.md`](docs/AUDIT_AND_ARCHITECTURE_REPORT.md)
* **预编译正式版 APK 下载**：请前往本仓库 [Releases](../../releases) 页面下载最新已签名 `YscHelper-v3.0.0-release.apk`（仅约 1.7 MB，Android 8.0+ 即装即用，支持直接覆盖升级 `v2.0.0`）

---

## 一、V3.0 重磅新增特性（100% 原生移植与增强）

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
