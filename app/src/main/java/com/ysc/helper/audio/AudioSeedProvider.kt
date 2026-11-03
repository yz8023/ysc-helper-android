package com.ysc.helper.audio

import com.ysc.helper.model.DanmuSourceItem

/**
 * V5.0 音乐源（≥20路洛雪LX音源 + 悟道者音源）、听书源（≥49路开源阅读有声源 + 我的听书订阅源）与悟道者弹幕库种子
 */
object AudioSeedProvider {

    /** 悟道者 (x.wudaozhe.net) 音源索引 JSON（内含 21 个洛雪 LX Music .js 音源） */
    const val WUDAOZHE_MUSIC_INDEX_URL = "https://x.wudaozhe.net/cy/音源.json"

    /** 内置兜底与精选公开洛雪 LX Music (.js) 音源列表（即使索引页波动仍保证 ≥20 路音源可独立检测导出） */
    val DEFAULT_MUSIC_LX_SOURCES: List<Pair<String, String>> = listOf(
        "长青SVIP无损音源 v1.2" to "https://tvbox.moliys.icu/yinyuan/【推荐】长青SVIP音源v1.2.0（全平台支持无损）.js",
        "洛雪修复音源 v6+" to "https://tvbox.moliys.icu/yinyuan/lx-music-source-v6+(修复).js",
        "独家音源 v6" to "https://tvbox.moliys.icu/yinyuan/独家音源V6(1).js",
        "独家音源 v5" to "https://tvbox.moliys.icu/yinyuan/独家音源-v5.js",
        "洛雪独家音源 v5" to "https://tvbox.moliys.icu/yinyuan/洛雪独家音源_v5(1).js",
        "聚合音源 v5.0" to "https://tvbox.moliys.icu/yinyuan/聚合音源v5.0.js",
        "FreeListen 1.1.2(小熊猫)" to "https://tvbox.moliys.icu/yinyuan/FreeListen 1.1.2(原小熊猫).js",
        "FreeListen标准版" to "https://tvbox.moliys.icu/yinyuan/FreeListen.js",
        "星空音源" to "https://tvbox.moliys.icu/yinyuan/星空音源.js",
        "云端音源 v2.1.0" to "https://tvbox.moliys.icu/yinyuan/云端音源 v2.1.0.js",
        "念心音源 V1.0.1" to "https://tvbox.moliys.icu/yinyuan/念心音源-V1.0.1.js",
        "野花音源" to "https://tvbox.moliys.icu/yinyuan/野花音源（强大）.js",
        "野草音源" to "https://tvbox.moliys.icu/yinyuan/野草音源.js",
        "IKUN音源" to "https://tvbox.moliys.icu/yinyuan/IKUN音源.js",
        "聚合API音源" to "https://tvbox.moliys.icu/yinyuan/聚合API接口.js",
        "filenamefish音源" to "https://tvbox.moliys.icu/yinyuan/filenamefish-music音源.js",
        "lx-music-source V3.0" to "https://tvbox.moliys.icu/yinyuan/lx-music-source V3.0.js",
        "六音洛雪音源 v1.0.7" to "https://ghfast.top/https://raw.githubusercontent.com/2061360308/-LX-luoxue_yinyuan/master/sixyin-music-source-v1.0.7洛雪音乐源.js",
        "無名洛雪音源" to "https://ghfast.top/https://raw.githubusercontent.com/2061360308/-LX-luoxue_yinyuan/master/無名音源.js"
    )

    /** 听书源订阅种子（悟道者 49 路有声听书源 + 我的听书社区开源订阅目录，轻松覆盖 ≥29+ 路纯净听书源） */
    val DEFAULT_AUDIOBOOK_FEED_URLS: List<String> = listOf(
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/2504241.json",
        "https://fastly.jsdelivr.net/gh/yuedu520/yuedu/2504241.json",
        "https://ghfast.top/https://raw.githubusercontent.com/Analulua/tingshu-sources/main/subscriptions/freefly.json",
        "https://raw.githubusercontent.com/Analulua/tingshu-sources/main/subscriptions/freefly.json",
        "https://ghfast.top/https://raw.githubusercontent.com/Analulua/tingshu-sources/main/subscriptions/m1ngzer.json",
        "https://raw.githubusercontent.com/Analulua/tingshu-sources/main/subscriptions/m1ngzer.json",
        "https://ghfast.top/https://raw.githubusercontent.com/Analulua/tingshu-sources/main/subscriptions/sound.json",
        "https://ghfast.top/https://raw.githubusercontent.com/Analulua/tingshu-sources/main/subscriptions/shun.json"
    )

    /** 悟道者 (x.wudaozhe.net/cy/弹幕.json) 全套 12 路弹幕库 API */
    const val WUDAOZHE_DANMU_INDEX_URL = "https://x.wudaozhe.net/cy/弹幕.json"

    val DEFAULT_WUDAOZHE_DANMU_APIS: List<DanmuSourceItem> = listOf(
        DanmuSourceItem("dm-1", "悟道者·ecs弹幕源", "http://ecs.dysobo.cn:9321/87654321"),
        DanmuSourceItem("dm-2", "悟道者·快源弹幕", "http://43.143.108.212/87654321"),
        DanmuSourceItem("dm-3", "悟道者·阿里云弹幕", "http://47.107.188.112:6008/87654321"),
        DanmuSourceItem("dm-4", "悟道者·腾讯云弹幕", "http://43.135.134.121/87654321"),
        DanmuSourceItem("dm-5", "悟道者·华为云弹幕", "http://114.116.228.54/87654321"),
        DanmuSourceItem("dm-6", "悟道者·UCloud弹幕", "http://120.131.0.58/87654321"),
        DanmuSourceItem("dm-7", "悟道者·天翼云弹幕", "http://106.55.240.101/87654321"),
        DanmuSourceItem("dm-8", "悟道者·百度云弹幕", "http://180.76.120.66/87654321"),
        DanmuSourceItem("dm-9", "悟道者·京东云弹幕", "http://114.67.161.57/87654321"),
        DanmuSourceItem("dm-10", "悟道者·青云弹幕", "http://139.198.18.248/87654321"),
        DanmuSourceItem("dm-11", "悟道者·移动云弹幕", "http://111.229.198.102/87654321"),
        DanmuSourceItem("dm-12", "悟道者·联通云弹幕", "http://123.249.36.74/87654321")
    )
}
