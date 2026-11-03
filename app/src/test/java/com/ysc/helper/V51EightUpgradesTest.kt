package com.ysc.helper

import com.ysc.helper.audio.MusicLyricsEngine
import com.ysc.helper.comic.ComicReaderEngine
import com.ysc.helper.data.local.ScanHistoryEntity
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.favorites.UnifiedFavoritesStore
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.LyricsPayload
import com.ysc.helper.model.NovelAdCategory
import com.ysc.helper.model.NovelBookItem
import com.ysc.helper.model.NovelExactProgress
import com.ysc.helper.model.NovelSourceItem
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.novel.NovelAdInspectorEngine
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.parser.DynamicSourceRuleEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files

class V51EightUpgradesTest {

    @Test
    fun `test novel exact reading progress persistence and reload`() {
        val tmpDir = Files.createTempDirectory("ysc_v51_exact_prog").toFile()
        try {
            val storeFile = File(tmpDir, "global_favorites_v6.json")
            val store = UnifiedFavoritesStore(storeFile)
            store.saveNovelExactProgress(
                bookId = "qimao:889900",
                exact = NovelExactProgress(
                    chapterIndex = 127,
                    chapterTitle = "第128章 九天剑阵",
                    charOffset = 2480,
                    pageIndex = 6,
                    scrollItemIndex = 19,
                    scrollItemOffset = 142
                )
            )

            // 重新从磁盘加载，验证章节、字符偏移、页码、滚动行偏移全部精准恢复
            val reloaded = UnifiedFavoritesStore(storeFile)
            val restored = reloaded.getNovelExactProgress("qimao:889900")
            assertNotNull(restored)
            assertEquals(127, restored!!.chapterIndex)
            assertEquals("第128章 九天剑阵", restored.chapterTitle)
            assertEquals(2480, restored.charOffset)
            assertEquals(6, restored.pageIndex)
            assertEquals(19, restored.scrollItemIndex)
            assertEquals(142, restored.scrollItemOffset)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `test adult novel sources retained in dedicated group and multi source registration`() {
        val tmpDir = Files.createTempDirectory("ysc_v51_dyn_rule").toFile()
        val pool = ThreadPoolManager(initialConcurrency = 8)
        val client = ProbeHttpClient(pool) { false }
        try {
            val novelEngine = NovelEngine(pool, client, tmpDir)
            val comicEngine = ComicReaderEngine(pool, client)
            val baseUrl = "https://novel-example.org"

            val normalRawJson = """
                {
                  "bookSourceName": "精品玄幻书源",
                  "bookSourceGroup": "精品玄幻",
                  "bookSourceUrl": "$baseUrl#注释尾巴",
                  "searchUrl": "/search?q={{key}}",
                  "ruleSearch": {
                    "bookList": "class.book-item",
                    "name": "class.title@text",
                    "author": "class.author@text",
                    "bookUrl": "class.title@href"
                  },
                  "ruleToc": {
                    "chapterList": "id.chapter-list@tag.a",
                    "chapterName": "text",
                    "chapterUrl": "href"
                  },
                  "ruleContent": {
                    "content": "id.content@html"
                  }
                }
            """.trimIndent()

            val adultRawJson = """
                {
                  "bookSourceName": "海棠PO18书屋",
                  "bookSourceGroup": "${NovelEngine.ADULT_GROUP_LABEL}",
                  "bookSourceUrl": "https://adult-novel.example.org",
                  "searchUrl": "/search?q={{key}}",
                  "ruleSearch": {
                    "bookList": "class.book-item",
                    "name": "class.title@text",
                    "bookUrl": "class.title@href"
                  },
                  "ruleToc": {
                    "chapterList": "id.chapter-list@tag.a",
                    "chapterName": "text",
                    "chapterUrl": "href"
                  },
                  "ruleContent": {
                    "content": "id.content@html"
                  }
                }
            """.trimIndent()

            val pureJsUnexecutableJson = """
                {
                  "bookSourceName": "纯加密JS书源",
                  "bookSourceUrl": "https://jsonly.example.org",
                  "searchUrl": "@js:java.ajax('encrypted')",
                  "ruleSearch": {
                    "bookList": "@js:eval(result)"
                  }
                }
            """.trimIndent()

            val scannedItems = listOf(
                NovelSourceItem(
                    id = "n1",
                    name = "精品玄幻书源",
                    group = "精品玄幻",
                    url = baseUrl,
                    normalizedUrl = baseUrl,
                    available = true,
                    latencyMs = 25L,
                    isAdultGroup = false,
                    searchUrlRule = "/search?q={{key}}",
                    rawJsonText = normalRawJson
                ),
                NovelSourceItem(
                    id = "n2",
                    name = "海棠PO18书屋",
                    group = NovelEngine.ADULT_GROUP_LABEL,
                    url = "https://adult-novel.example.org",
                    normalizedUrl = "https://adult-novel.example.org",
                    available = true,
                    latencyMs = 35L,
                    isAdultGroup = true,
                    searchUrlRule = "/search?q={{key}}",
                    rawJsonText = adultRawJson
                ),
                NovelSourceItem(
                    id = "n3",
                    name = "纯加密JS书源",
                    group = "加密",
                    url = "https://jsonly.example.org",
                    normalizedUrl = "https://jsonly.example.org",
                    available = true,
                    latencyMs = 45L,
                    isAdultGroup = false,
                    searchUrlRule = "@js:",
                    rawJsonText = pureJsUnexecutableJson
                )
            )

            assertTrue(DynamicSourceRuleEngine.canExecuteNovelRule(scannedItems[0]))
            assertTrue(DynamicSourceRuleEngine.canExecuteNovelRule(scannedItems[1]))
            assertFalse(DynamicSourceRuleEngine.canExecuteNovelRule(scannedItems[2]))

            novelEngine.registerScannedSources(scannedItems)
            val options = novelEngine.getAvailableSourceOptions()
            // 2 个内置直连 + 2 个可执行扫描书源（含成人专组，不被净化拦截；纯加密 @js: 自动过滤出直搜列表）
            assertEquals(4, options.size)
            assertTrue(options.any { it.isAdult && it.group == NovelEngine.ADULT_GROUP_LABEL })

            // 验证中文盗版小说站常见的 GBK 字节编码智能识别无乱码
            val gbkHtml = """<html><head><meta charset="gbk"></head><body>第一章 大道朝天</body></html>"""
                .toByteArray(Charset.forName("GBK"))
            val decodedGbk = DynamicSourceRuleEngine.decodeBytesSmartCharset(gbkHtml, charsetHint = null)
            assertTrue(decodedGbk.contains("第一章 大道朝天"))

            // 验证异次元扫描漫画源注册进书漫阁多源列表
            val yiciyuanJson = """
                {
                  "sourceName": "异次元国漫源",
                  "sourceUrl": "https://comic-example.org",
                  "enable": true,
                  "ruleSearchUrl": "https://comic-example.org/search?k=searchKey",
                  "ruleSearchList": "class.comic-card",
                  "ruleSearchName": "class.c-name@text",
                  "ruleSearchNoteUrl": "class.c-name@href",
                  "ruleChapterList": "class.ep-list@tag.a",
                  "ruleChapterName": "text",
                  "ruleContentUrl": "href",
                  "ruleBookContent": "class.viewer@tag.img@src"
                }
            """.trimIndent()
            val comicSrc = ComicSourceItem(
                id = "c1",
                name = "异次元国漫源",
                group = "国漫",
                origin = ComicSourceOrigin.YICIYUAN,
                url = "https://comic-example.org",
                normalizedUrl = "https://comic-example.org",
                available = true,
                latencyMs = 20L,
                rawJsonText = yiciyuanJson
            )
            assertTrue(DynamicSourceRuleEngine.canExecuteComicRule(comicSrc))
            comicEngine.registerScannedSources(listOf(comicSrc))
            val comicOptions = comicEngine.getAvailableSourceOptions()
            assertEquals(3, comicOptions.size) // 漫客栈 + 包子漫画 + 异次元国漫源
            assertTrue(comicOptions.any { it.providerId == "${DynamicSourceRuleEngine.COMIC_DYN_PREFIX}c1" })
        } finally {
            pool.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `test downloaded novel ad and porn url inspection merging and stripping`() {
        val sampleBook = NovelBookItem(
            id = "legado:testbook",
            providerId = "legado_novel:n1",
            providerName = "笔趣阁测试源",
            sourceBookId = "101",
            title = "剑来测试全本"
        )
        val repeatedWatermark = "天才一秒记住本站地址：www.biquge99.cc 最快更新！无广告！"
        val illicitPornAd = "午夜同城约炮成人视频免费看请访问 https://91porn88.vip 澳门新葡京赌场首存送彩金"
        val storyLines = listOf(
            "陈平安背着竹篓走在泥瓶巷的青石板上，神色平静。" to "少年抬头望向廊桥方向，山雨欲来风满楼。",
            "宁姚握紧手中长剑，剑气在小镇上空微微铮鸣。" to "齐静春立于学塾门前，温和一笑，春风化雨。",
            "阿良摘下斗笠灌了一口酒，大步流星走出城门。" to "阮邛在铁匠铺中挥锤锻铁，火星四溅映照夜空。",
            "崔东山摇着折扇跟在先生身后，嘴角挂着狡黠笑意。" to "红棉袄小姑娘坐在门槛上，数着天边掠过的飞鸟。"
        )

        val fullBookTxt = buildString {
            appendLine("《剑来测试全本》")
            appendLine()
            for (i in 1..4) {
                val (p1, p2) = storyLines[i - 1]
                appendLine("========== 【CHAPTER_${i - 1}】 第${i}章 骊珠洞天($i) ==========")
                appendLine("　　$p1")
                appendLine("　　$repeatedWatermark")
                if (i == 2 || i == 4) {
                    appendLine("　　$illicitPornAd")
                }
                appendLine("　　$p2")
                appendLine()
            }
        }

        val report = NovelAdInspectorEngine.inspectDownloadedNovel(sampleBook, fullBookTxt)
        assertEquals(4, report.scannedChapterCount)
        assertTrue("应检测并合并相同广告", report.mergedGroups.isNotEmpty())
        assertTrue("应精准命中涉黄/黑产网址广告", report.adultHitCount >= 2)

        // 验证相同盗版站水印被合并为同一组，出现次数 == 4，且每处均带精确章节与字符偏移可供点击跳转
        val watermarkGroup = report.mergedGroups.firstOrNull {
            it.sampleText.contains("biquge99.cc")
        }
        assertNotNull(watermarkGroup)
        assertEquals(4, watermarkGroup!!.occurrenceCount)
        assertEquals(4, watermarkGroup.occurrences.size)
        assertEquals(listOf(0, 1, 2, 3), watermarkGroup.occurrences.map { it.chapterIndex })
        assertTrue(watermarkGroup.occurrences.all { it.charOffsetInChapter > 0 })

        // 验证涉黄/博彩网址被高危标出且合并计数 == 2
        val pornGroup = report.mergedGroups.firstOrNull {
            it.category == NovelAdCategory.ADULT_GAMBLING_SPAM || it.sampleText.contains("91porn88.vip")
        }
        assertNotNull(pornGroup)
        assertEquals(2, pornGroup!!.occurrenceCount)

        // 验证一键去广告净化：正文故事毫发无损，广告与涉黄网址彻底清除
        val toStrip = report.mergedGroups.map { it.sampleText }.toSet()
        val cleaned = NovelAdInspectorEngine.stripAdsFromFullBookText(fullBookTxt, toStrip)
        assertFalse(cleaned.contains("biquge99.cc"))
        assertFalse(cleaned.contains("91porn88.vip"))
        assertTrue(cleaned.contains("陈平安背着竹篓走在泥瓶巷的青石板上"))
        assertTrue(cleaned.contains("齐静春立于学塾门前"))
        assertTrue(cleaned.contains("红棉袄小姑娘坐在门槛上"))
    }

    @Test
    fun `test synced lrc lyrics parser bilingual merge and active line lookup`() {
        val rawLrc = """
            [ti:青花瓷]
            [ar:周杰伦]
            [offset:0]
            [00:01.00]素胚勾勒出青花笔锋浓转淡
            [00:05.50]瓶身描绘的牡丹一如你初妆
            [00:10.20][00:25.00]天青色等烟雨 而我在等你
        """.trimIndent()
        val transLrc = """
            [00:10.20]The azure sky awaits misty rain, and I await you
        """.trimIndent()

        val payload = MusicLyricsEngine.parseLrcText(
            rawLrc = rawLrc,
            translationLrc = transLrc,
            trackId = "kuwo:12345",
            sourceLabel = "双语测试"
        )
        // [00:10.20][00:25.00] 展开为两条时间轴，共 4 行按时间升序排列
        assertEquals(4, payload.lines.size)
        assertEquals(1000L, payload.lines[0].timeMs)
        assertEquals(10200L, payload.lines[2].timeMs)
        assertEquals("The azure sky awaits misty rain, and I await you", payload.lines[2].translationText)
        assertEquals(25000L, payload.lines[3].timeMs)

        // 验证毫秒级二分查找当前高亮歌词行
        assertEquals(0, MusicLyricsEngine.findActiveLineIndex(payload.lines, 2500L))
        assertEquals(1, MusicLyricsEngine.findActiveLineIndex(payload.lines, 6000L))
        assertEquals(2, MusicLyricsEngine.findActiveLineIndex(payload.lines, 15000L))
        assertEquals(3, MusicLyricsEngine.findActiveLineIndex(payload.lines, 28000L))

        // 验证无原始 LRC 文本时（如酷我原生 JSON 轴）自动序列化为标准 .lrc 文件内容
        val synthesized = LyricsPayload(
            trackId = "kuwo:12345",
            sourceLabel = "酷我原生轴",
            synced = true,
            lines = payload.lines,
            rawLrc = ""
        )
        val exportedLrc = MusicLyricsEngine.formatToStandardLrc(synthesized, "青花瓷", "周杰伦")
        assertTrue(exportedLrc.contains("[ti:青花瓷]"))
        assertTrue(exportedLrc.contains("[00:10.20]天青色等烟雨 而我在等你"))

        // 验证手动导入自定义 LRC 写入缓存
        val custom = MusicLyricsEngine.putCustomLrc("kuwo:99999", "[00:03.00]自定义导入歌词测试", "手动导入")
        assertEquals(1, custom.lines.size)
        assertEquals(3000L, custom.lines[0].timeMs)
    }

    @Test
    fun `test all seven scan history record types are distinct`() {
        val types = setOf(
            ScanHistoryEntity.TYPE_REPO,
            ScanHistoryEntity.TYPE_LIVE,
            ScanHistoryEntity.TYPE_COMIC,
            ScanHistoryEntity.TYPE_NOVEL,
            ScanHistoryEntity.TYPE_MUSIC,
            ScanHistoryEntity.TYPE_AUDIOBOOK,
            ScanHistoryEntity.TYPE_DANMU
        )
        assertEquals(7, types.size)
    }
}
