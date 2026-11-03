package com.ysc.helper.novel

import com.ysc.helper.model.MergedNovelAdGroup
import com.ysc.helper.model.NovelAdCategory
import com.ysc.helper.model.NovelAdInspectionReport
import com.ysc.helper.model.NovelAdOccurrence
import com.ysc.helper.model.NovelAdSeverity
import com.ysc.helper.model.NovelBookItem
import java.util.Locale

/**
 * V5.1 下载小说全本广告 / 平台植入黄色网站 / 黑产博彩引流 / 盗版站水印 四层智能检测与合并去重引擎：
 *
 * 检测原理（4层混合引擎）：
 * 1. [高危] 涉黄/博彩黑产特征库（ADULT_GAMBLING_SPAM）：精准识别成人色站、国产自拍引流、裸聊约炮及澳门博彩等黑产植入词与变体
 * 2. [中高危] 站外网址/混淆域名/群号检测（EXTERNAL_URL_CONTACT）：识别明文 URL、裸域名、全角/谐音混淆域名（如 `点com`、`ｗｗｗ．`、`[.]cc`）及引流群号
 * 3. [中危] 盗版站固定水印特征（PIRATE_SITE_WATERMARK）：识别“天才一秒记住”、“最新章节请访问”、“章节错误点此举报”、“正在手打中”等平台插入语
 * 4. [智能兜底] 跨章节高频重复文本指纹算法（CROSS_CHAPTER_REPEAT）：即使遇到从未见过的新型广告，只要同一非正文句子在 ≥3 个不同章节重复植入，自动聚合并标出重复次数
 *
 * 输出结果：
 * - 自动将相同/同签名广告合并为一条 `MergedNovelAdGroup`，明确展示「共出现 N 次」；
 * - 每条合并项展开后保留全部逐条明细（章号、章节名、段落号、章内精确字符偏移 `charOffsetInChapter` 与上下文预览），支持一键点击直达小说阅读器对应位置高亮查看，亦支持一键批量净化。
 */
object NovelAdInspectorEngine {

    private const val CHAPTER_DELIMITER_PREFIX = "========== 【CHAPTER_"
    private const val CHAPTER_DELIMITER_MID = "】 "
    private const val CHAPTER_DELIMITER_SUFFIX = " =========="

    private val adultAndGamblingKeywords = listOf(
        "黄色网站", "成人网站", "成人影院", "成人视频", "午夜视频", "午夜剧场", "国产自拍",
        "偷拍视频", "无码视频", "高清无码", "免费看片", "看片网址", "色站", "禁片", "福利导航",
        "同城约炮", "裸聊直播", "激情视频", "大尺度直播", "91视频", "91porn", "pornhub",
        "xvideos", "xnxx", "麻豆传媒", "海角社区", "杏吧", "草榴", "丝瓜视频", "蜜桃视频",
        "澳门威尼斯", "澳门葡京", "新葡京", "太阳城娱乐", "性感荷官", "在线发牌", "六合彩",
        "博彩网址", "真人百家乐", "电子游艺注册送"
    )

    private val urlAndObfuscatedDomainRegex = Regex(
        """(?i)(?:https?://[^\s\u3000"'<>》】）]+|www\.[a-z0-9-]{2,}\.[a-z]{2,8}|[ｗw]{3}[．.·][a-z0-9ａ-ｚ０-９-]{2,}[．.·][a-zａ-ｚ]{2,6}|[a-z0-9-]{3,}\s*(?:\[\.\]|\(\.\)|【\.】|点|·|\.)\s*(?:com|cn|net|org|cc|vip|xyz|top|me|tv|pw|icu|fun|club|la|tw|info)\b)"""
    )

    private val contactDiversionRegex = Regex(
        """(?i)(?:加\s*(?:裙|群|q群|qq群|企鹅群|扣扣群)\s*[:：]?\s*\d{5,11}|(?:微信|威信|徽信|vx|v信)\s*(?:公众号|号)?\s*[:：]\s*[a-z0-9_-]{4,24}|t\.me/[a-z0-9_]{3,})"""
    )

