package com.ysc.helper.engine

import java.util.Locale

/**
 * 预编译正则与 O(1) HashSet 去重的聚合页 URL 提取器（运行于 cpuParseDispatcher）
 */
object HtmlUrlExtractor {

    private val URL_REGEX = Regex("""https?://[^\s"'<>()\[\]\\]+""")
    private val TRAILING_PUNCT_REGEX = Regex("""[.,;:，。；：、)\]}>]+$""")
    private val SKIP_SUFFIX_REGEX = Regex(
        """\.(?:png|jpe?g|gif|webp|svg|ico|css|js|woff2?|ttf|eot|mp4|mp3|apk|ipa|exe|zip|rar|7z)$""",
        RegexOption.IGNORE_CASE
    )

    private val SKIP_KEYWORDS = arrayOf(
        "github.com/", "gitlab.com/", "gitee.com/", "zhihu.com", "bilibili", "baidu.com",
        "google.com", "bing.com", "youtube", "douyin", "weibo", "taobao", "jd.com",
        "xiaomi.com", "360.cn", "sohu", "163.com", "sina.com", "cloudflare",
        "jsdelivr.net", "unpkg.com", "gravatar", "w3.org", "mozilla.org", "jquery",
        "bootstrap", "miit.gov.cn", "flowus.cn", "allflow.cn", "staticfile.org", "cdn.staticfile"
    )

    private val LINE_KEYWORDS = arrayOf(
        "/tv", "/box", "/api", ".json", ".txt", "/dc", "kstore", "jundie", "catvod",
        "tvbox", "yingm", "liucn", "nxog", "tspider", "/dm/", "dcang", "仓库", "线路", "接口", "配置"
    )

    fun extractCandidateUrls(text: String, maxPerPage: Int = 60): List<String> {
        if (text.isBlank()) return emptyList()
        // 将 HTML 实体 &amp; 还原为 &，修复聚合页中带参数链接被转义损坏的问题
        val unescaped = text.replace("&amp;", "&")
        val seen = LinkedHashSet<String>()

        for (match in URL_REGEX.findAll(unescaped)) {
            val candidate = match.value.replace(TRAILING_PUNCT_REGEX, "")
            val low = candidate.lowercase(Locale.ROOT)
            if (!low.startsWith("http")) continue
            if (SKIP_SUFFIX_REGEX.containsMatchIn(low)) continue
            if (low.contains(".html") || low.contains("/app/") || low.contains("/soft") || low.contains("/zt")) continue
            if (SKIP_KEYWORDS.any { low.contains(it) }) continue
            if (!LINE_KEYWORDS.any { low.contains(it) }) continue

            seen.add(candidate)
            if (seen.size >= maxPerPage) break
        }
        return seen.toList()
    }
}
