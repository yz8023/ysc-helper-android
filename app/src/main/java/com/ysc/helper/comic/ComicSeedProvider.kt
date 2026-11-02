package com.ysc.helper.comic

object ComicSeedProvider {

    /**
     * V4.0 内置高质量公开漫画图源订阅仓库（同时覆盖「异次元漫画」与「开源阅读 Legado 漫画源」）
     * 引擎支持自动解压明文 JSON、eNr... (Base64+Zlib) 与 H4sI... (Gzip)，并内置严格绿色内容过滤。
     */
    val DEFAULT_COMIC_FEED_URLS: List<String> = listOf(
        // 1. 异次元漫画专用图源合集（eNr... Base64+Zlib 压缩包与直连镜像）
        "https://ghfast.top/https://raw.githubusercontent.com/entr0pia/MyLegadoSource/master/comicSource.txt",
        "https://raw.githubusercontent.com/entr0pia/MyLegadoSource/master/comicSource.txt",
        // 2. 开源阅读 Legado 漫画书源合集（bookSourceType = 2，GitCode 国内直连镜像 + GitHub 双备）
        "https://raw.gitcode.com/Lcfyn/legado-sources/raw/main/bookSources/legado/comics.json",
        "https://ghfast.top/https://raw.githubusercontent.com/Lcfyn/legado-sources/main/bookSources/legado/comics.json",
        "https://raw.githubusercontent.com/Lcfyn/legado-sources/main/bookSources/legado/comics.json"
    )
}
