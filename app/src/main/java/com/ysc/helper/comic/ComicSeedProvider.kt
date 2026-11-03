package com.ysc.helper.comic

object ComicSeedProvider {

    /**
     * V4.1 内置高质量公开漫画图源订阅仓库（同时覆盖「异次元漫画」与「开源阅读 Legado 漫画源」）
     * 引擎支持自动解压明文 JSON、eNr... (Base64+Zlib) 与 H4sI... (Gzip)，提取 @js: 动态请求头并内置严格绿色内容过滤。
     */
    val DEFAULT_COMIC_FEED_URLS: List<String> = listOf(
        // 0. V5.0 新增：悟道者 (x.wudaozhe.net) 精选 83 路精品开源阅读漫画书源 + 150 路去成人漫画目录
        "https://gcore.jsdelivr.net/gh/yuedu520/yuedu/250424.json",
        "https://fastly.jsdelivr.net/gh/yuedu520/yuedu/250424.json",
        // 1. 异次元漫画 2026 持续维护纯净图源库（ornman/yiciyuan-tuyuan，主仓 + 国内加速镜像）
        "https://ghfast.top/https://raw.githubusercontent.com/ornman/yiciyuan-tuyuan/main/yiciyuan_final.json",
        "https://raw.githubusercontent.com/ornman/yiciyuan-tuyuan/main/yiciyuan_final.json",
        "https://ghfast.top/https://raw.githubusercontent.com/ornman/yiciyuan-tuyuan/main/yiciyuan_clean.json",
        "https://raw.githubusercontent.com/ornman/yiciyuan-tuyuan/main/yiciyuan_clean.json",
        // 2. 异次元漫画经典 eNr... Base64+Zlib 图源合集
        "https://ghfast.top/https://raw.githubusercontent.com/entr0pia/MyLegadoSource/master/comicSource.txt",
        "https://raw.githubusercontent.com/entr0pia/MyLegadoSource/master/comicSource.txt",
        // 3. 开源阅读 Legado 2026 漫画书源聚合库（lin686/legado-comic-sources + Lcfyn/legado-sources）
        "https://ghfast.top/https://raw.githubusercontent.com/lin686/legado-comic-sources/main/legado-comic-sources-merged.json",
        "https://raw.githubusercontent.com/lin686/legado-comic-sources/main/legado-comic-sources-merged.json",
        "https://raw.gitcode.com/Lcfyn/legado-sources/raw/main/bookSources/legado/comics.json",
        "https://ghfast.top/https://raw.githubusercontent.com/Lcfyn/legado-sources/main/bookSources/legado/comics.json",
        "https://raw.githubusercontent.com/Lcfyn/legado-sources/main/bookSources/legado/comics.json"
    )
}