    private val watermarkPatterns = listOf(
        Regex("""(?:天才)?一秒记住(?:本站|【[^】]{1,25}】)?[^\n]{0,40}"""),
        Regex("""(?:手机阅读|最新章节|无弹窗阅读|高速文字首发)\s*(?:请访问|尽在|地址)[:：]?[^\n]{0,45}"""),
        Regex("""(?:请收藏本站|记住本站(?:永久)?(?:域名|地址)|本站永久地址)[^\n]{0,45}"""),
        Regex("""(?:章节错误|内容缺失|举报本章)[,，、\s]*点此(?:举报|报错)[^\n]{0,30}"""),
        Regex("""正在手打中[,，\s]*请稍等片刻[^\n]{0,45}"""),
        Regex("""本章未完[,，\s]*请点击下一页继续阅读[^\n]{0,25}"""),
        Regex("""『?\s*加入书签[,，\s]*方便阅读\s*』?"""),
        Regex("""【[^】]{0,20}(?:笔趣阁|顶点小说|全本小说网|无弹窗小说|首发小说网)[^】]{0,20}】""")
    )

    private val chapterTitleLikeRegex = Regex("""^第[零一二三四五六七八九十百千万0-9]+[章节回卷集部篇].{0,30}$""")

    data class ParsedOfflineChapter(
        val chapterIndex: Int,
        val chapterTitle: String,
        val bodyText: String
    )

    fun parseFullBookChapters(fullText: String): List<ParsedOfflineChapter> {
        val chapters = ArrayList<ParsedOfflineChapter>()
        var currentIndex = -1
        var currentTitle = ""
        val buf = StringBuilder()

        fun flushChapter() {
            if (currentIndex >= 0) {
                chapters.add(
                    ParsedOfflineChapter(
                        chapterIndex = currentIndex,
                        chapterTitle = currentTitle,
                        bodyText = buf.toString().trim()
                    )
                )
            }
            buf.setLength(0)
        }

        for (line in fullText.lineSequence()) {
            if (line.startsWith(CHAPTER_DELIMITER_PREFIX) && line.endsWith(CHAPTER_DELIMITER_SUFFIX)) {
                flushChapter()
                val inner = line.removePrefix(CHAPTER_DELIMITER_PREFIX).removeSuffix(CHAPTER_DELIMITER_SUFFIX)
                val idxStr = inner.substringBefore(CHAPTER_DELIMITER_MID, "")
                currentIndex = idxStr.toIntOrNull() ?: chapters.size
                currentTitle = inner.substringAfter(CHAPTER_DELIMITER_MID, "").trim().ifBlank { "第${chapters.size + 1}章" }
            } else if (currentIndex >= 0) {
                buf.appendLine(line)
            }
        }
        flushChapter()

        // 兼容非标准分隔符的外部 TXT：按 `第X章` 切分兜底
        if (chapters.isEmpty() && fullText.isNotBlank()) {
            var fallbackIdx = 0
            var fallbackTitle = "正文开始"
            for (line in fullText.lineSequence()) {
                val trimmed = line.trim()
                if (chapterTitleLikeRegex.matches(trimmed)) {
                    if (buf.isNotEmpty()) {
                        chapters.add(ParsedOfflineChapter(fallbackIdx++, fallbackTitle, buf.toString().trim()))
                        buf.setLength(0)
                    }
                    fallbackTitle = trimmed
                } else {
                    buf.appendLine(line)
                }
            }
            if (buf.isNotEmpty()) {
                chapters.add(ParsedOfflineChapter(fallbackIdx, fallbackTitle, buf.toString().trim()))
            }
        }
        return chapters
    }

    fun inspectDownloadedNovel(book: NovelBookItem, fullText: String): NovelAdInspectionReport {
        val chapters = parseFullBookChapters(fullText)
        return inspectChapters(book, chapters)
    }

