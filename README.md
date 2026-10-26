# 影视仓接口助手（原生正式版 Android 工程）

本项目是将原单文件 WebView 套壳实现（`index.html` + `window.YscAndroid` JSBridge）彻底重构而成的 **100% 纯原生 Android 正式版工程**（Kotlin + Jetpack Compose Material 3 + 多线程池并发架构 + OkHttp + Room + WorkManager）。

* **完整安全与架构深度审计白皮书**：请参阅 [`docs/AUDIT_AND_ARCHITECTURE_REPORT.md`](docs/AUDIT_AND_ARCHITECTURE_REPORT.md)
* **预编译正式版 APK 下载**：请前往本仓库 [Releases](../../releases) 页面下载最新已签名 `YscHelper-v2.0.0-release.apk`（仅约 1.6 MB，Android 8.0+ 即装即用）

---

## 一、核心工程特性

1. **零 WebView 纯原生架构**
   - 移除全部 HTML/CSS/JS 与 `evaluateJavascript` 跨桥通信开销；
   - 采用 **Jetpack Compose + Material 3** 构建自适应深浅色 UI，列表使用扁平化可视窗口 `LazyColumn` 虚拟渲染，支持千级节点丝滑展开/折叠与 180ms 防抖筛选。

2. **四层物理隔离多线程引擎（`ThreadPoolManager` + `MultiThreadProbeEngine`）**
   - `scrapeExecutor`（6~12 线程）：专职并发抓取聚合页 HTML；
   - `probeIoExecutor`（支持 UI 动态调节 4~32 并发线程）：负责多仓递归树形调度与测速协调；
   - `cpuParseExecutor`（绑定 CPU 核心数 `2..8` 线程）：专职执行词法注释剥离、正则提取、图片隐写 `**` Base64 提取与 CatVod `2423` AES-128-CBC 解密，彻底杜绝阻塞主线程与网络 I/O 线程；
   - `networkDispatcherExecutor` + OkHttp `ConnectionPool`（`maxRequests=64`, `maxRequestsPerHost=6`）：复用底层 TCP/TLS 连接并支持毫秒级 TTFB 测量与一键取消断连；
   - **无死锁全局并发信号量 + Single-Flight 去重共享**：网络令牌仅在 HTTP 传输期间持有，释放后再递归等待子仓，数学上 100% 免疫父子线程死锁；多分支遇到相同 URL 时仅发起一次网络请求并共享真实可用性与测速数据。

3. **影视仓 / TVBox 全生态协议解码（`TvBoxPayloadParser`）**
   - 标准明文单仓（`spider`/`sites`/`lives`/`parses`）与多仓（`storeHouse` / `urls`）；
   - 词法状态机安全剥离 `//` 行注释、`/* ... */` 块注释及尾随逗号 `,}` / `,]`（绝不破坏字符串内的 `http://`）；
   - 图片伪装隐写协议（PNG/JPG/BMP 二进制流末尾 `**` + Base64 配置提取）；
   - CatVod 标准 `2423`（`$#key#$cipher+iv`）AES-128-CBC Hex 密文自动解密（兼容 13 位时间戳 IV 与 16 字节完整 IV）。

4. **纵深安全防护（`UrlSecurityValidator` + `SafeSsrfDns` + `SafeRedirectInterceptor`）**
   - 完整拦截回环（`127.0.0.0/8`, `::1`）、私网（`10/8`, `172.16/12`, `192.168/16`）、链路本地云元数据（`169.254.169.254`）、CGNAT（`100.64/10`）及 IPv4-mapped IPv6（`::ffff:192.168.1.1`），同时防御 DNS Rebinding 与 301/302 跨协议跳转；
   - 原生支持中文域名 IDN Punycode 转换（如 `http://www.饭太硬.com/tv`）；
   - 流式响应大小硬上限 **4 MB**，彻底免疫超大流与 Gzip 炸弹导致的 OOM；
   - 明文 `http://` 接口与明文 `spider` JAR 插件供应链风险显式告警，并提供「严格仅 HTTPS」开关。

5. **高性能本地持久化与后台巡检**
   - **Room SQLite 索引表 + GZIP 压缩快照文件**：彻底替代原版 5MB 同步阻塞 `localStorage`，同时规避 Android SQLite `CursorWindow` 2MB 单行限制；
   - **Android SAF 系统文件导出**（`CreateDocument`）与一键复制配置 JSON；
   - **`BackgroundScanWorker`（WorkManager 前台服务支持）**：切入后台或锁屏依然可稳定完成巡检。

---

## 二、目录结构

```text
YscHelperAndroid/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/libs.versions.toml
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── java/com/ysc/helper/
        │   │   ├── YscApplication.kt                 # 全局单例与线程池生命周期管理
        │   │   ├── MainActivity.kt                   # 纯原生 Compose Activity + SAF 文件导出
        │   │   ├── model/Models.kt                   # 强类型领域模型与单次 DFS 统计聚合
        │   │   ├── security/UrlSecurityValidator.kt  # URL 大小写安全规范化、IDN、代理清洗、SSRF 校验
        │   │   ├── parser/TvBoxPayloadParser.kt      # 状态机 JSON/注释/隐写(**)/AES(2423) 解码器
        │   │   ├── network/                          # 防 DNS Rebinding 解析器、安全重定向拦截器、流式限流客户端
        │   │   ├── engine/                           # 多线程池管理器、HTML 提取器、Single-Flight 递归探测引擎
        │   │   ├── data/                             # Room 数据库 + DataStore + GZIP 快照仓库
        │   │   ├── worker/BackgroundScanWorker.kt    # WorkManager 后台巡检 Worker
        │   │   ├── viewmodel/MainViewModel.kt        # MVVM 响应式状态流与正确父子树形过滤
        │   │   └── ui/                               # Material 3 主题、线程池实时监控面板、三大原生页面
        │   └── res/                                  # 网络安全策略配置与主题资源
        └── test/java/com/ysc/helper/                 # JUnit 核心安全与解析器单元测试
```

---

## 三、构建与运行方式

1. 使用 **Android Studio Ladybug (2024.2.1)** 或更高版本直接打开 `YscHelperAndroid` 目录（JDK 17，Android SDK 35）。
2. Gradle Sync 完成后可直接运行于真机/模拟器（`minSdk 26` / Android 8.0+），或执行命令行构建：
   ```bash
   ./gradlew :app:testDebugUnitTest
   ./gradlew :app:assembleRelease
   ```
