package com.ysc.helper.live

import com.ysc.helper.model.LiveChannelGroup
import com.ysc.helper.model.LiveChannelItem
import java.util.Locale

object LivePlaylistParser {

    const val GROUP_CCTV = "央视频道"
    const val GROUP_SATELLITE = "卫视频道"
    const val GROUP_HKMOTW = "港澳台频道"
    const val GROUP_MOVIE = "影视频道"
    const val GROUP_KIDS = "少儿动漫"
    const val GROUP_SPORTS_DOC = "体育纪实"
    const val GROUP_LOCAL = "地方频道"
    const val GROUP_OTHER = "其他频道"

    val STANDARD_GROUP_ORDER: List<String> = listOf(
        GROUP_CCTV,
        GROUP_SATELLITE,
        GROUP_HKMOTW,
        GROUP_MOVIE,
        GROUP_KIDS,
        GROUP_SPORTS_DOC,
        GROUP_LOCAL,
        GROUP_OTHER
    )

    private val GROUP_TITLE_REGEX = Regex("""group-title\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val TVG_NAME_REGEX = Regex("""tvg-name\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val TVG_LOGO_REGEX = Regex("""tvg-logo\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val HTTP_UA_ATTR_REGEX = Regex("""http-user-agent\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
    private val EXTVLC_UA_REGEX = Regex("""^#EXTVLCOPT\s*:\s*http-user-agent\s*=\s*(.+)$""", RegexOption.IGNORE_CASE)
    private val CCTV_NUM_REGEX = Regex("""^CCTV[-\s]*(\d+\+?|4K|8K|5\+)""", RegexOption.IGNORE_CASE)
    private val TIMESTAMP_NAME_REGEX = Regex("""^\d{4}[-/年]\d{1,2}[-/月]\d{1,2}""")
    private val QUALITY_NOISE_REGEX = Regex(
        """(?i)[\s_\-\[\]()【】]*(?:超高清|高清|标清|蓝光|频道|备|测试|IPV6|IPV4|HEVC|H\.?265|50FPS|FHD|UHD|HD|SD|1080P|720P|4K)+[\s_\-\[\]()【】]*$"""
    )

    private val FAKE_CHANNEL_KEYWORDS = listOf(
        "更新时间", "列表更新", "免费分享", "禁止贩卖", "防失联", "公众号", "交流群", "电报群",
        "声道测试", "左右声道", "左声道", "右声道", "试音", "测试样片", "测试片", "测试卡",
        "4K60PSDR", "4K60PHLG", "SDR-H264", "HLG-HEVC"
    )

    private val ANTI_LEECH_URL_SIGNATURES = listOf(
        "feiyang666999/testvideo",
        "/testvideo/",
        "sdr1080pvideo",
        "sdr4kvideo",
        "hlg4kvideo",
        "/time/time.mp4",
        "audiotest",
        "soundtest",
        "channel_test",
        "error.m3u8",
        "403.m3u8",
        "404.m3u8",
        "ban.m3u8",
        "ad_placeholder"
    )

    data class RawLiveCandidate(
        val displayName: String,
        val canonicalKey: String,
        val url: String,
        val groupName: String,
        val logoUrl: String = "",
        val userAgent: String = ""
    )

    /**
     * 判断 URL 是否命中防盗链占位样片（如肥羊左声道/右声道声道测试片、错误提示流等）
     */
    fun isAntiLeechPlaceholderUrl(url: String): Boolean {
        val low = url.lowercase(Locale.ROOT)
        return ANTI_LEECH_URL_SIGNATURES.any { sig -> low.contains(sig) }
    }

    /**
     * 过滤订阅列表中夹杂的「更新时间公告」「声道试音测试流」「加群广告」等非真实电视频道项
     */
    fun isFakeNoticeOrTestChannel(name: String, groupHint: String, url: String): Boolean {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return true
        if (TIMESTAMP_NAME_REGEX.containsMatchIn(trimmedName)) return true
        val combined = "$trimmedName $groupHint".uppercase(Locale.ROOT)
        if (FAKE_CHANNEL_KEYWORDS.any { kw -> combined.contains(kw.uppercase(Locale.ROOT)) }) {
            return true
        }
        return isAntiLeechPlaceholderUrl(url)
    }

    /**
     * 同时支持标准 #EXTM3U 格式（含 http-user-agent / #EXTVLCOPT 专属 UA）与影视仓 TXT 格式解析
     */
    fun parsePlaylist(content: String): List<RawLiveCandidate> {
        val text = content.removePrefix("\uFEFF").trim()
        if (text.isEmpty()) return emptyList()

        return if (text.startsWith("#EXTM3U", ignoreCase = true) || text.contains("#EXTINF:", ignoreCase = true)) {
            parseM3u(text)
        } else {
            parseTvBoxTxt(text)
        }
    }

    private fun parseM3u(text: String): List<RawLiveCandidate> {
        val out = ArrayList<RawLiveCandidate>()
        var pendingName = ""
        var pendingGroup = ""
        var pendingLogo = ""
        var pendingUa = ""

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingGroup = GROUP_TITLE_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty()
                pendingLogo = TVG_LOGO_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty().trim()
                pendingUa = HTTP_UA_ATTR_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty().trim()
                val commaName = line.substringAfterLast(',', "").trim()
                val tvgName = TVG_NAME_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty().trim()
                pendingName = commaName.ifBlank { tvgName }
                continue
            }

            if (line.startsWith("#EXTVLCOPT:", ignoreCase = true)) {
                EXTVLC_UA_REGEX.find(line)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    pendingUa = it
                }
                continue
            }

            if (line.startsWith("#")) continue

            if (line.startsWith("http://", ignoreCase = true) || line.startsWith("https://", ignoreCase = true)) {
                val cleanUrl = line.substringBefore('$').trim()
                if (pendingName.isNotBlank() &&
                    isPlausibleLiveUrl(cleanUrl) &&
                    !isFakeNoticeOrTestChannel(pendingName, pendingGroup, cleanUrl)
                ) {
                    val (disp, canon, grp) = normalizeAndClassify(pendingName, pendingGroup)
                    out.add(RawLiveCandidate(disp, canon, cleanUrl, grp, pendingLogo, pendingUa))
                }
                pendingName = ""
                pendingGroup = ""
                pendingLogo = ""
                pendingUa = ""
            }
        }
        return out
    }

    private fun parseTvBoxTxt(text: String): List<RawLiveCandidate> {
        val out = ArrayList<RawLiveCandidate>()
        var currentGenre = ""

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue

            if (line.contains("#genre#", ignoreCase = true)) {
                currentGenre = line.substringBefore(',').trim()
                continue
            }

            val commaIdx = line.indexOf(',')
            if (commaIdx <= 0 || commaIdx >= line.length - 4) continue

            val rawName = line.substring(0, commaIdx).trim()
            val urlsPart = line.substring(commaIdx + 1).trim()
            if (rawName.isBlank() || urlsPart.isBlank()) continue

            for (seg in urlsPart.split('#')) {
                val cleanUrl = seg.substringBefore('$').trim()
                if (isPlausibleLiveUrl(cleanUrl) &&
                    !isFakeNoticeOrTestChannel(rawName, currentGenre, cleanUrl)
                ) {
                    val (disp, canon, grp) = normalizeAndClassify(rawName, currentGenre)
                    out.add(RawLiveCandidate(disp, canon, cleanUrl, grp))
                }
            }
        }
        return out
    }

    /**
     * 规范化频道名称并自动归入央视 / 卫视 / 港澳台 / 影视 / 少儿 / 体育纪实 / 地方 / 其他 8 大分组
     */
    fun normalizeAndClassify(rawName: String, rawGroupHint: String = ""): Triple<String, String, String> {
        val trimmed = rawName.trim()
        val upper = trimmed.uppercase(Locale.ROOT)
        val hintUpper = rawGroupHint.uppercase(Locale.ROOT)

        val cctvMatch = CCTV_NUM_REGEX.find(upper)
        val canonicalKey = if (cctvMatch != null) {
            val num = cctvMatch.groupValues[1].uppercase(Locale.ROOT)
            "CCTV-$num"
        } else {
            trimmed.replace(QUALITY_NOISE_REGEX, "")
                .replace(" ", "")
                .uppercase(Locale.ROOT)
                .ifBlank { upper }
        }

        val displayName = if (cctvMatch != null && trimmed.length <= 8) {
            canonicalKey
        } else {
            trimmed
        }

        val group = when {
            cctvMatch != null ||
                upper.startsWith("CGTN") ||
                upper.contains("央视") ||
                upper.contains("中央") ||
                upper in setOf("第一剧场", "风云剧场", "怀旧剧场", "风云音乐", "风云足球", "世界地理", "兵器科技", "女性时尚", "电视指南") ->
                GROUP_CCTV

            upper.contains("凤凰") ||
                upper.contains("翡翠") ||
                upper.contains("明珠") ||
                upper.contains("TVB") ||
                upper.contains("东森") ||
                upper.contains("中天") ||
                upper.contains("民视") ||
                upper.contains("三立") ||
                upper.contains("莲花") ||
                upper.contains("澳视") ||
                upper.contains("星空卫视") ->
                GROUP_HKMOTW

            upper.contains("卫视") ->
                GROUP_SATELLITE

            upper.contains("少儿") ||
                upper.contains("卡通") ||
                upper.contains("动漫") ||
                upper.contains("动画") ||
                upper.contains("卡酷") ||
                upper.contains("炫动") ->
                GROUP_KIDS

            upper.contains("体育") ||
                upper.contains("足球") ||
                upper.contains("NBA") ||
                upper.contains("纪实") ||
                upper.contains("纪录") ||
                upper.contains("科教") ||
                upper.contains("DISCOVERY") ->
                GROUP_SPORTS_DOC

            upper.contains("CHC") ||
                upper.contains("电影") ||
                upper.contains("影院") ||
                upper.contains("剧场") ||
                upper.contains("影视") ||
                upper.contains("NEWTV") ||
                upper.contains("IHOT") ||
                upper.contains("SITV") ->
                GROUP_MOVIE

            upper.contains("珠江") ||
                upper.contains("经视") ||
                upper.contains("都市") ||
                upper.contains("新闻综合") ||
                upper.contains("公共") ||
                upper.contains("民生") ->
                GROUP_LOCAL

            hintUpper.contains("央视") -> GROUP_CCTV
            hintUpper.contains("港澳") || hintUpper.contains("台湾") || hintUpper.contains("香港") -> GROUP_HKMOTW
            hintUpper.contains("卫视") -> GROUP_SATELLITE
            hintUpper.contains("少儿") || hintUpper.contains("动画") -> GROUP_KIDS
            hintUpper.contains("体育") || hintUpper.contains("纪录") -> GROUP_SPORTS_DOC
            hintUpper.contains("影视") || hintUpper.contains("电影") || hintUpper.contains("轮播") -> GROUP_MOVIE
            hintUpper.contains("地方") -> GROUP_LOCAL
            else -> GROUP_OTHER
        }

        return Triple(displayName, canonicalKey, group)
    }

    /**
     * 「选择最优」核心算法：
     * 同一分组内每个标准频道只挑选 1 条最优可用源（优先比较实测码率，码率相同时比较首包延迟）。
     */
    fun selectOptimalUrlsForGroup(group: LiveChannelGroup): Set<String> {
        val bestByChannel = LinkedHashMap<String, LiveChannelItem>()
        for (item in group.items) {
            if (!item.ok || item.url.isBlank()) continue
            val key = item.canonicalKey.ifBlank { item.name }
            val current = bestByChannel[key]
            if (current == null) {
                bestByChannel[key] = item
                continue
            }
            if (item.bitrateKbps != current.bitrateKbps) {
                if (item.bitrateKbps > current.bitrateKbps) {
                    bestByChannel[key] = item
                }
                continue
            }
            val tItem = if (item.ttfbMs > 0) item.ttfbMs else Long.MAX_VALUE
            val tCur = if (current.ttfbMs > 0) current.ttfbMs else Long.MAX_VALUE
            if (tItem < tCur) {
                bestByChannel[key] = item
            }
        }
        return bestByChannel.values.mapTo(LinkedHashSet()) { it.url }
    }

    /**
     * 导出标准 M3U 播放列表（保留专属 http-user-agent、台标与 EPG）
     */
    fun buildM3uPlaylist(groups: List<LiveChannelGroup>, selectedUrls: Set<String>): String {
        val sb = StringBuilder(4096)
        sb.append("#EXTM3U x-tvg-url=\"").append(LiveSeedProvider.DEFAULT_EPG_XML_URL).append("\"\n")
        for (group in groups) {
            for (item in group.items) {
                if (item.url !in selectedUrls) continue
                val safeGroup = group.name.replace("\"", "'")
                val safeName = item.name.replace("\r", "").replace("\n", "")
                sb.append("#EXTINF:-1 tvg-name=\"")
                    .append(item.canonicalKey.replace("\"", "'"))
                    .append("\"")
                if (item.logoUrl.isNotBlank()) {
                    sb.append(" tvg-logo=\"").append(item.logoUrl.replace("\"", "'")).append("\"")
                }
                if (item.userAgent.isNotBlank()) {
                    sb.append(" http-user-agent=\"").append(item.userAgent.replace("\"", "'")).append("\"")
                }
                sb.append(" group-title=\"")
                    .append(safeGroup)
                    .append("\",")
                    .append(safeName)
                    .append('\n')
                    .append(item.url)
                    .append('\n')
            }
        }
        return sb.toString()
    }

    /**
     * 导出影视仓传统 TXT (#genre#) 格式列表
     */
    fun buildTvBoxTxtPlaylist(groups: List<LiveChannelGroup>, selectedUrls: Set<String>): String {
        val sb = StringBuilder(4096)
        for (group in groups) {
            val matched = group.items.filter { it.url in selectedUrls }
            if (matched.isEmpty()) continue
            sb.append(group.name).append(",#genre#\n")
            for (item in matched) {
                sb.append(item.name.replace(",", " ")).append(',').append(item.url).append('\n')
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun isPlausibleLiveUrl(url: String): Boolean {
        val low = url.lowercase(Locale.ROOT)
        if (!low.startsWith("http://") && !low.startsWith("https://")) return false
        if (low.endsWith(".jpg") || low.endsWith(".png") || low.endsWith(".apk") || low.endsWith(".html")) return false
        return true
    }
}