    fun inspectChapters(book: NovelBookItem, chapters: List<ParsedOfflineChapter>): NovelAdInspectionReport {
        data class RawHit(
            val category: NovelAdCategory,
            val severity: NovelAdSeverity,
            val signature: String,
            val matchedText: String,
            val occurrence: NovelAdOccurrence
        )

        val rawHits = ArrayList<RawHit>()
        // 统计跨章重复段落指纹：signature -> list of (chapterIdx, chapterTitle, paraIdx, charOffset, cleanLine)
        data class ParaRecord(
            val chapterIndex: Int,
            val chapterTitle: String,
            val paragraphIndex: Int,
            val charOffset: Int,
            val rawPara: String
        )
        val crossChapterMap = LinkedHashMap<String, MutableList<ParaRecord>>()
        val explicitlyFlaggedLocations = HashSet<String>()

        for (ch in chapters) {
            var runningOffset = 0
            val lines = ch.bodyText.split('\n')
            var paraCounter = 0

            for (rawLine in lines) {
                val lineLenWithBreak = rawLine.length + 1
                val trimmed = rawLine.trim().trim('\u3000').trim()
                if (trimmed.isEmpty()) {
                    runningOffset += lineLenWithBreak
                    continue
                }
                paraCounter++
                val trimStartInRaw = rawLine.indexOf(trimmed).coerceAtLeast(0)
                val exactOffset = runningOffset + trimStartInRaw

                val lower = trimmed.lowercase(Locale.ROOT)
                var matchedInExplicitLayer = false

                // Layer 1: 涉黄 / 博彩黑产关键词检测
                val adultKw = adultAndGamblingKeywords.firstOrNull { lower.contains(it) }
                if (adultKw != null) {
                    val snippet = extractFocusedSpan(trimmed, lower.indexOf(adultKw), adultKw.length)
                    val sig = "adult:${normalizeSignature(snippet)}"
                    rawHits.add(
                        RawHit(
                            category = NovelAdCategory.ADULT_GAMBLING_SPAM,
                            severity = NovelAdSeverity.HIGH,
                            signature = sig,
                            matchedText = snippet,
                            occurrence = NovelAdOccurrence(
                                chapterIndex = ch.chapterIndex,
                                chapterTitle = ch.chapterTitle,
                                paragraphIndex = paraCounter,
                                charOffsetInChapter = exactOffset,
                                matchedText = snippet,
                                contextSnippet = trimmed.take(110)
                            )
                        )
                    )
                    matchedInExplicitLayer = true
                }

                // Layer 2: 站外 URL / 混淆域名 / 群号引流检测
                val urlMatch = urlAndObfuscatedDomainRegex.find(trimmed) ?: contactDiversionRegex.find(trimmed)
                if (urlMatch != null) {
                    val matchedUrl = urlMatch.value.trim()
                    val isLikelyAdultDomain = adultAndGamblingKeywords.any { lower.contains(it) } ||
                        lower.contains("福利") || lower.contains("视频") || lower.contains("导航") || lower.contains("影院")
                    val cat = if (isLikelyAdultDomain) NovelAdCategory.ADULT_GAMBLING_SPAM else NovelAdCategory.EXTERNAL_URL_CONTACT
                    val sev = if (isLikelyAdultDomain) NovelAdSeverity.HIGH else NovelAdSeverity.MEDIUM
                    val sig = "url:${matchedUrl.lowercase(Locale.ROOT).replace(Regex("\\s+"), "")}"
                    if (!matchedInExplicitLayer || cat == NovelAdCategory.EXTERNAL_URL_CONTACT) {
                        rawHits.add(
                            RawHit(
                                category = cat,
                                severity = sev,
                                signature = sig,
                                matchedText = matchedUrl,
                                occurrence = NovelAdOccurrence(
                                    chapterIndex = ch.chapterIndex,
                                    chapterTitle = ch.chapterTitle,
                                    paragraphIndex = paraCounter,
                                    charOffsetInChapter = exactOffset,
                                    matchedText = matchedUrl,
                                    contextSnippet = trimmed.take(110)
                                )
                            )
                        )
                    }
                    matchedInExplicitLayer = true
                }

                // Layer 3: 盗版站固定水印广告检测
                if (!matchedInExplicitLayer) {
                    val wmMatch = watermarkPatterns.firstNotNullOfOrNull { it.find(trimmed) }
                    if (wmMatch != null) {
                        val wmText = wmMatch.value.trim()
                        val sig = "wm:${normalizeSignature(wmText)}"
                        rawHits.add(
                            RawHit(
                                category = NovelAdCategory.PIRATE_SITE_WATERMARK,
                                severity = NovelAdSeverity.MEDIUM,
                                signature = sig,
                                matchedText = wmText,
                                occurrence = NovelAdOccurrence(
                                    chapterIndex = ch.chapterIndex,
                                    chapterTitle = ch.chapterTitle,
                                    paragraphIndex = paraCounter,
                                    charOffsetInChapter = exactOffset,
                                    matchedText = wmText,
                                    contextSnippet = trimmed.take(110)
                                )
                            )
                        )
                        matchedInExplicitLayer = true
                    }
                }

                if (matchedInExplicitLayer) {
                    explicitlyFlaggedLocations.add("${ch.chapterIndex}:$paraCounter")
                } else if (chapters.size >= 3 && isCandidateForCrossChapterRepeat(trimmed)) {
                    // Layer 4 采样：收集候选跨章重复植入句
                    val normSig = normalizeSignature(trimmed)
                    if (normSig.length in 7..90) {
                        crossChapterMap.getOrPut(normSig) { ArrayList() }.add(
                            ParaRecord(
                                chapterIndex = ch.chapterIndex,
                                chapterTitle = ch.chapterTitle,
                                paragraphIndex = paraCounter,
                                charOffset = exactOffset,
                                rawPara = trimmed
                            )
                        )
                    }
                }

                runningOffset += lineLenWithBreak
            }
        }

        // Layer 4 聚合判定：在 ≥3 个不同章节一模一样出现的非对白段落，判定为平台批量植入尾巴/水印
        for ((normSig, records) in crossChapterMap) {
            val distinctChapters = records.mapTo(HashSet()) { it.chapterIndex }
            if (distinctChapters.size >= 3) {
                val sample = records.first().rawPara
                for (rec in records) {
                    if ("${rec.chapterIndex}:${rec.paragraphIndex}" in explicitlyFlaggedLocations) continue
                    rawHits.add(
                        RawHit(
                            category = NovelAdCategory.CROSS_CHAPTER_REPEAT,
                            severity = if (distinctChapters.size >= 6) NovelAdSeverity.MEDIUM else NovelAdSeverity.LOW,
                            signature = "repeat:$normSig",
                            matchedText = sample,
                            occurrence = NovelAdOccurrence(
                                chapterIndex = rec.chapterIndex,
                                chapterTitle = rec.chapterTitle,
                                paragraphIndex = rec.paragraphIndex,
                                charOffsetInChapter = rec.charOffset,
                                matchedText = sample,
                                contextSnippet = rec.rawPara.take(110)
                            )
                        )
                    )
                }
            }
        }

        // 按 signature 合并相同广告，统计出现次数并保留全部逐条跳转坐标
        val grouped = rawHits.groupBy { it.signature }
        var seq = 1
        val mergedGroups = grouped.map { (sig, list) ->
            val first = list.first()
            val maxSeverity = list.maxBy { it.severity.rank }.severity
            val sortedOccs = list.map { it.occurrence }
                .distinctBy { "${it.chapterIndex}:${it.charOffsetInChapter}" }
                .sortedWith(compareBy<NovelAdOccurrence> { it.chapterIndex }.thenBy { it.charOffsetInChapter })
            MergedNovelAdGroup(
                groupId = "ad-grp-${seq++}",
                category = first.category,
                severity = maxSeverity,
                normalizedSignature = sig,
                sampleText = first.matchedText,
                occurrenceCount = sortedOccs.size,
                occurrences = sortedOccs
            )
        }.sortedWith(
            compareByDescending<MergedNovelAdGroup> { it.severity.rank }
                .thenByDescending { it.occurrenceCount }
        )

        val totalOccs = mergedGroups.sumOf { it.occurrenceCount }
        val adultCount = mergedGroups.filter { it.category == NovelAdCategory.ADULT_GAMBLING_SPAM }.sumOf { it.occurrenceCount }
        val urlCount = mergedGroups.filter { it.category == NovelAdCategory.EXTERNAL_URL_CONTACT }.sumOf { it.occurrenceCount }
        val wmCount = mergedGroups.filter { it.category == NovelAdCategory.PIRATE_SITE_WATERMARK }.sumOf { it.occurrenceCount }
        val repCount = mergedGroups.filter { it.category == NovelAdCategory.CROSS_CHAPTER_REPEAT }.sumOf { it.occurrenceCount }

        return NovelAdInspectionReport(
            book = book,
            scannedChapterCount = chapters.size,
            totalOccurrenceCount = totalOccs,
            mergedGroups = mergedGroups,
            adultHitCount = adultCount,
            urlHitCount = urlCount,
            watermarkHitCount = wmCount,
            repeatHitCount = repCount
        )
    }

