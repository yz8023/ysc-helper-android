# 影视仓接口助手 V4.0 全能原生版（离线本地包ZIP · 80+主流仓 · 防试音真直播 · 绿色漫短剧连播 · 双格式漫画源）

本项目是将原单文件 WebView 套壳实现彻底重构并持续迭代而成的 **100% 纯原生 Android 全能正式版工程**（Kotlin + Jetpack Compose Material 3 + Media3 ExoPlayer + 四层物理隔离线程池 + OkHttp + Room + WorkManager）。

* **完整安全与架构深度审计白皮书**：请参阅 [`docs/AUDIT_AND_ARCHITECTURE_REPORT.md`](docs/AUDIT_AND_ARCHITECTURE_REPORT.md)
* **预编译正式版 APK 下载**：请前往本仓库 [Releases](../../releases) 页面下载最新已签名 `YscHelper-v4.0.0-release.apk`（仅 **2.8 MB**，APK Signature Scheme v2 + v3 正式签名，支持 `v2.0.0 ~ v3.3.0` 直接覆盖升级）

---

## 一、V4.0 全能版五大核心升级

### 1. 完整版 TVBox / 影视仓离线本地包构建器（`TvBoxLocalPackager`）
- **一键生成完整离线 `.zip` 包**：自动并发拉取已测速优选的单仓接口，将图片隐写（`**`）、CatVod AES-128-CBC（`2423`）、Base64 混淆配置彻底解包还原为标准 UTF-8 明文 JSON；
- **Spider `.jar` 爬虫插件与相对依赖本地化**：自动并发下载核心 `spider` `.jar` 插件与相对路径扩展规则（`./ext`），重算真实 MD5 并重写为 `clan://localhost/TVBox/...` 本地协议；
- **融合本地优选直播与多入口**：同步打包实测优选直播源（`TVBox/lives/live.txt` & `live.m3u`）并挂载到配置首项，同时产出 **`clan://localhost/TVBox/duo.json`**（本地多仓总入口）、**`clan://localhost/TVBox/api.json`**（最快单仓直连入口）、`TVBox/ysc_biecuile.bcl` 与中文使用说明，断网/防失联离线秒开。

### 2. 2026 全网主流影视单仓与多仓种子大换血（`SourceSeedProvider`）
- 全面更新迁移后的 2026 主备域名（`饭太硬.net`/`.art`/`fty.888484.xyz`、`肥猫.net`、`摸鱼儿.cc`、`王二小放牛娃`、`嗷呜`、`潇洒`、`南风`、`小盒子4K`、`天天开心`、`毒盒`、`天微`、`恒星`、`拾光`、`挺好`、`戏曲音乐`、`少儿益智` 等 **80+ 条高活种子 + 20 个动态聚合多仓源**），可用单仓与多仓检出量成倍提升。

### 3. 直播源换血扩容 + 彻底根除「左声道/右声道测试」防盗链假流（`LiveStreamProbeEngine`）
- **三层防试音假流净化机制**：
  1. 解析期过滤「更新时间公告」「左右声道测试」「4K60PSDR试音」等非真实频道项；
  2. 流探测期对重定向最终地址实时比对防盗链测试样片指纹（如 `feiyang666999/testvideo/sdr1080pvideo` 等 302 蜜罐流），命中即刻拦截；
  3. **跨频道同源 302 蜜罐识别器（`RedirectHoneypotTracker`）**：当 `>=3` 个不同名称频道经 HTTP 301/302 跳转至同一最终流路径时自动判定为防盗链占位样片并整批剔除；
- **专属 `http-user-agent` 全链路透传**：完整提取 `#EXTINF` 与 `#EXTVLCOPT:http-user-agent=` 并在探测、ExoPlayer 播放及 M3U 导出时全程透传；内置订阅源全面切换至 2026 活跃纯 IPv4 / 双栈源，极速模式候选池提升至 `960` 路（深度模式 `1600` 路）。

### 4. 绿色漫剧 / 短剧双引擎：App 内聚合搜看秒播 + TVBox / 别催了双格式导出（`ShortDramaEngine`）
- **App 内四源聚合免登直连秒播**：内置 **红果（漫剧 / 真人剧 / AI漫剧）**、**芽果（星芽短剧）**、**猫果（七猫短剧 `qm-params` 签名直连）**、**星果（星星短剧）** 四大绿色合规源（严格剔除一切成人/擦边站点），支持多线程健康体检、分类浏览、全网并发搜剧、选集列表与内置影院播放器**自动无缝连播下一集**；
- **电视/盒子端接口导出**：并发实测 10 条短剧/漫剧专线仓库，支持一键复制或导出 **TVBox `.json`** 与 **Biecuile `.bcl`**。

### 5. 双格式漫画图源多线程抓取、解压、净化与测速（`ComicSourceEngine`）
- **自动多格式解压**：原生识别明文 JSON、异次元 `eNr...`（Base64 + Zlib）压缩串以及 `H4sI...`（Gzip）压缩包；
- **绿色内容净化 + 多线程站点测速**：自动过滤 R18/不良规则，多线程并发验证漫画源站点连通性与响应延迟；
- **双生态独立导出**：同时支持一键复制与导出 **异次元漫画图源 JSON** 与 **开源阅读 Legado（`bookSourceType=2`）漫画书源 JSON**。

---

## 二、全生态局域网订阅中心（`:9898` 九大直连端点）

开启「任务」页局域网共享后，同一路由器下电视/盒子/手机可直接订阅：
- `/vod.json`：TVBox / 影视仓极速多仓配置
- `/vod.bcl`：Biecuile（别催了）`.bcl` 导入包
- `/localpack.zip`：TVBox 完整离线本地包 `.zip` 下载
- `/live.m3u` & `/live.txt`：防试音优选高清直播源
- `/duanju.json` & `/duanju.bcl`：短剧/漫剧专线配置
- `/comic_yiciyuan.json` & `/comic_legado.json`：异次元 / 开源阅读漫画可用图源（支持 App 内「网络导入」直填 URL）

---

## 三、目录结构

```text
YscHelperAndroid/
├── settings.gradle.kts
├── build.gradle.kts
└── app/
    ├── build.gradle.kts                  # Build 400 (4.0.0-native), Compose + Media3 + OkHttp + Room
    └── src/
        ├── main/java/com/ysc/helper/
        │   ├── localpack/                # V4.0 TVBox 完整离线本地包(.zip)解密与Spider JAR打包引擎
        │   ├── duanju/                   # V4.0 绿色漫剧/短剧四源直连播放与双格式导出引擎
        │   ├── comic/                    # V4.0 异次元+开源阅读双格式漫画图源解压、净化与测速引擎
        │   ├── live/                     # 防试音假流三层拦截 + 64线程直播流测速引擎
        │   ├── engine/                   # 80+主流影视仓递归探测与四层物理隔离线程池
        │   ├── parser/                   # JSON5 / **图片隐写 / 2423 AES-128-CBC 解密器
        │   ├── network/                  # 防SSRF连接池 + 九端点局域网订阅服务器
        │   ├── security/                 # URL安全校验与IDN中文域名处理
        │   ├── viewmodel/                # 响应式全局状态管理 (MainViewModel)
        │   └── ui/                       # 任务 / 影视源 / 直播源 / 漫短剧 / 漫画源 / 历史 全原生界面
        └── test/java/com/ysc/helper/     # 32 项单元与本地 HTTP 集成测试套件
```
