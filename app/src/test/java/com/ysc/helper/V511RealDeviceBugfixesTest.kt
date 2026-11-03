package com.ysc.helper

import com.ysc.helper.comic.ComicReaderEngine
import com.ysc.helper.engine.ThreadPoolManager
import com.ysc.helper.model.ComicSourceItem
import com.ysc.helper.model.ComicSourceOrigin
import com.ysc.helper.model.NovelSourceItem
import com.ysc.helper.network.ProbeHttpClient
import com.ysc.helper.novel.NovelEngine
import com.ysc.helper.parser.DynamicSourceRuleEngine
import com.ysc.helper.ui.components.findPageIndexForCharOffset
import com.ysc.helper.ui.components.normalizeNovelChapterForPagination
import com.ysc.helper.ui.components.packMeasuredLinesIntoPages
import com.ysc.helper.ui.components.paginateNovelChapterText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64

class V511RealDeviceBugfixesTest {

    @Test
    fun `bugfix1 novel pagination fills full screen height without half empty page`() {
        // 构造典型的网文单行短对话密集章节（每段含2全角空格共15字 <= 20字/行；旧版因 \n\n 双空行第 0 页仅放 10 行导致下半屏全空）
        val rawParagraphs = (1..55).map { i ->
            "“第${i}句，少年前行。”"
        }
        val rawChapter = NovelEngine.formatCleanNovelBody(rawParagraphs.joinToString("\n"))

        val pages = paginateNovelChapterText(
            rawContent = rawChapter,
            maxCharsPerPage = 600,
            maxLinesPerPage = 24,
            approxCharsPerLine = 20
        )

        assertTrue("55 short paragraphs should span 3 pages (22 + 24 + 9)", pages.size == 3)
        val firstPageLines = pages[0].text.lines()
        val secondPageLines = pages[1].text.lines()
        assertEquals("Page 0 (24 minus 2 title lines = 22 lines) should pack all 22 lines", 22, firstPageLines.size)
        assertEquals("Page 1 should pack all 24 full viewport lines", 24, secondPageLines.size)
        assertFalse("Should not contain wasteful double blank lines", pages[0].text.contains("\n\n"))

        // 验证像素级真实行高装填核心 packMeasuredLinesIntoPages：1600px 视口装满 >95% 高度且绝不溢出
        val norm = normalizeNovelChapterForPagination(rawChapter)
        val totalLines = 60
        val lineH = 54f
        val tops = FloatArray(totalLines) { it * lineH }
        val bottoms = FloatArray(totalLines) { (it + 1) * lineH }
        val stepChars = (norm.displayBody.length / totalLines).coerceAtLeast(1)
        val starts = IntArray(totalLines) { (it * stepChars).coerceAtMost(norm.displayBody.length) }
        val ends = IntArray(totalLines) {
            if (it == totalLines - 1) norm.displayBody.length
            else ((it + 1) * stepChars).coerceAtMost(norm.displayBody.length)
        }

        val viewportPx = 1598f
        val firstPageBudgetPx = viewportPx - 86f // 扣除章节标题高度 (1512px = 28 * 54px)
        val packed = packMeasuredLinesIntoPages(
            norm = norm,
            lineTops = tops,
            lineBottoms = bottoms,
            lineStarts = starts,
            lineEnds = ends,
            firstPageBudgetPx = firstPageBudgetPx,
            normalPageBudgetPx = viewportPx
        )
        assertEquals("60 lines of 54px in ~1600px viewport should pack into 3 pages (28 + 29 + 3)", 3, packed.size)

        // 验证字符偏移定位精准可逆
        val targetOffset = packed[1].startCharOffset + 12
        assertEquals(1, findPageIndexForCharOffset(packed, targetOffset))
    }

