package com.ysc.helper.live

object LiveSeedProvider {

    /**
     * V4.0 2026 换血版高质量公开直播源聚合订阅列表：
     * - 剔除已 404 的旧仓库与纯内网组播 rtp:// 仓库
     * - 优先排列每 6 小时自动巡检的纯 IPv4 / 双栈源，覆盖央视全套、省级卫视、港澳台、影视轮播与体育纪实
     */
    val DEFAULT_LIVE_LIST_URLS: List<String> = listOf(
        // 1. 国内直连 / 每日自动扫描纯 IPv4 源（高可用主力 + V5.0 悟道者 x.wudaozhe.net 直播矩阵）
        "https://live.zbds.top/tv/iptv4.m3u",
        "https://live.zbds.top/tv/iptv4.txt",
        "https://cdn.jsdelivr.net/gh/Guovin/iptv-api@gd/output/result.m3u",
        "http://193.123.86.190:14888/TV/iptv.php",
        "https://sub.ottiptv.cc/huyayqk.m3u",
        "https://sub.ottiptv.cc/bililive.m3u",
        "https://sub.ottiptv.cc/yylunbo.m3u",
        "https://sub.ottiptv.cc/douyuyqk.m3u",
        "http://home.jundie.top:81/Cat/tv/live.txt",
        "https://peterhchina.github.io/iptv/CNTV-V4.m3u",
        "https://peterhchina.github.io/iptv/IPTV-V4.m3u",
        "https://ghfast.top/https://raw.githubusercontent.com/vbskycn/iptv/master/tv/iptv4.m3u",
        "https://ghfast.top/https://raw.githubusercontent.com/Bravery9Freedom/tv-live-source/main/tv.m3u",
        "https://ghfast.top/https://raw.githubusercontent.com/Kimentanm/aptv/master/m3u/iptv.m3u",
        "https://ghfast.top/https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/result.m3u",
        "https://ghfast.top/https://raw.githubusercontent.com/suxuang/myIPTV/main/ipv4.m3u",
        "https://raw.githubusercontent.com/vbskycn/iptv/master/tv/iptv4.txt",
        "https://raw.githubusercontent.com/Bravery9Freedom/tv-live-source/main/tv.txt",
        "https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/result.txt",
        // 2. 纯正 IPv6 高清源（在具备公网 IPv6 网络环境下自动启用，纯 IPv4 下智能零耗时跳过）
        "https://live.zbds.top/tv/iptv6.m3u",
        "https://live.fanmingming.com/tv/m3u/ipv6.m3u",
        "https://ghfast.top/https://raw.githubusercontent.com/suxuang/myIPTV/main/ipv6.m3u"
    )

    const val DEFAULT_EPG_XML_URL = "https://epg.zbds.top/t.xml.gz"
}
