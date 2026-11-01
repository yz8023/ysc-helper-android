package com.ysc.helper.live

object LiveSeedProvider {

    /**
     * 内置公开直播源聚合订阅列表（兼容标准 M3U 与影视仓 #genre# TXT 双格式）
     */
    val DEFAULT_LIVE_LIST_URLS: List<String> = listOf(
        "https://live.fanmingming.com/tv/m3u/ipv6.m3u",
        "https://raw.githubusercontent.com/fanmingming/live/main/tv/m3u/ipv6.m3u",
        "https://raw.githubusercontent.com/YueChan/Live/main/IPTV.m3u",
        "https://raw.githubusercontent.com/YanG-1989/m3u/main/Gather.m3u",
        "https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/result.m3u",
        "https://raw.githubusercontent.com/Guovin/iptv-api/gd/output/result.txt",
        "https://raw.githubusercontent.com/yuanzl77/IPTV/main/live.m3u",
        "https://raw.githubusercontent.com/yuanzl77/IPTV/main/live.txt",
        "https://raw.githubusercontent.com/suxuang/myIPTV/main/ipv6.m3u",
        "https://raw.githubusercontent.com/suxuang/myIPTV/main/ipv4.m3u",
        "https://jihulab.com/ygbh1/box/-/raw/main/live/live.txt",
        "https://gitee.com/xxy002/zhiboyuan/raw/master/zby.txt"
    )
}