    @Test
    fun `bugfix2 dynamic per source categories preserve ampersand query params and expose native groups`() {
        val tmpDir = Files.createTempDirectory("ysc_v511_cats").toFile()
        val pool = ThreadPoolManager(initialConcurrency = 4)
        val client = ProbeHttpClient(pool) { false }
        try {
            val comicEngine = ComicReaderEngine(pool, client)
            val novelEngine = NovelEngine(pool, client, tmpDir)

            // 1. 校验内置漫画源各自暴露专属真实分类列表（而非共用4个死分类）
            val mkzCats = comicEngine.getCategoriesForProvider(ComicReaderEngine.PROVIDER_MKZHAN)
            val baoziCats = comicEngine.getCategoriesForProvider(ComicReaderEngine.PROVIDER_BAOZI)
            assertTrue(mkzCats.size >= 12 && mkzCats.any { it.label == "霸总" })
            assertTrue(baoziCats.size >= 15 && baoziCats.any { it.label == "韩国" } && baoziCats.any { it.urlTemplate.contains("type=rexie") })

            // 2. 校验异次元图源含 `&` 查询参数的 ruleFindUrl 绝不被截断，且真实分类排在纯根路径“主页”之前
            val yiciRaw = """
                {
                  "bookSourceName": "测试异次元漫源",
                  "bookSourceUrl": "https://www.example-mh.com",
                  "ruleFindUrl": "◯ 主页 ::https://www.example-mh.com/\n⚪︎ 全部::/sort/?category=&tag=&page=searchPage\n⚪︎ 日本漫画::/sort/?category=1&region=jp&page=searchPage",
                  "ruleSearchUrl": "/search?q=searchKey",
                  "ruleSearchList": "id.js_comicSortList@li"
                }
            """.trimIndent()
            val yiciItem = ComicSourceItem(
                id = "ycy_1",
                name = "测试异次元漫源",
                url = "https://www.example-mh.com",
                normalizedUrl = "https://www.example-mh.com",
                origin = ComicSourceOrigin.YICIYUAN,
                available = true,
                latencyMs = 80,
                rawJsonText = yiciRaw
            )
            comicEngine.registerScannedSources(listOf(yiciItem))
            val dynComicCats = comicEngine.getCategoriesForProvider("${DynamicSourceRuleEngine.COMIC_DYN_PREFIX}ycy_1")
            assertEquals(3, dynComicCats.size)
            assertEquals("Default first category should be real list '全部', not bare root '主页'", "全部", dynComicCats[0].label)
            assertEquals("/sort/?category=&tag=&page=searchPage", dynComicCats[0].urlTemplate)
            assertEquals("日本漫画", dynComicCats[1].label)
            assertEquals("/sort/?category=1&region=jp&page=searchPage", dynComicCats[1].urlTemplate)
            assertEquals("主页", dynComicCats[2].label)

            // 3. 校验开源阅读 JSON 数组型 exploreUrl（自动过滤 url=="" 分组标题行，完整保留真实分类）
            val legadoNovelRaw = """
                {
                  "bookSourceName": "69测试书吧",
                  "bookSourceUrl": "https://www.example-novel.com",
                  "exploreUrl": "[{\"title\":\"榜单导航\",\"url\":\"\"},{\"title\":\"玄幻魔法\",\"url\":\"/class/1?order=hot&page={{page}}\"},{\"title\":\"修真武侠\",\"url\":\"/class/2?order=hot&page={{page}}\"}]",
                  "searchUrl": "/search?key={{key}}",
                  "ruleSearch": {"bookList": ".book-item"}
                }
            """.trimIndent()
            val novelItem = NovelSourceItem(
                id = "nov_1",
                name = "69测试书吧",
                url = "https://www.example-novel.com",
                normalizedUrl = "https://www.example-novel.com",
                available = true,
                latencyMs = 95,
                rawJsonText = legadoNovelRaw
            )
            novelEngine.registerScannedSources(listOf(novelItem))
            val dynNovelCats = novelEngine.getCategoriesForProvider("${DynamicSourceRuleEngine.NOVEL_DYN_PREFIX}nov_1")
            assertEquals(2, dynNovelCats.size)
            assertEquals("玄幻魔法", dynNovelCats[0].label)
            assertEquals("/class/1?order=hot&page={{page}}", dynNovelCats[0].urlTemplate)
            assertEquals("修真武侠", dynNovelCats[1].label)
        } finally {
            pool.close()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `bugfix3 dynamic rule selectors extract chapters novel content and comic images accurately`() {
        val pageUrl = "https://www.example-book.com/book/1001/"

        // 1. 修复 `chapterName="text"`、`chapterUrl="href"` 单词规则 & `id.catalog.0@tag.ul.0@tag.a[-1:0]` & 前置 `<js>...</js>`
        val tocHtml = """
            <html><body>
              <div id="catalog">
                <ul>
                  <li><a href="/book/1001/3.html">第三章 登顶</a></li>
                  <li><a href="/book/1001/2.html">第二章 悟剑</a></li>
                  <li><a href="/book/1001/1.html">第一章 泥瓶巷</a></li>
                </ul>
              </div>
            </body></html>
        """.trimIndent()
        val chapters = DynamicSourceRuleEngine.parseChaptersForUnitTest(
            bodyText = tocHtml,
            listRule = "<js>result = result;</js>id.catalog.0@tag.ul.0@tag.a[-1:0]",
            nameRule = "text",
            urlRule = "href##$##,{'webView': true}",
            pageUrl = pageUrl
        )
        assertEquals(3, chapters.size)
        assertEquals("第一章 泥瓶巷", chapters[0].first)
        // 验证 `,{'webView': true}` 被自动剥离，不会拼接进请求 URL 造成 404
        assertEquals("https://www.example-book.com/book/1001/1.html", chapters[0].second)
        assertEquals("第三章 登顶", chapters[2].first)

        // 2. 修复末尾为标签名的链式规则（如 `.chapter-list@li@a` 与 `id.booktxt.0@tag.p@text`）及前导 `-` 倒序
        val comicTocHtml = """
            <div class="chapter-list"><ul>
              <li><a href="/ch/102.html">第2话</a></li>
              <li><a href="/ch/101.html">第1话</a></li>
            </ul></div>
        """.trimIndent()
        val comicChs = DynamicSourceRuleEngine.parseChaptersForUnitTest(
            bodyText = comicTocHtml,
            listRule = "-.chapter-list@ul@li@a",
            nameRule = "text",
            urlRule = "href",
            pageUrl = "https://www.example-comic.com/detail/9/"
        )
        assertEquals(2, comicChs.size)
        assertEquals("第1话", comicChs[0].first)
        assertEquals("https://www.example-comic.com/ch/101.html", comicChs[0].second)

        // 3. 修复 JSON 目录 `{{$.book_id}}` / `{{$.chapter_id}}` 模板插值与 JSON 正文 `$.data.content`
        val jsonToc = """{"data":[{"book_id":"88","chapter_id":"501","chapter_title":"第一章 初入江湖"}]}"""
        val jsonChs = DynamicSourceRuleEngine.parseChaptersForUnitTest(
            bodyText = jsonToc,
            listRule = "$.data",
            nameRule = "$.chapter_title",
            urlRule = "/novels/api/book/{{$.book_id}}/chapters/{{$.chapter_id}}",
            pageUrl = "http://appi.kuwo.cn/"
        )
        assertEquals(1, jsonChs.size)
        assertEquals("第一章 初入江湖", jsonChs[0].first)
        assertEquals("http://appi.kuwo.cn/novels/api/book/88/chapters/501", jsonChs[0].second)

        val novelMultiP = """<div id="booktxt"><p>第一段正文内容足够清晰。</p><p>第二段继续推进剧情发展。</p></div>"""
        val parsedNovelBody = DynamicSourceRuleEngine.parseNovelContentForUnitTest(
            bodyText = novelMultiP,
            contentRule = "id.booktxt.0@tag.p@text",
            pageUrl = pageUrl
        )
        assertTrue(parsedNovelBody.contains("第一段正文内容足够清晰"))
        assertTrue(parsedNovelBody.contains("第二段继续推进剧情发展"))

        val jsonNovelBody = DynamicSourceRuleEngine.parseNovelContentForUnitTest(
            bodyText = """{"code":200,"data":{"content":"山巅云海翻涌，少年执剑而立。"}}""",
            contentRule = "$.data.content",
            pageUrl = pageUrl
        )
        assertTrue(jsonNovelBody.contains("山巅云海翻涌"))

        // 4. 修复漫画图页：异次元 `class.calwh lazy@data-src#https#http`、XPath `//img//@data-src` 与晴天 Base64 图组
        val comicImgHtml = """
            <div id="cp_img">
              <img class="calwh lazy" data-src="https://img.cdn-test.com/ch1/001.jpg" />
              <img class="calwh lazy" data-src="https://img.cdn-test.com/ch1/002.jpg" />
            </div>
        """.trimIndent()
        val imgs1 = DynamicSourceRuleEngine.parseComicImagesForUnitTest(
            bodyText = comicImgHtml,
            contentRule = "class.calwh lazy@data-src#https#http\n@Header:{Referer:host}",
            pageUrl = "https://www.example-comic.com/ch/101.html"
        )
        assertEquals(listOf("http://img.cdn-test.com/ch1/001.jpg", "http://img.cdn-test.com/ch1/002.jpg"), imgs1)

        val xpImgs = DynamicSourceRuleEngine.parseComicImagesForUnitTest(
            bodyText = comicImgHtml,
            contentRule = "//img//@data-src",
            pageUrl = "https://www.example-comic.com/ch/101.html"
        )
        assertEquals(2, xpImgs.size)

        val rawB64 = Base64.getEncoder().encodeToString(
            "https://cdn.qt-test.com/1.webp\$qingtiandy\$https://cdn.qt-test.com/2.webp".toByteArray(StandardCharsets.UTF_8)
        )
        val qtImgs = DynamicSourceRuleEngine.parseComicImagesForUnitTest(
            bodyText = """<html><script>var qTcms_S_m_murl_e = "$rawB64";</script></html>""",
            contentRule = "",
            pageUrl = "https://www.qt-test.com/view/1.html"
        )
        assertEquals(listOf("https://cdn.qt-test.com/1.webp", "https://cdn.qt-test.com/2.webp"), qtImgs)
    }

    @Test
    fun `bugfix2and3 live builtIn and dynamic comic novel category and chapter verification`() {
        val tmpDir = Files.createTempDirectory("ysc_v511_live").toFile()
        val pool = ThreadPoolManager(initialConcurrency = 6)
        val client = ProbeHttpClient(pool) { false }
        try {
            val comicEngine = ComicReaderEngine(pool, client)
            val novelEngine = NovelEngine(pool, client, tmpDir)

            kotlinx.coroutines.runBlocking {
                // 1. 实测漫客栈专属分类“霸总”(theme_id=14) -> 漫画详情章节 -> 图页 HTTPS
                val mkzBazong = comicEngine.browseComics("mkz:theme:14", ComicReaderEngine.PROVIDER_MKZHAN)
                println("LIVE_MKZ_BAZONG_COUNT=${mkzBazong.size}, first=${mkzBazong.firstOrNull()?.title}")
                assertTrue("Mkzhan 霸总 category should return real comics", mkzBazong.isNotEmpty())
                val mkzChapters = comicEngine.loadChapters(mkzBazong.first())
                println("LIVE_MKZ_CHAPTERS=${mkzChapters.size}")
                assertTrue("Mkzhan comic should load chapters", mkzChapters.isNotEmpty())
                val mkzPages = comicEngine.loadChapterPages(mkzBazong.first(), mkzChapters.first())
                println("LIVE_MKZ_PAGES=${mkzPages.imageUrls.size}, firstImg=${mkzPages.imageUrls.firstOrNull()}")
                assertTrue(
                    "Mkzhan chapter should load HTTPS image URLs",
                    mkzPages.imageUrls.isNotEmpty() && mkzPages.imageUrls.first().startsWith("https://")
                )

                // 2. 实测包子漫画修复后的专属分类“热血”(type=rexie)
                val baoziRexie = comicEngine.browseComics("bz:type:rexie", ComicReaderEngine.PROVIDER_BAOZI)
                println("LIVE_BAOZI_REXIE_COUNT=${baoziRexie.size}, first=${baoziRexie.firstOrNull()?.title}")
                assertTrue("Baozi 热血 category (type=rexie) should return real comics", baoziRexie.isNotEmpty())

                // 3. 实测酷喔读书专属分类“玄幻魔法”(kw:玄幻) -> 秒拉 200+ 章分页目录(修复 ?paging=0 超时卡死) -> 正文加载
                val kwList = novelEngine.browseNovels("kw:玄幻", NovelEngine.PROVIDER_KUWO)
                println("LIVE_KUWO_XUANHUAN_COUNT=${kwList.size}, first=${kwList.firstOrNull()?.title}, words=${kwList.firstOrNull()?.wordCountText}")
                assertTrue("Kuwo 玄幻 category should return real novels", kwList.isNotEmpty())
                val kwChs = novelEngine.loadChapters(kwList.first())
                println("LIVE_KUWO_CHAPTERS=${kwChs.size}")
                assertTrue("Kuwo novel should load > 20 chapters rapidly via pi=1&ps=500", kwChs.size > 20)
                val (kwBody, _) = novelEngine.loadChapterContent(kwList.first(), kwChs.first())
                println("LIVE_KUWO_BODY_LEN=${kwBody.length}")
                assertTrue("Kuwo novel first chapter should have non-empty body", kwBody.length > 80)

                // 4. 实测七猫免费小说专属分类“长生修仙”(qm:修仙) -> 完整章节与 AES 解密正文（验证空值签名 Header 修复 HTTP 401）
                val qmList = novelEngine.browseNovels("qm:修仙", NovelEngine.PROVIDER_QIMAO)
                println("LIVE_QIMAO_XIUXIAN_COUNT=${qmList.size}, first=${qmList.firstOrNull()?.title}")
                assertTrue("Qimao 修仙 category should return real novels (no HTTP 401)", qmList.isNotEmpty())
                val qmChs = novelEngine.loadChapters(qmList.first())
                println("LIVE_QIMAO_CHAPTERS=${qmChs.size}")
                assertTrue("Qimao novel should load chapters", qmChs.isNotEmpty())
                val (qmBody, _) = novelEngine.loadChapterContent(qmList.first(), qmChs.first())
                println("LIVE_QIMAO_BODY_LEN=${qmBody.length}")
                assertTrue("Qimao decrypted chapter should have non-empty body", qmBody.length > 80)
            }
        } finally {
            pool.close()
            tmpDir.deleteRecursively()
        }
    }
}
