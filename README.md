# 影视仓接口助手 V4.1 全能原生版（影视仓一键直连网关 · 9引擎绿色漫短剧竖屏连播 · 防试音真直播 · 双格式漫画源）

本项目是将原单文件 WebView 套壳实现彻底重构并持续迭代而成的 **100% 纯原生 Android 全能正式版工程**（Kotlin + Jetpack Compose Material 3 + Media3 ExoPlayer + 四层物理隔离线程池 + OkHttp + Room + WorkManager）。

* **完整安全与架构深度审计白皮书**：请参阅 [`docs/AUDIT_AND_ARCHITECTURE_REPORT.md`](docs/AUDIT_AND_ARCHITECTURE_REPORT.md)
* **预编译正式版 APK 下载**：请前往本仓库 [Releases](../../releases) 页面下载最新已签名 `YscHelper-v4.1.0-release.apk`（仅 **2.9 MB**，APK Signature Scheme v2 + v3 正式签名，支持 `v2.0.0 ~ v4.0.0` 直接覆盖升级）

---

## 一、V4.1 核心升级与真机痛点根治

### 1. 「在影视仓 / TVBox 直接使用」三合一网关直通车（`LocalLanShareServer` + `TvBoxAppLauncher`）
- **同手机一键直连（移动流量无 Wi-Fi 也能用）**：顶栏点击 **「影视仓直连」**，自动开启本机 `127.0.0.1:9898` 实时标准苹果CMS JSON (`type: 1`) 网关，一键复制 `http://127.0.0.1:9898/ysc_duo.json` 并自动唤起已安装的 **影视仓 / TVBox / OK影视 / 宝盒**，粘贴即可直看 **果系短剧 + 7万部AI漫剧 + 已测速影视源 + 防试音高清直播**；
- **智能电视 / 盒子隔空直填**：同一 Wi-Fi 下自动识别请求 `Host:` 头，电视端影视仓直接填入 `http://<手机IP>:9898/ysc_duo.json` 免 U 盘同步，播放时经 `/api/play/{provider}/{id}/{ep}` 实时 `302` 重定向至真实 `.mp4` / `.m3u8` 流；
- **免后台永久独立单仓（`ysc_tvbox_direct_manju_*.json`）**：支持导出纯原生 `type: 1` JSON VOD 免插件直连单仓（无需任何 `.jar` 爬虫），彻底关闭本助手后仍可在影视仓永久观看 7 万+ 部 AI 漫剧、爽文短剧与国漫。

### 2. 全量 9 大绿色漫剧 / 短剧引擎矩阵（`ShortDramaEngine`）
- 深度审计 `guoapp` 等果系及主流开源仓库，严格剔除成人/擦边与失效接口，汇聚 **9 大绿色合规源**：
  - **AI漫剧 / 爽文短剧 / 国漫海量直连（7万+部 `.m3u8`）**：**暴风漫短剧**（AI漫剧 1.6万部 + 短剧大全）、**量子漫短剧**（AI漫剧 1.4万部 + 短剧）、**非凡短剧**（1.9万部分集连播）、**360爽文短剧**（2.6万部）；
  - **果系原生短剧直连秒播**：**芽果（星芽短剧）**、**河果（河马剧场 720P MP4 直连）**、**猫果（七猫短剧 `qm-params` 签名直连）**、**星果（星星短剧）**、**红果漫剧片单（支持跨源智能寻片秒播）**。

### 3. 漫短剧专属 9:16 竖屏连续追剧播放器 + 收藏夹 & 断点续播（`ShortDramaPlayerOverlay` + `ShortDramaLibraryStore`）
- **根治连播中断**：将漫短剧会话（`DramaPlaybackSession`）从直播播放器彻底解耦，采用 `rememberUpdatedState` 实时追踪分集并后台静默预热下一集视频流，**100% 稳定自动连播整部剧**；
- **竖屏沉浸 & 横竖屏一键切换**：默认 `9:16` 竖屏全屏追剧，顶部一键切换 `竖屏 / 横屏`（完美兼容 16:9 横屏漫剧与国漫），支持点播进度条拖拽、`0.75x ~ 2.0x` 倍速与画面比例切换；
- **内置浮动选集抽屉 + ⭐追剧收藏 + 毫秒级断点记忆**：播放器内随时呼出 `1-30` / `31-60` 分组选集抽屉秒切任意集；支持一键收藏剧集与自动保存最后观看集数/进度，下次点「续播」直达上次位置。

### 4. 彻底修复漫画源 `@js:` 动态多行请求头崩溃（`ComicSourceEngine` + `ProbeHttpClient`）
- **根因修复**：针对开源阅读 Legado 图源 `header` 字段包含多行 `@js:\nJSON.stringify({'User-Agent': ...})` 脚本导致 OkHttp `Request.Builder.header()` 抛出 `IllegalArgumentException: Unexpected char 0x0a` 的问题，新增 `@js:`/JSON UA 智能提取器、底层 HTTP Header 全量 ASCII 净化器以及单订阅/单图源异常隔离；
- **图源库扩容至 11 条 2026 高活订阅**：新增 `ornman/yiciyuan-tuyuan`（`yiciyuan_final.json` / `yiciyuan_clean.json`）与 `lin686/legado-comic-sources` 主仓及加速镜像，异次元与开源阅读双格式检出率大幅提升。

---

## 二、原有核心能力完整保留（V4.0 精华）

- **完整版 TVBox 离线本地包构建器（`.zip`）**：自动解密 `**` 图片隐写 / `2423` AES / Base64 配置并下载本地化 `.jar` 爬虫插件；
- **80+ 条 2026 主流影视单仓与多仓种子** + **Biecuile（别催了 `.bcl`）双格式导出**；
- **直播源三层防试音假流拦截（`RedirectHoneypotTracker`）**，彻底消灭「左声道/右声道测试」防盗链假台。

---

## 三、目录结构

```text
YscHelperAndroid/
├── settings.gradle.kts
├── build.gradle.kts
└── app/
    ├── build.gradle.kts                  # Build 410 (4.1.0-native), Compose + Media3 + OkHttp + Room
    └── src/
        ├── main/java/com/ysc/helper/
        │   ├── duanju/                   # V4.1 9大绿色漫短剧引擎 + MacCMS网关转换 + 追剧收藏与历史仓库
        │   ├── comic/                    # V4.1 @js:请求头净化 + 11源异次元/开源阅读双格式漫画引擎
        │   ├── localpack/                # TVBox 完整离线本地包(.zip)解密与Spider JAR打包引擎
        │   ├── live/                     # 防试音假流三层拦截 + 64线程直播流测速引擎
        │   ├── engine/                   # 80+主流影视仓递归探测与四层物理隔离线程池
        │   ├── parser/                   # JSON5 / **图片隐写 / 2423 AES-128-CBC 解密器
        │   ├── network/                  # Header净化防崩客户端 + 影视仓直连网关 + TVBox应用唤起器
        │   ├── viewmodel/                # 响应式全局状态与后台下一集预热管理 (MainViewModel)
        │   └── ui/                       # 竖屏追剧播放器 + 影视仓三合一向导 + 六大原生功能页
        └── test/java/com/ysc/helper/     # 37 项单元与本地 HTTP/302 网关集成测试套件
```