    /**
     * 一键从全本离线 TXT 中精准剔除指定广告片段（保留正常段落排版）
     */
    fun stripAdsFromFullBookText(fullText: String, adSnippetsToStrip: Set<String>): String {
        if (adSnippetsToStrip.isEmpty()) return fullText
        val sortedTargets = adSnippetsToStrip.filter { it.length >= 4 }.sortedByDescending { it.length }
        if (sortedTargets.isEmpty()) return fullText

        val out = StringBuilder(fullText.length)
        for (line in fullText.lineSequence()) {
            if (line.startsWith(CHAPTER_DELIMITER_PREFIX)) {
                out.appendLine(line)
                continue
            }
            var cleanedLine = line
            for (ad in sortedTargets) {
                if (cleanedLine.contains(ad)) {
                    cleanedLine = cleanedLine.replace(ad, "")
                }
            }
            // 若整段原本就是一条纯广告（剥离后只剩全角空格/标点），直接跳过空废行
            val residual = cleanedLine.trim().trim('\u3000', ' ', '(', ')', '（', '）', '【', '】', '☆', '-')
            if (line.isNotBlank() && residual.isEmpty()) {
                continue
            }
            out.appendLine(cleanedLine)
        }
        return out.toString()
    }

    private fun isCandidateForCrossChapterRepeat(trimmed: String): Boolean {
        if (trimmed.length !in 8..130) return false
        if (chapterTitleLikeRegex.matches(trimmed)) return false
        // 排除正常小说人物对话行
        if ((trimmed.startsWith("“") && trimmed.endsWith("”")) ||
            (trimmed.startsWith("\"") && trimmed.endsWith("\"")) ||
            (trimmed.startsWith("「") && trimmed.endsWith("」"))
        ) {
            return false
        }
        return true
    }

    private fun extractFocusedSpan(line: String, hitIdx: Int, kwLen: Int): String {
        if (line.length <= 54) return line
        val start = (hitIdx - 18).coerceAtLeast(0)
        val end = (hitIdx + kwLen + 26).coerceAtMost(line.length)
        return line.substring(start, end).trim()
    }

    private fun normalizeSignature(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase(Locale.ROOT)) {
            if (ch.isLetterOrDigit() || ch.code in 0x4E00..0x9FFF) {
                sb.append(ch)
            }
        }
        return sb.toString().take(80)
    }
}
