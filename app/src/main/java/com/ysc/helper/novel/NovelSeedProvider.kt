package com.ysc.helper.novel

object NovelSeedProvider {

    /**
     * V5.0 内置高质量公开小说书源（开源阅读 Legado bookSourceType=0）订阅仓库：
     * - 完整集成 https://x.wudaozhe.net/ 书源专栏（yuedu520/yuedu 精选包：番茄专属/起点专属/三五中文/997精品/2159全集）
     * - 集成 XIU2 / aoaostar / Lcfyn 持续维护纯净小说书源库（共 12 路主备源，超过 6 大核心书源组）
     */
    val DEFAULT_NOVEL_FEED_URLS: List<String> = listOf(
        // 1. 悟道者 (x.wudaozhe.net) 核心书源矩阵
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/250410.json",
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/250412.json",
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/250416.json",
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/250415.json",
        "https://fastly.jsdelivr.net/gh/yuedu520/yuedu/250415.json",
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/250422.json",
        // 2. 开源阅读社区持续维护精品绿源
        "https://ghfast.top/https://raw.githubusercontent.com/XIU2/Yuedu/master/shuyuan",
        "https://raw.githubusercontent.com/XIU2/Yuedu/master/shuyuan",
        "https://ghfast.top/https://raw.githubusercontent.com/aoaostar/legado/release/cache/3fc2c64c5489c491de6284dca2c2dfce7f551bc9.json",
        "https://raw.githubusercontent.com/aoaostar/legado/release/cache/3fc2c64c5489c491de6284dca2c2dfce7f551bc9.json",
        "https://raw.gitcode.com/Lcfyn/legado-sources/raw/main/bookSources/legado/full.json"
    )
}
